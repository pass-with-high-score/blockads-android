package app.pwhs.blockads.ui.logs.component

import android.graphics.drawable.Drawable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FilterAltOff
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.logs.data.BlockSource
import app.pwhs.blockads.ui.logs.data.LogFilterStatus
import app.pwhs.blockads.ui.logs.data.LogGrouping
import app.pwhs.blockads.ui.logs.data.TimeRange
import app.pwhs.blockads.ui.theme.DangerRed
import app.pwhs.blockads.ui.theme.NeonGreen
import app.pwhs.blockads.ui.theme.WhitelistAmber
import app.pwhs.blockads.utils.APP_FILTER_UNKNOWN
import com.google.accompanist.drawablepainter.rememberDrawablePainter

@Composable
fun LogFilterControlBar(
    filterStatus: LogFilterStatus,
    onFilterStatusChange: (LogFilterStatus) -> Unit,
    timeRange: TimeRange,
    onClearTimeRange: () -> Unit,
    appFilters: Set<String>,
    appPackages: Map<String, String> = emptyMap(),
    onOpenAppFilter: () -> Unit,
    onRemoveAppFilter: (String) -> Unit,
    grouping: LogGrouping = LogGrouping.NONE,
    onClearGrouping: () -> Unit = {},
    queryTypeFilter: String = "",
    onClearQueryTypeFilter: () -> Unit = {},
    selectedBlockSources: Set<BlockSource> = BlockSource.entries.toSet(),
    onToggleBlockSource: (BlockSource) -> Unit = {},
    onClearAllSubFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusTabs = listOf(
        Triple(LogFilterStatus.ALL, R.string.logs_filter_all, Icons.Default.Dns),
        Triple(LogFilterStatus.BLOCKED, R.string.logs_filter_blocked, Icons.Default.Block),
        Triple(LogFilterStatus.ALLOWED, R.string.log_status_allowed, Icons.Default.CheckCircle)
    )
    val selectedTabIndex = when (filterStatus) {
        LogFilterStatus.ALL -> 0
        LogFilterStatus.BLOCKED -> 1
        LogFilterStatus.ALLOWED -> 2
    }

    val isSourceFiltered = filterStatus == LogFilterStatus.BLOCKED &&
        selectedBlockSources.size < BlockSource.entries.size
    val hasActiveChips = timeRange != TimeRange.ALL ||
        appFilters.isNotEmpty() ||
        grouping != LogGrouping.NONE ||
        queryTypeFilter.isNotEmpty() ||
        isSourceFiltered

    // Keep last active block sources alive while the strip animates out so its height doesn't snap to 8dp on frame 0
    var lastBlockSources by remember { mutableStateOf<Set<BlockSource>>(emptySet()) }
    if (isSourceFiltered) {
        lastBlockSources = selectedBlockSources
    } else if (hasActiveChips) {
        lastBlockSources = emptySet()
    }
    val displayedSources = if (isSourceFiltered) selectedBlockSources else lastBlockSources

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
    ) {
        SecondaryTabRow(
            selectedTabIndex = selectedTabIndex,
            containerColor = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.primary,
            indicator = {
                val indicatorColor = when (selectedTabIndex) {
                    1 -> DangerRed
                    2 -> NeonGreen
                    else -> MaterialTheme.colorScheme.primary
                }
                TabRowDefaults.SecondaryIndicator(
                    modifier = Modifier.tabIndicatorOffset(selectedTabIndex),
                    color = indicatorColor,
                    height = 2.5.dp
                )
            },
            divider = {}
        ) {
            statusTabs.forEachIndexed { index, (status, labelRes, icon) ->
                val isSelected = selectedTabIndex == index
                val itemColor = when (status) {
                    LogFilterStatus.BLOCKED -> DangerRed
                    LogFilterStatus.ALLOWED -> NeonGreen
                    LogFilterStatus.ALL -> MaterialTheme.colorScheme.primary
                }
                Tab(
                    selected = isSelected,
                    onClick = { onFilterStatusChange(status) },
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = if (isSelected) itemColor else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = stringResource(labelRes),
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 13.sp,
                                color = if (isSelected) itemColor else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    modifier = Modifier.height(42.dp)
                )
            }
        }

        // Only shown when at least one filter is active — keeps feed spacious by default
        AnimatedVisibility(
            visible = hasActiveChips,
            enter = expandVertically(tween(180)) + fadeIn(tween(150)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(120))
        ) {
            val context = LocalContext.current

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onClearAllSubFilters,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FilterAltOff,
                        contentDescription = stringResource(R.string.log_reset_filters),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(17.dp)
                    )
                }

                if (timeRange != TimeRange.ALL) {
                    val timeLabelRes = when (timeRange) {
                        TimeRange.HOUR_1 -> R.string.log_time_range_1h
                        TimeRange.HOUR_6 -> R.string.log_time_range_6h
                        TimeRange.HOUR_24 -> R.string.log_time_range_24h
                        TimeRange.DAY_7 -> R.string.log_time_range_7d
                        TimeRange.ALL -> R.string.log_time_range_all
                    }
                    FilterChip(
                        selected = true,
                        onClick = onClearTimeRange,
                        label = {
                            Text(
                                text = stringResource(timeLabelRes),
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Schedule,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                        },
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }

                appFilters.forEach { appKey ->
                    val appText = if (appKey == APP_FILTER_UNKNOWN) {
                        stringResource(R.string.log_unknown_app)
                    } else appKey
                    val pkg = appPackages[appKey].orEmpty()
                    val appIcon: Drawable? = remember(pkg, appKey) {
                        if (pkg.isNotEmpty()) LogAppIconCache.get(context, pkg) else null
                    }
                    FilterChip(
                        selected = true,
                        onClick = onOpenAppFilter,
                        label = {
                            Text(
                                text = appText,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            if (appIcon != null) {
                                Image(
                                    painter = rememberDrawablePainter(drawable = appIcon),
                                    contentDescription = appText,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                )
                            } else {
                                Icon(
                                    imageVector = if (appKey == APP_FILTER_UNKNOWN) {
                                        Icons.AutoMirrored.Rounded.HelpOutline
                                    } else {
                                        Icons.Default.Smartphone
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        },
                        trailingIcon = {
                            IconButton(
                                onClick = { onRemoveAppFilter(appKey) },
                                modifier = Modifier.size(18.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = WhitelistAmber.copy(alpha = 0.2f),
                            selectedLabelColor = MaterialTheme.colorScheme.onSurface
                        ),
                        modifier = Modifier.widthIn(max = 180.dp)
                    )
                }

                if (grouping != LogGrouping.NONE) {
                    val groupLabelRes = when (grouping) {
                        LogGrouping.BY_DOMAIN -> R.string.log_group_by_domain
                        LogGrouping.BY_APP -> R.string.log_group_by_app
                        LogGrouping.NONE -> R.string.log_group_none
                    }
                    FilterChip(
                        selected = true,
                        onClick = onClearGrouping,
                        label = {
                            Text(
                                text = stringResource(groupLabelRes),
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Layers,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                        },
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    )
                }

                if (displayedSources.isNotEmpty()) {
                    displayedSources.forEach { source ->
                        FilterChip(
                            selected = true,
                            onClick = { onToggleBlockSource(source) },
                            label = {
                                Text(
                                    text = stringResource(source.labelRes),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = source.icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                            },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = source.color.copy(alpha = 0.16f),
                                selectedLabelColor = source.color,
                                selectedLeadingIconColor = source.color,
                                selectedTrailingIconColor = source.color
                            )
                        )
                    }
                }

                if (queryTypeFilter.isNotEmpty()) {
                    FilterChip(
                        selected = true,
                        onClick = onClearQueryTypeFilter,
                        label = {
                            Text(
                                text = stringResource(R.string.log_filter_query_type, queryTypeFilter),
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1
                            )
                        },
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    )
                }
            }
        }
    }
}
