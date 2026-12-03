package app.pwhs.blockads.service.portrules

import android.content.Context
import android.content.pm.PackageManager
import app.pwhs.blockads.data.dao.PortRuleDao
import app.pwhs.blockads.data.datastore.prefs.PortFirewallPreferences
import app.pwhs.blockads.data.entities.PortAction
import app.pwhs.blockads.data.entities.PortDirection
import app.pwhs.blockads.data.entities.PortProtocol
import app.pwhs.blockads.data.entities.PortRule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import timber.log.Timber

/**
 * Owns the compiled port ruleset. The engine evaluates ruleset lines per flow,
 * so [lines] is what actually blocks ports; no VPN restart is needed.
 */
class PortFirewallManager(
    context: Context,
    private val dao: PortRuleDao,
    private val prefs: PortFirewallPreferences,
) {
    private val appContext = context.applicationContext

    @Volatile
    private var compiled: List<String> = emptyList()

    fun lines(): List<String> = compiled

    /** Recompiles from stored state and returns the fresh lines. */
    suspend fun refresh(): List<String> {
        compiled = compile(dao.getEnabledSnapshot(), prefs.isEnabledSnapshot(), prefs.isStrictSnapshot())
        return compiled
    }

    /** Recompiles whenever a rule, the switch or strict mode changes. */
    fun observe(): Flow<List<String>> =
        combine(prefs.enabled, prefs.strict, dao.getAll()) { enabled, strict, rules ->
            compile(rules.filter { it.isEnabled }, enabled, strict).also { compiled = it }
        }

    private fun compile(rules: List<PortRule>, enabled: Boolean, strict: Boolean): List<String> {
        if (!enabled) return emptyList()
        val governed = governedApps()
        val uids = governed + rules.map { it.packageName }
            .filter { it.isNotEmpty() && it !in governed }
            .mapNotNull { pkg -> uidOf(pkg)?.let { pkg to it } }
            .toMap()
        return PortRuleCompiler.compile(
            rules = rules,
            uids = uids,
            strict = strict,
            governedApps = if (strict) governed else emptyMap()
        )
    }

    /**
     * Every app the firewall governs: installed, holds INTERNET, and is not this
     * app (its own traffic bypasses the tunnel, so denying it would only fail).
     */
    private fun governedApps(): Map<String, Int> = runCatching {
        val pm = appContext.packageManager
        pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
            .asSequence()
            .filter { it.packageName != appContext.packageName }
            .filter { pkg ->
                pkg.requestedPermissions?.contains(android.Manifest.permission.INTERNET) == true
            }
            .mapNotNull { pkg ->
                val uid = runCatching { pkg.applicationInfo?.uid }.getOrNull() ?: return@mapNotNull null
                pkg.packageName to uid
            }
            .toMap()
    }.getOrElse { error ->
        Timber.w(error, "Port firewall: could not enumerate governed apps")
        emptyMap()
    }

    suspend fun seedDefaultsIfNeeded(): Boolean {
        if (prefs.areDefaultsSeededSnapshot()) return false
        applyDefaults()
        prefs.markDefaultsSeeded()
        return true
    }

    /** Replaces every preset rule with the current platform's catalog. */
    suspend fun applyDefaults(): Int {
        dao.deletePresetRules()
        val rules = presetRules(resolvePlatform())
        dao.insertAll(rules)
        Timber.d("Port firewall: seeded ${rules.size} preset rules")
        return rules.size
    }

    suspend fun resolvePlatform(): FirewallPlatform {
        val stored = prefs.platformSnapshot()
        if (stored.isNotEmpty()) return FirewallPlatform.fromId(stored)
        return if (isFireTv()) FirewallPlatform.FIRE_OS else FirewallPlatform.ANDROID
    }

    suspend fun setPlatform(platform: FirewallPlatform) {
        prefs.setPlatform(platform.id)
        applyDefaults()
        refresh()
    }

    private fun presetRules(platform: FirewallPlatform): List<PortRule> =
        PortRuleDefaults.presets(platform).map { preset ->
            PortRule(
                packageName = PortRule.ALL_APPS,
                direction = preset.direction,
                protocol = preset.protocol,
                portStart = preset.portStart,
                portEnd = preset.portEnd,
                action = preset.action,
                presetId = PortRuleDefaults.PRESET_CORE,
                note = preset.note
            )
        } + PortRuleDefaults.TRUSTED_APPS
            .filter { isInstalled(it) }
            .map { pkg ->
                PortRule(
                    packageName = pkg,
                    direction = PortDirection.OUTBOUND,
                    protocol = PortProtocol.ANY,
                    portStart = 1,
                    portEnd = 65535,
                    action = PortAction.ALLOW,
                    presetId = PortRuleDefaults.PRESET_TRUSTED_APP,
                    note = "Trusted system app"
                )
            }

    private fun isInstalled(packageName: String): Boolean = runCatching {
        appContext.packageManager.getPackageInfo(packageName, 0)
    }.isSuccess

    private fun isFireTv(): Boolean = runCatching {
        appContext.packageManager.hasSystemFeature("amazon.hardware.fire_tv")
    }.getOrDefault(false)

    private fun uidOf(packageName: String): Int? = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
            appContext.packageManager.getPackageUid(packageName, 0)
        } else {
            @Suppress("DEPRECATION")
            appContext.packageManager.getApplicationInfo(packageName, 0).uid
        }
    }.getOrElse { error ->
        if (error !is PackageManager.NameNotFoundException) {
            Timber.w(error, "Port firewall: no UID for $packageName")
        }
        null
    }
}
