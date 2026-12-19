package app.pwhs.blockads.ui.logs.data

import app.pwhs.blockads.data.entities.DnsLogEntry
import app.pwhs.blockads.utils.APP_FILTER_UNKNOWN
import app.pwhs.blockads.utils.isUnknownApp

internal data class FilteredLogsComputation(
    val logs: List<DnsLogEntry>,
    val blockSourceCounts: Map<BlockSource, Int>,
    val appQueryCounts: Map<String, Int>,
)

internal object LogFilterMatcher {

    fun filterBaseRows(
        rows: List<DnsLogEntry>,
        query: String,
        queryType: String,
        filterNames: Map<String, String>,
    ): List<DnsLogEntry> {
        if (query.isEmpty() && queryType.isBlank()) return rows
        val trimmedType = queryType.trim()
        return rows.filter { entry ->
            (query.isEmpty() || matchesSearchQuery(entry, query, filterNames)) &&
                (trimmedType.isEmpty() || effectiveQueryType(entry).equals(trimmedType, ignoreCase = true))
        }
    }

    private fun effectiveQueryType(entry: DnsLogEntry): String = when {
        entry.domain.startsWith("TCP ", ignoreCase = true) -> "TCP"
        entry.domain.startsWith("UDP ", ignoreCase = true) -> "UDP"
        entry.queryType.equals("OTHER", ignoreCase = true) &&
            entry.blockedBy.equals("connection", ignoreCase = true) -> "TCP"
        else -> entry.queryType
    }

    fun compute(
        status: LogFilterStatus,
        baseRows: List<DnsLogEntry>,
        appFilters: Set<String>,
        selectedSources: Set<BlockSource>,
        unknownLabel: String,
    ): FilteredLogsComputation {
        val applySourceFilter = status == LogFilterStatus.BLOCKED &&
            selectedSources.size < BlockSource.entries.size

        val sourceFilteredForApps = if (!applySourceFilter) {
            baseRows
        } else {
            baseRows.filter { BlockSource.matches(it, selectedSources) }
        }
        val appCounts = HashMap<String, Int>()
        for (row in sourceFilteredForApps) {
            val key = if (row.isUnknownApp()) APP_FILTER_UNKNOWN else row.appName
            appCounts[key] = (appCounts[key] ?: 0) + 1
        }

        val appFilteredRows = if (appFilters.isEmpty()) {
            baseRows
        } else {
            baseRows.filter { entry ->
                appFilters.any { filter -> matchesAppFilter(entry, filter, unknownLabel) }
            }
        }

        val sourceCounts = HashMap<BlockSource, Int>()
        if (status == LogFilterStatus.BLOCKED) {
            for (row in appFilteredRows) {
                if (!row.isBlocked) continue
                for (src in BlockSource.resolveSources(row.blockedBy)) {
                    sourceCounts[src] = (sourceCounts[src] ?: 0) + 1
                }
            }
        }

        val finalLogs = if (!applySourceFilter) {
            appFilteredRows
        } else {
            appFilteredRows.filter { BlockSource.matches(it, selectedSources) }
        }

        return FilteredLogsComputation(
            logs = finalLogs,
            blockSourceCounts = sourceCounts,
            appQueryCounts = appCounts,
        )
    }

    fun matchesAppFilter(entry: DnsLogEntry, app: String, unknownLabel: String): Boolean {
        if (app.isBlank()) return true
        if (app == APP_FILTER_UNKNOWN ||
            app.equals(unknownLabel, ignoreCase = true) ||
            app.equals("Unknown", ignoreCase = true)
        ) {
            return entry.isUnknownApp()
        }
        return entry.appName.equals(app, ignoreCase = true)
    }

    fun matchesSearchQuery(
        entry: DnsLogEntry,
        query: String,
        names: Map<String, String>,
    ): Boolean {
        if (entry.domain.contains(query, ignoreCase = true)) return true
        if (entry.appName.contains(query, ignoreCase = true)) return true
        if (entry.packageName.contains(query, ignoreCase = true)) return true
        if (entry.resolvedIp.contains(query, ignoreCase = true)) return true
        if (entry.countryCode.equals(query, ignoreCase = true)) return true
        if (entry.queryType.equals(query, ignoreCase = true)) return true
        if (entry.blockedBy.isNotEmpty()) {
            if (entry.blockedBy.contains(query, ignoreCase = true)) return true
            val hitList = entry.blockedBy.split(',')
                .any { id -> names[id.trim()]?.contains(query, ignoreCase = true) == true }
            if (hitList) return true
        }
        return false
    }
}
