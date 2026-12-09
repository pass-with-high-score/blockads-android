package app.pwhs.blockads.protonvpn.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.protonvpn.data.ProtonApiException
import app.pwhs.blockads.protonvpn.data.ProtonLogicalServer
import app.pwhs.blockads.protonvpn.data.ProtonLoginResult
import app.pwhs.blockads.protonvpn.data.ProtonPingResult
import app.pwhs.blockads.protonvpn.data.ProtonSession
import app.pwhs.blockads.protonvpn.data.ProtonSessionManager
import app.pwhs.blockads.protonvpn.data.ProtonSessionStore
import app.pwhs.blockads.protonvpn.data.ProtonTcpPingTester
import app.pwhs.blockads.protonvpn.data.ProtonVpnApiClient
import app.pwhs.blockads.protonvpn.data.ProtonWireGuardConfigBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.net.Socket

class ProtonVpnViewModel(
    private val apiClient: ProtonVpnApiClient,
    private val sessionStore: ProtonSessionStore,
    private val sessionManager: ProtonSessionManager,
) : ViewModel() {

    companion object {
        // Renew persistent key automatically when within 3 days of expiration.
        private const val RENEW_WINDOW_SECONDS = 3L * 24L * 3600L
    }

    private val _uiState = MutableStateFlow(ProtonVpnUiState())
    val uiState: StateFlow<ProtonVpnUiState> = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<ProtonVpnUiEffect>()
    val effects: SharedFlow<ProtonVpnUiEffect> = _effects.asSharedFlow()

    private var socketProtector: ((Socket) -> Unit)? = null
    private var wireGuardPingTester: (suspend (String) -> ProtonPingResult)? = null
    private var pingAllJob: Job? = null
    private var recomputeJob: Job? = null

    fun configureHostCallbacks(
        socketProtector: ((Socket) -> Unit)?,
        wireGuardPingTester: (suspend (String) -> ProtonPingResult)?,
    ) {
        this.socketProtector = socketProtector
        this.wireGuardPingTester = wireGuardPingTester
    }

    init {
        viewModelScope.launch {
            val saved = sessionManager.getSessionSnapshot()
            if (saved != null) {
                val cachedServers = sessionStore.loadCachedServers()
                _uiState.update {
                    it.copy(
                        session = saved,
                        servers = cachedServers,
                        showOnlyFree = saved.maxTier == 0,
                    )
                }
                if (cachedServers.isNotEmpty()) {
                    recomputeDerivedState()
                }
                loadServers(autoRenewKey = true)
            }
        }
    }

    fun onIntent(intent: ProtonVpnUiIntent) {
        when (intent) {
            is ProtonVpnUiIntent.UsernameChanged ->
                _uiState.update { it.copy(username = intent.value, errorMessage = null) }
            is ProtonVpnUiIntent.PasswordChanged ->
                _uiState.update { it.copy(password = intent.value, errorMessage = null) }
            is ProtonVpnUiIntent.TwoFactorCodeChanged ->
                _uiState.update { it.copy(twoFactorCode = intent.value.filter(Char::isDigit).take(6), errorMessage = null) }
            ProtonVpnUiIntent.TogglePasswordVisibility ->
                _uiState.update { it.copy(isPasswordVisible = !it.isPasswordVisible) }
            ProtonVpnUiIntent.SubmitLogin -> submitLogin()
            ProtonVpnUiIntent.SubmitTwoFactor -> submitTwoFactor()
            ProtonVpnUiIntent.CancelTwoFactor ->
                _uiState.update { it.copy(pendingTwoFactorSession = null, twoFactorCode = "", errorMessage = null) }
            is ProtonVpnUiIntent.HumanVerificationCompleted -> {
                val unauthSession = _uiState.value.humanVerificationChallenge?.unauthSession
                _uiState.update { it.copy(humanVerificationChallenge = null) }
                submitLogin(
                    hvToken = intent.token,
                    hvType = intent.type,
                    existingUnauthSession = unauthSession,
                )
            }
            ProtonVpnUiIntent.HumanVerificationCancelled ->
                _uiState.update { it.copy(humanVerificationChallenge = null, isLoading = false) }
            ProtonVpnUiIntent.RefreshServers -> if (_uiState.value.session != null) loadServers(autoRenewKey = true)
            ProtonVpnUiIntent.PingAllServers -> pingAllEligibleServers()
            ProtonVpnUiIntent.SyncImportedProfiles -> syncImportedProfiles()
            ProtonVpnUiIntent.RegenerateKey -> regenerateKey()
            ProtonVpnUiIntent.Logout -> logout()
            is ProtonVpnUiIntent.SearchQueryChanged -> {
                _uiState.update { it.copy(searchQuery = intent.value) }
                recomputeDerivedState()
            }
            is ProtonVpnUiIntent.SelectRegion -> {
                _uiState.update { it.copy(selectedRegion = intent.region) }
                recomputeDerivedState()
            }
            is ProtonVpnUiIntent.SelectFeature -> {
                _uiState.update { state ->
                    val next = if (state.selectedFeature == intent.feature) null else intent.feature
                    state.copy(selectedFeature = next)
                }
                recomputeDerivedState()
            }
            is ProtonVpnUiIntent.ToggleCountryExpanded -> {
                val code = intent.countryCode.uppercase()
                val willExpand = code !in _uiState.value.expandedCountries
                _uiState.update { state ->
                    val next = if (willExpand) {
                        state.expandedCountries + code
                    } else {
                        state.expandedCountries - code
                    }
                    state.copy(expandedCountries = next)
                }
                if (willExpand) {
                    pingExpandedCountryServers(code)
                }
            }
            is ProtonVpnUiIntent.ToggleFreeOnly -> {
                _uiState.update {
                    it.copy(
                        showOnlyFree = intent.onlyFree,
                        selectedRegion = ProtonRegion.ALL,
                        selectedFeature = null,
                        expandedCountries = emptySet(),
                    )
                }
                recomputeDerivedState()
                pingAllEligibleServers()
            }
            is ProtonVpnUiIntent.OpenImportSheet -> openImportSheet(intent.server)
            ProtonVpnUiIntent.OpenFastestImportSheet -> {
                val fastest = _uiState.value.fastestServer
                if (fastest != null) {
                    openImportSheet(fastest)
                } else {
                    _uiState.update { it.copy(errorMessage = "No available servers to import") }
                }
            }
            is ProtonVpnUiIntent.SheetProfileNameChanged -> updateSheet { copy(profileName = intent.value) }
            is ProtonVpnUiIntent.SheetUseProtonDnsChanged -> updateSheet {
                val key = _uiState.value.session?.x25519PrivateKey.orEmpty()
                val preview = ProtonWireGuardConfigBuilder.build(
                    privateKeyBase64 = key,
                    server = server,
                    customProfileName = profileName,
                    includeProtonDns = intent.useProtonDns,
                )?.configText
                copy(useProtonDns = intent.useProtonDns, previewConfigText = preview)
            }
            is ProtonVpnUiIntent.SheetActivateImmediatelyChanged ->
                updateSheet { copy(activateImmediately = intent.activateImmediately) }
            ProtonVpnUiIntent.TestWireGuardInSheet -> testWireGuardInSheet()
            ProtonVpnUiIntent.ConfirmImportFromSheet -> confirmImportFromSheet()
            ProtonVpnUiIntent.DismissImportSheet ->
                _uiState.update { it.copy(importSheetState = null) }
            ProtonVpnUiIntent.ClearError -> _uiState.update { it.copy(errorMessage = null) }
        }
    }

    private fun openImportSheet(server: ProtonLogicalServer) {
        val defaultName = ProtonWireGuardConfigBuilder.defaultProfileName(server)
        val key = _uiState.value.session?.x25519PrivateKey.orEmpty()
        val preview = if (key.isNotBlank()) {
            ProtonWireGuardConfigBuilder.build(
                privateKeyBase64 = key,
                server = server,
                customProfileName = defaultName,
                includeProtonDns = false,
            )?.configText
        } else {
            null
        }
        _uiState.update {
            it.copy(
                importSheetState = ProtonImportSheetState(
                    server = server,
                    profileName = defaultName,
                    useProtonDns = false,
                    activateImmediately = true,
                    previewConfigText = preview,
                )
            )
        }
    }

    private fun updateSheet(transform: ProtonImportSheetState.() -> ProtonImportSheetState) {
        _uiState.update { state ->
            val sheet = state.importSheetState ?: return@update state
            state.copy(importSheetState = sheet.transform())
        }
    }

    private fun submitLogin(
        hvToken: String? = null,
        hvType: String? = null,
        existingUnauthSession: ProtonSession? = null,
    ) {
        val state = _uiState.value
        if (state.username.isBlank() || state.password.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Enter your Proton username and password") }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                when (
                    val result = apiClient.login(
                        username = state.username,
                        password = state.password,
                        humanVerificationToken = hvToken,
                        humanVerificationType = hvType,
                        existingUnauthSession = existingUnauthSession,
                    )
                ) {
                    is ProtonLoginResult.RequiresTwoFactor -> {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                pendingTwoFactorSession = result.pendingSession,
                                password = "",
                            )
                        }
                    }
                    is ProtonLoginResult.Authenticated -> {
                        completeSignIn(result.session)
                    }
                }
            } catch (e: ProtonApiException.HumanVerificationRequired) {
                Timber.i("Proton requested human verification (methods=${e.challenge.methods})")
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        humanVerificationChallenge = e.challenge,
                        errorMessage = null,
                    )
                }
            } catch (e: Exception) {
                Timber.w(e, "Proton login failed")
                _uiState.update { it.copy(isLoading = false, errorMessage = e.message ?: "Sign in failed") }
            }
        }
    }

    private fun submitTwoFactor() {
        val state = _uiState.value
        val pending = state.pendingTwoFactorSession ?: return
        if (state.twoFactorCode.length < 6) {
            _uiState.update { it.copy(errorMessage = "Enter the 6-digit authenticator code") }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val verified = apiClient.submitTwoFactor(pending, state.twoFactorCode)
                completeSignIn(verified)
            } catch (e: Exception) {
                Timber.w(e, "Proton 2FA failed")
                _uiState.update { it.copy(isLoading = false, errorMessage = e.message ?: "2FA verification failed") }
            }
        }
    }

    private suspend fun completeSignIn(session: ProtonSession) {
        val sessionWithKey = runCatching {
            apiClient.registerPersistentWireGuardKey(session)
        }.getOrElse { e ->
            Timber.w(e, "Initial WireGuard key registration deferred")
            session
        }
        val persisted = sessionManager.saveSession(sessionWithKey)
        _uiState.update {
            it.copy(
                session = persisted,
                pendingTwoFactorSession = null,
                password = "",
                twoFactorCode = "",
                showOnlyFree = persisted.maxTier == 0,
                isLoading = false,
                errorMessage = null,
            )
        }
        loadServersInternal(autoRenewKey = false)
    }

    private fun loadServers(autoRenewKey: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            loadServersInternal(autoRenewKey)
        }
    }

    private suspend fun loadServersInternal(autoRenewKey: Boolean) {
        _uiState.update { it.copy(isLoading = true, errorMessage = null) }
        try {
            var keyRenewed = false
            var tierChanged = false

            // Always refresh account tier/plan from /vpn/v2 so upgrades (Free -> Plus) take effect immediately.
            try {
                val account = executeWithRefresh { apiClient.fetchAccountInfo(it) }
                val latest = sessionManager.getSessionSnapshot()
                if (latest != null) {
                    val newTitle = account.resolvedPlanTitle
                    val newTier = account.resolvedMaxTier
                    if (newTitle != latest.planTitle || newTier != latest.maxTier) {
                        tierChanged = newTier != latest.maxTier
                        val updated = sessionManager.updateSession {
                            it.copy(planTitle = newTitle, maxTier = newTier)
                        }
                        if (updated != null) {
                            _uiState.update {
                                it.copy(
                                    session = updated,
                                    showOnlyFree = newTier <= 0,
                                )
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ProtonApiException.Unauthorized) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Failed to refresh Proton account info; continuing with server list")
            }

            // Re-register WireGuard key when expiring OR when account tier changed (Free key cannot access Plus nodes).
            val beforeRenew = sessionManager.getSessionSnapshot()
            if (beforeRenew != null && ((autoRenewKey && needsKeyRenewal(beforeRenew)) || tierChanged)) {
                try {
                    val renewed = executeWithRefresh { apiClient.registerPersistentWireGuardKey(it) }
                    val updated = sessionManager.updateSession {
                        it.copy(
                            x25519PrivateKey = renewed.x25519PrivateKey,
                            certExpiresAtEpochSec = renewed.certExpiresAtEpochSec,
                        )
                    }
                    keyRenewed = true
                    if (updated != null) {
                        _uiState.update { it.copy(session = updated) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ProtonApiException.Unauthorized) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "Failed to auto-renew Proton WireGuard key")
                }
            }

            val servers = executeWithRefresh { active ->
                apiClient.fetchLogicalServers(active)
            }
            sessionStore.saveCachedServers(servers)
            val latestSession = sessionManager.getSessionSnapshot()
            _uiState.update {
                it.copy(
                    session = latestSession ?: it.session,
                    servers = servers,
                    isLoading = false,
                )
            }
            recomputeDerivedStateSync()
            pingAllEligibleServers()
            if (keyRenewed && latestSession != null && latestSession.x25519PrivateKey.isNotBlank()) {
                val snapshot = ProtonWireGuardConfigBuilder.buildSyncSnapshot(
                    latestSession.x25519PrivateKey,
                    servers,
                )
                _effects.emit(ProtonVpnUiEffect.SyncProfilesRequested(snapshot))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Failed to load Proton servers")
            _uiState.update { it.copy(isLoading = false, errorMessage = e.message ?: "Failed to load servers") }
        }
    }

    private fun syncImportedProfiles() {
        if (_uiState.value.session == null) return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isSyncingProfiles = true, errorMessage = null) }
            try {
                var activeSession = sessionManager.getSessionSnapshot()
                    ?: throw ProtonApiException.Unauthorized()
                if (needsKeyRenewal(activeSession)) {
                    val renewed = executeWithRefresh {
                        apiClient.registerPersistentWireGuardKey(it)
                    }
                    activeSession = sessionManager.updateSession {
                        it.copy(
                            x25519PrivateKey = renewed.x25519PrivateKey,
                            certExpiresAtEpochSec = renewed.certExpiresAtEpochSec,
                        )
                    } ?: renewed
                    _uiState.update { it.copy(session = activeSession) }
                }
                val servers = executeWithRefresh { active ->
                    apiClient.fetchLogicalServers(active)
                }
                val latest = sessionManager.getSessionSnapshot() ?: activeSession
                _uiState.update { it.copy(session = latest, servers = servers, isSyncingProfiles = false) }
                val snapshot = ProtonWireGuardConfigBuilder.buildSyncSnapshot(
                    latest.x25519PrivateKey,
                    servers,
                )
                _effects.emit(ProtonVpnUiEffect.SyncProfilesRequested(snapshot))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Failed to sync Proton profiles")
                _uiState.update {
                    it.copy(
                        isSyncingProfiles = false,
                        errorMessage = e.message ?: "Sync failed",
                    )
                }
            }
        }
    }

    private fun regenerateKey() {
        if (_uiState.value.session == null) return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val renewed = executeWithRefresh { active ->
                    apiClient.registerPersistentWireGuardKey(active)
                }
                val updated = sessionManager.updateSession {
                    it.copy(
                        x25519PrivateKey = renewed.x25519PrivateKey,
                        certExpiresAtEpochSec = renewed.certExpiresAtEpochSec,
                    )
                } ?: renewed
                _uiState.update { it.copy(session = updated, isLoading = false) }
                val snapshot = ProtonWireGuardConfigBuilder.buildSyncSnapshot(
                    updated.x25519PrivateKey,
                    _uiState.value.servers,
                )
                _effects.emit(ProtonVpnUiEffect.SyncProfilesRequested(snapshot))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Failed to regenerate WireGuard key")
                _uiState.update { it.copy(isLoading = false, errorMessage = e.message ?: "Key registration failed") }
            }
        }
    }

    private fun confirmImportFromSheet() {
        if (_uiState.value.session == null) return
        val sheet = _uiState.value.importSheetState ?: return
        viewModelScope.launch(Dispatchers.IO) {
            updateSheet { copy(isSubmitting = true) }
            try {
                val current = sessionManager.getSessionSnapshot()
                    ?: throw ProtonApiException.Unauthorized()
                val activeSession = if (needsKeyRenewal(current)) {
                    val registered = executeWithRefresh { active ->
                        apiClient.registerPersistentWireGuardKey(active)
                    }
                    val updated = sessionManager.updateSession {
                        it.copy(
                            x25519PrivateKey = registered.x25519PrivateKey,
                            certExpiresAtEpochSec = registered.certExpiresAtEpochSec,
                        )
                    } ?: registered
                    _uiState.update { it.copy(session = updated) }
                    updated
                } else {
                    current
                }

                val payload = ProtonWireGuardConfigBuilder.build(
                    privateKeyBase64 = activeSession.x25519PrivateKey,
                    server = sheet.server,
                    customProfileName = sheet.profileName,
                    includeProtonDns = sheet.useProtonDns,
                ) ?: throw IllegalStateException("Server has no active WireGuard endpoint")

                _uiState.update {
                    it.copy(
                        importSheetState = null,
                        importedServerIds = it.importedServerIds + sheet.server.id,
                    )
                }
                _effects.emit(
                    ProtonVpnUiEffect.WireGuardConfigReady(
                        profileName = payload.profileName,
                        configText = payload.configText,
                        activateImmediately = sheet.activateImmediately,
                        closeScreen = sheet.activateImmediately,
                    )
                )
            } catch (e: Exception) {
                Timber.w(e, "Failed to import Proton server ${sheet.server.name}")
                updateSheet { copy(isSubmitting = false) }
                _uiState.update { it.copy(errorMessage = e.message ?: "Failed to import server") }
            }
        }
    }

    private fun eligibleServersFrom(state: ProtonVpnUiState): List<ProtonLogicalServer> {
        val maxTier = state.session?.maxTier ?: 0
        return state.servers.filter { server ->
            server.isOnline && if (state.showOnlyFree) server.tier == 0 else server.tier <= maxTier
        }
    }

    private fun recomputeDerivedState() {
        recomputeJob?.cancel()
        recomputeJob = viewModelScope.launch(Dispatchers.Default) {
            recomputeDerivedStateSync()
        }
    }

    private fun recomputeDerivedStateSync() {
        val state = _uiState.value
        val eligible = eligibleServersFrom(state)
        val presentRegions = eligible.mapTo(HashSet()) { ProtonCountryUtils.regionOf(it.exitCountry) }
        val regions = buildList {
            add(ProtonRegion.ALL)
            listOf(
                ProtonRegion.EUROPE,
                ProtonRegion.AMERICAS,
                ProtonRegion.ASIA_PACIFIC,
                ProtonRegion.OTHER,
            ).forEach { if (it in presentRegions) add(it) }
        }

        val q = state.searchQuery.trim().lowercase()
        val featureMask = state.selectedFeature?.bitmask ?: 0
        val filtered = eligible.filter { server ->
            val regionMatch = state.selectedRegion == ProtonRegion.ALL ||
                ProtonCountryUtils.regionOf(server.exitCountry) == state.selectedRegion
            if (!regionMatch) return@filter false
            if (featureMask != 0 && (server.features and featureMask) == 0) return@filter false
            if (q.isEmpty()) true
            else server.name.lowercase().contains(q) ||
                server.exitCountry.lowercase().contains(q) ||
                ProtonCountryUtils.countryDisplayName(server.exitCountry).lowercase().contains(q) ||
                server.city.orEmpty().lowercase().contains(q)
        }

        val pings = state.pingByServerId
        val groups = filtered
            .groupBy { it.exitCountry.uppercase() }
            .map { (code, list) ->
                val sorted = list.sortedWith(
                    compareBy<ProtonLogicalServer> { it.tier }
                        .thenBy { (pings[it.id] as? ProtonPingResult.Success)?.latencyMs ?: Long.MAX_VALUE }
                        .thenBy { it.load }
                        .thenBy { it.name }
                )
                val bestPing = sorted
                    .mapNotNull { (pings[it.id] as? ProtonPingResult.Success)?.latencyMs }
                    .minOrNull()
                ProtonCountryGroup(
                    countryCode = code,
                    servers = sorted,
                    bestLoad = sorted.minOfOrNull { it.load } ?: 0,
                    bestPingMs = bestPing,
                )
            }
            .sortedWith(
                compareBy<ProtonCountryGroup> { it.bestPingMs ?: Long.MAX_VALUE }
                    .thenBy { ProtonCountryUtils.countryDisplayName(it.countryCode) }
            )

        val fastest = filtered.minWithOrNull(
            compareBy<ProtonLogicalServer> {
                (pings[it.id] as? ProtonPingResult.Success)?.latencyMs ?: Long.MAX_VALUE
            }.thenBy { it.load }.thenBy { it.score }
        )

        _uiState.update {
            it.copy(
                availableRegions = regions,
                groupedCountries = groups,
                filteredServerCount = filtered.size,
                fastestServer = fastest,
            )
        }
    }

    private fun pingAllEligibleServers() {
        val targets = eligibleServersFrom(_uiState.value)
        if (targets.isEmpty()) return
        pingAllJob?.cancel()
        pingAllJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isPingingServers = true) }
            try {
                ProtonTcpPingTester.pingCountryRepresentatives(
                    servers = targets,
                    maxPerCountry = 1,
                    socketProtector = socketProtector,
                ) { batch ->
                    _uiState.update { state ->
                        state.copy(pingByServerId = state.pingByServerId + batch)
                    }
                    recomputeDerivedStateSync()
                }
            } finally {
                _uiState.update { it.copy(isPingingServers = false) }
            }
        }
    }

    private fun pingExpandedCountryServers(countryCode: String) {
        val group = _uiState.value.groupedCountries.firstOrNull {
            it.countryCode.equals(countryCode, ignoreCase = true)
        } ?: return
        val existingPings = _uiState.value.pingByServerId
        val unpingedTop = group.servers
            .take(12)
            .filter { it.id !in existingPings }
        if (unpingedTop.isEmpty()) return

        viewModelScope.launch(Dispatchers.IO) {
            ProtonTcpPingTester.pingTargetsBatched(
                targets = unpingedTop,
                socketProtector = socketProtector,
            ) { batch ->
                _uiState.update { state ->
                    state.copy(pingByServerId = state.pingByServerId + batch)
                }
                recomputeDerivedStateSync()
            }
        }
    }

    private fun testWireGuardInSheet() {
        if (_uiState.value.session == null) return
        val sheet = _uiState.value.importSheetState ?: return
        val tester = wireGuardPingTester ?: return
        viewModelScope.launch(Dispatchers.IO) {
            updateSheet { copy(wgPingResult = ProtonPingResult.Measuring) }
            try {
                val current = sessionManager.getSessionSnapshot()
                    ?: throw ProtonApiException.Unauthorized()
                val activeSession = if (needsKeyRenewal(current)) {
                    val registered = executeWithRefresh { active ->
                        apiClient.registerPersistentWireGuardKey(active)
                    }
                    val updated = sessionManager.updateSession {
                        it.copy(
                            x25519PrivateKey = registered.x25519PrivateKey,
                            certExpiresAtEpochSec = registered.certExpiresAtEpochSec,
                        )
                    } ?: registered
                    _uiState.update { it.copy(session = updated) }
                    updated
                } else {
                    current
                }
                val payload = ProtonWireGuardConfigBuilder.build(
                    privateKeyBase64 = activeSession.x25519PrivateKey,
                    server = sheet.server,
                    customProfileName = sheet.profileName,
                    includeProtonDns = sheet.useProtonDns,
                ) ?: throw IllegalStateException("Server has no active WireGuard endpoint")

                val result = tester(payload.configText)
                updateSheet { copy(wgPingResult = result, previewConfigText = payload.configText) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "WireGuard handshake test failed")
                updateSheet { copy(wgPingResult = ProtonPingResult.Error(e.message ?: "Test failed")) }
            }
        }
    }

    private fun logout() {
        val current = _uiState.value.session
        viewModelScope.launch(Dispatchers.IO) {
            if (current != null) {
                apiClient.logout(current)
            }
            sessionManager.clearSession()
            _uiState.value = ProtonVpnUiState()
        }
    }

    private fun needsKeyRenewal(session: ProtonSession): Boolean {
        if (session.x25519PrivateKey.isBlank()) return true
        val expiresAt = session.certExpiresAtEpochSec
        if (expiresAt <= 0L) return false
        val nowSec = System.currentTimeMillis() / 1000L
        return nowSec + RENEW_WINDOW_SECONDS >= expiresAt
    }

    private suspend fun <T> executeWithRefresh(
        block: suspend (ProtonSession) -> T,
    ): T {
        val usernameBefore = _uiState.value.session?.username.orEmpty()
        return try {
            val result = sessionManager.executeAuthenticated(block)
            val latest = sessionManager.getSessionSnapshot()
            if (latest != null && latest != _uiState.value.session) {
                _uiState.update { it.copy(session = latest) }
            }
            result
        } catch (e: ProtonApiException.Unauthorized) {
            _uiState.update {
                ProtonVpnUiState(
                    username = usernameBefore,
                    errorMessage = "Session expired. Please sign in again.",
                )
            }
            throw e
        }
    }
}
