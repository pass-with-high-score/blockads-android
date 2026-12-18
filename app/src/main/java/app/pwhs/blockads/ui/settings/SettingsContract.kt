package app.pwhs.blockads.ui.settings

import app.pwhs.blockads.ui.event.UiEvent
import app.pwhs.blockads.update.UpdateChannel

data class SettingsUiState(
    val autoReconnect: Boolean = false,
    val crashReportingEnabled: Boolean = false,
    val diagnosticLoggingEnabled: Boolean = false,
    val hideFromRecents: Boolean = false,
    val excludeLan: Boolean = false,
    val routingModeEnabled: Boolean = true,
    val autoUpdateEnabled: Boolean = false,
    val autoUpdateFrequency: String = "",
    val autoUpdateWifiOnly: Boolean = false,
    val autoUpdateNotification: String = "",
    val filterBuildMode: String = "",
    val dnsResponseType: String = "",
    val safeSearchEnabled: Boolean = false,
    val liteMode: Boolean = false,
    val youtubeRestrictedMode: Boolean = false,
    val dailySummaryEnabled: Boolean = false,
    val milestoneNotificationsEnabled: Boolean = false,
    val homeTipsEnabled: Boolean = false,
    val automationEnabled: Boolean = false,
)

sealed interface SettingsUiIntent {
    data class SetAutoReconnect(val enabled: Boolean) : SettingsUiIntent
    data class SetCrashReportingEnabled(val enabled: Boolean) : SettingsUiIntent
    data class SetDiagnosticLoggingEnabled(val enabled: Boolean) : SettingsUiIntent
    data class SetHideFromRecents(val enabled: Boolean) : SettingsUiIntent
    data class SetExcludeLan(val enabled: Boolean) : SettingsUiIntent
    data class SetRoutingModeEnabled(val enabled: Boolean) : SettingsUiIntent
    data class SetAutoUpdateEnabled(val enabled: Boolean) : SettingsUiIntent
    data class SetAutoUpdateFrequency(val frequency: String) : SettingsUiIntent
    data class SetAutoUpdateWifiOnly(val wifiOnly: Boolean) : SettingsUiIntent
    data class SetAutoUpdateNotification(val notificationType: String) : SettingsUiIntent
    data class SetFilterBuildMode(val mode: String) : SettingsUiIntent
    data class SetDnsResponseType(val responseType: String) : SettingsUiIntent
    data class SetSafeSearchEnabled(val enabled: Boolean) : SettingsUiIntent
    data class SetLiteMode(val enabled: Boolean) : SettingsUiIntent
    data class SetYoutubeRestrictedMode(val enabled: Boolean) : SettingsUiIntent
    data class SetDailySummaryEnabled(val enabled: Boolean) : SettingsUiIntent
    data class SetMilestoneNotificationsEnabled(val enabled: Boolean) : SettingsUiIntent
    data class SetHomeTipsEnabled(val enabled: Boolean) : SettingsUiIntent
    data object ClearLogs : SettingsUiIntent
    data class SetLogRetentionDays(val days: Int) : SettingsUiIntent
    data class SetUpdateChannel(val channel: UpdateChannel) : SettingsUiIntent
    data object ResetSettings : SettingsUiIntent
    data class SetAutomationEnabled(val enabled: Boolean) : SettingsUiIntent
    data object RegenerateAutomationToken : SettingsUiIntent
    data class SubmitEncryptedImportPassphrase(val passphrase: String) : SettingsUiIntent
    data object DismissEncryptedImportDialog : SettingsUiIntent
}

typealias SettingsUiEffect = UiEvent
