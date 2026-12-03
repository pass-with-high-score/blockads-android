package app.pwhs.blockads.ui.proxyvpn.delegate

import android.app.Application
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.service.ServiceController
import app.pwhs.blockads.ui.proxyvpn.ProxyVpnUiEvent
import app.pwhs.blockads.utils.TorConnectHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Coordinates Tor SOCKS5 proxy detection, profile setup, and connection switching.
 */
class TorConnectDelegate(
    private val app: Application,
    private val appPrefs: AppPreferences,
    private val scope: CoroutineScope,
    private val onDisableHttpsFiltering: suspend () -> Unit,
    private val emitEvent: suspend (ProxyVpnUiEvent) -> Unit,
    private val onError: (String) -> Unit
) {
    private val _torHost = MutableStateFlow(TorConnectHelper.DEFAULT_TOR_HOST)
    val torHost: StateFlow<String> = _torHost.asStateFlow()

    private val _torPort = MutableStateFlow(TorConnectHelper.DEFAULT_TOR_PORT)
    val torPort: StateFlow<Int> = _torPort.asStateFlow()

    private val _isTorReachable = MutableStateFlow<Boolean?>(null)
    val isTorReachable: StateFlow<Boolean?> = _isTorReachable.asStateFlow()

    private val _isCheckingTor = MutableStateFlow(false)
    val isCheckingTor: StateFlow<Boolean> = _isCheckingTor.asStateFlow()

    fun syncFromExistingProfiles(host: String?, port: Int?) {
        if (!host.isNullOrBlank()) _torHost.value = host
        if (port != null && port in 1..65535) _torPort.value = port
    }

    fun checkStatus(host: String = _torHost.value, port: Int = _torPort.value) {
        scope.launch {
            _isCheckingTor.value = true
            _isTorReachable.value = TorConnectHelper.checkTorSocks5Reachable(host, port)
            _isCheckingTor.value = false
        }
    }

    fun connectTor(hostInput: String, portInput: String) {
        val cleanHost = hostInput.trim().ifEmpty { TorConnectHelper.DEFAULT_TOR_HOST }
        val cleanPort = portInput.trim().toIntOrNull()
        if (cleanPort == null || cleanPort !in 1..65535) {
            onError("Invalid Tor SOCKS5 port (must be 1–65535)")
            return
        }
        _torHost.value = cleanHost
        _torPort.value = cleanPort

        scope.launch {
            _isCheckingTor.value = true
            val reachable = TorConnectHelper.checkTorSocks5Reachable(cleanHost, cleanPort)
            _isTorReachable.value = reachable
            _isCheckingTor.value = false

            onDisableHttpsFiltering()
            val torProfile = TorConnectHelper.buildTorProxyProfile(cleanHost, cleanPort)
            appPrefs.addProxyProfile(torProfile)
            appPrefs.setActiveProxyProfileId(torProfile.id)
            appPrefs.setActiveProxyType(AppPreferences.PROXY_TYPE_SHADOWSOCKS)
            appPrefs.setRoutingMode(AppPreferences.ROUTING_MODE_PROXY_VPN)
            emitEvent(ProxyVpnUiEvent.ProfileActivated(torProfile.displayName))
            ServiceController.requestRestart(app)
        }
    }

    fun disconnectTor() {
        scope.launch {
            appPrefs.setRoutingMode(AppPreferences.ROUTING_MODE_DIRECT)
            emitEvent(ProxyVpnUiEvent.ProxyVpnToggled(false))
            ServiceController.requestRestart(app)
        }
    }

    fun openOrInstallOrbot() {
        TorConnectHelper.launchOrInstallOrbot(app)
    }
}
