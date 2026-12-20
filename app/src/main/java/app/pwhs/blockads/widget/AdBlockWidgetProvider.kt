package app.pwhs.blockads.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import app.pwhs.blockads.MainActivity
import app.pwhs.blockads.R
import app.pwhs.blockads.data.dao.DnsLogDao
import app.pwhs.blockads.service.AdBlockVpnService
import app.pwhs.blockads.service.RootProxyService
import app.pwhs.blockads.service.ServiceController
import app.pwhs.blockads.service.VpnState
import app.pwhs.blockads.utils.AppIconManager
import app.pwhs.blockads.utils.startOfDayMillis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.java.KoinJavaComponent.getKoin
import timber.log.Timber
import java.util.Locale

class AdBlockWidgetProvider : AppWidgetProvider() {

    companion object {
        private const val EXPANDED_MIN_WIDTH_DP = 180
        private const val EXPANDED_MIN_HEIGHT_DP = 100
        private const val MEDIUM_MIN_WIDTH_DP = 150

        fun sendUpdateBroadcast(context: Context) {
            val widgetManager = AppWidgetManager.getInstance(context)
            val ids = widgetManager.getAppWidgetIds(
                ComponentName(context, AdBlockWidgetProvider::class.java)
            )
            if (ids.isEmpty()) return
            val intent = Intent(context, AdBlockWidgetProvider::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            }
            context.sendBroadcast(intent)
        }

        internal fun formatCompactCount(count: Int): String = when {
            count >= 1_000_000 -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
            count >= 10_000 -> String.format(Locale.US, "%.1fK", count / 1_000.0)
            else -> String.format(Locale.getDefault(), "%,d", count)
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val statsUpdates = mutableListOf<suspend () -> Unit>()
        for (id in appWidgetIds) {
            val options = appWidgetManager.getAppWidgetOptions(id)
            updateWidgetInternal(context, appWidgetManager, id, options, statsUpdates)
        }
        runStatsUpdates(statsUpdates)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        val statsUpdates = mutableListOf<suspend () -> Unit>()
        updateWidgetInternal(context, appWidgetManager, appWidgetId, newOptions, statsUpdates)
        runStatsUpdates(statsUpdates)
    }

    private fun updateWidgetInternal(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        options: Bundle,
        statsUpdates: MutableList<suspend () -> Unit>,
    ) {
        val minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
        val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)

        val vpnState = ServiceController.currentStateValue()
        val isRoot = RootProxyService.isRunning
        val isVpn = AdBlockVpnService.isRunning

        when {
            minWidth >= EXPANDED_MIN_WIDTH_DP && minHeight >= EXPANDED_MIN_HEIGHT_DP -> {
                updateExpanded(context, appWidgetManager, appWidgetId, vpnState, isRoot, isVpn, statsUpdates)
            }
            minWidth >= MEDIUM_MIN_WIDTH_DP -> {
                updateMedium(context, appWidgetManager, appWidgetId, vpnState, isRoot, isVpn, statsUpdates)
            }
            else -> {
                updateCollapsed(context, appWidgetManager, appWidgetId, vpnState, isRoot, isVpn)
            }
        }
    }

