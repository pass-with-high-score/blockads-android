package app.pwhs.blockads.ui.logs.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.component.LocalFloatingBottomBarPadding
import app.pwhs.blockads.ui.component.LocalTabReselectTrigger
import app.pwhs.blockads.data.entities.DnsLogEntry
import app.pwhs.blockads.ui.logs.data.LogGroup
import app.pwhs.blockads.ui.logs.data.LogGrouping
import app.pwhs.blockads.ui.logs.data.groupLogs
import app.pwhs.blockads.utils.formatTimestamp
import kotlinx.coroutines.launch

private data class CollapsedLogRow(
    val representative: DnsLogEntry,
    val ids: List<Long>,
) {
    val repeatCount: Int get() = ids.size
}

private fun collapseConsecutiveDuplicates(logs: List<DnsLogEntry>): List<CollapsedLogRow> {
    if (logs.isEmpty()) return emptyList()
    val result = ArrayList<CollapsedLogRow>(logs.size)
    var currentHead = logs[0]
    var currentIds = mutableListOf(currentHead.id)

    for (i in 1 until logs.size) {
        val next = logs[i]
        val isSameBurst = next.isBlocked == currentHead.isBlocked &&
            next.domain.equals(currentHead.domain, ignoreCase = true) &&
            next.packageName == currentHead.packageName &&
            next.appName == currentHead.appName &&
            next.queryType == currentHead.queryType &&
            next.blockedBy == currentHead.blockedBy
        if (isSameBurst) {
            currentIds.add(next.id)
        } else {
            result.add(CollapsedLogRow(currentHead, currentIds))
            currentHead = next
            currentIds = mutableListOf(next.id)
        }
    }
    result.add(CollapsedLogRow(currentHead, currentIds))
    return result
}

private sealed interface GroupedFeedRow {
    val key: String
    val timestamp: Long

    data class Header(val group: LogGroup, val isExpanded: Boolean) : GroupedFeedRow {
        override val key: String get() = "header:${group.key}"
        override val timestamp: Long get() = group.latestTimestamp
    }

    data class Entry(val groupKey: String, val entry: DnsLogEntry) : GroupedFeedRow {
        override val key: String get() = "entry:$groupKey:${entry.id}"
        override val timestamp: Long get() = entry.timestamp
    }
}

