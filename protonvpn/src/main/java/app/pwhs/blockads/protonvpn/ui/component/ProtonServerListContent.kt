package app.pwhs.blockads.protonvpn.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.PublicOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pwhs.blockads.protonvpn.R
import app.pwhs.blockads.protonvpn.data.ProtonLogicalServer
import app.pwhs.blockads.protonvpn.data.ProtonPingResult
import app.pwhs.blockads.protonvpn.data.ProtonSession
import app.pwhs.blockads.protonvpn.ui.ProtonCountryGroup
import app.pwhs.blockads.protonvpn.ui.ProtonCountryUtils
import app.pwhs.blockads.protonvpn.ui.ProtonFeatureFilter
import app.pwhs.blockads.protonvpn.ui.ProtonRegion
import app.pwhs.blockads.protonvpn.ui.ProtonVpnUiIntent
import app.pwhs.blockads.protonvpn.ui.ProtonVpnUiState

@Composable
fun ProtonServerListContent(
    state: ProtonVpnUiState,
    session: ProtonSession,
    onIntent: (ProtonVpnUiIntent) -> Unit,
    flagContent: @Composable (countryCode: String, size: Dp) -> Unit,
    modifier: Modifier = Modifier,
) {
    val groups = state.groupedCountries
    val regions = state.availableRegions
    val fastest = state.fastestServer
    val autoExpandAll = state.searchQuery.isNotBlank()

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "account") {
            ProtonAccountHeaderCard(
                session = session,
                isLoading = state.isLoading,
                isSyncing = state.isSyncingProfiles,
                isPinging = state.isPingingServers,
                onRefresh = { onIntent(ProtonVpnUiIntent.RefreshServers) },
                onPingAll = { onIntent(ProtonVpnUiIntent.PingAllServers) },
                onSyncImported = { onIntent(ProtonVpnUiIntent.SyncImportedProfiles) },
                onRegenerateKey = { onIntent(ProtonVpnUiIntent.RegenerateKey) },
                onLogout = { onIntent(ProtonVpnUiIntent.Logout) },
            )
        }

        item(key = "search_and_regions") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CompactSearchBar(
                    query = state.searchQuery,
                    onQueryChange = { onIntent(ProtonVpnUiIntent.SearchQueryChanged(it)) },
                )

                if (session.maxTier > 0) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item(key = "tier_all") {
                            FilterChip(
                                selected = !state.showOnlyFree,
                                onClick = { onIntent(ProtonVpnUiIntent.ToggleFreeOnly(false)) },
                                label = { Text(stringResource(R.string.proton_filter_all)) },
                            )
                        }
                        item(key = "tier_free") {
                            FilterChip(
                                selected = state.showOnlyFree,
                                onClick = { onIntent(ProtonVpnUiIntent.ToggleFreeOnly(true)) },
                                label = { Text(stringResource(R.string.proton_filter_free)) },
                            )
                        }
                        if (!state.showOnlyFree) {
                            items(ProtonFeatureFilter.entries, key = { it.name }) { feature ->
                                FilterChip(
                                    selected = state.selectedFeature == feature,
                                    onClick = { onIntent(ProtonVpnUiIntent.SelectFeature(feature)) },
                                    label = { Text(featureFilterLabel(feature)) },
                                )
                            }
                        }
                    }
                }

                if (regions.size > 1) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(regions, key = { it.name }) { region ->
                            FilterChip(
                                selected = state.selectedRegion == region,
                                onClick = { onIntent(ProtonVpnUiIntent.SelectRegion(region)) },
                                label = { Text(regionLabel(region)) },
                            )
                        }
                    }
                }
            }
        }

        if (fastest != null && state.searchQuery.isBlank()) {
            item(key = "recommended_header") {
                SectionLabel(text = stringResource(R.string.proton_section_recommended))
            }
            item(key = "smart_location") {
                SmartLocationCard(
                    server = fastest,
                    pingResult = state.pingByServerId[fastest.id],
                    flagContent = flagContent,
                    onClick = { onIntent(ProtonVpnUiIntent.OpenFastestImportSheet) },
                )
            }
        }

        if (state.isLoading && groups.isEmpty()) {
            item(key = "loading") {
                ProtonServerListShimmer()
            }
        } else if (groups.isEmpty()) {
            item(key = "empty") {
                val hasActiveFilter = state.searchQuery.isNotBlank() ||
                    state.selectedRegion != ProtonRegion.ALL ||
                    state.selectedFeature != null
                ProtonEmptyServersState(
                    hasActiveFilter = hasActiveFilter,
                    onClearFilters = {
                        onIntent(ProtonVpnUiIntent.SearchQueryChanged(""))
                        onIntent(ProtonVpnUiIntent.SelectRegion(ProtonRegion.ALL))
                        onIntent(ProtonVpnUiIntent.SelectFeature(null))
                    },
                    onRefresh = { onIntent(ProtonVpnUiIntent.RefreshServers) },
                )
            }
        } else {
            item(key = "all_locations_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SectionLabel(text = stringResource(R.string.proton_section_all_locations))
                    Text(
                        text = stringResource(
                            R.string.proton_locations_count_format,
                            groups.size,
                            state.filteredServerCount,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            items(groups, key = { it.countryCode }) { group ->
                val isExpanded = autoExpandAll || group.countryCode in state.expandedCountries
                ProtonCountryGroupCard(
                    group = group,
                    isExpanded = isExpanded,
                    pingByServerId = state.pingByServerId,
                    importedServerIds = state.importedServerIds,
                    flagContent = flagContent,
                    onToggleExpand = {
                        onIntent(ProtonVpnUiIntent.ToggleCountryExpanded(group.countryCode))
                    },
                    onSelectServer = { server ->
                        onIntent(ProtonVpnUiIntent.OpenImportSheet(server))
                    },
                )
            }
        }
    }
}

@Composable
private fun regionLabel(region: ProtonRegion): String = when (region) {
    ProtonRegion.ALL -> stringResource(R.string.proton_region_all)
    ProtonRegion.EUROPE -> stringResource(R.string.proton_region_europe)
    ProtonRegion.AMERICAS -> stringResource(R.string.proton_region_americas)
    ProtonRegion.ASIA_PACIFIC -> stringResource(R.string.proton_region_asia_pacific)
    ProtonRegion.OTHER -> stringResource(R.string.proton_region_other)
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ProtonCountryGroupCard(
    group: ProtonCountryGroup,
    isExpanded: Boolean,
    pingByServerId: Map<String, ProtonPingResult>,
    importedServerIds: Set<String>,
    flagContent: @Composable (countryCode: String, size: Dp) -> Unit,
    onToggleExpand: () -> Unit,
    onSelectServer: (ProtonLogicalServer) -> Unit,
) {
    val countryName = remember(group.countryCode) { ProtonCountryUtils.countryDisplayName(group.countryCode) }
    val bestLoadColor = loadColorFor(group.bestLoad)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(
            width = 1.dp,
            color = if (isExpanded) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            },
        ),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Country Header Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                flagContent(group.countryCode, 38.dp)

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = countryName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(bestLoadColor),
                        )
                        Text(
                            text = stringResource(
                                R.string.proton_country_meta_format,
                                group.servers.size,
                                group.bestLoad,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                group.bestPingMs?.let { ms ->
                    LatencyBadge(result = ProtonPingResult.Success(ms))
                }

                Icon(
                    imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Nested Server Rows (cap rendered rows to top 25 lowest-load/ping for 60fps on huge Plus countries)
            AnimatedVisibility(visible = isExpanded) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    group.servers.take(25).forEach { server ->
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
                            modifier = Modifier.padding(horizontal = 14.dp),
                        )
                        NestedServerRow(
                            server = server,
                            pingResult = pingByServerId[server.id],
                            isImported = server.id in importedServerIds,
                            onClick = { onSelectServer(server) },
                        )
                    }
                }
            }
        }
    }
}