    /**
     * Runs every pending stats load under a single broadcast pending result.
     */
    private fun runStatsUpdates(statsUpdates: List<suspend () -> Unit>) {
        if (statsUpdates.isEmpty()) return
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                statsUpdates.forEach { update ->
                    try {
                        update()
                    } catch (e: Exception) {
                        Timber.e(e, "Failed to load widget stats")
                    }
                }
            } finally {
                result?.finish()
            }
        }
    }

    private fun applyStatusVisuals(
        context: Context,
        views: RemoteViews,
        vpnState: VpnState,
        isRoot: Boolean,
        isVpn: Boolean,
        usePillStatus: Boolean,
    ) {
        val isRunning = vpnState == VpnState.RUNNING || isRoot || isVpn
        val isTransitioning = vpnState == VpnState.STARTING || vpnState == VpnState.RESTARTING

        val statusTextRes = when {
            isTransitioning -> R.string.widget_connecting
            vpnState == VpnState.STOPPING -> R.string.widget_stopping
            isRunning -> R.string.widget_protected
            else -> R.string.widget_unprotected
        }
        val toggleBg = when {
            isTransitioning -> R.drawable.widget_toggle_connecting
            isRunning -> R.drawable.widget_toggle_on
            else -> R.drawable.widget_toggle_off
        }
        val shieldIcon = when {
            isTransitioning -> R.drawable.ic_notif_shield_connecting
            isRunning -> R.drawable.ic_notif_shield_active
            else -> R.drawable.ic_notif_shield_stopped
        }
        val statusTextColor = ContextCompat.getColor(
            context,
            when {
                isTransitioning -> R.color.widget_accent_connecting_text
                isRunning -> R.color.widget_accent_on_text
                else -> R.color.widget_on_surface_variant
            },
        )

        views.setTextViewText(R.id.widget_status, context.getString(statusTextRes))
        views.setTextColor(R.id.widget_status, statusTextColor)
        views.setInt(R.id.widget_toggle_btn, "setBackgroundResource", toggleBg)
        views.setImageViewResource(R.id.widget_toggle_btn, shieldIcon)

        if (usePillStatus) {
            val pillBg = when {
                isTransitioning -> R.drawable.widget_status_connecting
                isRunning -> R.drawable.widget_status_on
                else -> R.drawable.widget_status_off
            }
            views.setInt(R.id.widget_status, "setBackgroundResource", pillBg)
            val modeText = if (isRoot) {
                context.getString(R.string.widget_mode_root)
            } else {
                context.getString(R.string.widget_mode_vpn)
            }
            views.setTextViewText(R.id.widget_mode_badge, modeText)
        }
    }

    private fun updateCollapsed(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        vpnState: VpnState,
        isRoot: Boolean,
        isVpn: Boolean,
    ) {
        val views = RemoteViews(context.packageName, R.layout.widget_collapsed)
        applyStatusVisuals(context, views, vpnState, isRoot, isVpn, usePillStatus = false)
        bindCommonClicks(context, views)
        appWidgetManager.updateAppWidget(appWidgetId, views)
    }

    private fun updateMedium(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        vpnState: VpnState,
        isRoot: Boolean,
        isVpn: Boolean,
        statsUpdates: MutableList<suspend () -> Unit>,
    ) {
        val views = RemoteViews(context.packageName, R.layout.widget_medium)
        applyStatusVisuals(context, views, vpnState, isRoot, isVpn, usePillStatus = true)
        bindCommonClicks(context, views)
        appWidgetManager.updateAppWidget(appWidgetId, views)
        scheduleStatsUpdate(appWidgetManager, appWidgetId, views, statsUpdates)
    }

    private fun updateExpanded(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        vpnState: VpnState,
        isRoot: Boolean,
        isVpn: Boolean,
        statsUpdates: MutableList<suspend () -> Unit>,
    ) {
        val views = RemoteViews(context.packageName, R.layout.widget_expanded)
        val isRunning = vpnState == VpnState.RUNNING || isRoot || isVpn
        applyStatusVisuals(context, views, vpnState, isRoot, isVpn, usePillStatus = true)

        views.setImageViewResource(R.id.widget_icon, AppIconManager.getActiveIcon(context).mipmapRes)
        views.setViewVisibility(
            R.id.widget_pause_btn,
            if (isRunning) View.VISIBLE else View.GONE,
        )

        bindCommonClicks(context, views)

        val pauseIntent = Intent(context, WidgetToggleReceiver::class.java).apply {
            action = WidgetToggleReceiver.ACTION_PAUSE_VPN
        }
        val pausePending = PendingIntent.getBroadcast(
            context,
            2,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(R.id.widget_pause_btn, pausePending)

        val logsIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_SHORTCUT_DESTINATION, MainActivity.DEST_LOGS)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val logsPending = PendingIntent.getActivity(
            context,
            3,
            logsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(R.id.widget_logs_btn, logsPending)

        appWidgetManager.updateAppWidget(appWidgetId, views)
        scheduleStatsUpdate(appWidgetManager, appWidgetId, views, statsUpdates)
    }

    private fun scheduleStatsUpdate(
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        views: RemoteViews,
        statsUpdates: MutableList<suspend () -> Unit>,
    ) {
        statsUpdates.add {
            val dao: DnsLogDao = getKoin().get()
            val blockedToday = dao.getBlockedCountSinceSync(startOfDayMillis())
            views.setTextViewText(R.id.widget_blocked_count, formatCompactCount(blockedToday))
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    private fun bindCommonClicks(context: Context, views: RemoteViews) {
        val toggleIntent = Intent(context, WidgetToggleReceiver::class.java).apply {
            action = WidgetToggleReceiver.ACTION_TOGGLE_VPN
        }
        val togglePending = PendingIntent.getBroadcast(
            context,
            0,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(R.id.widget_toggle_btn, togglePending)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openAppPending = PendingIntent.getActivity(
            context,
            1,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(R.id.widget_root, openAppPending)
    }
}
