package app.pwhs.blockads.ui.updates

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.update.UpdateChannelDialog
import app.pwhs.blockads.ui.update.findActivity
import app.pwhs.blockads.ui.updates.component.AppUpdateStatusRow
import app.pwhs.blockads.ui.updates.component.ComponentUpdateRow
import app.pwhs.blockads.ui.updates.component.FloatingDownloadProgressBar
import app.pwhs.blockads.ui.updates.component.UpdateChangelogSheet
import app.pwhs.blockads.update.UpdateInfo
import app.pwhs.blockads.update.UpdateState
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdatesScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: UpdatesViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showOverflowMenu by remember { mutableStateOf(false) }

    val appState = uiState.appUpdateState
    val canTriggerAppUpdate = appState is UpdateState.Available ||
        appState is UpdateState.Downloaded ||
        appState is UpdateState.PlayReadyToInstall
    val canSkipUpdate = appState is UpdateState.Available && !appState.info.isImmediate ||
        appState is UpdateState.Downloaded
    val isDownloading = appState is UpdateState.Downloading

    val changelogInfo: UpdateInfo? = when (appState) {
        is UpdateState.Available -> appState.info
        is UpdateState.Downloaded -> appState.info
        else -> null
    }

    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.accessibility_navigate_back),
                        )
                    }
                },
                actions = {
                    if (uiState.supportsChannelSelection || canSkipUpdate) {
                        Box {
                            IconButton(onClick = { showOverflowMenu = true }) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = null,
                                )
                            }
                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false },
                            ) {
                                if (uiState.supportsChannelSelection) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.update_channel_title)) },
                                        onClick = {
                                            showOverflowMenu = false
                                            viewModel.onIntent(UpdatesUiIntent.SetShowChannelDialog(true))
                                        },
                                    )
                                }
                                if (canSkipUpdate) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.update_action_skip)) },
                                        onClick = {
                                            showOverflowMenu = false
                                            viewModel.onIntent(UpdatesUiIntent.SkipAppUpdate)
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = stringResource(R.string.updates_title),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, bottom = 20.dp),
                    )

                    AppUpdateStatusRow(
                        currentVersion = uiState.appVersionName,
                        supportsInAppUpdate = uiState.supportsInAppUpdate,
                        updateState = appState,
                        onOpenChangelog = { viewModel.onIntent(UpdatesUiIntent.SetShowChangelog(true)) },
                    )
                    HorizontalDivider(color = dividerColor)

                    val filtersIdle = if (uiState.filtersStatus.enabledCount > 0) {
                        stringResource(R.string.updates_filters_enabled_count, uiState.filtersStatus.enabledCount)
                    } else {
                        stringResource(R.string.updates_status_up_to_date)
                    }
                    ComponentUpdateRow(
                        title = stringResource(R.string.updates_component_filters),
                        componentStatus = uiState.filtersStatus,
                        idleSubtitle = filtersIdle,
                    )
                    HorizontalDivider(color = dividerColor)

                    ComponentUpdateRow(
                        title = stringResource(R.string.updates_component_geoip),
                        componentStatus = uiState.geoIpStatus,
                        idleSubtitle = stringResource(R.string.updates_status_up_to_date),
                    )
                    HorizontalDivider(color = dividerColor)

                    val aiIdle = uiState.aiModelStatus.detail?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.updates_status_up_to_date)
                    ComponentUpdateRow(
                        title = stringResource(R.string.updates_component_ai_model),
                        componentStatus = uiState.aiModelStatus,
                        idleSubtitle = aiIdle,
                    )
                    HorizontalDivider(color = dividerColor)
                    Spacer(modifier = Modifier.height(24.dp))
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (uiState.supportsInAppUpdate && (canTriggerAppUpdate || isDownloading)) {
                        val primaryLabel = when (appState) {
                            is UpdateState.Downloaded,
                            is UpdateState.PlayReadyToInstall -> R.string.updates_install_action
                            else -> R.string.updates_update_app_action
                        }
                        Button(
                            onClick = {
                                if (appState is UpdateState.PlayReadyToInstall) {
                                    viewModel.onIntent(UpdatesUiIntent.CompletePlayUpdate)
                                } else {
                                    val activity = context.findActivity() ?: return@Button
                                    viewModel.onIntent(UpdatesUiIntent.StartAppUpdate(activity))
                                }
                            },
                            enabled = canTriggerAppUpdate && !isDownloading,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                        ) {
                            Text(
                                text = stringResource(primaryLabel),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = { viewModel.onIntent(UpdatesUiIntent.CheckAllUpdates) },
                        enabled = !uiState.isCheckingAll && !isDownloading,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                    ) {
                        Text(
                            text = stringResource(
                                if (uiState.isCheckingAll) R.string.update_checking else R.string.updates_check_action
                            ),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = appState is UpdateState.Downloading,
                enter = fadeIn() + slideInVertically { it },
                exit = fadeOut() + slideOutVertically { it },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                if (appState is UpdateState.Downloading) {
                    FloatingDownloadProgressBar(
                        state = appState,
                        onCancel = { viewModel.onIntent(UpdatesUiIntent.CancelDownload) },
                    )
                }
            }
        }
    }

    if (uiState.showChangelogSheet && changelogInfo != null) {
        UpdateChangelogSheet(
            info = changelogInfo,
            isDownloaded = appState is UpdateState.Downloaded,
            onPrimaryAction = {
                val activity = context.findActivity() ?: return@UpdateChangelogSheet
                viewModel.onIntent(UpdatesUiIntent.StartAppUpdate(activity))
            },
            onDismiss = { viewModel.onIntent(UpdatesUiIntent.SetShowChangelog(false)) },
        )
    }

    if (uiState.showChannelDialog) {
        UpdateChannelDialog(
            selectedChannel = uiState.updateChannel,
            onSelect = { viewModel.onIntent(UpdatesUiIntent.SelectChannel(it)) },
            onDismiss = { viewModel.onIntent(UpdatesUiIntent.SetShowChannelDialog(false)) },
        )
    }
}
