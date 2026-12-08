package app.pwhs.blockads.ui.firewall.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.service.FirewallPromptManager
import app.pwhs.blockads.service.ServiceController
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class FirewallSettingsViewModel(
    private val appPrefs: AppPreferences,
    private val promptManager: FirewallPromptManager,
    application: Application
) : AndroidViewModel(application) {

    val uiState: StateFlow<FirewallSettingsUiState> = combine(
        appPrefs.firewallEnabled,
        appPrefs.firewallPromptEnabled,
        appPrefs.firewallBlockNewApps,
        promptManager.pendingPrompts.map { it.size }
    ) { firewallEnabled, promptEnabled, blockNewAppsEnabled, pendingCount ->
        FirewallSettingsUiState(
            isFirewallEnabled = firewallEnabled,
            isPromptEnabled = promptEnabled,
            isBlockNewAppsEnabled = blockNewAppsEnabled,
            pendingPromptCount = pendingCount
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        FirewallSettingsUiState()
    )

    fun sendIntent(intent: FirewallSettingsUiIntent) {
        when (intent) {
            is FirewallSettingsUiIntent.SetFirewallEnabled -> setFirewallEnabled(intent.enabled)
            is FirewallSettingsUiIntent.SetPromptEnabled -> setPromptEnabled(intent.enabled)
            is FirewallSettingsUiIntent.SetBlockNewAppsEnabled -> setBlockNewAppsEnabled(intent.enabled)
            is FirewallSettingsUiIntent.ReopenPrompts -> promptManager.clearSnoozed()
        }
    }

    private fun setFirewallEnabled(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.setFirewallEnabled(enabled)
            ServiceController.requestRestart(getApplication<Application>().applicationContext)
        }
    }

    private fun setPromptEnabled(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.setFirewallPromptEnabled(enabled)
            if (enabled) appPrefs.setFirewallEnabled(true) else promptManager.clearAll()
            ServiceController.requestRestart(getApplication<Application>().applicationContext)
        }
    }

    private fun setBlockNewAppsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.setFirewallBlockNewApps(enabled)
            if (enabled) appPrefs.setFirewallEnabled(true)
            ServiceController.requestRestart(getApplication<Application>().applicationContext)
        }
    }
}
