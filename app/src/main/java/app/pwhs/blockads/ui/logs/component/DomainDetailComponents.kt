package app.pwhs.blockads.ui.logs.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.ui.theme.TextSecondary

internal data class DetailActionItem(
    val icon: ImageVector,
    val tint: Color,
    val title: String,
    val subtitle: String? = null,
    val onClick: () -> Unit,
)

@Composable
internal fun resolveBlockedByText(
    blockedBy: String,
    blockingLists: List<String>?,
    filterNames: Map<String, String>,
): String {
    val upper = blockedBy.trim().uppercase()
    return when {
        upper == "CUSTOM" || upper == FilterListRepository.BLOCK_REASON_CUSTOM_RULE ->
            stringResource(R.string.block_reason_custom_rule)
        upper.startsWith("CUSTOM_RULE:") ->
            "${stringResource(R.string.block_reason_custom_rule)} (${blockedBy.substringAfter(':').trim()})"
        upper == FilterListRepository.BLOCK_REASON_FILTER_LIST || upper == FilterListRepository.BLOCK_REASON_SECURITY -> {
            val baseText = stringResource(R.string.block_reason_filter_list)
            when {
                blockingLists == null -> "$baseText (Loading...)"
                blockingLists.isEmpty() -> baseText
                else -> "$baseText (${blockingLists.joinToString(", ")})"
            }
        }
        upper == FilterListRepository.BLOCK_REASON_FIREWALL || upper == "CONNECTION" ->
            stringResource(R.string.block_reason_firewall)
        upper == FilterListRepository.BLOCK_REASON_UPSTREAM_DNS.uppercase() ->
            stringResource(R.string.block_reason_upstream_dns)
        upper == FilterListRepository.BLOCK_REASON_AI_SHIELD.uppercase() ->
            stringResource(R.string.block_reason_ai_shield)
        else -> {
            val names = blockedBy.split(",").mapNotNull { filterNames[it.trim()] }
            if (names.isNotEmpty()) names.joinToString(", ") else blockedBy
        }
    }
}

@Composable
internal fun DetailActionGroup(
    title: String,
    actions: List<DetailActionItem>,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = TextSecondary,
        modifier = Modifier.padding(start = 4.dp, bottom = 5.dp)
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
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = item.tint,
                        modifier = Modifier.size(21.dp)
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
internal fun DetailRow(label: String, value: String) {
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
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
