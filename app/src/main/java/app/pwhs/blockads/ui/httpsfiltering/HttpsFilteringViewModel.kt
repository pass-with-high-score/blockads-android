package app.pwhs.blockads.ui.httpsfiltering

import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.service.AdBlockVpnService
import app.pwhs.blockads.service.ServiceController
import app.pwhs.blockads.utils.safeLabel
import app.pwhs.blockads.utils.AnalyticsTracker
import app.pwhs.blockads.utils.CaCertHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.io.File

// Models, CertStatus, and HttpsFilteringEvent are in HttpsFilteringContract.kt
// ── ViewModel ───────────────────────────────────────────────────────────────

class HttpsFilteringViewModel(
    application: Application
) : AndroidViewModel(application), KoinComponent {

    private val appPrefs: AppPreferences by inject()
    private val engine = tunnel.Tunnel.newEngine()

    // ── UI State ─────────────────────────────────────────────────────────

    private val _isEnabled = MutableStateFlow(false)
    val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()

    private val _isProxyRunning = MutableStateFlow(false)
    val isProxyRunning: StateFlow<Boolean> = _isProxyRunning.asStateFlow()

    /** HTTP/3 (QUIC) filtering. Off = pages load fully (QUIC relayed);
     *  On = drop browser QUIC to force filterable TCP (more filtering,
     *  some sites may load partially). */
    private val _filterHttp3 = MutableStateFlow(true)
    val filterHttp3: StateFlow<Boolean> = _filterHttp3.asStateFlow()

    private val _browsers = MutableStateFlow<List<BrowserInfo>>(emptyList())
    val browsers: StateFlow<List<BrowserInfo>> = _browsers.asStateFlow()

    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _caCertPem = MutableStateFlow<String?>(null)
    val caCertPem: StateFlow<String?> = _caCertPem.asStateFlow()

    /** True after the cert has been exported at least once. */
    private val _certExported = MutableStateFlow(false)
    val certExported: StateFlow<Boolean> = _certExported.asStateFlow()

    /** Certificate installation verification status. */
    private val _certStatus = MutableStateFlow(CertStatus.UNKNOWN)
    val certStatus: StateFlow<CertStatus> = _certStatus.asStateFlow()

    private val _events = MutableSharedFlow<HttpsFilteringEvent>()
    val events: SharedFlow<HttpsFilteringEvent> = _events.asSharedFlow()

    val isProxyVpnActive: StateFlow<Boolean> = kotlinx.coroutines.flow.combine(
        appPrefs.routingMode,
        appPrefs.activeProxyType,
    ) { mode, proxyType ->
        app.pwhs.blockads.domain.RoutingCapabilities.isHttpsFilteringBlockedByWireGuard(mode, proxyType)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    init {
        loadState()
        appPrefs.httpsFilteringEnabled
            .drop(1)
            .distinctUntilChanged()
            .onEach { enabled ->
                _isEnabled.value = enabled
                if (!enabled) {
                    _isProxyRunning.value = false
                } else if (!_isProxyRunning.value) {
                    val caPem = withContext(Dispatchers.IO) { ensureCaCertPem() }
                    if (_isEnabled.value && !caPem.isNullOrEmpty()) {
                        _caCertPem.value = caPem
                        _isProxyRunning.value = true
                    }
                    verifyCert(showLoading = false)
                }
            }.launchIn(viewModelScope)
    }

    private suspend fun isWireGuardConflictActive(): Boolean =
        app.pwhs.blockads.domain.RoutingCapabilities.isHttpsFilteringBlockedByWireGuard(
            appPrefs.getRoutingModeSnapshot(),
            appPrefs.getActiveProxyTypeSnapshot(),
        )

    // ── Public API ───────────────────────────────────────────────────────

    /** Toggle HTTPS filtering on or off. */
    fun toggleEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled && isWireGuardConflictActive()) {
                _events.emit(HttpsFilteringEvent.ProxyVpnActiveConflict)
                return@launch
            }
            if (enabled && _certStatus.value == CertStatus.NOT_INSTALLED) {
                _events.emit(HttpsFilteringEvent.CertNotInstalled)
                return@launch
            }
            _isEnabled.value = enabled
            appPrefs.setHttpsFilteringEnabled(enabled)
            AnalyticsTracker.trackFeatureToggle(AnalyticsTracker.TrackedFeature.HTTPS_FILTERING, enabled)

            if (enabled) {
                startProxy()
            } else {
                stopProxy()
            }

            // Restart VPN so the running engine picks up the new MITM setting
            ServiceController.requestRestart(getApplication())
        }
    }

    /**
     * Toggle HTTP/3 (QUIC) filtering. Off (default) → QUIC is relayed so
     * pages load fully. On → browser QUIC is dropped to force filterable
     * TCP TLS (max in-page filtering). Restarts the VPN so the running
     * engine picks up the new setting.
     */
    fun toggleFilterHttp3(enabled: Boolean) {
        viewModelScope.launch {
            _filterHttp3.value = enabled
            appPrefs.setFilterHttp3(enabled)
            if (_isEnabled.value) {
                ServiceController.requestRestart(getApplication())
            }
        }
    }

    /** Toggle browser selection for MITM interception. */
    fun toggleBrowser(packageName: String) {
        viewModelScope.launch {
            val updated = _browsers.value.map { browser ->
                if (browser.packageName == packageName) {
                    browser.copy(isSelected = !browser.isSelected)
                } else {
                    browser
                }
            }
            _browsers.value = updated
            persistSelectedBrowsers(updated)

            // Restart VPN so the running engine picks up the new browser UIDs.
            // (This ViewModel's engine is a separate instance from the VPN's engine,
            // so we must restart for changes to take effect.)
            ServiceController.requestRestart(getApplication())
        }
    }

    /**
     * Verify that the Root CA certificate has been installed correctly.
     *
     * Checks the Android trust store for a certificate matching our
     * Root CA's byte encoding. Works for both User and System (Root) stores.
     */
    fun verifyCert(showLoading: Boolean = false) {
        viewModelScope.launch {
            if (showLoading || _certStatus.value == CertStatus.UNKNOWN) {
                _certStatus.value = CertStatus.CHECKING
            }
            val installed = withContext(Dispatchers.IO) { checkCertInTrustStore() }
            _certStatus.value = if (installed) CertStatus.INSTALLED else CertStatus.NOT_INSTALLED
        }
    }

    /**
     * Checks if our Root CA is installed in the Android trust store (user or system).
     */
    fun checkCertInTrustStore(): Boolean {
        val caPem = ensureCaCertPem()
        return CaCertHelper.checkCertInTrustStore(caPem)
    }

    private fun ensureCaCertPem(): String? {
        var pem = _caCertPem.value
        if (pem.isNullOrEmpty()) {
            val certDir = getApplication<Application>().filesDir.absolutePath
            pem = engine.getMitmCACert(certDir)
            if (pem.isNullOrEmpty()) {
                pem = engine.startStackMitm(certDir)
            }
            if (!pem.isNullOrEmpty()) _caCertPem.value = pem
        }
        return pem?.takeIf { it.isNotEmpty() }
    }

    /**
     * Export the CA certificate.
     *
     * - Android 10+ (API 29+): Save to Downloads via MediaStore (no permission needed).
     * - Older: Save to cache and offer legacy intent install.
     */
    fun exportCaCert() {
        viewModelScope.launch {
            val pem = ensureCaCertPem()
            if (pem == null) {
                _events.emit(HttpsFilteringEvent.Error("Could not generate CA certificate."))
                return@launch
            }

            try {
                withContext(Dispatchers.IO) {
                    val fileName = "BlockAds-RootCA.crt"
                    val legacyFile = app.pwhs.blockads.utils.CaCertHelper.saveCertToDownloads(
                        getApplication(),
                        pem,
                        fileName
                    )
                    _certExported.value = true
                    if (legacyFile == null) {
                        _events.emit(HttpsFilteringEvent.CaCertSavedToDownloads(fileName))
                    } else {
                        _events.emit(HttpsFilteringEvent.CaCertExportedLegacy(legacyFile))
                    }
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to export CA cert")
                _events.emit(HttpsFilteringEvent.Error("Failed to export: ${e.message}"))
            }
        }
    }

    /**
     * Open Android Security Settings where user can install the certificate.
     */
    fun createSecuritySettingsIntent(): Intent = CaCertHelper.createSecuritySettingsIntent()

    // ── Internal ─────────────────────────────────────────────────────────

    private fun loadState() {
        viewModelScope.launch {
            _isLoading.value = true

            // Load saved preference
            val enabled = appPrefs.getHttpsFilteringEnabledSnapshot()
            _isEnabled.value = enabled
            _filterHttp3.value = appPrefs.getFilterHttp3Snapshot()

            // Load installed browsers
            val detectedBrowsers = withContext(Dispatchers.IO) { detectBrowsers() }
            _browsers.value = detectedBrowsers

            // Check if proxy is already running or CA cert exists on disk
            val certDir = getApplication<Application>().filesDir.absolutePath
            val caCert = engine.getMitmCACert(certDir)
            if (!caCert.isNullOrEmpty()) {
                _isProxyRunning.value = enabled
                _caCertPem.value = caCert
            }

            _isLoading.value = false
        }
    }

    private fun startProxy() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val caPem = ensureCaCertPem()
                if (!caPem.isNullOrEmpty()) {
                    _caCertPem.value = caPem
                    _isProxyRunning.value = true
                    _events.emit(HttpsFilteringEvent.ProxyStarted)
                    Timber.d("HTTPS filtering started (stack MITM)")
                } else {
                    _events.emit(HttpsFilteringEvent.Error("Failed to start HTTPS filtering"))
                }
            } catch (e: Exception) {
                Timber.e(e, "Error starting HTTPS filtering")
                _events.emit(HttpsFilteringEvent.Error("Error: ${e.message}"))
            }
        }
    }

    private fun stopProxy() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                _isProxyRunning.value = false
                _events.emit(HttpsFilteringEvent.ProxyStopped)
                Timber.d("HTTPS filtering stopped")
            } catch (e: Exception) {
                Timber.e(e, "Error stopping HTTPS filtering")
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun detectBrowsers(): List<BrowserInfo> {
        val pm = getApplication<Application>().packageManager
        val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.example.com"))

        val activities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                browserIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
            )
        } else {
            pm.queryIntentActivities(browserIntent, PackageManager.MATCH_ALL)
        }

        // Load saved selected browsers from prefs
        val savedSelected = appPrefs.getSelectedBrowsersOrNullSnapshot()
        val curatedBrowsers = try {
            getApplication<Application>().assets.open("preset/browsers.txt")
                .bufferedReader()
                .useLines { lines ->
                    lines.map { it.trim() }
                        .filter { it.isNotEmpty() && !it.startsWith("#") }
                        .toSet()
                }
        } catch (e: Exception) {
            Timber.w(e, "Failed to load preset/browsers.txt")
            emptySet()
        }

        val candidates = (activities.mapNotNull { it.activityInfo?.packageName } + curatedBrowsers).toSet()

        return candidates
            .mapNotNull { pkgName ->
                try {
                    val appInfo = pm.getApplicationInfo(pkgName, 0)
                    val isSelected = if (savedSelected == null) {
                        pkgName in curatedBrowsers
                    } else {
                        pkgName in savedSelected
                    }
                    BrowserInfo(
                        packageName = pkgName,
                        appName = appInfo.safeLabel(pm),
                        uid = appInfo.uid,
                        icon = try { pm.getApplicationIcon(pkgName) } catch (_: Exception) { null },
                        isSelected = isSelected
                    )
                } catch (_: PackageManager.NameNotFoundException) {
                    null
                }
            }
            .sortedBy { it.appName.lowercase() }
    }

    private suspend fun persistSelectedBrowsers(browsers: List<BrowserInfo>) {
        val selected = browsers.filter { it.isSelected }.map { it.packageName }.toSet()
        appPrefs.setSelectedBrowsers(selected)
    }
}
