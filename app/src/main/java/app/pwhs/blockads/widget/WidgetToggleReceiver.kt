package app.pwhs.blockads.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import app.pwhs.blockads.MainActivity
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.service.AdBlockVpnService
import app.pwhs.blockads.service.RootProxyService
import app.pwhs.blockads.service.SystemUiSyncHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import timber.log.Timber

/**
 * Internal (unexported) receiver that handles VPN toggle and pause actions from the widget.
 */
class WidgetToggleReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_TOGGLE_VPN = "app.pwhs.blockads.widget.TOGGLE_VPN"
        const val ACTION_PAUSE_VPN = "app.pwhs.blockads.widget.PAUSE_VPN"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != ACTION_TOGGLE_VPN && action != ACTION_PAUSE_VPN) return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (action) {
                    ACTION_TOGGLE_VPN -> toggleVpn(context)
                    ACTION_PAUSE_VPN -> pauseProtection(context)
                }
                SystemUiSyncHelper.syncAll(context)
            } catch (e: Exception) {
                Timber.e(e, "Error handling widget action $action")
            } finally {
                pendingResult?.finish()
            }
        }
    }

    private fun pauseProtection(context: Context) {
        if (AdBlockVpnService.isRunning) {
            val intent = Intent(context, AdBlockVpnService::class.java).apply {
                action = AdBlockVpnService.ACTION_PAUSE_1H
            }
            context.startService(intent)
        }
        if (RootProxyService.isRunning) {
            val intent = Intent(context, RootProxyService::class.java).apply {
                action = RootProxyService.ACTION_PAUSE_1H
            }
            context.startService(intent)
        }
    }

    private suspend fun toggleVpn(context: Context) {
        if (AdBlockVpnService.isRunning || RootProxyService.isRunning) {
            if (AdBlockVpnService.isRunning) {
                val stopIntent = Intent(context, AdBlockVpnService::class.java).apply {
                    action = AdBlockVpnService.ACTION_STOP
                }
                context.startService(stopIntent)
            }
            if (RootProxyService.isRunning) {
                val stopIntent = Intent(context, RootProxyService::class.java).apply {
                    action = RootProxyService.ACTION_STOP
                }
                context.startService(stopIntent)
            }
            return
        }

        val appPrefs = GlobalContext.getOrNull()?.getOrNull<AppPreferences>() ?: AppPreferences(context)
        val routingMode = appPrefs.routingMode.first()
        val isRootMode = routingMode == AppPreferences.ROUTING_MODE_ROOT

        if (!isRootMode && VpnService.prepare(context) != null) {
            openAppToStartVpn(context)
            return
        }

        val targetClass = if (isRootMode) RootProxyService::class.java else AdBlockVpnService::class.java
        val targetAction = if (isRootMode) RootProxyService.ACTION_START else AdBlockVpnService.ACTION_START
        val startIntent = Intent(context, targetClass).apply {
            action = targetAction
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(startIntent)
            } else {
                context.startService(startIntent)
            }
        } catch (e: Exception) {
            Timber.w(e, "Cannot start VPN from widget, opening app")
            openAppToStartVpn(context)
        }
    }

    private fun openAppToStartVpn(context: Context) {
        val appIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_START_VPN, true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        context.startActivity(appIntent)
    }
}
