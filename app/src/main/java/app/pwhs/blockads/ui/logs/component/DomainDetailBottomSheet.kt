package app.pwhs.blockads.ui.logs.component

import app.pwhs.blockads.ui.component.CountryFlag

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pwhs.blockads.R
import app.pwhs.blockads.data.entities.DnsLogEntry
import app.pwhs.blockads.data.entities.RuleType
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.ui.theme.DangerRed
import app.pwhs.blockads.ui.theme.TextSecondary
import app.pwhs.blockads.ui.theme.WhitelistAmber
import app.pwhs.blockads.utils.formatTimestamp
import app.pwhs.blockads.utils.toDisplayInfo
import com.google.accompanist.drawablepainter.rememberDrawablePainter

private data class DetailActionItem(
    val icon: ImageVector,
    val tint: Color,
    val title: String,
    val subtitle: String? = null,
    val onClick: () -> Unit
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DomainDetailBottomSheet(
    entry: DnsLogEntry,
    isWhitelisted: Boolean,
    filterNames: Map<String, String> = emptyMap(),
    onDismiss: () -> Unit,
    onCopyDomain: () -> Unit,
    onAddToWhiteList: () -> Unit,
    onAddToCustomBlockRules: () -> Unit,
    onAddWildcardWhitelist: () -> Unit,
    viewModel: app.pwhs.blockads.ui.logs.LogViewModel,
    modifier: Modifier = Modifier
) {
    ModalBottomSheet(
        modifier = modifier,
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background
    ) {
        DomainDetailContent(
            entry = entry,
            isWhitelisted = isWhitelisted,
            filterNames = filterNames,
            onCopyDomain = onCopyDomain,
            onAddToWhiteList = onAddToWhiteList,
            onAddToCustomBlockRules = onAddToCustomBlockRules,
            onAddWildcardWhitelist = onAddWildcardWhitelist,
            viewModel = viewModel,
            modifier = Modifier.navigationBarsPadding()
        )
    }
}

@Composable
fun DomainDetailContent(
    entry: DnsLogEntry,
    isWhitelisted: Boolean,
    filterNames: Map<String, String> = emptyMap(),
    onCopyDomain: () -> Unit,
    onAddToWhiteList: () -> Unit,
    onAddToCustomBlockRules: () -> Unit,
    onAddWildcardWhitelist: () -> Unit,
    viewModel: app.pwhs.blockads.ui.logs.LogViewModel,
    modifier: Modifier = Modifier
) {
    val unknownLabel = stringResource(R.string.log_unknown_app)
    val displayInfo = remember(entry, unknownLabel) { entry.toDisplayInfo(unknownLabel) }

    val statusColor = when {
        isWhitelisted -> WhitelistAmber
        entry.isBlocked -> DangerRed
        else -> MaterialTheme.colorScheme.primary
    }
    val statusText = when {
        isWhitelisted -> stringResource(R.string.log_status_whitelisted)
        entry.isBlocked -> stringResource(R.string.log_status_blocked)
        else -> stringResource(R.string.log_status_allowed)
    }

    val blockingLists = remember(entry) { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(entry) {
        if (entry.isBlocked && entry.blockedBy.equals(FilterListRepository.BLOCK_REASON_FILTER_LIST, ignoreCase = true)) {
            viewModel.getBlockingFilterLists(entry.domain) { lists -> blockingLists.value = lists }
        }
    }

    val blockedFirewallPackages by viewModel.blockedFirewallPackages.collectAsStateWithLifecycle()
    val whitelistedApps by viewModel.whitelistedApps.collectAsStateWithLifecycle()
    val perAppDomainRules by viewModel.perAppDomainRules.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val appIcon: Drawable? = remember(entry.packageName) {
        if (entry.packageName.isNotEmpty() && entry.packageName.contains(".")) {
            runCatching { context.packageManager.getApplicationIcon(entry.packageName) }.getOrNull()
        } else null
    }

    val isValidApp = entry.packageName.isNotBlank() &&
        entry.packageName != "android" &&
        !entry.packageName.startsWith("local.")
    val displayApp = entry.appName.ifBlank { entry.packageName.substringAfterLast('.') }

    val domainActions = buildList {
        if (!isWhitelisted && !entry.isBlocked) {
            add(
                DetailActionItem(
                    icon = Icons.Default.Block,
                    tint = DangerRed,
                    title = stringResource(R.string.block_this_domain),
                    onClick = onAddToCustomBlockRules
                )
            )
        }
        if (!isWhitelisted) {
            add(
                DetailActionItem(
                    icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                    tint = WhitelistAmber,
                    title = stringResource(R.string.log_action_whitelist),
                    onClick = onAddToWhiteList
                )
            )
            add(
                DetailActionItem(
                    icon = Icons.Default.Public,
                    tint = WhitelistAmber,
                    title = stringResource(R.string.log_wildcard_whitelist_domain),
                    onClick = onAddWildcardWhitelist
                )
            )
        }
        if (isValidApp) {
            val targetRuleType = if (entry.isBlocked) RuleType.ALLOW.name else RuleType.BLOCK.name
            val hasPerAppRule = Triple(
                entry.domain.trim().lowercase(),
                entry.packageName.trim(),
                targetRuleType
            ) in perAppDomainRules
            add(
                DetailActionItem(
                    icon = when {
                        hasPerAppRule -> Icons.Default.Close
                        entry.isBlocked -> Icons.Default.Check
                        else -> Icons.Default.Block
                    },
                    tint = when {
                        hasPerAppRule -> WhitelistAmber
                        entry.isBlocked -> MaterialTheme.colorScheme.primary
                        else -> DangerRed
                    },
                    title = stringResource(
                        when {
                            hasPerAppRule && entry.isBlocked -> R.string.log_action_remove_allow_for_app
                            hasPerAppRule -> R.string.log_action_remove_block_for_app
                            entry.isBlocked -> R.string.log_action_allow_for_app
                            else -> R.string.log_action_block_for_app
                        },
                        displayApp
                    ),
                    subtitle = entry.domain,
                    onClick = {
                        viewModel.toggleDomainRuleForApp(
                            domain = entry.domain,
                            packageName = entry.packageName,
                            isBlock = !entry.isBlocked
                        )
                    }
                )
            )
        }
    }

    val appActions = if (isValidApp) {
        val isAppInFirewall = blockedFirewallPackages.contains(entry.packageName)
        val isAppWhitelisted = whitelistedApps.contains(entry.packageName)
        listOf(
            DetailActionItem(
                icon = if (isAppInFirewall) Icons.Default.Shield else Icons.Default.Block,
                tint = if (isAppInFirewall) WhitelistAmber else DangerRed,
                title = "${stringResource(R.string.firewall_title)}: ${
                    stringResource(if (isAppInFirewall) R.string.log_action_unblock else R.string.log_action_block)
                }",
                onClick = { viewModel.toggleAppFirewall(entry.packageName) }
            ),
            DetailActionItem(
                icon = Icons.Default.Shield,
                tint = if (isAppWhitelisted) MaterialTheme.colorScheme.primary else WhitelistAmber,
                title = stringResource(
                    if (isAppWhitelisted) R.string.log_action_unwhitelist_app
                    else R.string.log_action_whitelist_app
                ),
                onClick = { viewModel.toggleWhitelistApp(entry.packageName) }
            )
        )
    } else emptyList()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        // Header with app icon, domain title, status, and quick Copy button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (appIcon != null) {
                Image(
                    painter = rememberDrawablePainter(drawable = appIcon),
                    contentDescription = entry.appName,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (displayInfo.countryCode.isNotEmpty()) {
                        CountryFlag(
                            countryCode = displayInfo.countryCode,
                            size = 18.dp
                        )
                    }
                    Text(
                        text = displayInfo.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = statusColor
                )
            }
            FilledTonalIconButton(
                onClick = onCopyDomain,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = stringResource(R.string.log_action_copy),
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Detail info card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DetailRow(stringResource(R.string.log_detail_query_type), displayInfo.protocolOrType)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                DetailRow(
                    stringResource(R.string.log_detail_response_time),
                    if (entry.responseTimeMs > 0) "${entry.responseTimeMs}ms" else stringResource(R.string.log_detail_na)
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                DetailRow(stringResource(R.string.log_detail_timestamp), formatTimestamp(entry.timestamp))
                if (displayInfo.displayAppName.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    DetailRow(stringResource(R.string.log_detail_app), displayInfo.displayAppName)
                }
                if (entry.resolvedIp.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    DetailRow(stringResource(R.string.log_detail_resolved_ip), entry.resolvedIp)
                }
                if (entry.blockedBy.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    DetailRow(
                        label = stringResource(R.string.log_detail_blocked_by),
                        value = resolveBlockedByText(entry.blockedBy, blockingLists.value, filterNames)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        DomainAiAnalysisCard(
            domain = entry.domain,
            isBlocked = entry.isBlocked,
            isWhitelisted = isWhitelisted,
            onBlockDomain = onAddToCustomBlockRules,
            onWhitelistDomain = onAddToWhiteList
        )

        if (domainActions.isNotEmpty()) {
            Spacer(modifier = Modifier.height(14.dp))
            DetailActionGroup(
                title = stringResource(R.string.log_detail_section_domain),
                actions = domainActions
            )
        }

        if (appActions.isNotEmpty()) {
            Spacer(modifier = Modifier.height(14.dp))
            DetailActionGroup(
                title = displayApp.ifBlank { stringResource(R.string.log_detail_section_app) },
                actions = appActions
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun resolveBlockedByText(
    blockedBy: String,
    blockingLists: List<String>?,
    filterNames: Map<String, String>
): String = when (blockedBy.uppercase()) {
    FilterListRepository.BLOCK_REASON_CUSTOM_RULE -> stringResource(R.string.block_reason_custom_rule)
    FilterListRepository.BLOCK_REASON_FILTER_LIST -> {
        val baseText = stringResource(R.string.block_reason_filter_list)
        when {
            blockingLists == null -> "$baseText (Loading...)"
            blockingLists.isEmpty() -> baseText
            else -> "$baseText (${blockingLists.joinToString(", ")})"
        }
    }
    FilterListRepository.BLOCK_REASON_SECURITY -> stringResource(R.string.block_reason_security)
    FilterListRepository.BLOCK_REASON_FIREWALL -> stringResource(R.string.block_reason_firewall)
    FilterListRepository.BLOCK_REASON_UPSTREAM_DNS.uppercase() -> stringResource(R.string.block_reason_upstream_dns)
    FilterListRepository.BLOCK_REASON_AI_SHIELD.uppercase() -> stringResource(R.string.block_reason_ai_shield)
    else -> {
        val names = blockedBy.split(",").mapNotNull { filterNames[it] }
        if (names.isNotEmpty()) names.joinToString(", ") else blockedBy
    }
}

@Composable
private fun DetailActionGroup(
    title: String,
    actions: List<DetailActionItem>
) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = TextSecondary,
        modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
    )
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            actions.forEachIndexed { index, item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = item.onClick)
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = item.tint,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (!item.subtitle.isNullOrBlank()) {
                            Text(
                                text = item.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (index < actions.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onBackground
        )
    }
}
