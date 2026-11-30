package app.pwhs.blockads.ui.proxyvpn.delegate

import android.app.Application
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.ProxyProfile
import app.pwhs.blockads.service.ServiceController
import app.pwhs.blockads.ui.proxyvpn.ProxyVpnUiEvent
import app.pwhs.blockads.utils.NodePingResult
import app.pwhs.blockads.utils.ProxyPingTester
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Handles ping latency checks, renaming, and deletion for Proxy nodes.
 */
class ProxyNodesDelegate(
    private val app: Application,
    private val appPrefs: AppPreferences,
    private val scope: CoroutineScope,
    private val profilesFlow: StateFlow<List<ProxyProfile>>,
    private val activeProfileIdFlow: StateFlow<String?>,
    private val isProxyActiveFlow: StateFlow<Boolean>,
    private val activeProxyTypeFlow: StateFlow<String>,
    private val emitEvent: suspend (ProxyVpnUiEvent) -> Unit
) {
    private val _pingResults = MutableStateFlow<Map<String, NodePingResult>>(emptyMap())
    val pingResults: StateFlow<Map<String, NodePingResult>> = _pingResults.asStateFlow()

    private val _isPingingAll = MutableStateFlow(false)
    val isPingingAll: StateFlow<Boolean> = _isPingingAll.asStateFlow()

    fun pingNode(profileId: String) {
        val target = profilesFlow.value.firstOrNull { it.id == profileId } ?: return
        scope.launch {
            _pingResults.update { it + (profileId to NodePingResult.Testing) }
            val res = ProxyPingTester.pingNode(target)
            _pingResults.update { it + (profileId to res) }
        }
    }

    fun pingAllNodes() {
        val profiles = profilesFlow.value
        if (profiles.isEmpty() || _isPingingAll.value) return
        scope.launch {
            _isPingingAll.value = true
            _pingResults.update { current ->
                current + profiles.associate { it.id to NodePingResult.Testing }
            }
            ProxyPingTester.pingAll(profiles) { id, res ->
                _pingResults.update { it + (id to res) }
            }
            _isPingingAll.value = false
        }
    }

    fun renameNode(id: String, newName: String) {
        val name = newName.trim()
        if (name.isEmpty()) return
        scope.launch {
            appPrefs.renameProxyProfile(id, name)
            emitEvent(ProxyVpnUiEvent.ProfileRenamed)
        }
    }

    fun deleteNode(id: String) {
        scope.launch {
            val target = profilesFlow.value.firstOrNull { it.id == id } ?: return@launch
            val wasActive = activeProfileIdFlow.value == id
            appPrefs.deleteProxyProfile(id)
            emitEvent(ProxyVpnUiEvent.ProfileDeleted(target.displayName))
            val activeType = activeProxyTypeFlow.value
            val isNodeType = activeType == AppPreferences.PROXY_TYPE_SHADOWSOCKS ||
                activeType == AppPreferences.PROXY_TYPE_NODE
            if (wasActive && isProxyActiveFlow.value && isNodeType) {
                if (appPrefs.getActiveProxyProfileSnapshot() == null) {
                    appPrefs.setRoutingMode(AppPreferences.ROUTING_MODE_DIRECT)
                    emitEvent(ProxyVpnUiEvent.ProxyVpnToggled(false))
                }
                ServiceController.requestRestart(app)
            }
        }
    }
}