private fun featureFilterLabel(feature: ProtonFeatureFilter): String = when (feature) {
    ProtonFeatureFilter.P2P -> "P2P"
    ProtonFeatureFilter.STREAMING -> "Streaming"
    ProtonFeatureFilter.TOR -> "Tor"
    ProtonFeatureFilter.SECURE_CORE -> "Secure Core"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NestedServerRow(
    server: ProtonLogicalServer,
    pingResult: ProtonPingResult?,
    isImported: Boolean,
    onClick: () -> Unit,
) {
    val features = remember(server.features) { ProtonCountryUtils.featureLabels(server.features) }
    val loadColor = loadColorFor(server.load)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 20.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = server.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                server.city?.takeIf { it.isNotBlank() }?.let { city ->
                    Text(
                        text = "• $city",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }

            if (server.tier > 0 || features.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (server.tier > 0) {
                        SmallBadge(
                            text = stringResource(R.string.proton_plus_badge),
                            containerColor = Color(0xFF6D4AFF).copy(alpha = 0.16f),
                        )
                    }
                    features.take(3).forEach { tag ->
                        SmallBadge(
                            text = tag,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LinearProgressIndicator(
                    progress = { (server.load.coerceIn(0, 100)) / 100f },
                    color = loadColor,
                    trackColor = loadColor.copy(alpha = 0.16f),
                    modifier = Modifier
                        .width(56.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                )
                Text(
                    text = stringResource(R.string.proton_load_format, server.load),
                    style = MaterialTheme.typography.labelSmall,
                    color = loadColor,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        if (pingResult != null) {
            LatencyBadge(result = pingResult)
        }

        if (isImported) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = stringResource(R.string.proton_imported_badge),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        } else {
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun CompactSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = stringResource(R.string.proton_search_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Clear,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ProtonEmptyServersState(
    hasActiveFilter: Boolean,
    onClearFilters: () -> Unit,
    onRefresh: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.size(72.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.PublicOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(34.dp),
                )
            }
        }

        Text(
            text = stringResource(R.string.proton_empty_servers),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )

        Text(
            text = stringResource(R.string.proton_empty_servers_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(4.dp))

        FilledTonalButton(
            onClick = if (hasActiveFilter) onClearFilters else onRefresh,
            shape = RoundedCornerShape(12.dp),
        ) {
            Icon(
                imageVector = if (hasActiveFilter) Icons.Default.Clear else Icons.Default.Refresh,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (hasActiveFilter) {
                    stringResource(R.string.proton_clear_filters)
                } else {
                    stringResource(R.string.proton_refresh_servers)
                },
            )
        }
    }
}

@Composable
private fun SmartLocationCard(
    server: ProtonLogicalServer,
    pingResult: ProtonPingResult?,
    flagContent: @Composable (countryCode: String, size: Dp) -> Unit,
    onClick: () -> Unit,
) {
    val countryName = remember(server.exitCountry) {
        ProtonCountryUtils.countryDisplayName(server.exitCountry)
    }
    val pingSuffix = (pingResult as? ProtonPingResult.Success)?.let { " • ${it.latencyMs} ms" }.orEmpty()
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF6D4AFF)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            flagContent(server.exitCountry, 40.dp)
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Bolt,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.proton_quick_import),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                }
                Text(
                    text = stringResource(
                        R.string.proton_fastest_subtitle_format,
                        "$countryName (${server.name})",
                        server.load,
                    ) + pingSuffix,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.88f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = Color.White,
            )
        }
    }
}

@Composable
private fun LatencyBadge(result: ProtonPingResult) {
    when (result) {
        ProtonPingResult.Measuring -> {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 1.8.dp,
            )
        }
        is ProtonPingResult.Success -> {
            val color = when {
                result.latencyMs < 100L -> Color(0xFF22C55E)
                result.latencyMs < 220L -> Color(0xFFF59E0B)
                else -> Color(0xFFEF4444)
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = color.copy(alpha = 0.14f),
            ) {
                Text(
                    text = stringResource(R.string.proton_ping_ms_format, result.latencyMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = color,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
        }
        ProtonPingResult.Timeout -> {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFFEF4444).copy(alpha = 0.12f),
            ) {
                Text(
                    text = stringResource(R.string.proton_ping_timeout),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFEF4444),
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
        }
        is ProtonPingResult.Error -> Unit
    }
}

@Composable
private fun SmallBadge(
    text: String,
    containerColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = containerColor,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

private fun loadColorFor(load: Int): Color = when {
    load < 50 -> Color(0xFF22C55E)
    load < 80 -> Color(0xFFF59E0B)
    else -> Color(0xFFEF4444)
}
