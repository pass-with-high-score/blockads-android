package app.pwhs.blockads.ui.logs

import app.pwhs.blockads.ui.event.UiEvent
import app.pwhs.blockads.ui.logs.data.BlockSource
import app.pwhs.blockads.ui.logs.data.LogFilterStatus
import app.pwhs.blockads.ui.logs.data.LogGrouping
import app.pwhs.blockads.ui.logs.data.TimeRange

data class LogUiState(
    val filterStatus: LogFilterStatus = LogFilterStatus.ALL,
    val searchQuery: String = "",
    val timeRange: TimeRange = TimeRange.ALL,
    val appFilter: String = "",
    val queryTypeFilter: String = "",
    val grouping: LogGrouping = LogGrouping.NONE,
    val selectionMode: Boolean = false,
    val selectedIds: Set<Long> = emptySet(),
    val selectedBlockSources: Set<BlockSource> = emptySet(),
    val recordDnsLogs: Boolean = true,
    val logRetentionDays: Int = 30,
)

sealed interface LogUiIntent {
    data class SetFilterStatus(val status: LogFilterStatus) : LogUiIntent
    data object ToggleFilter : LogUiIntent
    data class SetSearchQuery(val query: String) : LogUiIntent
    data class SetTimeRange(val range: TimeRange) : LogUiIntent
    data class SetAppFilter(val app: String) : LogUiIntent
    data class SetQueryTypeFilter(val queryType: String) : LogUiIntent
    data class SetGrouping(val grouping: LogGrouping) : LogUiIntent
    data class FilterByBlockSourceOnly(val source: BlockSource) : LogUiIntent
    data class ToggleBlockSource(val source: BlockSource) : LogUiIntent
    data object ResetBlockSources : LogUiIntent
    data object ResetAllFilters : LogUiIntent
    data class ToggleSelection(val id: Long) : LogUiIntent
    data object ClearSelection : LogUiIntent
    data object ClearLogs : LogUiIntent
    data class AddToWhitelist(val domain: String) : LogUiIntent
    data class UndoWhitelist(val domain: String) : LogUiIntent
    data class AddToCustomBlockRules(val domain: String) : LogUiIntent
    data class UndoBlock(val domain: String) : LogUiIntent
    data class AddDomainRuleForApp(val domain: String, val packageName: String, val isBlock: Boolean) : LogUiIntent
    data class AddWildcardWhitelist(val domain: String) : LogUiIntent
    data object ExportLogs : LogUiIntent
    data class SetRecordDnsLogs(val enabled: Boolean) : LogUiIntent
    data class SetLogRetentionDays(val days: Int) : LogUiIntent
    data class ToggleWhitelistApp(val packageName: String) : LogUiIntent
    data class ToggleAppFirewall(val packageName: String) : LogUiIntent
}

typealias LogUiEffect = UiEvent
