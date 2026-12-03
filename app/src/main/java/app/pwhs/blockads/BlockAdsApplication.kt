package app.pwhs.blockads

import android.app.Application
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.di.appModule
import app.pwhs.blockads.protonvpn.protonVpnModule
import app.pwhs.blockads.update.updateModule
import app.pwhs.blockads.worker.DailySummaryScheduler
import app.pwhs.blockads.worker.FilterUpdateScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin
import timber.log.Timber
import timber.log.Timber.DebugTree
import app.pwhs.blockads.utils.CrashReportingManager
import app.pwhs.blockads.utils.FileLoggingTree


class BlockAdsApplication : Application() {
    // Run startup DataStore migrations and scheduling off the main looper so Activity
    // attachBaseContext never deadlocks waiting on a Main-bound DataStore edit transform.
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var trustedNetworkManager: app.pwhs.blockads.service.TrustedNetworkManager? = null

    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidLogger()
            androidContext(this@BlockAdsApplication)
            modules(appModule, updateModule, protonVpnModule)
        }

        if (BuildConfig.DEBUG) {
            Timber.plant(DebugTree())
        }
        
        // Plant File logging tree for all builds to allow log export
        Timber.plant(FileLoggingTree(this))
        Timber.i(
            "=== Process started: BlockAds v%s (%d), pid=%d ===",
            BuildConfig.VERSION_NAME,
            BuildConfig.VERSION_CODE,
            android.os.Process.myPid()
        )
        app.pwhs.blockads.data.logging.HttpDebugLogStore.init(this)

        // Schedule auto-update for filter lists after Koin is initialized
        val appPreferences: AppPreferences by inject()
        val geoIpManager: app.pwhs.blockads.data.geoip.GeoIpManager by inject()
        applicationScope.launch {
            // Restore Crash Reporting & Diagnostic File Logging state dynamically
            val isCrashReportingEnabled = appPreferences.crashReportingEnabled.first()
            CrashReportingManager.toggleSentry(this@BlockAdsApplication, isCrashReportingEnabled)
            val isDiagnosticLoggingEnabled = appPreferences.diagnosticLoggingEnabled.first()
            FileLoggingTree.setEnabled(this@BlockAdsApplication, isDiagnosticLoggingEnabled)

            // Move v6.3.0 single-config users onto the multi-profile schema.
            appPreferences.migrateLegacyWgConfigIfNeeded()

            FilterUpdateScheduler.scheduleFilterUpdate(this@BlockAdsApplication, appPreferences)
            app.pwhs.blockads.worker.ConfigUpdateScheduler.scheduleConfigUpdate(this@BlockAdsApplication, appPreferences)
            app.pwhs.blockads.ui.browser.rules.BrowserRuleUpdateWorker.schedule(this@BlockAdsApplication)
            app.pwhs.blockads.worker.GeoIpUpdateWorker.schedule(this@BlockAdsApplication)
            app.pwhs.blockads.worker.LogCleanupWorker.syncSchedule(
                this@BlockAdsApplication,
                appPreferences.logRetentionDays.first()
            )

            // Schedule daily summary only if enabled
            if (appPreferences.dailySummaryEnabled.first()) {
                DailySummaryScheduler.scheduleDailySummary(this@BlockAdsApplication)
            }

            // Warm up GeoIP database on IO thread
            app.pwhs.blockads.data.geoip.GeoIpLookup.init(this@BlockAdsApplication)

            // Fetch GeoIP database dynamically on fresh install if not present
            if (!geoIpManager.isDatabaseAvailable()) {
                geoIpManager.checkAndUpdate(force = false)
            }
        }

        // Trusted Wi-Fi networks (#197): auto-pause/resume on SSID change.
        trustedNetworkManager = app.pwhs.blockads.service.TrustedNetworkManager(this, appPreferences).also {
            it.start()
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        app.pwhs.blockads.ui.component.AppIconCache.trimMemory(level)
        if (level >= TRIM_MEMORY_MODERATE || level == TRIM_MEMORY_RUNNING_CRITICAL) {
            app.pwhs.blockads.service.IpDomainResolver.clear()
            app.pwhs.blockads.ui.browser.interceptor.BrowserAdBlocker.clearTransientCaches()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        app.pwhs.blockads.ui.component.AppIconCache.clear()
        app.pwhs.blockads.service.IpDomainResolver.clear()
        app.pwhs.blockads.ui.browser.interceptor.BrowserAdBlocker.clearTransientCaches()
    }

    override fun onTerminate() {
        trustedNetworkManager?.stop()
        super.onTerminate()
    }
}
