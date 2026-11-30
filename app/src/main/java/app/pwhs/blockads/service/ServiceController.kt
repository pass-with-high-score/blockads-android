package app.pwhs.blockads.service

import android.content.Context
import app.pwhs.blockads.data.datastore.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Unified service controller that dispatches restart/stop requests
 * to the correct service based on the current routing mode.
 *
 * This avoids the need to check routing mode at every ViewModel callsite.
 */
object ServiceController {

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
        app.pwhs.blockads.utils.AppScope.io.launch {
            val appCtx = context.applicationContext
            val appPrefs = AppPreferences(appCtx)
            val routingMode = appPrefs.routingMode.first()

            if (routingMode == AppPreferences.ROUTING_MODE_ROOT) {
                RootProxyService.start(appCtx)
            } else {
                AdBlockVpnService.start(appCtx)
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
