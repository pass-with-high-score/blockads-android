package app.pwhs.blockads.ui.vpncatalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.data.repository.VpnCatalogRepository
import app.pwhs.blockads.utils.WireGuardConfigParser
import app.pwhs.shared.data.entities.VpnServerEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

class VpnCatalogViewModel(
    private val repository: VpnCatalogRepository
) : ViewModel() {

    private data class Filters(
        val query: String,
        val provider: String?,
        val application: String?,
        val country: String?,
        val zeroLogOnly: Boolean
    )

    private data class Status(
        val isLoading: Boolean,
        val error: String?,
        val testingIds: Set<String>,
        val busyId: String?,
        val message: String?
    )

    private val query = MutableStateFlow("")
    private val providerFilter = MutableStateFlow<String?>(null)
    private val applicationFilter = MutableStateFlow<String?>(null)
    private val countryFilter = MutableStateFlow<String?>(null)
    private val zeroLogOnly = MutableStateFlow(false)
    private val loading = MutableStateFlow(false)
    private val error = MutableStateFlow<String?>(null)
    private val testingIds = MutableStateFlow<Set<String>>(emptySet())
    private val busyId = MutableStateFlow<String?>(null)
    private val message = MutableStateFlow<String?>(null)

    private val servers = repository.observeServers()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val filters = combine(
        query, providerFilter, applicationFilter, countryFilter, zeroLogOnly
    ) { q, p, a, c, z -> Filters(q, p, a, c, z) }

    private val status = combine(loading, error, testingIds, busyId, message) { l, e, t, b, m ->
        Status(l, e, t, b, m)
    }

    val uiState: StateFlow<VpnCatalogUiState> = combine(servers, filters, status) { list, f, s ->
        val providers = list.map { it.provider }.filter { it.isNotBlank() }.distinct().sortedBy { it.lowercase() }
        val applications = list.map { it.application }.filter { it.isNotBlank() }.distinct().sortedBy { it.lowercase() }
        val countries = list.map { it.country }.filter { it.isNotBlank() }.distinct().sortedBy { it.lowercase() }
        val needle = f.query.trim()
        val filtered = list.filter { entry ->
            (f.provider == null || entry.provider == f.provider) &&
                (f.application == null || entry.application == f.application) &&
                (f.country == null || entry.country == f.country) &&
                (!f.zeroLogOnly || entry.zeroLogging) &&
                (needle.isEmpty() ||
                    entry.name.contains(needle, ignoreCase = true) ||
                    entry.provider.contains(needle, ignoreCase = true) ||
                    entry.application.contains(needle, ignoreCase = true) ||
                    entry.country.contains(needle, ignoreCase = true) ||
                    entry.host.contains(needle, ignoreCase = true))
        }.sortedWith(
            compareBy<VpnServerEntry> { it.isOnline != true }
                .thenBy { it.latencyMs ?: Long.MAX_VALUE }
                .thenBy { it.provider.lowercase() }
                .thenBy { it.name.lowercase() }
        )
        VpnCatalogUiState(
            servers = list,
            filteredServers = filtered,
            query = f.query,
            providerFilter = f.provider,
            applicationFilter = f.application,
            countryFilter = f.country,
            zeroLogOnly = f.zeroLogOnly,
            providers = providers,
            applications = applications,
            countries = countries,
            isLoading = s.isLoading,
            error = s.error,
            testingIds = s.testingIds,
            busyId = s.busyId,
            message = s.message
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VpnCatalogUiState())

    init {
        viewModelScope.launch {
            if (repository.observeServers().first().isEmpty()) refreshCatalog()
        }
    }

    fun onIntent(intent: VpnCatalogUiIntent) {
        when (intent) {
            is VpnCatalogUiIntent.SetQuery -> query.value = intent.query
            is VpnCatalogUiIntent.SetProviderFilter -> providerFilter.value = intent.provider
            is VpnCatalogUiIntent.SetApplicationFilter -> applicationFilter.value = intent.application
            is VpnCatalogUiIntent.SetCountryFilter -> countryFilter.value = intent.country
            is VpnCatalogUiIntent.SetZeroLogOnly -> zeroLogOnly.value = intent.enabled
            VpnCatalogUiIntent.ClearFilters -> clearFilters()
            VpnCatalogUiIntent.Refresh -> refreshCatalog()
            is VpnCatalogUiIntent.AddCustomServer -> addCustomServer(intent.input)
            is VpnCatalogUiIntent.SaveCredentials -> saveCredentials(intent.id, intent.username, intent.password)
            is VpnCatalogUiIntent.DeleteServer -> deleteServer(intent.id)
            is VpnCatalogUiIntent.TestServer -> testServer(intent.id)
            VpnCatalogUiIntent.TestAll -> testAll()
            is VpnCatalogUiIntent.ConnectServer -> connectServer(intent.id)
            is VpnCatalogUiIntent.ExportVault -> exportVault(intent.uri, intent.passphrase)
            is VpnCatalogUiIntent.ImportVault -> importVault(intent.uri, intent.passphrase)
            VpnCatalogUiIntent.ClearMessage -> message.value = null
            VpnCatalogUiIntent.ClearError -> error.value = null
        }
    }

    private fun clearFilters() {
        query.value = ""
        providerFilter.value = null
        applicationFilter.value = null
        countryFilter.value = null
        zeroLogOnly.value = false
    }

    private fun refreshCatalog() {
        if (loading.value) return
        viewModelScope.launch {
            loading.value = true
            error.value = null
            repository.refreshFromVpnGate().fold(
                onSuccess = { message.value = "Loaded $it VPN servers from vpngate.net" },
                onFailure = { error.value = it.message ?: "Failed to load VPN server list" }
            )
            loading.value = false
        }
    }

    private fun addCustomServer(input: NewVpnServerInput) {
        viewModelScope.launch {
            val protocol = input.protocol.trim().lowercase().let { if (it == "awg") "wireguard" else it }
            val openVpnConfig = if (protocol == "openvpn") input.openVpnConfig.trim() else ""
            val wireGuardConfig = if (protocol == "wireguard") input.wireGuardConfig.trim() else ""
            if (protocol == "openvpn" && openVpnConfig.isBlank()) {
                error.value = "OpenVPN config is required"
                return@launch
            }
            if (protocol == "wireguard" && wireGuardConfig.isBlank()) {
                error.value = "WireGuard config is required"
                return@launch
            }

            var host = input.host.trim()
                .removePrefix("http://")
                .removePrefix("https://")
                .trim('/')
                .substringBefore('/')
            var port = input.port.trim().toIntOrNull()?.takeIf { it in 1..65535 }

            if (protocol == "openvpn") {
                val remote = VpnCatalogRepository.parseOpenVpnRemote(openVpnConfig)
                if (remote == null) {
                    error.value = "OpenVPN config is missing a remote line"
                    return@launch
                }
                host = remote.first
                port = remote.second
            }
            if (protocol == "wireguard") {
                val wgConfig = try {
                    WireGuardConfigParser.parse(wireGuardConfig)
                } catch (e: Exception) {
                    error.value = "Invalid WireGuard config: ${e.message ?: "parse error"}"
                    return@launch
                }
                val peer = wgConfig.peers.firstOrNull { !it.endpoint.isNullOrBlank() && it.allowedIPs.isNotEmpty() }
                if (peer == null) {
                    error.value = "WireGuard config needs a peer endpoint and allowed IPs"
                    return@launch
                }
                val endpoint = peer.endpoint?.trim().orEmpty()
                val colon = endpoint.lastIndexOf(':')
                if (colon <= 0) {
                    error.value = "WireGuard config is missing a peer endpoint"
                    return@launch
                }
                host = endpoint.substring(0, colon).trim().removeSurrounding("[", "]")
                port = endpoint.substring(colon + 1).trim().toIntOrNull()?.takeIf { it in 1..65535 }
                if (port == null) {
                    error.value = "WireGuard endpoint port is invalid"
                    return@launch
                }
            }

            if (input.name.isBlank() || host.isBlank()) {
                error.value = "Name and server host are required"
                return@launch
            }
            if (port == null) {
                error.value = "Enter a valid port (1-65535)"
                return@launch
            }
            val now = System.currentTimeMillis()
            val entry = VpnServerEntry(
                id = UUID.randomUUID().toString(),
                name = input.name.trim(),
                provider = input.provider.trim().ifEmpty { "Custom" },
                application = input.application.trim(),
                country = input.country.trim(),
                countryCode = input.countryCode.trim().uppercase().take(2),
                host = host,
                port = port,
                protocol = protocol,
                requiresAuth = input.username.isNotBlank() || input.password.isNotBlank(),
                zeroLogging = input.zeroLogging,
                usernameEnc = repository.encryptSecret(input.username.trim()),
                passwordEnc = repository.encryptSecret(input.password),
                openVpnConfig = openVpnConfig,
                wireGuardConfig = wireGuardConfig,
                source = VpnCatalogRepository.SOURCE_CUSTOM,
                createdAt = now,
                updatedAt = now
            )
            repository.saveServer(entry)
            message.value = "Saved custom server ${entry.name}"
        }
    }

    private fun saveCredentials(id: String, username: String, password: String) {
        viewModelScope.launch {
            val existing = repository.getServer(id) ?: return@launch
            repository.saveServer(
                existing.copy(
                    usernameEnc = repository.encryptSecret(username.trim()),
                    passwordEnc = repository.encryptSecret(password),
                    requiresAuth = username.isNotBlank() || password.isNotBlank(),
                    updatedAt = System.currentTimeMillis()
                )
            )
            message.value = "Credentials saved (encrypted on this device)"
        }
    }

    private fun deleteServer(id: String) {
        viewModelScope.launch {
            repository.deleteServer(id)
            message.value = "Server removed"
        }
    }

    private fun testServer(id: String) {
        viewModelScope.launch {
            val entry = repository.getServer(id) ?: return@launch
            testingIds.value = testingIds.value + id
            repository.testLatency(entry)
            testingIds.value = testingIds.value - id
        }
    }

    private fun testAll() {
        if (testingIds.value.isNotEmpty()) return
        viewModelScope.launch {
            val ids = uiState.value.filteredServers.map { it.id }
            if (ids.isEmpty()) return@launch
            testingIds.value = ids.toSet()
            for (id in ids) {
                val entry = repository.getServer(id) ?: continue
                repository.testLatency(entry)
                testingIds.value = testingIds.value - id
            }
            message.value = "Latency test finished"
        }
    }

    private fun connectServer(id: String) {
        if (busyId.value != null) return
        viewModelScope.launch {
            val entry = repository.getServer(id) ?: return@launch
            busyId.value = id
            repository.connect(entry).fold(
                onSuccess = { name ->
                    message.value = "Connected through BlockAds filters: $name"
                },
                onFailure = { error.value = it.message ?: "Could not connect to server" }
            )
            busyId.value = null
        }
    }

    private fun exportVault(uri: android.net.Uri, passphrase: String) {
        viewModelScope.launch {
            busyId.value = "export"
            repository.exportVault(uri, passphrase).fold(
                onSuccess = { count -> message.value = "Exported $count servers with AES-256-GCM encryption" },
                onFailure = { error.value = it.message ?: "Export failed" }
            )
            busyId.value = null
        }
    }

    private fun importVault(uri: android.net.Uri, passphrase: String) {
        viewModelScope.launch {
            busyId.value = "import"
            repository.importVault(uri, passphrase).fold(
                onSuccess = { count -> message.value = "Imported $count servers from encrypted vault" },
                onFailure = { error.value = it.message ?: "Import failed" }
            )
            busyId.value = null
        }
    }
}
