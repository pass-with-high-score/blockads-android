package app.pwhs.blockads.ui.firewall.ports

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.R
import app.pwhs.blockads.data.dao.PortRuleDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.PortRule
import app.pwhs.blockads.service.ServiceController
import app.pwhs.blockads.service.portrules.FirewallPlatform
import app.pwhs.blockads.service.portrules.PortFirewallManager
import app.pwhs.blockads.ui.common.AppInfoData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PortRulesViewModel(
    private val appPrefs: AppPreferences,
    private val portRuleDao: PortRuleDao,
    private val portFirewall: PortFirewallManager,
    application: Application
) : AndroidViewModel(application) {

    private val _apps = MutableStateFlow<List<AppInfoData>>(emptyList())
    private val _platform = MutableStateFlow(FirewallPlatform.ANDROID)

    private val _effect = MutableSharedFlow<PortRulesEffect>()
    val effect: SharedFlow<PortRulesEffect> = _effect.asSharedFlow()

    val uiState: StateFlow<PortRulesUiState> = combine(
        appPrefs.portFirewall.enabled,
        appPrefs.portFirewall.strict,
        portRuleDao.getAll(),
        _apps,
        _platform
    ) { enabled, strict, rules, apps, platform ->
        PortRulesUiState(
            isEnabled = enabled,
            isStrict = strict,
            isLoading = false,
            platform = platform,
            rules = rules,
            apps = apps
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PortRulesUiState())

    init {
        loadApps()
        viewModelScope.launch {
            portFirewall.seedDefaultsIfNeeded()
            portFirewall.refresh()
            _platform.value = portFirewall.resolvePlatform()
        }
    }

    fun processIntent(intent: PortRulesIntent) {
        when (intent) {
            is PortRulesIntent.SetEnabled -> setEnabled(intent.enabled)
            is PortRulesIntent.SetStrict -> setStrict(intent.strict)
            is PortRulesIntent.SetPlatform -> setPlatform(intent.platform)
            is PortRulesIntent.AddRule -> addRule(intent)
            is PortRulesIntent.DeleteRule -> deleteRule(intent.id)
            PortRulesIntent.RestoreDefaults -> restoreDefaults()
        }
    }

    private fun setEnabled(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.portFirewall.setEnabled(enabled)
            // Turning the blocklist off must drop already-installed rules from the engine.
            ServiceController.requestRestart(getApplication<Application>().applicationContext)
            notify(getApplication<Application>().getString(R.string.port_rules_saved))
        }
    }

    private fun setStrict(strict: Boolean) {
        viewModelScope.launch {
            appPrefs.portFirewall.setStrict(strict)
            portFirewall.refresh()
        }
    }

    private fun setPlatform(platform: FirewallPlatform) {
        viewModelScope.launch {
            portFirewall.setPlatform(platform)
            _platform.value = platform
        }
    }

    private fun addRule(intent: PortRulesIntent.AddRule) {
        val start = intent.portStart.coerceIn(1, 65535)
        val end = intent.portEnd.coerceIn(start, 65535)
        viewModelScope.launch {
            portRuleDao.insert(
                PortRule(
                    packageName = intent.packageName,
                    direction = intent.direction,
                    protocol = intent.protocol,
                    portStart = start,
                    portEnd = end,
                    action = intent.action,
                    note = ""
                )
            )
            portFirewall.refresh()
        }
    }

    private fun deleteRule(id: Long) {
        viewModelScope.launch {
            portRuleDao.deleteById(id)
            portFirewall.refresh()
        }
    }

    private fun restoreDefaults() {
        viewModelScope.launch {
            val count = portFirewall.applyDefaults()
            portFirewall.refresh()
            notify(getApplication<Application>().getString(R.string.port_rules_defaults_restored, count))
        }
    }

    private fun notify(message: String) {
        viewModelScope.launch { _effect.emit(PortRulesEffect.ShowMessage(message)) }
    }

    private fun loadApps() {
        viewModelScope.launch {
            _apps.value = withContext(Dispatchers.IO) {
                val pm = getApplication<Application>().packageManager
                val self = getApplication<Application>().packageName
                pm.getInstalledApplications(0)
                    .filter { it.packageName != self }
                    .map { info ->
                        AppInfoData(
                            packageName = info.packageName,
                            label = info.loadLabel(pm).toString(),
                            icon = info.loadIcon(pm),
                            isSystemApp = (info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                        )
                    }
                    .sortedBy { it.label.lowercase() }
            }
        }
    }
}