@Composable
fun LogsFeedList(
    logs: List<DnsLogEntry>,
    grouping: LogGrouping,
    filterSignature: Any,
    whitelistedDomains: Set<String>,
    customBlockedDomains: Set<String> = emptySet(),
    selectionMode: Boolean,
    selectedIds: Set<Long>,
    filterNames: Map<String, String>,
    showWebsiteIcons: Boolean = false,
    onSelectEntry: (DnsLogEntry) -> Unit,
    onToggleSelection: (Long) -> Unit,
    onToggleSelectionIds: (List<Long>) -> Unit = { ids -> ids.forEach(onToggleSelection) },
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val unknownAppLabel = stringResource(R.string.log_unknown_app)
    val reselectTrigger = LocalTabReselectTrigger.current

    LaunchedEffect(reselectTrigger) {
        if (reselectTrigger > 0) {
            if (listState.firstVisibleItemIndex > 10) {
                listState.scrollToItem(8)
            }
            listState.animateScrollToItem(0)
        }
    }

    val isAtTop by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 24
        }
    }

    // Freeze live list updates while the user scrolls through older logs to prevent jumpiness.
    var frozenLogs by remember { mutableStateOf<List<DnsLogEntry>?>(null) }
    var expandedGroups by remember(grouping) { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(filterSignature, grouping) {
        frozenLogs = null
        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
            listState.scrollToItem(0)
        }
    }

    LaunchedEffect(isAtTop, logs) {
        if (isAtTop || logs.isEmpty()) {
            frozenLogs = null
        } else if (frozenLogs == null) {
            frozenLogs = logs
        }
    }

    val displayedLogs = frozenLogs ?: logs
    val pendingNewCount = remember(logs, frozenLogs) {
        val snapshot = frozenLogs ?: return@remember 0
        val topId = snapshot.firstOrNull()?.id ?: return@remember logs.size
        logs.count { it.id > topId }
    }

    val collapsedTimelineRows = remember(displayedLogs, grouping) {
        if (grouping == LogGrouping.NONE) collapseConsecutiveDuplicates(displayedLogs)
        else emptyList()
    }

    val groupedLogs = remember(displayedLogs, grouping, unknownAppLabel) {
        if (grouping == LogGrouping.NONE) emptyList()
        else groupLogs(displayedLogs, grouping, unknownAppLabel)
    }

    val flatGroupedRows = remember(groupedLogs, expandedGroups, grouping) {
        if (grouping == LogGrouping.NONE) emptyList()
        else buildList {
            groupedLogs.forEach { group ->
                val isExpanded = group.key in expandedGroups
                add(GroupedFeedRow.Header(group, isExpanded))
                if (isExpanded) {
                    group.entries.forEach { entry ->
                        add(GroupedFeedRow.Entry(group.key, entry))
                    }
                }
            }
        }
    }

    val scrollTimeHint by remember(collapsedTimelineRows, flatGroupedRows, grouping) {
        derivedStateOf {
            if (!listState.isScrollInProgress) return@derivedStateOf null
            val idx = (listState.firstVisibleItemIndex - 1).coerceAtLeast(0)
            val ts = if (grouping == LogGrouping.NONE) {
                collapsedTimelineRows.getOrNull(idx)?.representative?.timestamp
            } else {
                flatGroupedRows.getOrNull(idx)?.timestamp
            }
            ts?.let { formatTimestamp(it) }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            item(key = "header_spacer") { Spacer(modifier = Modifier.height(4.dp)) }

            if (grouping == LogGrouping.NONE) {
                items(
                    items = collapsedTimelineRows,
                    key = { it.representative.id },
                    contentType = { "log_entry" }
                ) { row ->
                    val entry = row.representative
                    val isRowSelected = row.ids.all { it in selectedIds }
                    LogEntryItem(
                        entry = entry,
                        repeatCount = row.repeatCount,
                        showWebsiteIcons = showWebsiteIcons,
                        isWhitelisted = whitelistedDomains.contains(entry.domain.lowercase()),
                        isCustomBlocked = customBlockedDomains.contains(entry.domain.lowercase()),
                        isSelectionMode = selectionMode,
                        isSelected = isRowSelected,
                        filterNames = filterNames,
                        onTap = { onSelectEntry(entry) },
                        onLongPress = { onToggleSelectionIds(row.ids) },
                        onToggleSelection = { onToggleSelectionIds(row.ids) }
                    )
                }
            } else {
                items(
                    items = flatGroupedRows,
                    key = { "${grouping.name}:${it.key}" },
                    contentType = { row ->
                        when (row) {
                            is GroupedFeedRow.Header -> "group_header"
                            is GroupedFeedRow.Entry -> "group_entry"
                        }
                    }
                ) { row ->
                    when (row) {
                        is GroupedFeedRow.Header -> LogGroupCard(
                            group = row.group,
                            grouping = grouping,
                            isExpanded = row.isExpanded,
                            showWebsiteIcons = showWebsiteIcons,
                            onToggleExpand = {
                                expandedGroups = if (row.isExpanded) {
                                    expandedGroups - row.group.key
                                } else {
                                    expandedGroups + row.group.key
                                }
                            },
                            modifier = Modifier.animateItem()
                        )
                        is GroupedFeedRow.Entry -> LogEntryItem(
                            entry = row.entry,
                            modifier = Modifier
                                .padding(start = 12.dp)
                                .animateItem(),
                            showWebsiteIcons = showWebsiteIcons,
                            isWhitelisted = whitelistedDomains.contains(row.entry.domain.lowercase()),
                            isCustomBlocked = customBlockedDomains.contains(row.entry.domain.lowercase()),
                            isSelectionMode = selectionMode,
                            isSelected = selectedIds.contains(row.entry.id),
                            filterNames = filterNames,
                            onTap = { onSelectEntry(row.entry) },
                            onLongPress = { onToggleSelection(row.entry.id) },
                            onToggleSelection = { onToggleSelection(row.entry.id) }
                        )
                    }
                }
            }

            item(key = "footer_spacer") {
                Spacer(modifier = Modifier.height(84.dp + LocalFloatingBottomBarPadding.current))
            }
        }

        AnimatedVisibility(
            visible = !isAtTop,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 10.dp)
        ) {
            Surface(
                onClick = {
                    coroutineScope.launch {
                        // Teleport near the top first so LazyColumn doesn't compose dozens of intermediate cards
                        if (listState.firstVisibleItemIndex > 10) {
                            listState.scrollToItem(8)
                        }
                        listState.animateScrollToItem(0)
                        frozenLogs = null
                    }
                },
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shadowElevation = 4.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ArrowUpward,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (pendingNewCount > 0) {
                            stringResource(R.string.log_jump_to_latest_count, pendingNewCount)
                        } else {
                            stringResource(R.string.log_jump_to_latest)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = scrollTimeHint != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 10.dp, end = 22.dp)
        ) {
            scrollTimeHint?.let { hint ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.88f),
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    shadowElevation = 2.dp
                ) {
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}
