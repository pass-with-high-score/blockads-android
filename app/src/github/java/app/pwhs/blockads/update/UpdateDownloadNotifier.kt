package app.pwhs.blockads.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import app.pwhs.blockads.R
import java.io.File

/**
 * Posts ongoing progress and tap-to-install notifications while an APK update downloads
 * in the background. Safe to call when notification permission is denied or in unit tests.
 */
internal class UpdateDownloadNotifier(private val context: Context) {

    private var lastNotifiedPercent = -1
    private var lastNotifyTimeMs = 0L

    private fun notificationManager(): NotificationManager? =
        runCatching {
            context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        }.getOrNull()

    private fun ensureChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.update_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    fun resetThrottle() {
        lastNotifiedPercent = -1
        lastNotifyTimeMs = 0L
    }

    fun notifyProgress(
        versionName: String,
        percent: Int,
        downloadedBytes: Long,
        totalBytes: Long,
    ) {
        val now = System.currentTimeMillis()
        if (percent == lastNotifiedPercent && now - lastNotifyTimeMs < 500L) return
        if (percent < 100 && percent - lastNotifiedPercent < 2 && now - lastNotifyTimeMs < 500L) return
        lastNotifiedPercent = percent
        lastNotifyTimeMs = now

        runCatching {
            val nm = notificationManager() ?: return
            ensureChannel(nm)
            val detail = if (totalBytes > 0L) {
                "${Formatter.formatShortFileSize(context, downloadedBytes)} / ${
                    Formatter.formatShortFileSize(context, totalBytes)
                }"
            } else {
                Formatter.formatShortFileSize(context, downloadedBytes)
            }
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notif_shield_active)
                .setContentTitle(context.getString(R.string.update_downloading, percent))
                .setContentText("$versionName · $detail")
                .setProgress(100, percent.coerceIn(0, 100), totalBytes <= 0L)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .build()
            nm.notify(NOTIFICATION_ID, notification)
        }
    }

    fun notifyReadyToInstall(versionName: String, apkFile: File) {
        runCatching {
            val nm = notificationManager() ?: return
            ensureChannel(nm)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                NOTIFICATION_ID,
                installIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notif_shield_active)
                .setContentTitle("${context.getString(R.string.update_ready_install)} ($versionName)")
                .setContentText(context.getString(R.string.update_notification_tap_to_install))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setOngoing(false)
                .build()
            nm.notify(NOTIFICATION_ID, notification)
        }
    }

    fun cancel() {
        runCatching { notificationManager()?.cancel(NOTIFICATION_ID) }
    }

    companion object {
        private const val CHANNEL_ID = "app_update_download_channel"
        private const val NOTIFICATION_ID = 1042
    }
}
