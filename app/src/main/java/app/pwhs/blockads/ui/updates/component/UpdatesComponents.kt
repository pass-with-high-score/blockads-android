package app.pwhs.blockads.ui.updates.component

import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.updates.ComponentStatus
import app.pwhs.blockads.ui.updates.ComponentUpdateStatus
import app.pwhs.blockads.update.UpdateInfo
import app.pwhs.blockads.update.UpdateState
import kotlin.math.roundToInt

private val StatusAmber = Color(0xFFD97706)
private val StatusGreen = Color(0xFF16A34A)

@Composable
fun AppUpdateStatusRow(
    currentVersion: String,
    supportsInAppUpdate: Boolean,
    updateState: UpdateState,
    onOpenChangelog: (UpdateInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    val updateInfo = when (updateState) {
        is UpdateState.Available -> updateState.info
        is UpdateState.Downloaded -> updateState.info
        else -> null
    }
    val hasUpdate = updateState is UpdateState.Available ||
        updateState is UpdateState.Downloaded ||
        updateState is UpdateState.PlayReadyToInstall ||
        updateState is UpdateState.Downloading

    val subtitle = when (updateState) {
        is UpdateState.Checking -> stringResource(R.string.update_checking)
        is UpdateState.Available -> stringResource(R.string.updates_version_available, updateState.info.versionName)
        is UpdateState.Downloading -> {
            val pct = (updateState.progress * 100f).roundToInt().coerceIn(0, 100)
            stringResource(R.string.update_downloading, pct)
        }
        is UpdateState.Downloaded -> {
            val name = updateState.info?.versionName
            if (!name.isNullOrBlank()) stringResource(R.string.updates_ready_to_install_version, name)
            else stringResource(R.string.updates_ready_to_install)
        }
        is UpdateState.PlayReadyToInstall -> stringResource(R.string.updates_ready_to_install)
        is UpdateState.UpToDate -> stringResource(R.string.updates_status_up_to_date)
        is UpdateState.Error -> updateState.message
        is UpdateState.Idle -> if (supportsInAppUpdate) {
            stringResource(R.string.updates_status_up_to_date)
        } else {
            stringResource(R.string.updates_fdroid_managed)
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(26.dp),
            contentAlignment = Alignment.Center,
        ) {
            when {
                updateState is UpdateState.Checking -> CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                )
                updateState is UpdateState.Error -> Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(24.dp),
                )
                hasUpdate -> Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = StatusAmber,
                    modifier = Modifier.size(24.dp),
                )
                else -> Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    tint = StatusGreen,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "BlockAds v$currentVersion",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = if (updateState is UpdateState.Error) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (updateInfo != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.updates_whats_new),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { onOpenChangelog(updateInfo) },
                )
            }
        }
    }
}

@Composable
fun ComponentUpdateRow(
    title: String,
    componentStatus: ComponentStatus,
    idleSubtitle: String,
    modifier: Modifier = Modifier,
) {
    val subtitle = when (componentStatus.status) {
        ComponentUpdateStatus.CHECKING -> stringResource(R.string.update_checking)
        ComponentUpdateStatus.UPDATED -> stringResource(R.string.updates_status_updated)
        ComponentUpdateStatus.UP_TO_DATE -> stringResource(R.string.updates_status_up_to_date)
        ComponentUpdateStatus.NOT_INSTALLED -> stringResource(R.string.updates_status_not_installed)
        ComponentUpdateStatus.FAILED -> componentStatus.detail ?: stringResource(R.string.updates_status_failed)
        ComponentUpdateStatus.IDLE -> idleSubtitle
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(26.dp),
            contentAlignment = Alignment.Center,
        ) {
            when (componentStatus.status) {
                ComponentUpdateStatus.CHECKING -> CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                )
                ComponentUpdateStatus.FAILED -> Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(22.dp),
                )
                ComponentUpdateStatus.NOT_INSTALLED -> Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
                else -> Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    tint = StatusGreen,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = if (componentStatus.status == ComponentUpdateStatus.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
fun FloatingDownloadProgressBar(
    state: UpdateState.Downloading,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val percent = (state.progress * 100f).roundToInt().coerceIn(0, 100)
    val sizeText = if (state.downloadedBytes > 0L) {
        if (state.totalBytes > 0L) {
            "${Formatter.formatShortFileSize(context, state.downloadedBytes)} / ${
                Formatter.formatShortFileSize(context, state.totalBytes)
            }"
        } else {
            Formatter.formatShortFileSize(context, state.downloadedBytes)
        }
    } else null

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.updates_downloading_bar, percent),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (sizeText != null) {
                        Text(
                            text = sizeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = onCancel) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.cancel),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { state.progress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 10.dp)
                    .height(4.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
            )
        }
    }
}
