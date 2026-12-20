package app.pwhs.blockads.ui.logs.data

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Tune
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import app.pwhs.blockads.R
import app.pwhs.blockads.data.entities.DnsLogEntry
import app.pwhs.blockads.ui.theme.AccentBlue
import app.pwhs.blockads.ui.theme.DangerRed
import app.pwhs.blockads.ui.theme.UpstreamDnsPurple
import app.pwhs.blockads.ui.theme.WhitelistAmber

enum class BlockSource(
    @StringRes val labelRes: Int,
    val icon: ImageVector,
    val color: Color,
) {
    FILTER_LIST(
        labelRes = R.string.block_reason_filter_list,
        icon = Icons.Default.FilterList,
        color = DangerRed
    ),
    AI_SHIELD(
        labelRes = R.string.block_reason_ai_shield,
        icon = Icons.Default.AutoAwesome,
        color = Color(0xFF7C3AED)
    ),
    CUSTOM_RULE(
        labelRes = R.string.stats_block_reason_custom,
        icon = Icons.Default.Tune,
        color = WhitelistAmber
    ),
    FIREWALL(
        labelRes = R.string.block_reason_firewall,
        icon = Icons.Default.LocalFireDepartment,
        color = AccentBlue
    ),
    UPSTREAM_DNS(
        labelRes = R.string.block_reason_upstream_dns,
        icon = Icons.Default.Dns,
        color = UpstreamDnsPurple
    );

    companion object {
        fun resolveSources(blockedBy: String): Set<BlockSource> {
            val upper = blockedBy.trim().uppercase()
            if (upper.isEmpty()) return setOf(FILTER_LIST)
            if (upper == "CUSTOM_RULE" || upper == "CUSTOM" || upper.startsWith("CUSTOM_RULE:")) {
                return setOf(CUSTOM_RULE)
            }

            val parts = upper.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.isEmpty()) return setOf(FILTER_LIST)

            val sources = mutableSetOf<BlockSource>()
            for (part in parts) {
                when (part) {
                    "FIREWALL", "CONNECTION" -> sources.add(FIREWALL)
                    "CUSTOM_RULE", "CUSTOM" -> sources.add(CUSTOM_RULE)
                    "UPSTREAM_DNS" -> sources.add(UPSTREAM_DNS)
                    "AI_SHIELD" -> sources.add(AI_SHIELD)
                    else -> sources.add(FILTER_LIST)
                }
            }
            return if (sources.isEmpty()) setOf(FILTER_LIST) else sources
        }

        fun matches(
            entry: DnsLogEntry,
            selectedSources: Set<BlockSource>,
        ): Boolean {
            if (!entry.isBlocked) return true
            if (selectedSources.isEmpty()) return false
            if (selectedSources.size == entries.size) return true
            return resolveSources(entry.blockedBy).any { it in selectedSources }
        }
    }
}
