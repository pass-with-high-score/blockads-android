package app.pwhs.blockads.service

import android.content.Context
import app.pwhs.blockads.data.datastore.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Unified service controller that dispatches restart/stop requests
 * and exposes the active tunnel adapter/state across both VPN and Root modes.
 */
object ServiceController {

    val activeTunnelAdapter: GoTunnelAdapter?
        get() = AdBlockVpnService.activeTunnelAdapter ?: RootProxyService.activeTunnelAdapter

    val isAnyRunning: Boolean
        get() = AdBlockVpnService.isRunning || RootProxyService.isRunning

    val activeState: Flow<VpnState>
        get() = combine(AdBlockVpnService.state, RootProxyService.state) { vpn, root ->
            when {
                vpn == VpnState.RUNNING || root == VpnState.RUNNING -> VpnState.RUNNING
                vpn == VpnState.RESTARTING || root == VpnState.RESTARTING -> VpnState.RESTARTING
                vpn == VpnState.STARTING || root == VpnState.STARTING -> VpnState.STARTING
                vpn == VpnState.STOPPING || root == VpnState.STOPPING -> VpnState.STOPPING
                else -> VpnState.STOPPED
            }
        }

    fun currentStateValue(): VpnState {
        val vpn = AdBlockVpnService.state.value
        val root = RootProxyService.state.value
        return when {
            vpn == VpnState.RUNNING || root == VpnState.RUNNING -> VpnState.RUNNING
            vpn == VpnState.RESTARTING || root == VpnState.RESTARTING -> VpnState.RESTARTING
            vpn == VpnState.STARTING || root == VpnState.STARTING -> VpnState.STARTING
            vpn == VpnState.STOPPING || root == VpnState.STOPPING -> VpnState.STOPPING
            else -> VpnState.STOPPED
        }
    }

    /**
     * Request a restart of whichever ad-blocking service is currently running.
     * If Root Proxy mode is active, restarts RootProxyService.
     * If VPN mode is active, restarts AdBlockVpnService.
     * Safe to call from any thread.
     */
    fun requestRestart(context: Context) {
        // Check both services — at least one might be running
        if (RootProxyService.isRunning) {
            RootProxyService.requestRestart(context)
        }
        if (AdBlockVpnService.isRunning) {
            AdBlockVpnService.requestRestart(context)
        }
    }

    /**
     * Start the VPN or Root Proxy depending on AppPreferences.
     */
    fun requestStart(context: Context) {
        CoroutineScope(Dispatchers.IO).launch {
            val appPrefs = AppPreferences(context)
            val routingMode = appPrefs.routingMode.first()

            if (routingMode == AppPreferences.ROUTING_MODE_ROOT) {
                RootProxyService.start(context)
            } else {
                AdBlockVpnService.start(context)
            }
        }
    }

    /**
     * Stop whichever service is currently running.
     */
    fun requestStop(context: Context) =
        requestStop(context, AdBlockVpnService.state.value, RootProxyService.state.value)

    internal fun requestStop(context: Context, vpnState: VpnState, rootState: VpnState) {
        if (rootState == VpnState.RUNNING) {
            RootProxyService.stop(context)
        }
        if (vpnState == VpnState.RUNNING) {
            AdBlockVpnService.stop(context)
        }
    }
}
