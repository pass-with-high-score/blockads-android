package app.pwhs.blockads.ui.domainrules

import android.app.Application
import android.content.pm.ApplicationInfo
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.model.SniProxyRule
import app.pwhs.blockads.data.model.SniProxyRuleCodec
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.service.ServiceController
import app.pwhs.blockads.utils.AnalyticsTracker
import app.pwhs.blockads.utils.SniProxyProbeStatus
import app.pwhs.blockads.utils.SniProxyProber
import app.pwhs.blockads.utils.safeLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class InstalledAppOption(
    val packageName: String,
    val label: String
)

class SniProxyRulesDelegate(
    private val appPrefs: AppPreferences,
    private val filterRepo: FilterListRepository,
    private val application: Application,
    private val scope: CoroutineScope
) {
    companion object {
        private const val AUTO_SYNC_INTERVAL_MS = 30L * 60L * 1000L
    }

    val rules: StateFlow<List<SniProxyRule>> = appPrefs.sniProxyRulesJson
        .map { SniProxyRuleCodec.fromJsonList(it) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _installedApps = MutableStateFlow<List<InstalledAppOption>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppOption>> = _installedApps.asStateFlow()

    private val _isRefreshingBuiltIns = MutableStateFlow(false)
    val isRefreshingBuiltIns: StateFlow<Boolean> = _isRefreshingBuiltIns.asStateFlow()

    private val _probeResults = MutableStateFlow<Map<String, SniProxyProbeStatus>>(emptyMap())
    val probeResults: StateFlow<Map<String, SniProxyProbeStatus>> = _probeResults.asStateFlow()

    private val _isProbingAll = MutableStateFlow(false)
    val isProbingAll: StateFlow<Boolean> = _isProbingAll.asStateFlow()

    @Volatile
    private var lastSyncMs: Long = 0L

    suspend fun refreshBuiltInRules(force: Boolean = false): Boolean {
        if (_isRefreshingBuiltIns.value) return false
        val now = System.currentTimeMillis()
        val hasBuiltIns = rules.value.any { it.isBuiltIn }
        if (!force && hasBuiltIns && now - lastSyncMs < AUTO_SYNC_INTERVAL_MS) {
            return false
        }
        _isRefreshingBuiltIns.value = true
        return try {
            filterRepo.fetchAndSyncRemoteFilterLists()
            lastSyncMs = System.currentTimeMillis()
            true
        } finally {
            _isRefreshingBuiltIns.value = false
        }
    }

    fun loadInstalledAppsIfNeeded() {
        if (_installedApps.value.isNotEmpty()) return
        scope.launch(Dispatchers.IO) {
            val pm = application.packageManager
            val apps = pm.getInstalledApplications(0)
                .asSequence()
                .filter { appInfo ->
                    appInfo.packageName != application.packageName &&
                        ((appInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0 ||
                            pm.getLaunchIntentForPackage(appInfo.packageName) != null)
                }
                .map { appInfo ->
                    InstalledAppOption(
                        packageName = appInfo.packageName,
                        label = appInfo.safeLabel(pm)
                    )
                }
                .sortedWith(compareBy({ it.packageName != SniProxyRuleCodec.YOUTUBE_PACKAGE }, { it.label.lowercase() }))
                .toList()
            _installedApps.value = apps
        }
    }

    suspend fun saveRule(rule: SniProxyRule) {
        val current = SniProxyRuleCodec.fromJsonList(appPrefs.getSniProxyRulesJsonSnapshot())
        val idx = current.indexOfFirst { it.id == rule.id }
        val updated = if (idx >= 0) {
            current.toMutableList().apply { set(idx, rule) }
        } else {
            current + rule
        }
        persistAndApply(updated)
        _probeResults.update { it - rule.id }
    }

    suspend fun toggleRule(ruleId: String) {
        val current = SniProxyRuleCodec.fromJsonList(appPrefs.getSniProxyRulesJsonSnapshot())
        val target = current.firstOrNull { it.id == ruleId }
        val updated = current.map { if (it.id == ruleId) it.copy(enabled = !it.enabled) else it }
        persistAndApply(updated)
        if (target != null) {
            AnalyticsTracker.trackFeatureToggle(AnalyticsTracker.TrackedFeature.SNI_PROXY, !target.enabled)
        }
    }

    suspend fun deleteRule(ruleId: String) {
        val current = SniProxyRuleCodec.fromJsonList(appPrefs.getSniProxyRulesJsonSnapshot())
        val target = current.firstOrNull { it.id == ruleId } ?: return
        if (target.isBuiltIn) return
        val updated = current.filterNot { it.id == ruleId }
        persistAndApply(updated)
        _probeResults.update { it - ruleId }
    }

    fun probeRule(ruleId: String) {
        if (_probeResults.value[ruleId] is SniProxyProbeStatus.Checking) return
        val rule = rules.value.firstOrNull { it.id == ruleId } ?: return
        _probeResults.update { it + (ruleId to SniProxyProbeStatus.Checking) }
        scope.launch(Dispatchers.IO) {
            val (status, workingIp) = probeRuleWithFallback(rule)
            if (workingIp != null && workingIp != rule.targetIp) {
                switchRuleTargetIp(ruleId, workingIp)
            }
            _probeResults.update { it + (ruleId to status) }
        }
    }

    fun probeAllRules() {
        if (_isProbingAll.value) return
        val currentRules = rules.value
        if (currentRules.isEmpty()) return
        _isProbingAll.value = true
        _probeResults.update { map ->
            map + currentRules.associate { it.id to SniProxyProbeStatus.Checking }
        }
        scope.launch(Dispatchers.IO) {
            try {
                val results = coroutineScope {
                    currentRules.map { rule ->
                        async {
                            val (status, workingIp) = probeRuleWithFallback(rule)
                            _probeResults.update { it + (rule.id to status) }
                            Triple(rule.id, rule.targetIp, workingIp)
                        }
                    }.awaitAll()
                }
                val ipUpdates = results.mapNotNull { (id, oldIp, newIp) ->
                    if (newIp != null && newIp != oldIp) id to newIp else null
                }.toMap()
                if (ipUpdates.isNotEmpty()) {
                    val latest = SniProxyRuleCodec.fromJsonList(appPrefs.getSniProxyRulesJsonSnapshot())
                    val updated = latest.map { r ->
                        val replacement = ipUpdates[r.id]
                        if (replacement != null) r.copy(targetIp = replacement) else r
                    }
                    persistAndApply(updated)
                }
            } finally {
                _isProbingAll.value = false
            }
        }
    }

    private suspend fun probeRuleWithFallback(rule: SniProxyRule): Pair<SniProxyProbeStatus, String?> {
        val primary = SniProxyProber.probe(rule)
        if (primary is SniProxyProbeStatus.Alive) return primary to rule.targetIp

        val backups = rule.targetIps.map { it.trim() }.filter { it.isNotEmpty() && it != rule.targetIp }
        for (backupIp in backups) {
            val candidate = SniProxyProber.probe(rule, targetIpOverride = backupIp)
            if (candidate is SniProxyProbeStatus.Alive) {
                return candidate to backupIp
            }
        }
        return primary to null
    }

    private suspend fun switchRuleTargetIp(ruleId: String, newIp: String) {
        val latest = SniProxyRuleCodec.fromJsonList(appPrefs.getSniProxyRulesJsonSnapshot())
        val updated = latest.map { if (it.id == ruleId) it.copy(targetIp = newIp) else it }
        persistAndApply(updated)
    }

    private suspend fun persistAndApply(updated: List<SniProxyRule>) {
        appPrefs.setSniProxyRulesJson(SniProxyRuleCodec.toJsonList(updated))
        ServiceController.activeTunnelAdapter?.setSniProxyRules(
            SniProxyRuleCodec.toEngineJson(updated, application.packageManager)
        )
    }
}
