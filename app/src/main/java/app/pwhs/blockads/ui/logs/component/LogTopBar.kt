package app.pwhs.blockads.ui.logs.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoDelete
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.theme.DangerRed
import app.pwhs.blockads.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogTopBar(
    selectionMode: Boolean,
    selectedCount: Int,
    isSearchVisible: Boolean,
    recordDnsLogs: Boolean,
    onNavigateBack: () -> Unit,
    onToggleSearch: () -> Unit,
    onToggleRecordDnsLogs: () -> Unit,
    onExportLogs: () -> Unit,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier,
    onSelectAll: () -> Unit = {},
    onBulkWhitelist: () -> Unit = {},
    onBulkBlock: () -> Unit = {},
    logRetentionDays: Int = 0,
    onOpenRetentionSettings: () -> Unit = {},
    showWebsiteIcons: Boolean = false,
    onToggleWebsiteIcons: () -> Unit = {},
    showBackButton: Boolean = true,
) {
    var showOverflowMenu by remember { mutableStateOf(false) }

    TopAppBar(
        modifier = modifier,
        navigationIcon = {
            if (selectionMode || showBackButton) {
                IconButton(onClick = onNavigateBack) {
                    Icon(
                        imageVector = if (selectionMode) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.accessibility_navigate_back)
                    )
                }
            }
        },
        title = {
            AnimatedContent(
                targetState = selectionMode,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "top_bar_title"
            ) { isSelecting ->
                Text(
                    text = if (isSelecting) {
                        stringResource(R.string.log_bulk_selected, selectedCount)
                    } else {
                        stringResource(R.string.nav_logs)
                    },
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleLarge
                )
            }
        },
        actions = {
            if (selectionMode) {
                IconButton(onClick = onSelectAll) {
                    Icon(
                        imageVector = Icons.Default.SelectAll,
                        contentDescription = stringResource(R.string.backup_select_all),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onBulkWhitelist, enabled = selectedCount > 0) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = stringResource(R.string.log_action_whitelist),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                IconButton(onClick = onBulkBlock, enabled = selectedCount > 0) {
                    Icon(
                        imageVector = Icons.Default.Block,
                        contentDescription = stringResource(R.string.log_action_block),
                        tint = DangerRed
                    )
                }
                IconButton(onClick = onExportLogs, enabled = selectedCount > 0) {
                    Icon(
                        imageVector = Icons.Default.UploadFile,
                        contentDescription = stringResource(R.string.log_action_export),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                // Search toggle
                IconButton(onClick = onToggleSearch) {
                    Icon(
                        imageVector = if (isSearchVisible) Icons.Default.Close else Icons.Default.Search,
                        contentDescription = stringResource(R.string.log_search_hint),
                        tint = if (isSearchVisible) MaterialTheme.colorScheme.primary else TextSecondary
                    )
                }

                // Pause/Resume recording logs toggle
                IconButton(onClick = onToggleRecordDnsLogs) {
                    Icon(
                        imageVector = if (recordDnsLogs) Icons.Default.PauseCircle else Icons.Default.PlayCircle,
                        contentDescription = stringResource(
                            if (recordDnsLogs) R.string.log_pause_recording else R.string.log_resume_recording
                        ),
                        tint = if (recordDnsLogs) MaterialTheme.colorScheme.onSurfaceVariant else DangerRed
                    )
                }

                // Overflow menu for secondary log actions
                Box {
                    IconButton(onClick = { showOverflowMenu = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = null,
                            tint = TextSecondary
                        )
                    }
                    DropdownMenu(
                        containerColor = MaterialTheme.colorScheme.background,
                        expanded = showOverflowMenu,
                        onDismissRequest = { showOverflowMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.log_show_website_icons)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Public,
                                    contentDescription = null,
                                    tint = if (showWebsiteIcons) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            },
                            trailingIcon = if (showWebsiteIcons) {
                                {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            } else null,
                            onClick = {
                                showOverflowMenu = false
                                onToggleWebsiteIcons()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.log_action_export)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.UploadFile,
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                showOverflowMenu = false
                                onExportLogs()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.log_retention_title)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.AutoDelete,
                                    contentDescription = null,
                                    tint = if (logRetentionDays > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            onClick = {
                                showOverflowMenu = false
                                onOpenRetentionSettings()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(R.string.log_action_clear),
                                    color = DangerRed
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.DeleteSweep,
                                    contentDescription = null,
                                    tint = DangerRed
                                )
                            },
                            onClick = {
                                showOverflowMenu = false
                                onClearLogs()
                            }
                        )
                    }
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background
        )
    )
}
