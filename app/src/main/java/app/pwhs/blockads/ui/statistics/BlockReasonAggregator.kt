package app.pwhs.blockads.ui.statistics

import app.pwhs.blockads.data.entities.BlockReasonRawStat
import app.pwhs.blockads.data.entities.BlockReasonStat
import app.pwhs.blockads.data.entities.FilterList

object BlockReasonAggregator {
    const val CUSTOM_RULE_KEY = "custom_rule"
    const val FIREWALL_KEY = "firewall"
    const val FILTER_LIST_KEY = "filter_list"

    fun isCustomRuleReason(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed.equals("custom", ignoreCase = true) ||
            trimmed.equals(CUSTOM_RULE_KEY, ignoreCase = true) ||
            trimmed.startsWith("$CUSTOM_RULE_KEY:", ignoreCase = true)
    }

    fun aggregate(
        rawStats: List<BlockReasonRawStat>,
        filterLists: List<FilterList>,
    ): List<BlockReasonStat> {
        val filterMap = filterLists.associateBy { it.id.toString() }
        val aggregated = mutableMapOf<String, Int>()

        for (raw in rawStats) {
            val trimmed = raw.blockedBy.trim()
            if (trimmed.isEmpty()) continue

            // Avoid splitting custom_rule expressions that contain commas internally (e.g. NETWORK,UDP).
            if (isCustomRuleReason(trimmed)) {
                aggregated[CUSTOM_RULE_KEY] = (aggregated[CUSTOM_RULE_KEY] ?: 0) + raw.count
                continue
            }

            val keys = trimmed.split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map(::canonicalKey)
                .distinct()

            for (key in keys) {
                aggregated[key] = (aggregated[key] ?: 0) + raw.count
            }
        }

        return aggregated.map { (key, count) ->
            val filter = filterMap[key]
            if (filter != null) {
                BlockReasonStat(
                    reasonKey = key,
                    displayName = filter.name,
                    count = count,
                    filterId = filter.id,
                    category = filter.category,
                )
            } else {
                val (name, category) = when (key.lowercase()) {
                    CUSTOM_RULE_KEY -> "Custom Rules" to "CUSTOM"
                    FIREWALL_KEY -> "App Firewall" to "FIREWALL"
                    "upstream_dns" -> "Upstream DNS" to "DNS"
                    "ai_shield" -> "AI Shield" to "AI_SHIELD"
                    FILTER_LIST_KEY -> "Filter List" to "AD"
                    else -> key to ""
                }
                BlockReasonStat(
                    reasonKey = key,
                    displayName = name,
                    count = count,
                    filterId = null,
                    category = category,
                )
            }
        }.sortedByDescending { it.count }
    }

    private fun canonicalKey(part: String): String = when {
        isCustomRuleReason(part) -> CUSTOM_RULE_KEY
        part.equals("firewall", ignoreCase = true) ||
            part.equals("connection", ignoreCase = true) -> FIREWALL_KEY
        part.equals("upstream_dns", ignoreCase = true) -> "upstream_dns"
        part.equals("ai_shield", ignoreCase = true) -> "ai_shield"
        part.equals("filter_list", ignoreCase = true) ||
            part.equals("ad", ignoreCase = true) ||
            part.equals("security", ignoreCase = true) -> FILTER_LIST_KEY
        else -> part
    }
}
