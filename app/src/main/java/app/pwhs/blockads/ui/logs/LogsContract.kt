package app.pwhs.blockads.ui.logs

import app.pwhs.blockads.data.entities.DnsLogEntry
import app.pwhs.blockads.ui.logs.data.BlockSource
import app.pwhs.blockads.ui.logs.data.LogFilterStatus
import app.pwhs.blockads.ui.logs.data.LogGrouping
import app.pwhs.blockads.ui.logs.data.TimeRange

sealed interface LogUndoEvent {
    data class Whitelisted(val domain: String) : LogUndoEvent
    data class Blocked(val domain: String) : LogUndoEvent
}

data class LogsUiState(
    val logs: List<DnsLogEntry> = emptyList(),
    val filterStatus: LogFilterStatus = LogFilterStatus.ALL,
    val selectedBlockSources: Set<BlockSource> = BlockSource.entries.toSet(),
    val blockSourceCounts: Map<BlockSource, Int> = emptyMap(),
    val filterNames: Map<String, String> = emptyMap(),
    val searchQuery: String = "",
    val timeRange: TimeRange = TimeRange.ALL,
    val appFilters: Set<String> = emptySet(),
    val queryTypeFilter: String = "",
    val grouping: LogGrouping = LogGrouping.NONE,
    val appNames: List<String> = emptyList(),
    val appPackages: Map<String, String> = emptyMap(),
    val appQueryCounts: Map<String, Int> = emptyMap(),
    val selectionMode: Boolean = false,
    val selectedIds: Set<Long> = emptySet(),
    val whitelistedDomains: Set<String> = emptySet(),
    val customBlockedDomains: Set<String> = emptySet(),
    val recordDnsLogs: Boolean = true,
    val logRetentionDays: Int = 0,
    val showLogFavicons: Boolean = false,
    val blockedFirewallPackages: Set<String> = emptySet(),
    val whitelistedApps: Set<String> = emptySet(),
    val perAppDomainRules: Set<Triple<String, String, String>> = emptySet(),
) {
    val isBlockSourceFiltered: Boolean
        get() = filterStatus == LogFilterStatus.BLOCKED &&
            selectedBlockSources.size < BlockSource.entries.size

    val hasActiveSubFilters: Boolean
        get() = appFilters.isNotEmpty() ||
            queryTypeFilter.isNotEmpty() ||
            timeRange != TimeRange.ALL ||
            searchQuery.isNotBlank() ||
            isBlockSourceFiltered

    val activeSheetFilterCount: Int
        get() {
            var count = 0
            if (timeRange != TimeRange.ALL) count++
            if (appFilters.isNotEmpty()) count++
            if (grouping != LogGrouping.NONE) count++
            if (queryTypeFilter.isNotEmpty()) count++
            if (isBlockSourceFiltered) count++
            return count
        }

    val hasAnyActiveFilter: Boolean
        get() = hasActiveSubFilters || filterStatus != LogFilterStatus.ALL
}

sealed interface LogsUiIntent {
    data class SetFilterStatus(val status: LogFilterStatus) : LogsUiIntent
    data class ToggleBlockSource(val source: BlockSource) : LogsUiIntent
    data object ResetBlockSources : LogsUiIntent
    data class FilterByBlockSourceOnly(val source: BlockSource) : LogsUiIntent
    data class SetSearchQuery(val query: String) : LogsUiIntent
    data class SetTimeRange(val range: TimeRange) : LogsUiIntent
    data class SetAppFilter(val app: String) : LogsUiIntent
    data class ToggleAppFilter(val app: String) : LogsUiIntent
    data class SetAppFilters(val apps: Set<String>) : LogsUiIntent
    data class SetQueryTypeFilter(val queryType: String) : LogsUiIntent
    data class SetGrouping(val grouping: LogGrouping) : LogsUiIntent
    data object ClearSubFilters : LogsUiIntent
    data object ResetAllFilters : LogsUiIntent
    data class ToggleSelection(val id: Long) : LogsUiIntent
    data class ToggleSelectionIds(val ids: List<Long>) : LogsUiIntent
    data object ClearSelection : LogsUiIntent
    data object SelectAllVisible : LogsUiIntent
    data object BulkBlockSelected : LogsUiIntent
    data object BulkWhitelistSelected : LogsUiIntent
    data object ClearLogs : LogsUiIntent
    data class AddToWhitelist(val domain: String) : LogsUiIntent
    data class UndoWhitelist(val domain: String) : LogsUiIntent
    data class AddToCustomBlockRules(val domain: String) : LogsUiIntent
    data class UndoBlock(val domain: String) : LogsUiIntent
    data class AddWildcardWhitelist(val domain: String) : LogsUiIntent
    data class ToggleDomainRuleForApp(
        val domain: String,
        val packageName: String,
        val isBlock: Boolean,
    ) : LogsUiIntent
    data class ToggleWhitelistApp(val packageName: String) : LogsUiIntent
    data class ToggleAppFirewall(val packageName: String) : LogsUiIntent
    data object ExportLogs : LogsUiIntent
    data class SetRecordDnsLogs(val enabled: Boolean) : LogsUiIntent
    data class SetLogRetentionDays(val days: Int) : LogsUiIntent
    data class SetShowLogFavicons(val enabled: Boolean) : LogsUiIntent
}
