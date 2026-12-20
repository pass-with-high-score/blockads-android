package app.pwhs.blockads.ui.tailscale

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.service.tailscale.TaildropTransferStatus
import app.pwhs.blockads.service.tailscale.TaildropTransferTask

@Composable
fun TailscalePeerSendFileCard(
    peer: TailscalePeer,
    activeTransfer: TaildropTransferTask?,
    onChooseFile: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDismissStatus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val transferForPeer = activeTransfer?.takeIf { it.peerId == peer.id }
    val busyWithOther = activeTransfer != null && activeTransfer.isActive && activeTransfer.peerId != peer.id
    val canSend = peer.online && !peer.keyExpired && peer.supportsTaildrop && !busyWithOther

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (transferForPeer != null && transferForPeer.isActive) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.Description,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = transferForPeer.fileName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onCancel) {
                        Text(
                            text = stringResource(R.string.cancel),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }

                val progress = transferForPeer.progress
                if (transferForPeer.status == TaildropTransferStatus.PREPARING || progress == null) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val metricsText = when {
                        transferForPeer.status == TaildropTransferStatus.PREPARING ->
                            stringResource(R.string.tailscale_send_file_preparing)
                        transferForPeer.totalBytes > 0L -> {
                            val sent = Formatter.formatShortFileSize(context, transferForPeer.bytesSent)
                            val total = Formatter.formatShortFileSize(context, transferForPeer.totalBytes)
                            if (transferForPeer.speedBytesPerSec > 0L) {
                                val speed = Formatter.formatShortFileSize(context, transferForPeer.speedBytesPerSec)
                                "$sent / $total • $speed/s"
                            } else {
                                "$sent / $total"
                            }
                        }
                        else -> Formatter.formatShortFileSize(context, transferForPeer.bytesSent)
                    }
                    Text(
                        text = metricsText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (transferForPeer.status == TaildropTransferStatus.SENDING && progress != null) {
                        Text(
                            text = "${transferForPeer.progressPercent}%",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.tailscale_send_file_background_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.tailscale_send_file),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        val (descText, descColor) = when {
                            !peer.online -> stringResource(R.string.tailscale_send_file_offline) to MaterialTheme.colorScheme.error
                            peer.keyExpired -> stringResource(R.string.tailscale_key_expired_desc) to MaterialTheme.colorScheme.error
                            !peer.supportsTaildrop -> stringResource(R.string.tailscale_send_file_unsupported) to MaterialTheme.colorScheme.onSurfaceVariant
                            busyWithOther ->
                                stringResource(R.string.tailscale_send_file_busy, activeTransfer.peerName) to MaterialTheme.colorScheme.onSurfaceVariant
                            else -> stringResource(R.string.tailscale_send_file_desc) to MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Text(
                            text = descText,
                            style = MaterialTheme.typography.bodySmall,
                            color = descColor,
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    FilledTonalButton(
                        onClick = onChooseFile,
                        enabled = canSend,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.tailscale_send_file_btn))
                    }
                }

                if (transferForPeer != null && !transferForPeer.isActive) {
                    TransferResultBanner(
                        transfer = transferForPeer,
                        onRetry = onRetry,
                        onDismiss = onDismissStatus,
                    )
                }
            }
        }
    }
}

@Composable
private fun TransferResultBanner(
    transfer: TaildropTransferTask,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isSuccess = transfer.status == TaildropTransferStatus.COMPLETED
    val isCancelled = transfer.status == TaildropTransferStatus.CANCELLED
    val containerColor = when {
        isSuccess -> Color(0xFF22C55E).copy(alpha = 0.14f)
        isCancelled -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.errorContainer
    }
    val contentColor = when {
        isSuccess -> Color(0xFF16A34A)
        isCancelled -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onErrorContainer
    }
    val message = when {
        isSuccess -> stringResource(R.string.tailscale_send_file_done) + " • " + transfer.fileName
        isCancelled -> stringResource(R.string.tailscale_send_file_cancelled)
        else -> transfer.errorMessage ?: stringResource(R.string.tailscale_transfer_notif_failed, transfer.fileName)
    }

    Surface(
        color = containerColor,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (isSuccess) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!isSuccess) {
                IconButton(onClick = onRetry, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.tailscale_retry),
                        tint = contentColor,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.cancel),
                    tint = contentColor,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
fun TailscaleActiveTransferBanner(
    transfer: TaildropTransferTask,
    onOpenPeer: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isSuccess = transfer.status == TaildropTransferStatus.COMPLETED
    val isFailed = transfer.status == TaildropTransferStatus.FAILED
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenPeer),
        colors = CardDefaults.cardColors(
            containerColor = if (isFailed) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = when {
                        isSuccess -> Icons.Default.CheckCircle
                        isFailed -> Icons.Default.ErrorOutline
                        else -> Icons.AutoMirrored.Filled.Send
                    },
                    contentDescription = null,
                    tint = when {
                        isSuccess -> Color(0xFF16A34A)
                        isFailed -> MaterialTheme.colorScheme.onErrorContainer
                        else -> MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    val title = when (transfer.status) {
                        TaildropTransferStatus.PREPARING -> stringResource(R.string.tailscale_send_file_preparing)
                        TaildropTransferStatus.SENDING -> stringResource(R.string.tailscale_transfer_notif_sending, transfer.peerName)
                        TaildropTransferStatus.COMPLETED -> stringResource(R.string.tailscale_send_file_done)
                        TaildropTransferStatus.FAILED -> stringResource(R.string.tailscale_transfer_notif_failed, transfer.fileName)
                        TaildropTransferStatus.CANCELLED -> stringResource(R.string.tailscale_send_file_cancelled)
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isFailed) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (transfer.isActive && transfer.totalBytes > 0L) {
                            "${transfer.fileName} • ${transfer.progressPercent}%"
                        } else {
                            "${transfer.fileName} → ${transfer.peerName}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isFailed) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (transfer.isActive) {
                    TextButton(onClick = onCancel) {
                        Text(
                            text = stringResource(R.string.cancel),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                } else {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.cancel),
                            tint = if (isFailed) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            if (transfer.isActive) {
                val progress = transfer.progress
                if (transfer.status == TaildropTransferStatus.PREPARING || progress == null) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
