package app.pwhs.blockads.ui.logs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FilterAltOff
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pwhs.blockads.R
import app.pwhs.blockads.data.entities.DnsLogEntry
import app.pwhs.blockads.ui.component.LocalFloatingBottomBarPadding
import app.pwhs.blockads.ui.component.UndoSnackbarHost
import app.pwhs.blockads.ui.component.rememberIsExpandedLayout
import app.pwhs.blockads.ui.event.UiEventEffect
import app.pwhs.blockads.ui.logs.component.AppFilterBottomSheet
import app.pwhs.blockads.ui.logs.component.DomainDetailBottomSheet
import app.pwhs.blockads.ui.logs.component.DomainDetailContent
import app.pwhs.blockads.ui.logs.component.LogFilterBottomSheet
import app.pwhs.blockads.ui.logs.component.LogFilterControlBar
import app.pwhs.blockads.ui.logs.component.LogSearchBar
import app.pwhs.blockads.ui.logs.component.LogTopBar
import app.pwhs.blockads.ui.logs.component.LogsFeedList
import app.pwhs.blockads.ui.logs.data.LogFilterStatus
import app.pwhs.blockads.ui.logs.data.LogGrouping
import app.pwhs.blockads.ui.logs.data.TimeRange
import app.pwhs.blockads.ui.logs.dialog.ConfirmClearLogDialog
import app.pwhs.blockads.ui.logs.dialog.LogRetentionDialog
import app.pwhs.blockads.ui.theme.SecurityOrange
import app.pwhs.blockads.ui.theme.TextSecondary
import app.pwhs.blockads.utils.toDisplayInfo
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogsScreen(
    modifier: Modifier = Modifier,
    initialFilterStatus: LogFilterStatus = LogFilterStatus.ALL,
    initialSearchQuery: String = "",
    viewModel: LogViewModel = koinViewModel(),
    canNavigateBack: Boolean = true,
    onNavigateBack: () -> Unit = { },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var isSearchVisible by remember { mutableStateOf(initialSearchQuery.isNotEmpty()) }
    var showFilterSheet by remember { mutableStateOf(false) }
    var showAppFilterSheet by remember { mutableStateOf(false) }
    var selectedEntry by remember { mutableStateOf<DnsLogEntry?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showRetentionDialog by remember { mutableStateOf(false) }

    val appSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val resource = LocalResources.current
    val unknownLabel = stringResource(R.string.log_unknown_app)

    UiEventEffect(viewModel.events)

    BackHandler(enabled = uiState.selectionMode) {
        viewModel.onIntent(LogsUiIntent.ClearSelection)
    }

    BackHandler(enabled = isSearchVisible && !uiState.selectionMode) {
        isSearchVisible = false
        viewModel.onIntent(LogsUiIntent.SetSearchQuery(""))
    }

    LaunchedEffect(viewModel) {
        viewModel.undoEvents.collect { event ->
            snackbarHostState.currentSnackbarData?.dismiss()
            val undoLastLabel = resource.getString(R.string.action_undo_last)
            val result = snackbarHostState.showSnackbar(
                message = undoLastLabel,
                actionLabel = undoLastLabel,
                withDismissAction = false,
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                when (event) {
                    is LogUndoEvent.Whitelisted ->
                        viewModel.onIntent(LogsUiIntent.UndoWhitelist(event.domain))
                    is LogUndoEvent.Blocked ->
                        viewModel.onIntent(LogsUiIntent.UndoBlock(event.domain))
                }
            }
        }
    }

    LaunchedEffect(initialFilterStatus) {
        if (initialFilterStatus != LogFilterStatus.ALL) {
            viewModel.onIntent(LogsUiIntent.SetFilterStatus(initialFilterStatus))
        }
    }

    LaunchedEffect(initialSearchQuery) {
        if (initialSearchQuery.isNotEmpty()) {
            viewModel.onIntent(LogsUiIntent.SetSearchQuery(initialSearchQuery))
            isSearchVisible = true
        }
    }

    val copyAddressToClipboard: (DnsLogEntry) -> Unit = { entry ->
        val raw = entry.toDisplayInfo(unknownLabel).rawAddress
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("domain", raw))
        Toast.makeText(context, resource.getString(R.string.domain_copied), Toast.LENGTH_SHORT).show()
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { UndoSnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (!uiState.selectionMode) {
                FloatingActionButton(
                    modifier = Modifier.padding(bottom = LocalFloatingBottomBarPadding.current),
                    onClick = { showFilterSheet = true },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ) {
                    BadgedBox(
                        badge = {
                            if (uiState.activeSheetFilterCount > 0) {
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ) {
                                    Text("${uiState.activeSheetFilterCount}")
                                }
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = stringResource(R.string.nav_filter)
                        )
                    }
                }
            }
        },
        topBar = {
            LogTopBar(
                selectionMode = uiState.selectionMode,
                selectedCount = uiState.selectedIds.size,
                isSearchVisible = isSearchVisible,
                recordDnsLogs = uiState.recordDnsLogs,
                onNavigateBack = {
                    if (uiState.selectionMode) viewModel.onIntent(LogsUiIntent.ClearSelection)
                    else onNavigateBack()
                },
                onToggleSearch = {
                    if (isSearchVisible) {
                        isSearchVisible = false
                        viewModel.onIntent(LogsUiIntent.SetSearchQuery(""))
                    } else {
                        isSearchVisible = true
                    }
                },
                onToggleRecordDnsLogs = {
                    viewModel.onIntent(LogsUiIntent.SetRecordDnsLogs(!uiState.recordDnsLogs))
                },
                onExportLogs = { viewModel.onIntent(LogsUiIntent.ExportLogs) },
                onClearLogs = { showClearConfirm = true },
                onSelectAll = { viewModel.onIntent(LogsUiIntent.SelectAllVisible) },
                onBulkWhitelist = { viewModel.onIntent(LogsUiIntent.BulkWhitelistSelected) },
                onBulkBlock = { viewModel.onIntent(LogsUiIntent.BulkBlockSelected) },
                logRetentionDays = uiState.logRetentionDays,
                onOpenRetentionSettings = { showRetentionDialog = true },
                showWebsiteIcons = uiState.showLogFavicons,
                onToggleWebsiteIcons = {
                    viewModel.onIntent(LogsUiIntent.SetShowLogFavicons(!uiState.showLogFavicons))
                },
                showBackButton = canNavigateBack
            )
        }
    ) { innerPadding ->
        val logsListPane: @Composable (Modifier) -> Unit = { listModifier ->
            Column(modifier = listModifier) {
                LogSearchBar(
                    query = uiState.searchQuery,
                    onQueryChange = { viewModel.onIntent(LogsUiIntent.SetSearchQuery(it)) },
                    visible = isSearchVisible
                )

                AnimatedVisibility(visible = !uiState.recordDnsLogs, enter = fadeIn(), exit = fadeOut()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SecurityOrange.copy(alpha = 0.12f))
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.PauseCircle, null, tint = SecurityOrange, modifier = Modifier.size(18.dp))
                            Text(
                                text = stringResource(R.string.log_recording_paused_notice),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        TextButton(onClick = { viewModel.onIntent(LogsUiIntent.SetRecordDnsLogs(true)) }) {
                            Text(
                                text = stringResource(R.string.log_resume_recording),
                                style = MaterialTheme.typography.labelMedium,
                                color = SecurityOrange
                            )
                        }
                    }
                }

                LogFilterControlBar(
                    filterStatus = uiState.filterStatus,
                    onFilterStatusChange = { viewModel.onIntent(LogsUiIntent.SetFilterStatus(it)) },
                    timeRange = uiState.timeRange,
                    onClearTimeRange = { viewModel.onIntent(LogsUiIntent.SetTimeRange(TimeRange.ALL)) },
                    appFilters = uiState.appFilters,
                    appPackages = uiState.appPackages,
                    onOpenAppFilter = { showAppFilterSheet = true },
                    onRemoveAppFilter = { viewModel.onIntent(LogsUiIntent.ToggleAppFilter(it)) },
                    grouping = uiState.grouping,
                    onClearGrouping = { viewModel.onIntent(LogsUiIntent.SetGrouping(LogGrouping.NONE)) },
                    queryTypeFilter = uiState.queryTypeFilter,
                    onClearQueryTypeFilter = { viewModel.onIntent(LogsUiIntent.SetQueryTypeFilter("")) },
                    selectedBlockSources = uiState.selectedBlockSources,
                    onToggleBlockSource = { viewModel.onIntent(LogsUiIntent.ToggleBlockSource(it)) },
                    onClearAllSubFilters = {
                        isSearchVisible = false
                        viewModel.onIntent(LogsUiIntent.ClearSubFilters)
                        viewModel.onIntent(LogsUiIntent.SetGrouping(LogGrouping.NONE))
                    }
                )

                if (uiState.logs.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Default.FilterList,
                                contentDescription = null,
                                modifier = Modifier.size(60.dp),
                                tint = TextSecondary.copy(alpha = 0.5f)
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = stringResource(
                                    if (uiState.hasAnyActiveFilter) R.string.log_no_matching_results
                                    else R.string.logs_empty
                                ),
                                style = MaterialTheme.typography.bodyLarge,
                                color = TextSecondary,
                                textAlign = TextAlign.Center
                            )
                            if (uiState.hasAnyActiveFilter) {
                                Spacer(modifier = Modifier.height(14.dp))
                                FilledTonalButton(
                                    onClick = {
                                        isSearchVisible = false
                                        viewModel.onIntent(LogsUiIntent.ResetAllFilters)
                                        viewModel.onIntent(LogsUiIntent.SetGrouping(LogGrouping.NONE))
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.FilterAltOff,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(text = stringResource(R.string.log_reset_filters))
                                }
                            }
                        }
                    }
                } else {
                    LogsFeedList(
                        logs = uiState.logs,
                        grouping = uiState.grouping,
                        filterSignature = listOf(
                            uiState.filterStatus,
                            uiState.timeRange,
                            uiState.appFilters,
                            uiState.queryTypeFilter,
                            uiState.searchQuery,
                            uiState.selectedBlockSources
                        ),
                        whitelistedDomains = uiState.whitelistedDomains,
                        customBlockedDomains = uiState.customBlockedDomains,
                        selectionMode = uiState.selectionMode,
                        selectedIds = uiState.selectedIds,
                        filterNames = uiState.filterNames,
                        showWebsiteIcons = uiState.showLogFavicons,
                        onSelectEntry = { selectedEntry = it },
                        onToggleSelection = { viewModel.onIntent(LogsUiIntent.ToggleSelection(it)) },
                        onToggleSelectionIds = { viewModel.onIntent(LogsUiIntent.ToggleSelectionIds(it)) }
                    )
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val isListDetail = rememberIsExpandedLayout(maxWidth)

            if (isListDetail) {
                val activeEntry = selectedEntry
                    ?.takeIf { e -> uiState.logs.any { it.id == e.id } }
                    ?: uiState.logs.firstOrNull()

                Row(modifier = Modifier.fillMaxSize()) {
                    logsListPane(Modifier.weight(0.54f).fillMaxHeight())
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    Box(modifier = Modifier.weight(0.46f).fillMaxHeight()) {
                        if (activeEntry != null) {
                            DomainDetailContent(
                                entry = activeEntry,
                                isWhitelisted = uiState.whitelistedDomains.contains(activeEntry.domain.lowercase()),
                                filterNames = uiState.filterNames,
                                showWebsiteIcons = uiState.showLogFavicons,
                                onAddToWhiteList = { viewModel.onIntent(LogsUiIntent.AddToWhitelist(activeEntry.domain)) },
                                onCopyDomain = { copyAddressToClipboard(activeEntry) },
                                onAddToCustomBlockRules = { viewModel.onIntent(LogsUiIntent.AddToCustomBlockRules(activeEntry.domain)) },
                                onAddWildcardWhitelist = { viewModel.onIntent(LogsUiIntent.AddWildcardWhitelist(activeEntry.domain)) },
                                viewModel = viewModel,
                                modifier = Modifier.fillMaxSize().padding(vertical = 12.dp)
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.logs_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                    }
                }
            } else {
                logsListPane(Modifier.fillMaxSize())

                selectedEntry?.let { entry ->
                    DomainDetailBottomSheet(
                        entry = entry,
                        isWhitelisted = uiState.whitelistedDomains.contains(entry.domain.lowercase()),
                        filterNames = uiState.filterNames,
                        showWebsiteIcons = uiState.showLogFavicons,
                        onDismiss = { selectedEntry = null },
                        onAddToWhiteList = {
                            viewModel.onIntent(LogsUiIntent.AddToWhitelist(entry.domain))
                            selectedEntry = null
                        },
                        onCopyDomain = {
                            copyAddressToClipboard(entry)
                            selectedEntry = null
                        },
                        onAddToCustomBlockRules = {
                            viewModel.onIntent(LogsUiIntent.AddToCustomBlockRules(entry.domain))
                            selectedEntry = null
                        },
                        onAddWildcardWhitelist = {
                            viewModel.onIntent(LogsUiIntent.AddWildcardWhitelist(entry.domain))
                            selectedEntry = null
                        },
                        viewModel = viewModel
                    )
                }
            }
        }
    }

    if (showFilterSheet) {
        LogFilterBottomSheet(
            filterStatus = uiState.filterStatus,
            timeRange = uiState.timeRange,
            onTimeRangeChange = { viewModel.onIntent(LogsUiIntent.SetTimeRange(it)) },
            appFilters = uiState.appFilters,
            appPackages = uiState.appPackages,
            onOpenAppFilter = { showAppFilterSheet = true },
            onClearAppFilter = { viewModel.onIntent(LogsUiIntent.SetAppFilters(emptySet())) },
            grouping = uiState.grouping,
            onGroupingChange = { viewModel.onIntent(LogsUiIntent.SetGrouping(it)) },
            queryTypeFilter = uiState.queryTypeFilter,
            onQueryTypeChange = { viewModel.onIntent(LogsUiIntent.SetQueryTypeFilter(it)) },
            selectedBlockSources = uiState.selectedBlockSources,
            blockSourceCounts = uiState.blockSourceCounts,
            onToggleBlockSource = { viewModel.onIntent(LogsUiIntent.ToggleBlockSource(it)) },
            onResetBlockSources = { viewModel.onIntent(LogsUiIntent.ResetBlockSources) },
            hasActiveFilters = uiState.activeSheetFilterCount > 0,
            onResetFilters = {
                isSearchVisible = false
                viewModel.onIntent(LogsUiIntent.ClearSubFilters)
                viewModel.onIntent(LogsUiIntent.SetGrouping(LogGrouping.NONE))
            },
            onDismiss = { showFilterSheet = false }
        )
    }

    if (showAppFilterSheet) {
        AppFilterBottomSheet(
            sheetState = appSheetState,
            appNames = uiState.appNames,
            selectedApps = uiState.appFilters,
            appQueryCounts = uiState.appQueryCounts,
            allAppPackages = uiState.appPackages,
            onToggleApp = { viewModel.onIntent(LogsUiIntent.ToggleAppFilter(it)) },
            onClearApps = { viewModel.onIntent(LogsUiIntent.SetAppFilters(emptySet())) },
            onDismiss = { showAppFilterSheet = false }
        )
    }

    if (showClearConfirm) {
        ConfirmClearLogDialog(
            onClear = {
                viewModel.onIntent(LogsUiIntent.ClearLogs)
                showClearConfirm = false
            },
            onDismiss = { showClearConfirm = false }
        )
    }

    if (showRetentionDialog) {
        LogRetentionDialog(
            selectedDays = uiState.logRetentionDays,
            onSelectDays = { viewModel.onIntent(LogsUiIntent.SetLogRetentionDays(it)) },
            onDismiss = { showRetentionDialog = false }
        )
    }
}
