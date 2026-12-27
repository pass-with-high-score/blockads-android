package app.pwhs.blockads.ui.logs.component

import android.graphics.drawable.Drawable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.component.AppModalBottomSheet
import app.pwhs.blockads.ui.logs.data.BlockSource
import app.pwhs.blockads.ui.logs.data.LogFilterStatus
import app.pwhs.blockads.ui.logs.data.LogGrouping
import app.pwhs.blockads.ui.logs.data.TimeRange
import app.pwhs.blockads.ui.theme.TextSecondary
import app.pwhs.blockads.utils.APP_FILTER_UNKNOWN
import com.google.accompanist.drawablepainter.rememberDrawablePainter

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LogFilterBottomSheet(
    filterStatus: LogFilterStatus,
    timeRange: TimeRange,
    onTimeRangeChange: (TimeRange) -> Unit,
    appFilters: Set<String>,
    appPackages: Map<String, String>,
    onOpenAppFilter: () -> Unit,
    onClearAppFilter: () -> Unit,
    grouping: LogGrouping,
    onGroupingChange: (LogGrouping) -> Unit,
    queryTypeFilter: String,
    onQueryTypeChange: (String) -> Unit,
    selectedBlockSources: Set<BlockSource>,
    blockSourceCounts: Map<BlockSource, Int>,
    onToggleBlockSource: (BlockSource) -> Unit,
    onResetBlockSources: () -> Unit,
    hasActiveFilters: Boolean,
    onResetFilters: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val maxSheetHeight = (LocalConfiguration.current.screenHeightDp * 0.72f).dp
    val context = LocalContext.current
    val unknownLabel = stringResource(R.string.log_unknown_app)
    val selectedAppIcons: List<Drawable> = remember(appFilters, appPackages) {
        appFilters.take(3).mapNotNull { app ->
            val pkg = appPackages[app].orEmpty()
            if (pkg.isNotEmpty()) LogAppIconCache.get(context, pkg) else null
        }
    }

    AppModalBottomSheet(
        modifier = modifier,
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxSheetHeight)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
        ) {
            // Fixed header for effortless drag-to-dismiss or 1-tap close
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.nav_filter),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (hasActiveFilters) {
                        TextButton(onClick = onResetFilters) {
                            Text(stringResource(R.string.log_reset_filters))
                        }
                    }
                    FilledTonalIconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(34.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.cancel),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // 1. Time Range
                FilterSectionTitle(stringResource(R.string.log_detail_timestamp))
                val timeRanges = listOf(
                    TimeRange.ALL to R.string.log_time_range_all,
                    TimeRange.HOUR_1 to R.string.log_time_range_1h,
                    TimeRange.HOUR_6 to R.string.log_time_range_6h,
                    TimeRange.HOUR_24 to R.string.log_time_range_24h,
                    TimeRange.DAY_7 to R.string.log_time_range_7d
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    timeRanges.forEach { (range, labelRes) ->
                        val selected = timeRange == range
                        FilterChip(
                            selected = selected,
                            onClick = { onTimeRangeChange(range) },
                            label = {
                                Text(
                                    text = stringResource(labelRes),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        )
                    }
                }

                // 2. App Filter selector card (supports multi-select)
                FilterSectionTitle(stringResource(R.string.log_filter_by_app))
                val isAppFiltered = appFilters.isNotEmpty()
                val appLabel = when {
                    !isAppFiltered -> stringResource(R.string.log_filter_all_apps)
                    appFilters.size == 1 -> {
                        val sole = appFilters.first()
                        if (sole == APP_FILTER_UNKNOWN) unknownLabel else sole
                    }
                    else -> {
                        val names = appFilters.map { if (it == APP_FILTER_UNKNOWN) unknownLabel else it }
                        if (names.size == 2) "${names[0]}, ${names[1]}"
                        else "${names[0]}, ${names[1]} +${names.size - 2}"
                    }
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = if (isAppFiltered) {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                    } else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable {
                            onDismiss()
                            onOpenAppFilter()
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (selectedAppIcons.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                selectedAppIcons.forEach { icon ->
                                    Image(
                                        painter = rememberDrawablePainter(drawable = icon),
                                        contentDescription = null,
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                    )
                                }
                            }
                        } else {
                            Icon(
                                imageVector = if (appFilters.size == 1 && appFilters.first() == APP_FILTER_UNKNOWN) {
                                    Icons.AutoMirrored.Rounded.HelpOutline
                                } else {
                                    Icons.Default.Smartphone
                                },
                                contentDescription = null,
                                tint = if (isAppFiltered) MaterialTheme.colorScheme.primary else TextSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Text(
                            text = appLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isAppFiltered) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (isAppFiltered) {
                            IconButton(
                                onClick = onClearAppFilter,
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.log_reset_filters),
                                    modifier = Modifier.size(16.dp),
                                    tint = TextSecondary
                                )
                            }
                        } else {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // 3. Query Type (A, AAAA, HTTPS, TCP, UDP, CNAME)
                FilterSectionTitle(stringResource(R.string.log_detail_query_type))
                val queryTypes = listOf("A", "AAAA", "HTTPS", "TCP", "UDP", "CNAME")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val isAllTypes = queryTypeFilter.isEmpty()
                    FilterChip(
                        selected = isAllTypes,
                        onClick = { if (!isAllTypes) onQueryTypeChange(queryTypeFilter) },
                        label = {
                            Text(
                                text = stringResource(R.string.logs_filter_all),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isAllTypes) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    )
                    queryTypes.forEach { type ->
                        val selected = queryTypeFilter.equals(type, ignoreCase = true)
                        FilterChip(
                            selected = selected,
                            onClick = { onQueryTypeChange(type) },
                            label = {
                                Text(
                                    text = type,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        )
                    }
                }

                // 4. Grouping
                FilterSectionTitle(stringResource(R.string.log_group_none).substringBefore(" ("))
                val groupOptions = listOf(
                    LogGrouping.NONE to R.string.log_group_none,
                    LogGrouping.BY_DOMAIN to R.string.log_group_by_domain,
                    LogGrouping.BY_APP to R.string.log_group_by_app
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    groupOptions.forEach { (mode, labelRes) ->
                        val selected = grouping == mode
                        FilterChip(
                            selected = selected,
                            onClick = { onGroupingChange(mode) },
                            label = {
                                Text(
                                    text = stringResource(labelRes),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        )
                    }
                }

                // 4. Block Source (visible on Blocked tab)
                if (filterStatus == LogFilterStatus.BLOCKED) {
                    FilterSectionTitle(stringResource(R.string.log_detail_blocked_by))
                    val isAllSources = selectedBlockSources.size == BlockSource.entries.size
                    val orderedSources = remember(blockSourceCounts, selectedBlockSources, isAllSources) {
                        BlockSource.entries.sortedWith(
                            compareByDescending<BlockSource> { !isAllSources && it in selectedBlockSources }
                                .thenByDescending { (blockSourceCounts[it] ?: 0) > 0 }
                                .thenBy { it.ordinal }
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = isAllSources,
                            onClick = onResetBlockSources,
                            label = {
                                Text(
                                    text = stringResource(R.string.logs_filter_all),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isAllSources) FontWeight.SemiBold else FontWeight.Normal
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.DoneAll,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        )

                        orderedSources.forEach { source ->
                            val count = blockSourceCounts[source] ?: 0
                            val selected = !isAllSources && source in selectedBlockSources
                            val hasEntries = count > 0 || selected
                            val baseLabel = stringResource(source.labelRes)
                            val chipLabel = if (count > 0) "$baseLabel · $count" else baseLabel

                            FilterChip(
                                selected = selected,
                                onClick = { onToggleBlockSource(source) },
                                label = {
                                    Text(
                                        text = chipLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = source.icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = source.color.copy(alpha = 0.18f),
                                    selectedLabelColor = source.color,
                                    selectedLeadingIconColor = source.color,
                                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                        alpha = if (hasEntries) 0.95f else 0.55f
                                    ),
                                    iconColor = if (hasEntries) {
                                        source.color.copy(alpha = 0.85f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                    }
                                )
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }
}

@Composable
private fun FilterSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = TextSecondary
    )
}
