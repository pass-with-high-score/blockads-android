package app.pwhs.blockads.protonvpn.ui

import app.pwhs.blockads.protonvpn.data.ProtonHumanVerificationChallenge
import app.pwhs.blockads.protonvpn.data.ProtonLogicalServer
import app.pwhs.blockads.protonvpn.data.ProtonPingResult
import app.pwhs.blockads.protonvpn.data.ProtonSession
import app.pwhs.blockads.protonvpn.data.ProtonSyncSnapshot

data class ProtonImportSheetState(
    val server: ProtonLogicalServer,
    val profileName: String,
    val useProtonDns: Boolean = false,
    val activateImmediately: Boolean = true,
    val previewConfigText: String? = null,
    val isSubmitting: Boolean = false,
    val wgPingResult: ProtonPingResult? = null,
)

data class ProtonCountryGroup(
    val countryCode: String,
    val servers: List<ProtonLogicalServer>,
    val bestLoad: Int,
    val bestPingMs: Long? = null,
)

data class ProtonVpnUiState(
    val session: ProtonSession? = null,
    val pendingTwoFactorSession: ProtonSession? = null,
    val humanVerificationChallenge: ProtonHumanVerificationChallenge? = null,
    val username: String = "",
    val password: String = "",
    val twoFactorCode: String = "",
    val isPasswordVisible: Boolean = false,
    val isLoading: Boolean = false,
    val isSyncingProfiles: Boolean = false,
    val isPingingServers: Boolean = false,
    val servers: List<ProtonLogicalServer> = emptyList(),
    val pingByServerId: Map<String, ProtonPingResult> = emptyMap(),
    val searchQuery: String = "",
    val showOnlyFree: Boolean = true,
    val selectedRegion: ProtonRegion = ProtonRegion.ALL,
    val selectedFeature: ProtonFeatureFilter? = null,
    val expandedCountries: Set<String> = emptySet(),
    val importSheetState: ProtonImportSheetState? = null,
    val importedServerIds: Set<String> = emptySet(),
    val errorMessage: String? = null,
    // Pre-computed off the main thread so large Plus server lists (10k+) render at 60fps.
    val availableRegions: List<ProtonRegion> = listOf(ProtonRegion.ALL),
    val groupedCountries: List<ProtonCountryGroup> = emptyList(),
    val filteredServerCount: Int = 0,
    val fastestServer: ProtonLogicalServer? = null,
) {
    val isSignedIn: Boolean
        get() = session != null

    val isAwaitingTwoFactor: Boolean
        get() = pendingTwoFactorSession != null
}

sealed interface ProtonVpnUiIntent {
    data class UsernameChanged(val value: String) : ProtonVpnUiIntent
    data class PasswordChanged(val value: String) : ProtonVpnUiIntent
    data class TwoFactorCodeChanged(val value: String) : ProtonVpnUiIntent
    data object TogglePasswordVisibility : ProtonVpnUiIntent
    data object SubmitLogin : ProtonVpnUiIntent
    data object SubmitTwoFactor : ProtonVpnUiIntent
    data object CancelTwoFactor : ProtonVpnUiIntent
    data class HumanVerificationCompleted(val token: String, val type: String) : ProtonVpnUiIntent
    data object HumanVerificationCancelled : ProtonVpnUiIntent
    data object RefreshServers : ProtonVpnUiIntent
    data object PingAllServers : ProtonVpnUiIntent
    data object SyncImportedProfiles : ProtonVpnUiIntent
    data object RegenerateKey : ProtonVpnUiIntent
    data object Logout : ProtonVpnUiIntent
    data class SearchQueryChanged(val value: String) : ProtonVpnUiIntent
    data class SelectRegion(val region: ProtonRegion) : ProtonVpnUiIntent
    data class SelectFeature(val feature: ProtonFeatureFilter?) : ProtonVpnUiIntent
    data class ToggleCountryExpanded(val countryCode: String) : ProtonVpnUiIntent
    data class ToggleFreeOnly(val onlyFree: Boolean) : ProtonVpnUiIntent
    data class OpenImportSheet(val server: ProtonLogicalServer) : ProtonVpnUiIntent
    data object OpenFastestImportSheet : ProtonVpnUiIntent
    data class SheetProfileNameChanged(val value: String) : ProtonVpnUiIntent
    data class SheetUseProtonDnsChanged(val useProtonDns: Boolean) : ProtonVpnUiIntent
    data class SheetActivateImmediatelyChanged(val activateImmediately: Boolean) : ProtonVpnUiIntent
    data object TestWireGuardInSheet : ProtonVpnUiIntent
    data object ConfirmImportFromSheet : ProtonVpnUiIntent
    data object DismissImportSheet : ProtonVpnUiIntent
    data object ClearError : ProtonVpnUiIntent
}

sealed interface ProtonVpnUiEffect {
    data class WireGuardConfigReady(
        val profileName: String,
        val configText: String,
        val activateImmediately: Boolean,
        val closeScreen: Boolean,
    ) : ProtonVpnUiEffect

    data class SyncProfilesRequested(
        val snapshot: ProtonSyncSnapshot,
    ) : ProtonVpnUiEffect

    data class ShowMessage(val message: String) : ProtonVpnUiEffect
}
