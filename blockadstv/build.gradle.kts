import com.android.build.api.variant.FilterConfiguration
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
}

// Copy fdroid release APKs to build/outputs/apk/release/ with legacy un-flavored
// filenames (blockadstv-*-release*.apk) so F-Droid AutoUpdateMode and GitHub Release
// deploy.yml continue to work without requiring changes in fdroiddata.
val copyFdroidReleaseApks = tasks.register<Copy>("copyFdroidReleaseApks") {
    from(layout.buildDirectory.dir("outputs/apk/fdroid/release")) {
        include("*.apk")
        rename { it.replace("blockadstv-fdroid-", "blockadstv-") }
    }
    into(layout.buildDirectory.dir("outputs/apk/release"))
}

tasks.matching { it.name == "assembleFdroidRelease" || it.name == "packageFdroidRelease" }.configureEach {
    finalizedBy(copyFdroidReleaseApks)
}

android {
    namespace = "app.pwhs.blockadstv"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "app.pwhs.blockads"
        minSdk = 22
        targetSdk = 36
        versionCode = 2024
        versionName = "8.4.0"
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("fdroid") {
            dimension = "distribution"
            buildConfigField("Boolean", "IS_STORE", "false")
            buildConfigField("String", "UPDATE_MODE", "\"none\"")
            buildConfigField("Long", "BUILD_TIME_MS", "0L")
        }
        create("store") {
            dimension = "distribution"
            buildConfigField("Boolean", "IS_STORE", "true")
            buildConfigField("String", "UPDATE_MODE", "\"play\"")
            buildConfigField("Long", "BUILD_TIME_MS", "0L")
        }
        create("github") {
            dimension = "distribution"
            buildConfigField("Boolean", "IS_STORE", "false")
            buildConfigField("String", "UPDATE_MODE", "\"github\"")
            val buildTimeMs = providers.environmentVariable("SOURCE_DATE_EPOCH")
                .map { it.toLong() * 1000L }
                .orElse(System.currentTimeMillis())
                .get()
            buildConfigField("Long", "BUILD_TIME_MS", "${buildTimeMs}L")
        }
    }

    // Load signing config from key.properties (CI/CD)
    val keyPropertiesFile = rootProject.file("key.properties")
    val useReleaseKeystore = keyPropertiesFile.exists()

    if (useReleaseKeystore) {
        val keyProperties = Properties().apply {
            load(keyPropertiesFile.inputStream())
        }
        signingConfigs {
            create("release") {
                val ksPath = keyProperties["storeFile"] as String
                val ksFile = file(ksPath)
                storeFile = if (ksFile.exists()) ksFile else rootProject.file(ksPath)
                storePassword = keyProperties["storePassword"] as String
                keyAlias = keyProperties["keyAlias"] as String
                keyPassword = keyProperties["keyPassword"] as String
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (useReleaseKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        // Only ship the locales this fork maintains; see :app.
        localeFilters += listOf("en", "vi")
    }

    packaging {
        resources {
            // Packaging metadata that is only read by build tooling.
            excludes += setOf(
                "META-INF/*.md",
                "META-INF/*.version",
                "META-INF/androidx/**",
                "META-INF/*.kotlin_module",
                "DebugProbesKt.bin",
            )
        }
    }

    lint {
        checkReleaseBuilds = true
        // Existing findings live in the baseline; anything new fails the build.
        // Regenerate with ./gradlew :blockadstv:updateLintBaseline after fixing baselined issues.
        baseline = file("lint-baseline.xml")
    }

    sourceSets {
        getByName("fdroid").assets.directories += "${rootProject.projectDir}/app/src/fdroid/assets"
        getByName("github").assets.directories += "${rootProject.projectDir}/app/src/fdroid/assets"
    }

    val isBuildingBundle = gradle.startParameter.taskNames.any { it.contains("bundle", ignoreCase = true) }

    splits {
        abi {
            isEnable = !isBuildingBundle
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
            isUniversalApk = true
        }
    }
}

// APK names carry the version and the tokens the in-app GitHub updater already
// matches:
//   BlockAdsTV_<version>_<flavor>-<abi>-<arm generation>-<build type>.apk
// e.g. BlockAdsTV_7.7.0_github-arm64-v8a-A8-release.apk. The TV marker keeps TV
// assets apart from the phone ones in the shared GitHub release, and the flavor
// token keeps fdroid and github builds of one version from colliding.
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            val abi = output.filters.firstOrNull {
                it.filterType == FilterConfiguration.FilterType.ABI
            }?.identifier
            val platform = abi ?: "universal"
            val generation = when (abi) {
                null -> "all"
                "arm64-v8a" -> "A8"
                "armeabi-v7a" -> "A7"
                "x86" -> "X86"
                "x86_64" -> "X64"
                else -> abi
            }
            val version = output.versionName.orNull ?: "0"
            (output as? com.android.build.api.variant.impl.VariantOutputImpl)?.outputFileName =
                "BlockAdsTV_${version}_${variant.flavorName}-${platform}-${generation}-${variant.buildType}.apk"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
        freeCompilerArgs = listOf("-XXLanguage:+PropertyParamAnnotationDefaultTargetMode")
    }
}

// Where the Go tunnel comes from. See the root build file and docs/TUNNEL.md.
//   unset      the published app.pwhs:tunnel release artifact, checksum-verified
//   local      built from tunnel/ by :buildGoTunnel
//   prebuilt   an aar already sitting at build/tunnel/tunnel.aar, used as-is
val tunnelSource = providers.gradleProperty("tunnel.source").orNull
val tunnelFromFile = tunnelSource == "local" || tunnelSource == "prebuilt"

when (tunnelSource) {
    "local" -> tasks.named("preBuild") { dependsOn(":buildGoTunnel") }
    // "prebuilt" means the caller already produced the aar, so there is nothing
    // to run first; building it here would just repeat their work.
    "prebuilt" -> Unit
    else -> tasks.named("preBuild") { dependsOn(":verifyTunnelAar") }
}

dependencies {
    implementation(project(":shared"))

    // Go tunnel engine
    if (tunnelFromFile) {
        implementation(files(rootProject.layout.buildDirectory.file("tunnel/tunnel.aar")))
    } else {
        implementation(libs.tunnel) {
            // No Ivy/Maven metadata on a release asset, so name the artifact
            // explicitly; otherwise Gradle looks for tunnel-<version>.jar.
            artifact {
                name = "tunnel"
                type = "aar"
                extension = "aar"
            }
        }
    }

    // Core Android
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)

    // Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material.icons.extended)

    // TV Material
    implementation(libs.androidx.tv.material)
    implementation(libs.accompanist.drawablepainter)

    // Lifecycle
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    // Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // DataStore
    implementation(libs.androidx.datastore.preferences)

    // Koin DI
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.core)
    implementation(libs.koin.android)
    implementation(libs.koin.compose)

    // Ktor HTTP client
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)

    // Logging
    implementation(libs.timber)

    // Kotlin Serialization
    implementation(libs.kotlinx.serialization.json)

    // libsu — root shell access for iptables mode
    implementation(libs.core)
    implementation(libs.service)

    // Google Play In-App Update (store flavor only)
    "storeImplementation"(libs.play.app.update)
    "storeImplementation"(libs.play.app.update.ktx)

    // Align concurrent-futures with Compose ui-test-junit4 (1.13.0) so AGP androidTest
    // classpath locking does not conflict with transitive 1.1.0 from profileinstaller.
    constraints {
        implementation("androidx.concurrent:concurrent-futures:1.2.0")
    }

    // Testing
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
