package app.pwhs.blockads.ui.logs.component

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pwhs.blockads.R
import app.pwhs.blockads.data.entities.DnsLogEntry
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.ui.component.CountryFlag
import app.pwhs.blockads.ui.logs.data.BlockSource
import app.pwhs.blockads.ui.theme.DangerRed
import app.pwhs.blockads.ui.theme.TextSecondary
import app.pwhs.blockads.ui.theme.UpstreamDnsPurple
import app.pwhs.blockads.ui.theme.WhitelistAmber
import app.pwhs.blockads.utils.formatTimestamp
import app.pwhs.blockads.utils.toDisplayInfo
import com.google.accompanist.drawablepainter.rememberDrawablePainter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LogEntryItem(
    entry: DnsLogEntry,
    modifier: Modifier = Modifier,
    repeatCount: Int = 1,
    showWebsiteIcons: Boolean = false,
    isWhitelisted: Boolean = false,
    isCustomBlocked: Boolean = false,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    filterNames: Map<String, String> = emptyMap(),
    onTap: () -> Unit = {},
    onLongPress: () -> Unit = {},
    onToggleSelection: () -> Unit = {},
) {
    val unknownLabel = stringResource(R.string.log_unknown_app)
    val displayInfo = remember(entry, unknownLabel) {
        entry.toDisplayInfo(unknownLabel)
    }

    val effectivelyBlocked = entry.isBlocked || isCustomBlocked
    val statusColor = when {
        isWhitelisted -> WhitelistAmber
        effectivelyBlocked -> DangerRed
        else -> MaterialTheme.colorScheme.primary
    }

    val stripeColor = when {
        isWhitelisted -> WhitelistAmber
        effectivelyBlocked -> DangerRed
        else -> Color.Transparent
    }

    val statusIcon = when {
        isWhitelisted -> Icons.Default.Shield
        effectivelyBlocked -> Icons.Default.Block
        else -> Icons.Default.CheckCircle
    }

    val containerColor = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
    } else {
        MaterialTheme.colorScheme.surface
    }

    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = containerColor),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    if (stripeColor != Color.Transparent) {
                        drawRect(
                            color = stripeColor,
                            size = Size(width = 3.5.dp.toPx(), height = size.height)
                        )
                    }
                }
                .combinedClickable(
                    onClick = {
                        if (isSelectionMode) onToggleSelection() else onTap()
                    },
                    onLongClick = {
                        if (!isSelectionMode) onLongPress() else onToggleSelection()
                    }
                )
                .padding(start = 13.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSelectionMode) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onToggleSelection() },
                    colors = CheckboxDefaults.colors(
                        checkedColor = MaterialTheme.colorScheme.primary,
                        uncheckedColor = TextSecondary
                    ),
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
            }

            val context = LocalContext.current
            val appIcon: Drawable? = remember(entry.packageName) {
                LogAppIconCache.get(context, entry.packageName)
            }

            if (appIcon != null) {
                Box(
                    modifier = Modifier.size(36.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = rememberDrawablePainter(drawable = appIcon),
                        contentDescription = displayInfo.displayAppName,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = 2.dp, y = 2.dp)
                            .size(15.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(11.dp)
                                .clip(CircleShape)
                                .background(statusColor.copy(alpha = 0.22f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = statusIcon,
                                contentDescription = null,
                                tint = statusColor,
                                modifier = Modifier.size(8.dp)
                            )
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(statusColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = statusIcon,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DomainFavicon(
                        faviconDomain = displayInfo.faviconDomain,
                        enabled = showWebsiteIcons,
                        size = 15.dp
                    )
                    if (displayInfo.countryCode.isNotEmpty()) {
                        CountryFlag(
                            countryCode = displayInfo.countryCode,
                            size = 15.dp
                        )
                    }
                    HighlightedDomainText(
                        subdomainPrefix = displayInfo.subdomainPrefix,
                        rootDomain = displayInfo.rootDomain,
                        style = MaterialTheme.typography.bodyMedium,
                        rootWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (repeatCount > 1) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(statusColor.copy(alpha = 0.14f))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = "×$repeatCount",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                fontWeight = FontWeight.Bold,
                                color = statusColor
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(3.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    if (displayInfo.displayAppName.isNotEmpty()) {
                        Text(
                            text = displayInfo.displayAppName,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.88f)
                        )
                        Text(
                            text = "·",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }

                    Text(
                        text = formatTimestamp(entry.timestamp),
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = displayInfo.protocolOrType,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (entry.isBlocked && entry.blockedBy.isNotEmpty()) {
                        val (sourceText, sourceColor) = resolveBlockBadge(
                            blockedBy = entry.blockedBy,
                            filterNames = filterNames
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(sourceColor.copy(alpha = 0.15f))
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = sourceText,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = sourceColor,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else if (entry.responseTimeMs > 0) {
                        Text(
                            text = "${entry.responseTimeMs}ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun resolveBlockBadge(
    blockedBy: String,
    filterNames: Map<String, String>,
): Pair<String, Color> {
    val upper = blockedBy.trim().uppercase()
    return when {
        upper == FilterListRepository.BLOCK_REASON_FILTER_LIST || upper == FilterListRepository.BLOCK_REASON_SECURITY ->
            stringResource(R.string.block_reason_filter_list) to DangerRed
        upper == "CUSTOM" || upper == FilterListRepository.BLOCK_REASON_CUSTOM_RULE || upper.startsWith("CUSTOM_RULE:") ->
            stringResource(R.string.block_reason_custom_rule) to WhitelistAmber
        upper == FilterListRepository.BLOCK_REASON_FIREWALL || upper == "CONNECTION" ->
            stringResource(R.string.block_reason_firewall) to MaterialTheme.colorScheme.primary
        upper == FilterListRepository.BLOCK_REASON_UPSTREAM_DNS.uppercase() ->
            stringResource(R.string.block_reason_upstream_dns) to UpstreamDnsPurple
        upper == FilterListRepository.BLOCK_REASON_AI_SHIELD.uppercase() ->
            stringResource(R.string.block_reason_ai_shield) to BlockSource.AI_SHIELD.color
        else -> {
            val firstId = blockedBy.split(",").first().trim()
            (filterNames[firstId] ?: blockedBy) to TextSecondary
        }
    }
}
