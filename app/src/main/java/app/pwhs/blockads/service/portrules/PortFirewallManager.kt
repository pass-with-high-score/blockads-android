package app.pwhs.blockads.service.portrules

import android.content.Context
import android.content.pm.PackageManager
import app.pwhs.blockads.data.dao.PortRuleDao
import app.pwhs.blockads.data.datastore.prefs.PortFirewallPreferences
import app.pwhs.blockads.data.entities.PortAction
import app.pwhs.blockads.data.entities.PortDirection
import app.pwhs.blockads.data.entities.PortProtocol
import app.pwhs.blockads.data.entities.PortRule
import timber.log.Timber

/**
 * Owns the compiled port ruleset. The engine evaluates ruleset lines per flow,
 * so [lines] is what actually blocks ports; nothing here needs a VPN restart.
 */
class PortFirewallManager(
    context: Context,
    private val dao: PortRuleDao,
    private val prefs: PortFirewallPreferences,
) {
    private val appContext = context.applicationContext

    @Volatile
    private var compiled: List<String> = emptyList()

    @Volatile
    private var enabledState = false

    @Volatile
    private var strictState = true

    fun isEnabled(): Boolean = enabledState

    fun isStrict(): Boolean = strictState

    fun lines(): List<String> = compiled

    fun hasRules(): Boolean = compiled.isNotEmpty()

    suspend fun refresh() {
        enabledState = prefs.isEnabledSnapshot()
        strictState = prefs.isStrictSnapshot()
        if (!enabledState) {
            compiled = emptyList()
            return
        }
        compiled = compile(dao.getEnabledSnapshot())
    }

    /** Recompiles without touching the stored preference state. */
    suspend fun recompile(): List<String> {
        compiled = if (enabledState) compile(dao.getEnabledSnapshot()) else emptyList()
        return compiled
    }

    private fun compile(rules: List<PortRule>): List<String> {
        val packages = rules.map { it.packageName }.filter { it.isNotEmpty() }.distinct()
        val uids = packages.mapNotNull { pkg -> uidOf(pkg)?.let { pkg to it } }.toMap()
        return PortRuleCompiler.compile(rules, uids, strictState)
    }

    suspend fun seedDefaultsIfNeeded(): Boolean {
        if (prefs.areDefaultsSeededSnapshot()) return false
        applyDefaults()
        prefs.markDefaultsSeeded()
        return true
    }

    /** Replaces every preset rule with the current platform's catalog. */
    suspend fun applyDefaults(): Int {
        val platform = resolvePlatform()
        dao.deletePresetRules()
        val presetRules = presetRules(platform)
        dao.insertAll(presetRules)
        Timber.d("Port firewall: seeded ${presetRules.size} preset rules for ${platform.id}")
        return presetRules.size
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

    private fun presetRules(platform: FirewallPlatform): List<PortRule> {
        val catalog = PortRuleDefaults.presets(platform).map { preset ->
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
        }
        val trusted = PortRuleDefaults.TRUSTED_APPS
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
        return catalog + trusted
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
