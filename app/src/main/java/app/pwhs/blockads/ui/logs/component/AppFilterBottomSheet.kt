package app.pwhs.blockads.ui.logs.component

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.component.AppModalBottomSheet
import app.pwhs.blockads.ui.theme.TextSecondary
import app.pwhs.blockads.utils.APP_FILTER_UNKNOWN
import com.google.accompanist.drawablepainter.rememberDrawablePainter

private data class AppFilterRowModel(
    val filterValue: String,
    val displayName: String,
    val packageName: String,
    val queryCount: Int,
    val isUnknownBucket: Boolean,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppFilterBottomSheet(
    sheetState: SheetState,
    appNames: List<String>,
    selectedApps: Set<String>,
    appQueryCounts: Map<String, Int>,
    onToggleApp: (String) -> Unit,
    onClearApps: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    allAppPackages: Map<String, String> = emptyMap(),
) {
    var searchQuery by remember { mutableStateOf("") }
    val context = LocalContext.current
    val unknownLabel = stringResource(R.string.log_unknown_app)

    // Snapshot initial selection once so toggling checkboxes doesn't make rows jump mid-interaction
    val initialSelected = remember { selectedApps }

    val allAppRows = remember(appNames, appQueryCounts, allAppPackages, unknownLabel, initialSelected) {
        val keys = LinkedHashSet<String>()
        appNames.forEach { name ->
            if (name.isBlank() || name.startsWith("uid:") || name.equals("unknown", ignoreCase = true)) {
                keys.add(APP_FILTER_UNKNOWN)
            } else {
                keys.add(name)
            }
        }
        keys.addAll(appQueryCounts.keys)
        keys.addAll(initialSelected)

        keys.map { key ->
            val isUnknown = key == APP_FILTER_UNKNOWN
            AppFilterRowModel(
                filterValue = key,
                displayName = if (isUnknown) unknownLabel else key,
                packageName = if (isUnknown) "" else (allAppPackages[key] ?: ""),
                queryCount = appQueryCounts[key] ?: 0,
                isUnknownBucket = isUnknown
            )
        }.sortedWith(
            compareByDescending<AppFilterRowModel> { row ->
                initialSelected.any { it.equals(row.filterValue, ignoreCase = true) }
            }
                .thenByDescending { it.queryCount }
                .thenBy { it.isUnknownBucket }
                .thenBy { it.displayName.lowercase() }
        )
    }

    val totalQueries = remember(appQueryCounts) { appQueryCounts.values.sum() }

    val filteredApps = remember(allAppRows, searchQuery) {
        if (searchQuery.isBlank()) allAppRows
        else {
            val q = searchQuery.trim()
            allAppRows.filter {
                it.displayName.contains(q, ignoreCase = true) ||
                    it.packageName.contains(q, ignoreCase = true)
            }
        }
    }

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.log_filter_by_app),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (selectedApps.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.log_bulk_selected, selectedApps.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium
                        )
                    } else if (totalQueries > 0) {
                        Text(
                            text = stringResource(R.string.stats_destinations_queries_count, totalQueries),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (selectedApps.isNotEmpty()) {
                    TextButton(onClick = onClearApps) {
                        Text(stringResource(R.string.log_reset_filters))
                    }
                }
            }

            TextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        text = stringResource(R.string.log_search_app_hint),
                        color = TextSecondary
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = TextSecondary
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = stringResource(R.string.log_reset_filters),
                                tint = TextSecondary
                            )
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                shape = RoundedCornerShape(14.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                ),
                singleLine = true
            )

            HorizontalDivider(
                modifier = Modifier.padding(top = 4.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 350.dp)
            ) {
                item(key = "__all_apps__") {
                    val isAllSelected = selectedApps.isEmpty()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onClearApps()
                                onDismiss()
                            }
                            .padding(horizontal = 20.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            modifier = Modifier.size(34.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Apps,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.log_filter_all_apps),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isAllSelected) FontWeight.Bold else FontWeight.Normal
                            )
                            if (totalQueries > 0) {
                                Text(
                                    text = stringResource(R.string.stats_destinations_queries_count, totalQueries),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (isAllSelected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                items(filteredApps, key = { it.filterValue }) { row ->
                    val isSelected = selectedApps.any { sel ->
                        if (row.isUnknownBucket) {
                            sel == APP_FILTER_UNKNOWN ||
                                sel.equals(unknownLabel, ignoreCase = true) ||
                                sel.equals("Unknown", ignoreCase = true)
                        } else {
                            sel.equals(row.filterValue, ignoreCase = true)
                        }
                    }

                    val appIcon: Drawable? = remember(row.packageName) {
                        LogAppIconCache.get(context, row.packageName)
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleApp(row.filterValue) }
                            .padding(horizontal = 20.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (appIcon != null) {
                            Image(
                                painter = rememberDrawablePainter(drawable = appIcon),
                                contentDescription = row.displayName,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                        } else {
                            val fallbackIcon = when {
                                row.packageName.isNotEmpty() -> Icons.Default.Android
                                row.displayName.startsWith("System", ignoreCase = true) ||
                                    row.displayName.equals("Android System", ignoreCase = true) -> Icons.Default.Dns
                                else -> Icons.AutoMirrored.Rounded.HelpOutline
                            }
                            Surface(
                                modifier = Modifier.size(34.dp),
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = fallbackIcon,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.width(14.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = row.displayName,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(R.string.stats_destinations_queries_count, row.queryCount),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Checkbox(
                            checked = isSelected,
                            onCheckedChange = { onToggleApp(row.filterValue) },
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(44.dp)
            ) {
                Text(
                    text = if (selectedApps.isEmpty()) {
                        stringResource(R.string.ok)
                    } else {
                        "${stringResource(R.string.ok)} (${selectedApps.size})"
                    },
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
