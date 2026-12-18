package app.pwhs.blockads.ui.vpncatalog

import android.net.Uri
import app.pwhs.shared.data.entities.VpnServerEntry

data class NewVpnServerInput(
    val name: String = "",
    val provider: String = "",
    val application: String = "",
    val country: String = "",
    val countryCode: String = "",
    val host: String = "",
    val port: String = "1080",
    val protocol: String = "socks5",
    val zeroLogging: Boolean = false,
    val username: String = "",
    val password: String = "",
    val openVpnConfig: String = "",
    val wireGuardConfig: String = ""
)

data class VpnCatalogUiState(
    val servers: List<VpnServerEntry> = emptyList(),
    val filteredServers: List<VpnServerEntry> = emptyList(),
    val query: String = "",
    val providerFilter: String? = null,
    val applicationFilter: String? = null,
    val countryFilter: String? = null,
    val zeroLogOnly: Boolean = false,
    val providers: List<String> = emptyList(),
    val applications: List<String> = emptyList(),
    val countries: List<String> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val testingIds: Set<String> = emptySet(),
    val busyId: String? = null,
    val message: String? = null
)

sealed interface VpnCatalogUiIntent {
    data class SetQuery(val query: String) : VpnCatalogUiIntent
    data class SetProviderFilter(val provider: String?) : VpnCatalogUiIntent
    data class SetApplicationFilter(val application: String?) : VpnCatalogUiIntent
    data class SetCountryFilter(val country: String?) : VpnCatalogUiIntent
    data class SetZeroLogOnly(val enabled: Boolean) : VpnCatalogUiIntent
    data object ClearFilters : VpnCatalogUiIntent
    data object Refresh : VpnCatalogUiIntent
    data class AddCustomServer(val input: NewVpnServerInput) : VpnCatalogUiIntent
    data class SaveCredentials(val id: String, val username: String, val password: String) : VpnCatalogUiIntent
    data class DeleteServer(val id: String) : VpnCatalogUiIntent
    data class TestServer(val id: String) : VpnCatalogUiIntent
    data object TestAll : VpnCatalogUiIntent
    data class ConnectServer(val id: String) : VpnCatalogUiIntent
    data class ExportVault(val uri: Uri, val passphrase: String) : VpnCatalogUiIntent
    data class ImportVault(val uri: Uri, val passphrase: String) : VpnCatalogUiIntent
    data object ClearMessage : VpnCatalogUiIntent
    data object ClearError : VpnCatalogUiIntent
}

sealed interface VpnCatalogUiEffect {
    data class ShowMessage(val message: String) : VpnCatalogUiEffect
}
