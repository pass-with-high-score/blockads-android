package app.pwhs.blockads.service.tailscale

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import app.pwhs.blockads.MainActivity
import app.pwhs.blockads.R
import app.pwhs.blockads.service.ServiceController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File
import java.util.UUID

class TaildropTransferManager(
    private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _currentTransfer = MutableStateFlow<TaildropTransferTask?>(null)
    val currentTransfer: StateFlow<TaildropTransferTask?> = _currentTransfer.asStateFlow()

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var activeTransferId: String? = null

    @Volatile
    private var lastNotificationUpdateMs: Long = 0L

    fun startSend(peerId: Long, peerName: String, uri: Uri): Boolean {
        if (_currentTransfer.value?.isActive == true) {
            return false
        }
        val adapter = ServiceController.activeTunnelAdapter
        if (adapter == null) {
            val fileName = resolveFileMetadata(uri).first
            _currentTransfer.value = TaildropTransferTask(
                transferId = UUID.randomUUID().toString(),
                peerId = peerId,
                peerName = peerName,
                fileName = fileName,
                sourceUri = uri.toString(),
                status = TaildropTransferStatus.FAILED,
                errorMessage = context.getString(R.string.tailscale_vpn_not_running),
            )
            return false
        }

        val transferId = UUID.randomUUID().toString()
        val (fileName, reportedSize) = resolveFileMetadata(uri)
        val initialTask = TaildropTransferTask(
            transferId = transferId,
            peerId = peerId,
            peerName = peerName,
            fileName = fileName,
            sourceUri = uri.toString(),
            totalBytes = reportedSize,
            status = TaildropTransferStatus.PREPARING,
        )
        _currentTransfer.value = initialTask
        activeTransferId = transferId
        lastNotificationUpdateMs = 0L
        ensureNotificationChannels()
        postProgressNotification(initialTask, force = true)

        activeJob = scope.launch {
            val tempDir = File(context.cacheDir, "taildrop_out").apply { mkdirs() }
            val safeFileName = fileName.replace(Regex("[/\\\\:*?\"<>|]"), "_")
            val tempFile = File(tempDir, "send_${System.currentTimeMillis()}_$safeFileName")
            var lastBytes = 0L
            var lastSpeedSampleMs = System.currentTimeMillis()
            var smoothedSpeed = 0L

            try {
                copyUriToFile(uri, tempFile) { copied, total ->
                    if (!isActive) throw CancellationException("Transfer cancelled during copy")
                    val current = _currentTransfer.value ?: return@copyUriToFile
                    if (current.transferId != transferId) return@copyUriToFile
                    val effectiveTotal = if (total > 0L) total else current.totalBytes
                    val updated = current.copy(
                        totalBytes = effectiveTotal,
                        status = TaildropTransferStatus.PREPARING,
                    )
                    _currentTransfer.value = updated
                    postProgressNotification(updated, force = false)
                }

                val actualSize = tempFile.length()
                val sendingTask = _currentTransfer.value?.takeIf { it.transferId == transferId }
                    ?.copy(
                        bytesSent = 0L,
                        totalBytes = actualSize,
                        speedBytesPerSec = 0L,
                        status = TaildropTransferStatus.SENDING,
                    )
                if (sendingTask != null) {
                    _currentTransfer.value = sendingTask
                    postProgressNotification(sendingTask, force = true)
                }

                lastSpeedSampleMs = System.currentTimeMillis()
                lastBytes = 0L

                val result = adapter.sendTailscaleFileWithProgress(
                    transferId = transferId,
                    target = peerId.toString(),
                    fileName = fileName,
                    filePath = tempFile.absolutePath,
                ) { sent, total ->
                    val now = System.currentTimeMillis()
                    val dtMs = (now - lastSpeedSampleMs).coerceAtLeast(1L)
                    if (dtMs >= 200L && sent >= lastBytes) {
                        val instantSpeed = ((sent - lastBytes) * 1000L) / dtMs
                        smoothedSpeed = if (smoothedSpeed == 0L) {
                            instantSpeed
                        } else {
                            ((smoothedSpeed * 6L) + (instantSpeed * 4L)) / 10L
                        }
                        lastSpeedSampleMs = now
                        lastBytes = sent
                    }
                    val current = _currentTransfer.value ?: return@sendTailscaleFileWithProgress
                    if (current.transferId != transferId || !current.isActive) return@sendTailscaleFileWithProgress
                    val updated = current.copy(
                        bytesSent = sent,
                        totalBytes = if (total > 0L) total else actualSize,
                        speedBytesPerSec = smoothedSpeed,
                        status = TaildropTransferStatus.SENDING,
                    )
                    _currentTransfer.value = updated
                    postProgressNotification(updated, force = false)
                }

                result.fold(
                    onSuccess = {
                        val current = _currentTransfer.value?.takeIf { it.transferId == transferId }
                        val done = current?.copy(
                            bytesSent = actualSize,
                            totalBytes = actualSize,
                            status = TaildropTransferStatus.COMPLETED,
                            errorMessage = null,
                        )
                        if (done != null) {
                            _currentTransfer.value = done
                            cancelProgressNotification()
                            postResultNotification(
                                title = context.getString(R.string.tailscale_send_file_done),
                                text = context.getString(R.string.tailscale_send_file_success, fileName, peerName),
                                ongoingIdOffset = 1,
                            )
                        }
                    },
                    onFailure = { err ->
                        val msg = err.message.orEmpty()
                        if (activeTransferId != transferId || isCancelMessage(msg)) {
                            markCancelled(transferId)
                        } else {
                            markFailed(transferId, fileName, msg.ifBlank { "Unknown error" })
                        }
                    },
                )
            } catch (_: CancellationException) {
                markCancelled(transferId)
            } catch (e: Exception) {
                Timber.e(e, "Failed to send Taildrop file $fileName")
                if (activeTransferId != transferId || isCancelMessage(e.message.orEmpty())) {
                    markCancelled(transferId)
                } else {
                    markFailed(transferId, fileName, e.message ?: "Unknown error")
                }
            } finally {
                tempFile.delete()
                if (activeTransferId == transferId) {
                    activeTransferId = null
                    activeJob = null
                }
            }
        }
        return true
    }

    fun cancelCurrent() {
        val transferId = activeTransferId ?: _currentTransfer.value?.takeIf { it.isActive }?.transferId ?: return
        activeTransferId = null
        activeJob?.cancel()
        activeJob = null
        ServiceController.activeTunnelAdapter?.cancelTailscaleFileTransfer(transferId)
        markCancelled(transferId)
    }

    fun retryLast(): Boolean {
        val last = _currentTransfer.value ?: return false
        if (last.isActive || last.sourceUri.isBlank()) return false
        return startSend(last.peerId, last.peerName, last.sourceUri.toUri())
    }

    fun dismissFinished() {
        if (_currentTransfer.value?.isActive == false) {
            _currentTransfer.value = null
        }
    }

    private fun markCancelled(transferId: String) {
        val current = _currentTransfer.value
        if (current != null && current.transferId == transferId) {
            _currentTransfer.value = current.copy(
                status = TaildropTransferStatus.CANCELLED,
                speedBytesPerSec = 0L,
                errorMessage = null,
            )
        }
        cancelProgressNotification()
    }

    private fun markFailed(transferId: String, fileName: String, error: String) {
        val current = _currentTransfer.value
        if (current != null && current.transferId == transferId) {
            _currentTransfer.value = current.copy(
                status = TaildropTransferStatus.FAILED,
                speedBytesPerSec = 0L,
                errorMessage = error,
            )
        }
        cancelProgressNotification()
        postResultNotification(
            title = context.getString(R.string.tailscale_transfer_notif_failed, fileName),
            text = error,
            ongoingIdOffset = 2,
        )
    }

    private fun isCancelMessage(msg: String): Boolean {
        val lower = msg.lowercase()
        return lower.contains("context canceled") ||
            lower.contains("context cancelled") ||
            lower.contains("transfer cancelled")
    }

    private fun copyUriToFile(
        uri: Uri,
        dest: File,
        onChunk: (copied: Long, total: Long) -> Unit,
    ) {
        val input = context.contentResolver.openInputStream(uri)
            ?: error("Cannot open selected file")
        val reportedSize = resolveFileMetadata(uri).second
        var copied = 0L
        var lastNotifyMs = 0L
        input.use { src ->
            dest.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = src.read(buffer)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    copied += read
                    val now = System.currentTimeMillis()
                    if (now - lastNotifyMs >= 250L) {
                        lastNotifyMs = now
                        onChunk(copied, reportedSize)
                    }
                }
            }
        }
    }

    private fun resolveFileMetadata(uri: Uri): Pair<String, Long> {
        var name: String? = null
        var size = -1L
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) {
                        name = cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        }
        val resolvedName = name ?: uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "file"
        return resolvedName to size.coerceAtLeast(0L)
    }

    private fun ensureNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val progressChannel = NotificationChannel(
            PROGRESS_CHANNEL_ID,
            context.getString(R.string.tailscale_transfer_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.tailscale_transfer_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(progressChannel)

        val resultChannel = NotificationChannel(
            TailscaleTaildropManager.CHANNEL_ID,
            context.getString(R.string.tailscale_notification_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.tailscale_notification_channel_desc)
        }
        nm.createNotificationChannel(resultChannel)
    }

    private fun postProgressNotification(task: TaildropTransferTask, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotificationUpdateMs < 500L) return
        lastNotificationUpdateMs = now

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val cancelIntent = Intent(context, TaildropCancelReceiver::class.java).apply {
            action = TaildropCancelReceiver.ACTION_CANCEL_TRANSFER
        }
        val cancelPendingIntent = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID + 10,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = context.getString(R.string.tailscale_transfer_notif_sending, task.peerName)
        val contentText = if (task.status == TaildropTransferStatus.PREPARING || task.totalBytes <= 0L) {
            task.fileName
        } else {
            val sent = Formatter.formatShortFileSize(context, task.bytesSent)
            val total = Formatter.formatShortFileSize(context, task.totalBytes)
            "${task.fileName} • $sent / $total (${task.progressPercent}%)"
        }
        val indeterminate = task.status == TaildropTransferStatus.PREPARING || task.totalBytes <= 0L

        val notification = NotificationCompat.Builder(context, PROGRESS_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_shield_active)
            .setContentTitle(title)
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(100, task.progressPercent, indeterminate)
            .setContentIntent(openPendingIntent)
            .addAction(0, context.getString(R.string.cancel), cancelPendingIntent)
            .build()

        runCatching { nm.notify(NOTIFICATION_ID, notification) }
    }

    private fun cancelProgressNotification() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(NOTIFICATION_ID) }
    }

    private fun postResultNotification(title: String, text: String, ongoingIdOffset: Int) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID + ongoingIdOffset,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, TailscaleTaildropManager.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_shield_active)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID + ongoingIdOffset, notification) }
    }

    companion object {
        const val PROGRESS_CHANNEL_ID = "blockads_tailscale_transfer_progress"
        const val NOTIFICATION_ID = 42010
    }
}
