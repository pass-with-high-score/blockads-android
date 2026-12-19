package app.pwhs.blockads.ui.home.component

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.rounded.ArrowCircleUp
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.theme.BlockadsTheme
import app.pwhs.blockads.ui.update.findActivity
import app.pwhs.blockads.update.AppUpdateController
import app.pwhs.blockads.update.UpdateInfo
import app.pwhs.blockads.update.UpdateState
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun HomeUpdateFloatingSlot(
    visible: Boolean,
    updateController: AppUpdateController,
    updateState: UpdateState,
    onNavigateToUpdates: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        modifier = modifier,
    ) {
        HomeUpdateFloatingBar(
            state = updateState,
            onGoToUpdates = onNavigateToUpdates,
            onInstall = {
                when (updateState) {
                    is UpdateState.PlayReadyToInstall -> updateController.completeUpdate()
                    is UpdateState.Downloaded -> {
                        val activity = context.findActivity() ?: return@HomeUpdateFloatingBar
                        scope.launch { updateController.startUpdate(activity) }
                    }
                    else -> onNavigateToUpdates()
                }
            },
            onDismiss = { updateController.dismissBanner() },
        )
    }
}

@Composable
fun HomeUpdateFloatingBar(
    state: UpdateState,
    onGoToUpdates: () -> Unit,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDownloading = state is UpdateState.Downloading
    val isReady = state is UpdateState.Downloaded || state is UpdateState.PlayReadyToInstall
    val title = when (state) {
        is UpdateState.Available -> stringResource(R.string.updates_version_available, state.info.versionName)
        is UpdateState.Downloading -> {
            val pct = (state.progress * 100f).roundToInt().coerceIn(0, 100)
            stringResource(R.string.updates_downloading_bar, pct)
        }
        is UpdateState.Downloaded -> {
            val name = state.info?.versionName
            if (!name.isNullOrBlank()) stringResource(R.string.updates_ready_to_install_version, name)
            else stringResource(R.string.updates_ready_to_install)
        }
        is UpdateState.PlayReadyToInstall -> stringResource(R.string.updates_ready_to_install)
        else -> return
    }
    val contentIcon = when {
        isDownloading -> Icons.Rounded.Download
        isReady -> Icons.Rounded.InstallMobile
        else -> Icons.Rounded.ArrowCircleUp
    }
    val actionRes = if (isReady) R.string.update_action_install else R.string.https_settings_update_action

    Card(
        onClick = onGoToUpdates,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowCircleUp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = stringResource(R.string.updates_title),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(26.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.vpn_revoked_action_dismiss),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = contentIcon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (state is UpdateState.Downloading) {
                        Spacer(modifier = Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { state.progress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp)),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                        )
                    } else {
                        Text(
                            text = stringResource(
                                if (isReady) R.string.update_notification_tap_to_install
                                else R.string.update_available_default_notes
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (isReady) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (!isDownloading) {
                    Spacer(modifier = Modifier.width(8.dp))
                    FilledTonalButton(
                        onClick = { if (isReady) onInstall() else onGoToUpdates() },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Text(
                            text = stringResource(actionRes),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Preview(uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun HomeUpdateFloatingBarPreview() {
    BlockadsTheme {
        HomeUpdateFloatingBar(
            state = UpdateState.Available(
                UpdateInfo(
                    versionName = "v7.3.0-beta.5",
                    tagName = "beta-7.3.0-5",
                    changelog = "Improvements",
                    downloadUrl = "",
                    assetName = "app.apk",
                    assetSizeBytes = 0L,
                    publishedAtMillis = 0L,
                )
            ),
            onGoToUpdates = {},
            onInstall = {},
            onDismiss = {},
            modifier = Modifier.padding(16.dp),
        )
    }
}
