package app.pwhs.blockads.service.tailscale

import android.content.Context
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.service.GoTunnelAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File

/**
 * Shared Tailscale lifecycle helper used by both VPN Mode ([VpnEngineCoordinator])
 * and Root Mode ([RootProxyConfigHelper]).
 */
class TailscaleSessionCoordinator(
    private val context: Context,
    private val appPrefs: AppPreferences,
) {
    private val tailscalePeerNotifier by lazy { TailscalePeerNotifier(context) }
    private val taildropManager by lazy {
        TailscaleTaildropManager(
            context = context,
            tailscalePreferences = appPrefs.tailscale,
            scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
        )
    }
    private var monitorJob: Job? = null

    suspend fun configureIfEnabled(
        goTunnelAdapter: GoTunnelAdapter,
        startSessionImmediately: Boolean,
    ): Boolean {
        if (!appPrefs.tailscale.isEnabledSnapshot()) return false

        val tdCache = File(context.cacheDir, "taildrop").apply { mkdirs() }
        goTunnelAdapter.setTailscaleTaildropDir(tdCache.absolutePath)
        goTunnelAdapter.setTailscaleTaildropReceiver(taildropManager)

        val tsState = appPrefs.tailscale.getStateJsonSnapshot()
        val tsControlUrl = appPrefs.tailscale.getControlUrlSnapshot()
        val tsAuthKey = appPrefs.tailscale.getAuthKeySnapshot()
        val updatedState = goTunnelAdapter.configureTailscale(tsState, tsControlUrl, tsAuthKey)
        if (updatedState.isNotEmpty() && updatedState != "{}") {
            appPrefs.tailscale.setStateJson(updatedState)
        }
        val exitNodeId = appPrefs.tailscale.getExitNodeIdSnapshot()
        if (exitNodeId != 0L) {
            goTunnelAdapter.setTailscaleExitNode(exitNodeId)
        }
        val advertiseExit = appPrefs.tailscale.getAdvertiseExitNodeSnapshot()
        if (advertiseExit) {
            goTunnelAdapter.setTailscaleAdvertiseExitNode(true)
        }
        val tsAdblock = appPrefs.tailscale.getAdblockEnabledSnapshot()
        goTunnelAdapter.setTailscaleAdBlockEnabled(tsAdblock)

        val effectiveState = updatedState.ifBlank { tsState }
        if (startSessionImmediately && effectiveState.contains("node_key") && effectiveState.contains("machine_key")) {
            goTunnelAdapter.startTailscaleSession("blockads-android")
        }

        Timber.d(
            "Tailscale configured (exitNodeId=$exitNodeId, advertiseExit=$advertiseExit, " +
                "adblock=$tsAdblock, started=$startSessionImmediately)"
        )
        return true
    }

    fun startMonitor(goTunnelAdapter: GoTunnelAdapter) {
        monitorJob?.cancel()
        monitorJob = CoroutineScope(Dispatchers.IO).launch {
            while (isActive) {
                delay(10_000)
                if (appPrefs.tailscale.isEnabledSnapshot()) {
                    val status = goTunnelAdapter.getTailscaleStatus()
                    tailscalePeerNotifier.checkAndNotifyJson(status)
                }
            }
        }
    }

    fun stopMonitor() {
        monitorJob?.cancel()
        monitorJob = null
    }
}
