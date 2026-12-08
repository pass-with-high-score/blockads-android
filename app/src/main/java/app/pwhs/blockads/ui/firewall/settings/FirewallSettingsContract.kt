package app.pwhs.blockads.ui.firewall.settings

data class FirewallSettingsUiState(
    val isFirewallEnabled: Boolean = false,
    val isPromptEnabled: Boolean = false,
    val isBlockNewAppsEnabled: Boolean = false,
    val pendingPromptCount: Int = 0
)

sealed interface FirewallSettingsUiIntent {
    data class SetFirewallEnabled(val enabled: Boolean) : FirewallSettingsUiIntent
    data class SetPromptEnabled(val enabled: Boolean) : FirewallSettingsUiIntent
    data class SetBlockNewAppsEnabled(val enabled: Boolean) : FirewallSettingsUiIntent
    data object ReopenPrompts : FirewallSettingsUiIntent
}
