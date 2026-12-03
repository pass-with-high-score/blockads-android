package app.pwhs.blockadstv.ui.screens.firewall

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockadstv.data.dao.PortRuleDao
import app.pwhs.blockadstv.data.datastore.TvPreferences
import app.pwhs.blockadstv.data.entities.PortDirection
import app.pwhs.blockadstv.data.entities.PortRule
import app.pwhs.blockadstv.service.portrules.PortFirewallManager
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PortRulesViewModel(
    private val dao: PortRuleDao,
    private val prefs: TvPreferences,
    private val portFirewall: PortFirewallManager,
) : ViewModel() {

    val uiState: StateFlow<PortRulesUiState> = combine(
        prefs.portFirewallEnabled,
        prefs.portFirewallStrict,
        dao.getAll(),
    ) { enabled, strict, rules ->
        PortRulesUiState(isEnabled = enabled, isStrict = strict, rules = rules)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PortRulesUiState())

    init {
        viewModelScope.launch {
            portFirewall.seedDefaultsIfNeeded()
            portFirewall.refresh()
        }
    }

    fun processIntent(intent: PortRulesIntent) {
        when (intent) {
            is PortRulesIntent.SetEnabled -> viewModelScope.launch {
                prefs.setPortFirewallEnabled(intent.enabled)
                portFirewall.refresh()
            }

            is PortRulesIntent.SetStrict -> viewModelScope.launch {
                prefs.setPortFirewallStrict(intent.strict)
                portFirewall.refresh()
            }

            is PortRulesIntent.AddRule -> viewModelScope.launch {
                val start = intent.portStart.coerceIn(1, 65535)
                dao.insert(
                    PortRule(
                        packageName = intent.packageName.trim(),
                        direction = PortDirection.OUTBOUND,
                        protocol = intent.protocol,
                        portStart = start,
                        portEnd = intent.portEnd.coerceIn(start, 65535),
                        action = intent.action,
                        note = "Custom rule",
                    )
                )
                portFirewall.refresh()
            }

            is PortRulesIntent.DeleteRule -> viewModelScope.launch {
                dao.deleteById(intent.id)
                portFirewall.refresh()
            }

            PortRulesIntent.RestoreDefaults -> viewModelScope.launch {
                portFirewall.applyDefaults()
                portFirewall.refresh()
            }

            PortRulesIntent.ClearAll -> viewModelScope.launch {
                dao.deleteAll()
                portFirewall.refresh()
            }
        }
    }
}
