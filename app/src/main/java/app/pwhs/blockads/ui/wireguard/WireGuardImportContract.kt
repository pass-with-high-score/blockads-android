package app.pwhs.blockads.ui.wireguard

import android.net.Uri
import app.pwhs.blockads.data.entities.WireGuardProfile

data class WireGuardImportUiState(
    val profiles: List<WireGuardProfile> = emptyList(),
    val activeProfileId: String? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
    val isWgActive: Boolean = false,
    val splitDnsZones: String = "",
    val excludeLan: Boolean = false,
    val allowAppBypass: Boolean = false,
)

sealed interface WireGuardImportUiIntent {
    data class ImportFromUri(val uri: Uri, val fallbackName: String? = null) : WireGuardImportUiIntent
    data class SetActiveProfile(val id: String) : WireGuardImportUiIntent
    data class RenameProfile(val id: String, val newName: String) : WireGuardImportUiIntent
    data class DeleteProfile(val id: String) : WireGuardImportUiIntent
    data object ToggleWireGuard : WireGuardImportUiIntent
    data class SetExcludeLan(val enabled: Boolean) : WireGuardImportUiIntent
    data class SetAllowAppBypass(val enabled: Boolean) : WireGuardImportUiIntent
    data class SetSplitDnsZones(val zones: String) : WireGuardImportUiIntent
    data object ClearError : WireGuardImportUiIntent
}

typealias WireGuardImportUiEffect = WireGuardUiEvent
