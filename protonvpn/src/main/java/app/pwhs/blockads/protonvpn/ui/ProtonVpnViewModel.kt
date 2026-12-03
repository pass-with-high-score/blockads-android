package app.pwhs.blockads.protonvpn.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.protonvpn.data.ProtonApiException
import app.pwhs.blockads.protonvpn.data.ProtonLogicalServer
import app.pwhs.blockads.protonvpn.data.ProtonLoginResult
import app.pwhs.blockads.protonvpn.data.ProtonPingResult
import app.pwhs.blockads.protonvpn.data.ProtonSession
import app.pwhs.blockads.protonvpn.data.ProtonSessionStore
import app.pwhs.blockads.protonvpn.data.ProtonTcpPingTester
import app.pwhs.blockads.protonvpn.data.ProtonVpnApiClient
import app.pwhs.blockads.protonvpn.data.ProtonWireGuardConfigBuilder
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

    fun configureHostCallbacks(
        socketProtector: ((Socket) -> Unit)?,
        wireGuardPingTester: (suspend (String) -> ProtonPingResult)?,
    ) {
        this.socketProtector = socketProtector
        this.wireGuardPingTester = wireGuardPingTester
    }

    init {
        viewModelScope.launch {
            val saved = sessionStore.getSessionSnapshot()
            if (saved != null) {
                _uiState.update {
                    it.copy(
                        session = saved,
                        showOnlyFree = saved.maxTier == 0,
                    )
                }
                loadServers(saved, autoRenewKey = true)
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
            ProtonVpnUiIntent.RefreshServers -> _uiState.value.session?.let { loadServers(it, autoRenewKey = true) }
            ProtonVpnUiIntent.PingAllServers -> pingAllEligibleServers()
            ProtonVpnUiIntent.SyncImportedProfiles -> syncImportedProfiles()
            ProtonVpnUiIntent.RegenerateKey -> regenerateKey()
            ProtonVpnUiIntent.Logout -> logout()
            is ProtonVpnUiIntent.SearchQueryChanged ->
                _uiState.update { it.copy(searchQuery = intent.value) }
            is ProtonVpnUiIntent.SelectRegion ->
                _uiState.update { it.copy(selectedRegion = intent.region) }
            is ProtonVpnUiIntent.ToggleCountryExpanded ->
                _uiState.update { state ->
                    val code = intent.countryCode.uppercase()
                    val next = if (code in state.expandedCountries) {
                        state.expandedCountries - code
                    } else {
                        state.expandedCountries + code
                    }
                    state.copy(expandedCountries = next)
                }
            is ProtonVpnUiIntent.ToggleFreeOnly ->
                _uiState.update {
                    it.copy(
                        showOnlyFree = intent.onlyFree,
                        selectedRegion = ProtonRegion.ALL,
                        expandedCountries = emptySet(),
                    )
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
        sessionStore.saveSession(sessionWithKey)
        _uiState.update {
            it.copy(
                session = sessionWithKey,
                pendingTwoFactorSession = null,
                password = "",
                twoFactorCode = "",
                showOnlyFree = sessionWithKey.maxTier == 0,
                isLoading = false,
                errorMessage = null,
            )
        }
        loadServersInternal(sessionWithKey, autoRenewKey = false)
    }

    private fun loadServers(session: ProtonSession, autoRenewKey: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            loadServersInternal(session, autoRenewKey)
        }
    }

    private suspend fun loadServersInternal(session: ProtonSession, autoRenewKey: Boolean) {
        _uiState.update { it.copy(isLoading = true, errorMessage = null) }
        try {
            var activeSession = session
            var keyRenewed = false
            if (autoRenewKey && needsKeyRenewal(activeSession)) {
                runCatching {
                    executeWithRefresh(activeSession) { apiClient.registerPersistentWireGuardKey(it) }
                }.onSuccess { renewed ->
                    activeSession = renewed
                    keyRenewed = true
                    sessionStore.saveSession(renewed)
                    _uiState.update { it.copy(session = renewed) }
                }
            }
            val servers = executeWithRefresh(activeSession) { active ->
                apiClient.fetchLogicalServers(active)
            }
            _uiState.update { it.copy(servers = servers, isLoading = false) }
            pingAllEligibleServers()
            if (keyRenewed && activeSession.x25519PrivateKey.isNotBlank()) {
                val snapshot = ProtonWireGuardConfigBuilder.buildSyncSnapshot(
                    activeSession.x25519PrivateKey,
                    servers,
                )
                _effects.emit(ProtonVpnUiEffect.SyncProfilesRequested(snapshot))
            }
        } catch (e: Exception) {
            Timber.w(e, "Failed to load Proton servers")
            _uiState.update { it.copy(isLoading = false, errorMessage = e.message ?: "Failed to load servers") }
        }
    }

    private fun syncImportedProfiles() {
        val current = _uiState.value.session ?: return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isSyncingProfiles = true, errorMessage = null) }
            try {
                var activeSession = current
                if (needsKeyRenewal(activeSession)) {
                    activeSession = executeWithRefresh(activeSession) {
                        apiClient.registerPersistentWireGuardKey(it)
                    }
                    sessionStore.saveSession(activeSession)
                    _uiState.update { it.copy(session = activeSession) }
                }
                val servers = executeWithRefresh(activeSession) { active ->
                    apiClient.fetchLogicalServers(active)
                }
                _uiState.update { it.copy(servers = servers, isSyncingProfiles = false) }
                val snapshot = ProtonWireGuardConfigBuilder.buildSyncSnapshot(
                    activeSession.x25519PrivateKey,
                    servers,
                )
                _effects.emit(ProtonVpnUiEffect.SyncProfilesRequested(snapshot))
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
        val current = _uiState.value.session ?: return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val updated = executeWithRefresh(current) { active ->
                    apiClient.registerPersistentWireGuardKey(active)
                }
                sessionStore.saveSession(updated)
                _uiState.update { it.copy(session = updated, isLoading = false) }
                val snapshot = ProtonWireGuardConfigBuilder.buildSyncSnapshot(
                    updated.x25519PrivateKey,
                    _uiState.value.servers,
                )
                _effects.emit(ProtonVpnUiEffect.SyncProfilesRequested(snapshot))
            } catch (e: Exception) {
                Timber.w(e, "Failed to regenerate WireGuard key")
                _uiState.update { it.copy(isLoading = false, errorMessage = e.message ?: "Key registration failed") }
            }
        }
    }

    private fun confirmImportFromSheet() {
        val current = _uiState.value.session ?: return
        val sheet = _uiState.value.importSheetState ?: return
        viewModelScope.launch(Dispatchers.IO) {
            updateSheet { copy(isSubmitting = true) }
            try {
                val activeSession = if (needsKeyRenewal(current)) {
                    val registered = executeWithRefresh(current) { active ->
                        apiClient.registerPersistentWireGuardKey(active)
                    }
                    sessionStore.saveSession(registered)
                    _uiState.update { it.copy(session = registered) }
                    registered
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

    private fun pingAllEligibleServers() {
        val targets = _uiState.value.eligibleServers
        if (targets.isEmpty()) return
        pingAllJob?.cancel()
        pingAllJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { state ->
                state.copy(
                    isPingingServers = true,
                    pingByServerId = targets.associate { it.id to ProtonPingResult.Measuring },
                )
            }
            try {
                ProtonTcpPingTester.pingServers(
                    servers = targets,
                    socketProtector = socketProtector,
                ) { serverId, result ->
                    _uiState.update { state ->
                        state.copy(pingByServerId = state.pingByServerId + (serverId to result))
                    }
                }
            } finally {
                _uiState.update { it.copy(isPingingServers = false) }
            }
        }
    }

    private fun testWireGuardInSheet() {
        val current = _uiState.value.session ?: return
        val sheet = _uiState.value.importSheetState ?: return
        val tester = wireGuardPingTester ?: return
        viewModelScope.launch(Dispatchers.IO) {
            updateSheet { copy(wgPingResult = ProtonPingResult.Measuring) }
            try {
                val activeSession = if (needsKeyRenewal(current)) {
                    val registered = executeWithRefresh(current) { active ->
                        apiClient.registerPersistentWireGuardKey(active)
                    }
                    sessionStore.saveSession(registered)
                    _uiState.update { it.copy(session = registered) }
                    registered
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
            sessionStore.clearSession()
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
        session: ProtonSession,
        block: suspend (ProtonSession) -> T,
    ): T {
        return try {
            block(session)
        } catch (_: ProtonApiException.Unauthorized) {
            val refreshed = try {
                apiClient.refreshSession(session)
            } catch (refreshError: Exception) {
                Timber.w(refreshError, "Proton refresh token invalid; clearing expired session")
                sessionStore.clearSession()
                _uiState.update {
                    ProtonVpnUiState(
                        username = session.username,
                        errorMessage = "Session expired. Please sign in again.",
                    )
                }
                throw ProtonApiException.Unauthorized()
            }
            sessionStore.saveSession(refreshed)
            _uiState.update { it.copy(session = refreshed) }
            block(refreshed)
        }
    }
}
