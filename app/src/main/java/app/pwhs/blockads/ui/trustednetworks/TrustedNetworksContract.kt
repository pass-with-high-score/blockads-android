package app.pwhs.blockads.ui.trustednetworks

data class TrustedNetworksUiState(
    val trustedSsids: Set<String> = emptySet(),
    val pauseOnTrustedEnabled: Boolean = false,
    val useSystemDnsOnTrustedEnabled: Boolean = false,
    val currentSsid: String? = null,
    val currentBssid: String? = null,
)

sealed interface TrustedNetworksUiIntent {
    data object RefreshCurrentNetwork : TrustedNetworksUiIntent
    data class SetPauseOnTrustedEnabled(val enabled: Boolean) : TrustedNetworksUiIntent
    data class SetUseSystemDnsOnTrustedEnabled(val enabled: Boolean) : TrustedNetworksUiIntent
    data object AddCurrentNetwork : TrustedNetworksUiIntent
    data class AddSsid(val ssid: String) : TrustedNetworksUiIntent
    data class RemoveSsid(val entry: String) : TrustedNetworksUiIntent
    data class TogglePinBssid(val entry: String) : TrustedNetworksUiIntent
}

sealed interface TrustedNetworksUiEffect {
    data class SsidAdded(val ssid: String) : TrustedNetworksUiEffect
    data class SsidRemoved(val entry: String) : TrustedNetworksUiEffect
}
