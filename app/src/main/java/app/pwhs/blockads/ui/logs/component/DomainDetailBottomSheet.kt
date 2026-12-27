package app.pwhs.blockads.ui.logs.component

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.platform.LocalConfiguration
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
import app.pwhs.blockads.ui.component.AppModalBottomSheet
import app.pwhs.blockads.ui.component.CountryFlag
import app.pwhs.blockads.ui.logs.LogViewModel
import app.pwhs.blockads.ui.theme.DangerRed
import app.pwhs.blockads.ui.theme.WhitelistAmber
import app.pwhs.blockads.utils.formatTimestamp
import app.pwhs.blockads.utils.toDisplayInfo
import com.google.accompanist.drawablepainter.rememberDrawablePainter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DomainDetailBottomSheet(
    entry: DnsLogEntry,
    isWhitelisted: Boolean,
    filterNames: Map<String, String> = emptyMap(),
    showWebsiteIcons: Boolean = false,
    onDismiss: () -> Unit,
    onCopyDomain: () -> Unit,
    onAddToWhiteList: () -> Unit,
    onAddToCustomBlockRules: () -> Unit,
    onAddWildcardWhitelist: () -> Unit,
    viewModel: LogViewModel,
    modifier: Modifier = Modifier,
) {
    val maxSheetHeight = (LocalConfiguration.current.screenHeightDp * 0.72f).dp

    AppModalBottomSheet(
        modifier = modifier,
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background
    ) {
        DomainDetailContent(
            entry = entry,
            isWhitelisted = isWhitelisted,
            filterNames = filterNames,
            showWebsiteIcons = showWebsiteIcons,
            onCopyDomain = onCopyDomain,
            onAddToWhiteList = onAddToWhiteList,
            onAddToCustomBlockRules = onAddToCustomBlockRules,
            onAddWildcardWhitelist = onAddWildcardWhitelist,
            onDismiss = onDismiss,
            viewModel = viewModel,
            modifier = Modifier
                .heightIn(max = maxSheetHeight)
                .navigationBarsPadding()
        )
    }
}

@Composable
fun DomainDetailContent(
    entry: DnsLogEntry,
    isWhitelisted: Boolean,
    filterNames: Map<String, String> = emptyMap(),
    showWebsiteIcons: Boolean = false,
    onCopyDomain: () -> Unit,
    onAddToWhiteList: () -> Unit,
    onAddToCustomBlockRules: () -> Unit,
    onAddWildcardWhitelist: () -> Unit,
    viewModel: LogViewModel,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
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
        if (entry.isBlocked && (
                entry.blockedBy.equals(FilterListRepository.BLOCK_REASON_FILTER_LIST, ignoreCase = true) ||
                    entry.blockedBy.equals(FilterListRepository.BLOCK_REASON_SECURITY, ignoreCase = true)
                )
        ) {
            viewModel.getBlockingFilterLists(entry.domain) { lists -> blockingLists.value = lists }
        }
    }

    val blockedFirewallPackages by viewModel.blockedFirewallPackages.collectAsStateWithLifecycle()
    val whitelistedApps by viewModel.whitelistedApps.collectAsStateWithLifecycle()
    val perAppDomainRules by viewModel.perAppDomainRules.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val appIcon: Drawable? = remember(entry.packageName) {
        LogAppIconCache.get(context, entry.packageName)
    }

    val isValidApp = entry.packageName.isNotBlank() &&
        entry.packageName != "android" &&
        !entry.packageName.startsWith("local.")
    val displayApp = entry.appName.ifBlank { entry.packageName.substringAfterLast('.') }

    val domainActions = if (displayInfo.isDomainTarget) buildList {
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
    } else emptyList()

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

    val summaryLine = buildString {
        append(statusText)
        append(" · ")
        append(displayInfo.protocolOrType)
        append(" · ")
        append(formatTimestamp(entry.timestamp))
        if (entry.responseTimeMs > 0) {
            append(" · ")
            append("${entry.responseTimeMs}ms")
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
    ) {
        // Fixed non-scrolling header so dragging down on the header always drags the sheet
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (appIcon != null) {
                Image(
                    painter = rememberDrawablePainter(drawable = appIcon),
                    contentDescription = entry.appName,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DomainFavicon(
                        faviconDomain = displayInfo.faviconDomain,
                        enabled = showWebsiteIcons,
                        size = 18.dp
                    )
                    if (displayInfo.countryCode.isNotEmpty()) {
                        CountryFlag(
                            countryCode = displayInfo.countryCode,
                            size = 17.dp
                        )
                    }
                    HighlightedDomainText(
                        subdomainPrefix = displayInfo.subdomainPrefix,
                        rootDomain = displayInfo.rootDomain,
                        style = MaterialTheme.typography.titleMedium,
                        rootWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = summaryLine,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = statusColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            FilledTonalIconButton(
                onClick = onCopyDomain,
                modifier = Modifier.size(36.dp),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = stringResource(R.string.log_action_copy),
                    modifier = Modifier.size(17.dp)
                )
            }
            if (onDismiss != null) {
                FilledTonalIconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(36.dp),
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
                .verticalScroll(rememberScrollState())
        ) {
            val detailRows = buildList {
                if (displayInfo.displayAppName.isNotEmpty()) {
                    add(stringResource(R.string.log_detail_app) to displayInfo.displayAppName)
                }
                if (entry.resolvedIp.isNotEmpty()) {
                    add(stringResource(R.string.log_detail_resolved_ip) to entry.resolvedIp)
                }
                if (entry.isBlocked && entry.blockedBy.isNotEmpty()) {
                    add(
                        stringResource(R.string.log_detail_blocked_by) to
                            resolveBlockedByText(entry.blockedBy, blockingLists.value, filterNames)
                    )
                }
            }

            if (detailRows.isNotEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        detailRows.forEachIndexed { idx, (label, value) ->
                            DetailRow(label, value)
                            if (idx < detailRows.lastIndex) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            if (displayInfo.isDomainTarget) {
                DomainAiAnalysisCard(
                    domain = entry.domain,
                    isBlocked = entry.isBlocked,
                    isWhitelisted = isWhitelisted,
                    onBlockDomain = onAddToCustomBlockRules,
                    onWhitelistDomain = onAddToWhiteList
                )
            }

            if (domainActions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                DetailActionGroup(
                    title = stringResource(R.string.log_detail_section_domain),
                    actions = domainActions
                )
            }

            if (appActions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                DetailActionGroup(
                    title = displayApp.ifBlank { stringResource(R.string.log_detail_section_app) },
                    actions = appActions
                )
            }

            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}
