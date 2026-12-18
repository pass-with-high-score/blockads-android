package app.pwhs.blockads.ui.proxyvpn

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.data.repository.PlatformRepository
import app.pwhs.blockads.R
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.shared.data.entities.ProxyProfile
import app.pwhs.shared.data.entities.ShadowsocksProfile
import app.pwhs.blockads.data.entities.WireGuardProfile
import app.pwhs.shared.utils.ProxyLinkParser
import app.pwhs.blockads.utils.WgConfigIssue
import app.pwhs.blockads.utils.WireGuardConfigParser
import app.pwhs.blockads.utils.configIssue
import app.pwhs.blockads.utils.describe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import app.pwhs.blockads.utils.NodePingResult
import app.pwhs.blockads.utils.ProxyPingTester
import app.pwhs.shared.data.entities.ProxySubscription
import app.pwhs.blockads.ui.proxyvpn.delegate.ProxySubscriptionDelegate
import app.pwhs.blockads.utils.WireGuardPingTester
import io.ktor.client.HttpClient
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber

class ProxyVpnViewModel(
    private val platform: PlatformRepository,
) : ViewModel(), KoinComponent {

    private val appPrefs: AppPreferences by inject()
    private val httpClient: HttpClient by inject()

    private val subscriptionDelegate = ProxySubscriptionDelegate(
        appPrefs = appPrefs,
        httpClient = httpClient,
        scope = viewModelScope,
        emitEvent = { _events.emit(it) },
        onError = { _error.value = it },
        onRequestRestart = { platform.requestRestart() }
    )

    val preferredIPType: StateFlow<String> = appPrefs.preferredIPType.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = AppPreferences.PREFERRED_IP_AUTO
    )

    private val torDelegate = app.pwhs.blockads.ui.proxyvpn.delegate.TorConnectDelegate(
        platform = platform,
        appPrefs = appPrefs,
        scope = viewModelScope,
        onDisableHttpsFiltering = { disableHttpsFilteringIfNeeded() },
        emitEvent = { _events.emit(it) },
        onError = { _error.value = it }
    )
    val torHost: StateFlow<String> = torDelegate.torHost
    val torPort: StateFlow<Int> = torDelegate.torPort
    val isTorReachable: StateFlow<Boolean?> = torDelegate.isTorReachable
    val isCheckingTor: StateFlow<Boolean> = torDelegate.isCheckingTor

    fun checkTorStatus(host: String = torHost.value, port: Int = torPort.value) = torDelegate.checkStatus(host, port)
    fun connectTor(host: String, port: String) = torDelegate.connectTor(host, port)
    fun disconnectTor() = torDelegate.disconnectTor()
    fun openOrInstallOrbot() = torDelegate.openOrInstallOrbot()

    private val networkInfoDelegate = app.pwhs.blockads.ui.proxyvpn.delegate.ProxyNetworkInfoDelegate(
        platform = platform,
        httpClient = httpClient,
        scope = viewModelScope
    )
    val networkName: StateFlow<String> = networkInfoDelegate.networkName
    val networkType: StateFlow<app.pwhs.blockads.utils.CurrentNetworkType> = networkInfoDelegate.networkType
    val currentIp: StateFlow<String?> = networkInfoDelegate.currentIp
    val isRefreshingIp: StateFlow<Boolean> = networkInfoDelegate.isRefreshingIp

    private val _selectedTab = MutableStateFlow(0)
    val selectedTab: StateFlow<Int> = _selectedTab.asStateFlow()

    private val _isProxyActive = MutableStateFlow(false)
    val isProxyActive: StateFlow<Boolean> = _isProxyActive.asStateFlow()

    private val _activeProxyType = MutableStateFlow(AppPreferences.PROXY_TYPE_WIREGUARD)
    val activeProxyType: StateFlow<String> = _activeProxyType.asStateFlow()

    // WireGuard state
    private val _wgProfiles = MutableStateFlow<List<WireGuardProfile>>(emptyList())
    val wgProfiles: StateFlow<List<WireGuardProfile>> = _wgProfiles.asStateFlow()

    private val _activeWgProfileId = MutableStateFlow<String?>(null)
    val activeWgProfileId: StateFlow<String?> = _activeWgProfileId.asStateFlow()

    private val _isLoadingWg = MutableStateFlow(false)
    val isLoadingWg: StateFlow<Boolean> = _isLoadingWg.asStateFlow()

    private val _splitDnsZones = MutableStateFlow("")
    val splitDnsZones: StateFlow<String> = _splitDnsZones.asStateFlow()

    private val _excludeLan = MutableStateFlow(false)
    val excludeLan: StateFlow<Boolean> = _excludeLan.asStateFlow()

    private val _allowAppBypass = MutableStateFlow(false)
    val allowAppBypass: StateFlow<Boolean> = _allowAppBypass.asStateFlow()

    // Proxy Nodes state (VLESS, Trojan, Shadowsocks)
    private val _proxyProfiles = MutableStateFlow<List<ProxyProfile>>(emptyList())
    val proxyProfiles: StateFlow<List<ProxyProfile>> = _proxyProfiles.asStateFlow()

    val proxySubscriptions: StateFlow<List<ProxySubscription>> = subscriptionDelegate.proxySubscriptions
    val lastSubscriptionUrl: StateFlow<String?> = subscriptionDelegate.lastSubscriptionUrl
    val isUpdatingSubscription: StateFlow<Boolean> = subscriptionDelegate.isUpdatingSubscription

    fun updateSubscription(subscription: ProxySubscription? = null) = subscriptionDelegate.updateSubscription(subscription)
    fun updateAllSubscriptions() = subscriptionDelegate.updateAllSubscriptions()
    fun deleteSubscription(id: String, deleteNodes: Boolean = true) = subscriptionDelegate.deleteSubscription(id, deleteNodes)
    fun removeDuplicates() = subscriptionDelegate.removeDuplicates()

    // WireGuard ping state
    private val _wgPingResults = MutableStateFlow<Map<String, NodePingResult>>(emptyMap())
    val wgPingResults: StateFlow<Map<String, NodePingResult>> = _wgPingResults.asStateFlow()

    private val _isPingingAllWg = MutableStateFlow(false)
    val isPingingAllWg: StateFlow<Boolean> = _isPingingAllWg.asStateFlow()

    fun pingWireGuardProfile(profileId: String) {
        val target = _wgProfiles.value.firstOrNull { it.id == profileId } ?: return
        viewModelScope.launch {
            _wgPingResults.update { it + (profileId to NodePingResult.Testing) }
            val res = WireGuardPingTester.pingProfile(target)
            _wgPingResults.update { it + (profileId to res) }
        }
    }

    fun pingAllWireGuardProfiles() {
        val profiles = _wgProfiles.value
        if (profiles.isEmpty() || _isPingingAllWg.value) return
        viewModelScope.launch {
            _isPingingAllWg.value = true
            _wgPingResults.update { current ->
                current + profiles.associate { it.id to NodePingResult.Testing }
            }
            WireGuardPingTester.pingAll(profiles) { id, res ->
                _wgPingResults.update { it + (id to res) }
            }
            _isPingingAllWg.value = false
        }
    }

    fun pingAll() {
        pingAllWireGuardProfiles()
        pingAllProxyNodes()
    }

    private val _activeProxyProfileId = MutableStateFlow<String?>(null)
    val activeProxyProfileId: StateFlow<String?> = _activeProxyProfileId.asStateFlow()

    // Shadowsocks state (legacy compatibility)
    private val _ssProfiles = MutableStateFlow<List<ShadowsocksProfile>>(emptyList())
    val ssProfiles: StateFlow<List<ShadowsocksProfile>> = _ssProfiles.asStateFlow()

    private val _activeSsProfileId = MutableStateFlow<String?>(null)
    val activeSsProfileId: StateFlow<String?> = _activeSsProfileId.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _events = MutableSharedFlow<ProxyVpnUiEvent>()
    val events: SharedFlow<ProxyVpnUiEvent> = _events.asSharedFlow()

    private val proxyNodesDelegate by lazy {
        app.pwhs.blockads.ui.proxyvpn.delegate.ProxyNodesDelegate(
            platform = platform,
            appPrefs = appPrefs,
            scope = viewModelScope,
            profilesFlow = _proxyProfiles,
            activeProfileIdFlow = _activeProxyProfileId,
            isProxyActiveFlow = _isProxyActive,
            activeProxyTypeFlow = _activeProxyType,
            emitEvent = { _events.emit(it) }
        )
    }
    val pingResults: StateFlow<Map<String, NodePingResult>> get() = proxyNodesDelegate.pingResults
    val isPingingAll: StateFlow<Boolean> get() = proxyNodesDelegate.isPingingAll

    fun pingProxyNode(profileId: String) = proxyNodesDelegate.pingNode(profileId)
    fun pingAllProxyNodes() = proxyNodesDelegate.pingAllNodes()
    fun renameProxyProfile(id: String, newName: String) = proxyNodesDelegate.renameNode(id, newName)
    fun deleteProxyProfile(id: String) = proxyNodesDelegate.deleteNode(id)

    init {
        combine(appPrefs.wgProfiles, appPrefs.wgActiveProfileId) { l, a -> l to a }
            .onEach { (list, active) ->
                _wgProfiles.value = list
                _activeWgProfileId.value = active ?: list.firstOrNull { it.configIssue == null }?.id
            }.launchIn(viewModelScope)

        combine(appPrefs.proxyProfiles, appPrefs.activeProxyProfileId) { l, a -> l to a }
            .onEach { (list, active) ->
                _proxyProfiles.value = list
                _activeProxyProfileId.value = active ?: list.firstOrNull()?.id
                val torNode = list.firstOrNull { it.id == app.pwhs.blockads.utils.TorConnectHelper.TOR_PROFILE_ID }
                if (torNode != null) {
                    torDelegate.syncFromExistingProfiles(torNode.server, torNode.port)
                }
            }.launchIn(viewModelScope)

        combine(appPrefs.ssProfiles, appPrefs.activeSsProfileId) { l, a -> l to a }
            .onEach { (list, active) ->
                _ssProfiles.value = list
                _activeSsProfileId.value = active ?: list.firstOrNull()?.id
            }.launchIn(viewModelScope)

        combine(appPrefs.routingMode, appPrefs.activeProxyType) { m, t -> m to t }
            .onEach { (mode, type) ->
                _isProxyActive.value = mode == AppPreferences.ROUTING_MODE_PROXY_VPN ||
                    mode == AppPreferences.ROUTING_MODE_WIREGUARD ||
                    mode == AppPreferences.ROUTING_MODE_SHADOWSOCKS
                _activeProxyType.value = type
                networkInfoDelegate.refreshAfterVpnToggle()
            }.launchIn(viewModelScope)

        viewModelScope.launch {
            _splitDnsZones.value = appPrefs.splitDnsZones.first()
            _excludeLan.value = appPrefs.excludeLan.first()
            _allowAppBypass.value = appPrefs.allowAppBypass.first()
        }
    }

    fun refreshNetworkAndIp() = networkInfoDelegate.refreshPublicIp()
    fun selectTab(index: Int) { _selectedTab.value = index }
    fun clearError() { _error.value = null }

    private suspend fun disableHttpsFilteringIfNeeded() {
        if (appPrefs.getHttpsFilteringEnabledSnapshot()) {
            appPrefs.setHttpsFilteringEnabled(false)
            _events.emit(ProxyVpnUiEvent.HttpsFilteringDisabled)
        }
    }

    fun toggleProxyVpn() {
        viewModelScope.launch {
            val currentlyActive = _isProxyActive.value
            if (currentlyActive) {
                appPrefs.setRoutingMode(AppPreferences.ROUTING_MODE_DIRECT)
                _events.emit(ProxyVpnUiEvent.ProxyVpnToggled(false))
            } else {
                disableHttpsFilteringIfNeeded()
                val targetType = if (_selectedTab.value == 1) AppPreferences.PROXY_TYPE_SHADOWSOCKS else AppPreferences.PROXY_TYPE_WIREGUARD
                appPrefs.setActiveProxyType(targetType)
                appPrefs.setRoutingMode(AppPreferences.ROUTING_MODE_PROXY_VPN)
                _events.emit(ProxyVpnUiEvent.ProxyVpnToggled(true))
            }
            platform.requestRestart()
        }
    }

    fun setPreferredIPType(type: String) {
        viewModelScope.launch {
            appPrefs.setPreferredIPType(type)
        }
    }

    // ── WireGuard Operations ─────────────────────────────────────────────

    fun setActiveWireGuardProfile(id: String) {
        viewModelScope.launch {
            val profile = _wgProfiles.value.firstOrNull { it.id == id } ?: return@launch
            profile.configIssue?.let { issue ->
                _error.value = fixFirstMessage(profile, issue)
                return@launch
            }
            disableHttpsFilteringIfNeeded()
            appPrefs.setActiveWgProfile(id)
            appPrefs.setActiveProxyType(AppPreferences.PROXY_TYPE_WIREGUARD)
            appPrefs.setRoutingMode(AppPreferences.ROUTING_MODE_PROXY_VPN)
            _events.emit(ProxyVpnUiEvent.ProfileActivated(profile.name))
            platform.requestRestart()
        }
    }

    fun importWireGuardFromUri(uri: Uri) {
        viewModelScope.launch {
            _isLoadingWg.value = true
            _error.value = null
            try {
                val content = withContext(Dispatchers.IO) {
                    platform.openInputStream(uri)?.use { stream ->
                        stream.bufferedReader().readText()
                    } ?: throw IllegalArgumentException("Could not read file")
                }
                val displayName = platform.deriveProxyNameFromUri(uri)
                    ?: ProxyVpnHelpers.defaultUniqueName(_wgProfiles.value)
                val parsed = WireGuardConfigParser.parse(content)
                val profile = WireGuardProfile(
                    id = WireGuardProfile.newId(),
                    name = displayName,
                    config = parsed,
                )
                val makeActive = appPrefs.getActiveWgProfileSnapshot() == null && profile.configIssue == null
                appPrefs.addOrUpdateWgProfile(profile, makeActive = makeActive)
                _events.emit(ProxyVpnUiEvent.ProfileImported(displayName))
                if (makeActive && _isProxyActive.value) {
                    platform.requestRestart()
                }
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to import configuration"
            } finally {
                _isLoadingWg.value = false
            }
        }
    }

    fun renameWireGuardProfile(id: String, newName: String) {
        val name = newName.trim()
        if (name.isEmpty()) return
        viewModelScope.launch {
            appPrefs.renameWgProfile(id, name)
            _events.emit(ProxyVpnUiEvent.ProfileRenamed)
        }
    }

    fun deleteWireGuardProfile(id: String) {
        viewModelScope.launch {
            val target = _wgProfiles.value.firstOrNull { it.id == id } ?: return@launch
            val wasActive = _activeWgProfileId.value == id
            appPrefs.removeWgProfile(id)
            _events.emit(ProxyVpnUiEvent.ProfileDeleted(target.name))
            if (wasActive) platform.cancelWireGuardConfigIssueNotification()
            if (wasActive && _isProxyActive.value && _activeProxyType.value == AppPreferences.PROXY_TYPE_WIREGUARD) {
                if (appPrefs.getActiveWgProfileSnapshot() == null) {
                    appPrefs.setRoutingMode(AppPreferences.ROUTING_MODE_DIRECT)
                    _events.emit(ProxyVpnUiEvent.ProxyVpnToggled(false))
                }
                platform.requestRestart()
            }
        }
    }

    fun setSplitDnsZones(zones: String) {
        _splitDnsZones.value = zones
        viewModelScope.launch {
            appPrefs.setSplitDnsZones(zones)
            if (_isProxyActive.value) platform.requestRestart()
        }
    }

    fun setExcludeLan(enabled: Boolean) {
        _excludeLan.value = enabled
        viewModelScope.launch {
            appPrefs.setExcludeLan(enabled)
            if (_isProxyActive.value) platform.requestRestart()
        }
    }

    fun setAllowAppBypass(enabled: Boolean) {
        _allowAppBypass.value = enabled
        viewModelScope.launch {
            appPrefs.setAllowAppBypass(enabled)
            if (_isProxyActive.value) platform.requestRestart()
        }
    }

    // ── Proxy Nodes (VLESS, Trojan, Shadowsocks) Operations ──────────────

    fun setActiveProxyProfile(id: String) {
        viewModelScope.launch {
            val profile = _proxyProfiles.value.firstOrNull { it.id == id } ?: return@launch
            disableHttpsFilteringIfNeeded()
            appPrefs.setActiveProxyProfileId(id)
            appPrefs.setActiveProxyType(AppPreferences.PROXY_TYPE_SHADOWSOCKS)
            appPrefs.setRoutingMode(AppPreferences.ROUTING_MODE_PROXY_VPN)
            _events.emit(ProxyVpnUiEvent.ProfileActivated(profile.displayName))
            platform.requestRestart()
        }
    }

    suspend fun saveProxyNodeLink(rawUri: String): Boolean {
        val trimmed = rawUri.trim()
        if (trimmed.isEmpty()) return false

        // 1. Subscription URL (http/https) — unless it's a single HTTP/HTTPS proxy URI (user:pass@host:port or host:port with no path)
        if ((trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) &&
            !ProxyVpnHelpers.isLikelyHttpProxyUri(trimmed)
        ) {
            val importResult = subscriptionDelegate.subscriptionManager.importOrUpdateSubscription(trimmed)
            return importResult.fold(
                onSuccess = { (sub, res) ->
                    disableHttpsFilteringIfNeeded()
                    _events.emit(ProxyVpnUiEvent.ProfileImported("${res.totalParsed} profiles (${sub.name})"))
                    platform.requestRestart()
                    true
                },
                onFailure = { err ->
                    Timber.e(err, "Failed to import subscription: %s", trimmed)
                    false
                }
            )
        }

        // 2. WireGuard / AmneziaWG URI (wireguard://, vpn://, awg://)
        if (trimmed.startsWith("wireguard://", ignoreCase = true) ||
            trimmed.startsWith("vpn://", ignoreCase = true) ||
            trimmed.startsWith("awg://", ignoreCase = true)) {
            return try {
                val wgProfile = if (trimmed.startsWith("wireguard://", ignoreCase = true)) {
                    WireGuardConfigParser.parseUri(trimmed)
                } else {
                    WireGuardConfigParser.parseVpnUri(trimmed)
                }
                val makeActive = appPrefs.getActiveWgProfileSnapshot() == null && wgProfile.configIssue == null
                appPrefs.addOrUpdateWgProfile(wgProfile, makeActive = makeActive)
                appPrefs.removeDuplicateWgProfiles()
                _events.emit(ProxyVpnUiEvent.ProfileImported(wgProfile.name))
                if (makeActive && _isProxyActive.value) {
                    platform.requestRestart()
                }
                true
            } catch (e: Exception) {
                Timber.e(e, "Failed to parse wireguard/vpn link: %s", trimmed)
                false
            }
        }

        // 3. Single proxy link (vless://, vmess://, trojan://, ss://, hysteria2://, hy2://)
        val parseResult = ProxyLinkParser.parse(trimmed)
        return parseResult.fold(
            onSuccess = { profile ->
                disableHttpsFilteringIfNeeded()
                appPrefs.addProxyProfile(profile)
                appPrefs.removeDuplicateProfiles()
                appPrefs.setActiveProxyType(AppPreferences.PROXY_TYPE_SHADOWSOCKS)
                appPrefs.setRoutingMode(AppPreferences.ROUTING_MODE_PROXY_VPN)
                _events.emit(ProxyVpnUiEvent.ProfileImported(profile.displayName))
                platform.requestRestart()
                true
            },
            onFailure = { err ->
                Timber.e(err, "Failed to parse proxy link: %s", trimmed)
                false
            }
        )
    }

    private fun fixFirstMessage(profile: WireGuardProfile, issue: WgConfigIssue): String {
        return platform.getString(R.string.wireguard_issue_fix_first, profile.name, platform.describeWgIssue(issue))
    }

    override fun onCleared() {
        super.onCleared()
        networkInfoDelegate.cleanUp()
    }

    fun onIntent(intent: ProxyVpnUiIntent) {
        when (intent) {
            is ProxyVpnUiIntent.SelectTab -> selectTab(intent.index)
            ProxyVpnUiIntent.ToggleProxyVpn -> toggleProxyVpn()
            is ProxyVpnUiIntent.SetPreferredIPType -> setPreferredIPType(intent.type)
            ProxyVpnUiIntent.RefreshNetworkAndIp -> refreshNetworkAndIp()
            ProxyVpnUiIntent.ClearError -> clearError()
            is ProxyVpnUiIntent.SetActiveWireGuardProfile -> setActiveWireGuardProfile(intent.id)
            is ProxyVpnUiIntent.ImportWireGuardFromUri -> importWireGuardFromUri(intent.uri)
            is ProxyVpnUiIntent.RenameWireGuardProfile -> renameWireGuardProfile(intent.id, intent.newName)
            is ProxyVpnUiIntent.DeleteWireGuardProfile -> deleteWireGuardProfile(intent.id)
            is ProxyVpnUiIntent.SetActiveProxyProfile -> setActiveProxyProfile(intent.id)
            is ProxyVpnUiIntent.RenameProxyProfile -> renameProxyProfile(intent.id, intent.newName)
            is ProxyVpnUiIntent.DeleteProxyProfile -> deleteProxyProfile(intent.id)
            is ProxyVpnUiIntent.SaveProxyNodeLink -> viewModelScope.launch { saveProxyNodeLink(intent.rawUri) }
            is ProxyVpnUiIntent.UpdateSubscription -> updateSubscription(intent.subscription)
            ProxyVpnUiIntent.UpdateAllSubscriptions -> updateAllSubscriptions()
            is ProxyVpnUiIntent.DeleteSubscription -> deleteSubscription(intent.id, intent.deleteNodes)
            ProxyVpnUiIntent.RemoveDuplicates -> removeDuplicates()
            is ProxyVpnUiIntent.SetExcludeLan -> setExcludeLan(intent.enabled)
            is ProxyVpnUiIntent.SetAllowAppBypass -> setAllowAppBypass(intent.enabled)
            is ProxyVpnUiIntent.SetSplitDnsZones -> setSplitDnsZones(intent.zones)
            ProxyVpnUiIntent.PingAll -> pingAll()
            is ProxyVpnUiIntent.ConnectTor -> connectTor(intent.host, intent.port)
            ProxyVpnUiIntent.DisconnectTor -> disconnectTor()
            ProxyVpnUiIntent.OpenOrInstallOrbot -> openOrInstallOrbot()
        }
    }

}
