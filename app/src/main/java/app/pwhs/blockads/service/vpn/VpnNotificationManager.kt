package app.pwhs.blockads.service.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import app.pwhs.blockads.MainActivity
import app.pwhs.blockads.R
import app.pwhs.blockads.service.AdBlockVpnService
import app.pwhs.blockads.service.VpnState
import app.pwhs.blockads.utils.describe
import java.util.Locale

class VpnNotificationManager(private val context: Context) {

    companion object {
        const val NOTIFICATION_ID = 1
        const val REVOKED_NOTIFICATION_ID = 2
        const val WG_CONFIG_ISSUE_NOTIFICATION_ID = 3
        const val CHANNEL_ID = "blockads_vpn_channel"
        const val ALERT_CHANNEL_ID = "blockads_vpn_alert_channel"

        fun cancelWireGuardConfigIssue(context: Context) {
            runCatching {
                (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                    ?.cancel(WG_CONFIG_ISSUE_NOTIFICATION_ID)
            }
        }
    }

    private val notificationManager =
        context.getSystemService(NotificationManager::class.java)

    fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val normalChannel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.notification_channel_description)
                setShowBadge(false)
            }

            val alertChannel = NotificationChannel(
                ALERT_CHANNEL_ID,
                context.getString(R.string.vpn_alert_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.vpn_alert_channel_description)
            }

            notificationManager?.apply {
                createNotificationChannel(normalChannel)
                createNotificationChannel(alertChannel)
            }
        }
    }

    fun buildForegroundNotification(
        state: VpnState,
        isConnecting: Boolean,
        isReconnecting: Boolean,
        isStopping: Boolean,
        isRunning: Boolean,
        connectingPhase: String,
        retryCount: Int,
        maxRetries: Int,
        vpnStartTime: Long,
        todayBlockedCount: Int,
        isPhysicalNetworkLost: Boolean = false
    ): Notification {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(context, AdBlockVpnService::class.java).apply {
            action = AdBlockVpnService.ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            context, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = Intent(context, AdBlockVpnService::class.java).apply {
            action = AdBlockVpnService.ACTION_PAUSE_1H
        }
        val pausePendingIntent = PendingIntent.getService(
            context, 4, pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val retryIntent = Intent(context, AdBlockVpnService::class.java).apply {
            action = AdBlockVpnService.ACTION_RESTART
        }
        val retryPendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                context, 5, retryIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                context, 5, retryIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }

        val title = when {
            isStopping -> context.getString(R.string.vpn_notification_stopping)
            isPhysicalNetworkLost -> context.getString(R.string.vpn_notification_no_internet_title)
            isReconnecting && connectingPhase.isNotEmpty() -> context.getString(R.string.vpn_notification_reconnecting)
            isReconnecting -> context.getString(R.string.vpn_notification_reconnecting)
            retryCount > 0 -> context.getString(R.string.vpn_notification_retrying)
            isConnecting && connectingPhase.isNotEmpty() -> context.getString(R.string.status_connecting)
            else -> context.getString(R.string.vpn_notification_title)
        }

        val text = when {
            isStopping -> context.getString(R.string.vpn_notification_stopping_text)
            isPhysicalNetworkLost -> context.getString(R.string.vpn_notification_no_internet_text)
            isReconnecting && connectingPhase.isNotEmpty() -> connectingPhase
            isReconnecting -> context.getString(R.string.vpn_notification_reconnecting_text)
            retryCount > 0 -> context.getString(
                R.string.vpn_notification_retry_text,
                retryCount,
                maxRetries
            )
            isConnecting && connectingPhase.isNotEmpty() -> connectingPhase
            isRunning -> {
                context.getString(R.string.vpn_notification_blocked_today, todayBlockedCount)
            }
            else -> context.getString(R.string.vpn_notification_text)
        }

        val showChronometer = isRunning &&
            !isStopping &&
            !isPhysicalNetworkLost &&
            !isReconnecting &&
            retryCount == 0 &&
            !(isConnecting && connectingPhase.isNotEmpty()) &&
            vpnStartTime > 0L

        val smallIcon = when {
            isStopping -> R.drawable.ic_notif_shield_stopped
            isPhysicalNetworkLost -> R.drawable.ic_notif_shield_offline
            isReconnecting ||
                retryCount > 0 ||
                (isConnecting && connectingPhase.isNotEmpty()) ||
                !isRunning -> R.drawable.ic_notif_shield_connecting
            else -> R.drawable.ic_notif_shield_active
        }

        builder
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(smallIcon)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)

        if (showChronometer) {
            builder
                .setWhen(vpnStartTime)
                .setShowWhen(true)
                .setUsesChronometer(true)
        }

        if (isStopping) {
            // No action buttons while stopping
        } else if (isPhysicalNetworkLost) {
            builder.addAction(
                Notification.Action.Builder(
                    null, context.getString(R.string.vpn_notification_action_stop), stopPendingIntent
                ).build()
            )
        } else if (isReconnecting || retryCount > 0) {
            builder.addAction(
                Notification.Action.Builder(
                    null, context.getString(R.string.vpn_notification_action_retry), retryPendingIntent
                ).build()
            ).addAction(
                Notification.Action.Builder(
                    null, context.getString(R.string.vpn_notification_action_stop), stopPendingIntent
                ).build()
            )
        } else {
            builder.addAction(
                Notification.Action.Builder(
                    null, context.getString(R.string.vpn_notification_action_pause), pausePendingIntent
                ).build()
            ).addAction(
                Notification.Action.Builder(
                    null, context.getString(R.string.vpn_notification_action_stop), stopPendingIntent
                ).build()
            )
        }

        return builder.build()
    }

    fun showPausedNotification() {
        createChannels()

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val startIntent = Intent(context, AdBlockVpnService::class.java).apply {
            action = AdBlockVpnService.ACTION_START
        }
        val startPendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                context, 3, startIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                context, 3, startIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }

        val notification = builder
            .setContentTitle(context.getString(R.string.vpn_paused_title))
            .setContentText(context.getString(R.string.vpn_paused_text))
            .setSmallIcon(R.drawable.ic_notif_shield_paused)
            .setOngoing(false)
            .setContentIntent(pendingIntent)
            .addAction(
                Notification.Action.Builder(
                    null, context.getString(R.string.vpn_stopped_action_enable), startPendingIntent
                ).build()
            )
            .build()

        notificationManager?.notify(NOTIFICATION_ID, notification)
    }

    fun showStoppedNotification() {
        createChannels()

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val startIntent = Intent(context, AdBlockVpnService::class.java).apply {
            action = AdBlockVpnService.ACTION_START
        }
        val startPendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                context, 3, startIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                context, 3, startIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }

        val notification = builder
            .setContentTitle(context.getString(R.string.vpn_stopped_title))
            .setContentText(context.getString(R.string.vpn_stopped_text))
            .setSmallIcon(R.drawable.ic_notif_shield_stopped)
            .setOngoing(false)
            .setContentIntent(pendingIntent)
            .addAction(
                Notification.Action.Builder(
                    null, context.getString(R.string.vpn_stopped_action_enable), startPendingIntent
                ).build()
            )
            .build()

        notificationManager?.notify(NOTIFICATION_ID, notification)
    }

    fun showStartFailure(result: TunnelResult) = when (result) {
        is TunnelResult.InvalidWireGuardConfig -> showAlert(
            context.getString(R.string.wireguard_config_invalid_title),
            context.getString(R.string.wireguard_config_invalid_text, result.issue.describe(context.resources)),
            WG_CONFIG_ISSUE_NOTIFICATION_ID,
        )
        else -> showRevokedNotification()
    }

    fun showRevokedNotification() = showAlert(
        context.getString(R.string.vpn_revoked_title),
        context.getString(R.string.vpn_revoked_text),
    )

    private fun showAlert(title: String, text: String, id: Int = REVOKED_NOTIFICATION_ID) {
        createChannels()

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context, 2, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, ALERT_CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }

        val notification = builder
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setSmallIcon(R.drawable.ic_notif_shield_error)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        notificationManager?.notify(id, notification)
    }

    fun updateNotification(notification: Notification) {
        notificationManager?.notify(NOTIFICATION_ID, notification)
    }

    fun cancelForegroundNotification() {
        notificationManager?.cancel(NOTIFICATION_ID)
    }

    private fun formatUptime(millis: Long): String {
        val totalSeconds = millis / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.getDefault(), "%d:%02d", minutes, seconds)
        }
    }
}
