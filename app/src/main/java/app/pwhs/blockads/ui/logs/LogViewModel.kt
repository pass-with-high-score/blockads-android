package app.pwhs.blockads.ui.logs

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.R
import app.pwhs.blockads.data.dao.CustomDnsRuleDao
import app.pwhs.blockads.data.dao.DnsLogDao
import app.pwhs.blockads.data.dao.FilterListDao
import app.pwhs.blockads.data.dao.FirewallRuleDao
import app.pwhs.blockads.data.dao.WhitelistDomainDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.DnsLogEntry
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.ui.event.UiEvent
import app.pwhs.blockads.ui.logs.data.BlockSource
import app.pwhs.blockads.ui.logs.data.FilteredLogsComputation
import app.pwhs.blockads.ui.logs.data.LogFilterMatcher
import app.pwhs.blockads.ui.logs.data.LogFilterStatus
import app.pwhs.blockads.ui.logs.data.LogGrouping
import app.pwhs.blockads.ui.logs.data.TimeRange
import app.pwhs.blockads.worker.LogCleanupWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LogViewModel(
    private val dnsLogDao: DnsLogDao,
    private val filterListDao: FilterListDao,
    private val whitelistDomainDao: WhitelistDomainDao,
    private val customDnsRuleDao: CustomDnsRuleDao,
    private val filterListRepository: FilterListRepository,
    private val appPrefs: AppPreferences,
    private val application: Application,
    private val firewallRuleDao: FirewallRuleDao? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) : AndroidViewModel(application) {

    private val _filterStatus = MutableStateFlow(LogFilterStatus.ALL)
    val filterStatus: StateFlow<LogFilterStatus> = _filterStatus.asStateFlow()

    val showBlockedOnly: StateFlow<Boolean> = _filterStatus
        .map { it == LogFilterStatus.BLOCKED }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    private val _undoEvents = MutableSharedFlow<LogUndoEvent>(extraBufferCapacity = 1)
    val undoEvents: SharedFlow<LogUndoEvent> = _undoEvents.asSharedFlow()

    private val _timeRange = MutableStateFlow(TimeRange.ALL)
    val timeRange: StateFlow<TimeRange> = _timeRange.asStateFlow()

    private val _appFilters = MutableStateFlow<Set<String>>(emptySet())
    val appFilters: StateFlow<Set<String>> = _appFilters.asStateFlow()

    val appFilter: StateFlow<String> = _appFilters
        .map { it.firstOrNull().orEmpty() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    private val _queryTypeFilter = MutableStateFlow("")
    val queryTypeFilter: StateFlow<String> = _queryTypeFilter.asStateFlow()

    private val _grouping = MutableStateFlow(LogGrouping.NONE)
    val grouping: StateFlow<LogGrouping> = _grouping.asStateFlow()

    private val _selectionMode = MutableStateFlow(false)
    val selectionMode: StateFlow<Boolean> = _selectionMode.asStateFlow()

    private val _selectedIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedIds: StateFlow<Set<Long>> = _selectedIds.asStateFlow()

    private val _selectedBlockSources = MutableStateFlow(BlockSource.entries.toSet())
    val selectedBlockSources: StateFlow<Set<BlockSource>> = _selectedBlockSources.asStateFlow()

    private val ruleHelper = LogRuleActionsHelper(
        context = application.applicationContext,
        whitelistDomainDao = whitelistDomainDao,
        customDnsRuleDao = customDnsRuleDao,
        filterListRepository = filterListRepository,
        appPrefs = appPrefs,
        firewallRuleDao = firewallRuleDao,
        events = _events,
        undoEvents = _undoEvents,
        clock = clock,
    )

    val recordDnsLogs: StateFlow<Boolean> = appPrefs.recordDnsLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val logRetentionDays: StateFlow<Int> = appPrefs.logRetentionDays
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val showLogFavicons: StateFlow<Boolean> = appPrefs.showLogFavicons
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val whitelistedDomains: StateFlow<Set<String>> = whitelistDomainDao.getAll()
        .map { list -> list.filter { it.isEnabled }.map { it.domain.lowercase() }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val customBlockedDomains: StateFlow<Set<String>> = customDnsRuleDao.getAllFlow()
        .map { rules ->
            rules.filter {
                it.isEnabled &&
                    it.ruleType == app.pwhs.blockads.data.entities.RuleType.BLOCK &&
                    it.packageName.isBlank()
            }.map { it.domain.trim().lowercase() }.toSet()
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val filterNames: StateFlow<Map<String, String>> = filterListDao.getAll()
        .map { list -> list.associate { it.id.toString() to it.name } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val appNames: StateFlow<List<String>> = dnsLogDao.getDistinctAppNames()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val appPackages: StateFlow<Map<String, String>> = dnsLogDao.getDistinctAppPackages()
        .map { list -> list.associate { it.appName to it.packageName } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val blockedFirewallPackages: StateFlow<Set<String>> = (firewallRuleDao?.getAll() ?: MutableStateFlow(emptyList()))
        .map { list -> list.filter { it.isEnabled }.map { it.packageName }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val whitelistedApps: StateFlow<Set<String>> = appPrefs.whitelistedApps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val perAppDomainRules: StateFlow<Set<Triple<String, String, String>>> = customDnsRuleDao.getAllFlow()
        .map { rules ->
            rules.filter { it.isEnabled && it.packageName.isNotBlank() }
                .flatMap { rule ->
                    rule.packageName.split(',')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .map { pkg -> Triple(rule.domain.trim().lowercase(), pkg, rule.ruleType.name) }
                }
                .toSet()
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    init {
        viewModelScope.launch {
            val days = appPrefs.logRetentionDays.firstOrNull() ?: 0
            if (days > 0) pruneExpiredLogs(days)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val filteredComputation: StateFlow<FilteredLogsComputation> = combine(
        _filterStatus,
        _timeRange
    ) { status, range -> status to range }
        .flatMapLatest { (status, range) ->
            val since = if (range == TimeRange.ALL) 0L else clock() - range.millis
            val daoFlow = when (status) {
                LogFilterStatus.ALL -> if (since > 0) dnsLogDao.getAllSince(since) else dnsLogDao.getAll()
                LogFilterStatus.BLOCKED -> if (since > 0) dnsLogDao.getBlockedOnlySince(since) else dnsLogDao.getBlockedOnly()
                LogFilterStatus.ALLOWED -> if (since > 0) dnsLogDao.getAllowedOnlySince(since) else dnsLogDao.getAllowedOnly()
            }
            daoFlow.map { rows -> status to rows }
        }
        .combine(_searchQuery) { (status, rows), query -> Triple(status, rows, query.trim()) }
        .combine(_queryTypeFilter) { (status, rows, query), queryType ->
            status to LogFilterMatcher.filterBaseRows(rows, query, queryType, filterNames.value)
        }
        .combine(_appFilters) { (status, baseRows), apps -> Triple(status, baseRows, apps) }
        .combine(_selectedBlockSources) { (status, baseRows, apps), sources ->
            LogFilterMatcher.compute(
                status = status,
                baseRows = baseRows,
                appFilters = apps,
                selectedSources = sources,
                unknownLabel = application.getString(R.string.log_unknown_app),
            )
        }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            FilteredLogsComputation(emptyList(), emptyMap(), emptyMap())
        )

    val logs: StateFlow<List<DnsLogEntry>> = filteredComputation
        .map { it.logs }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val uiState: StateFlow<LogsUiState> = combine(
        combine(filteredComputation, _filterStatus, _selectedBlockSources, filterNames) { comp, status, sources, names ->
            LogsUiState(
                logs = comp.logs,
                blockSourceCounts = comp.blockSourceCounts,
                appQueryCounts = comp.appQueryCounts,
                filterStatus = status,
                selectedBlockSources = sources,
                filterNames = names,
            )
        },
        combine(_searchQuery, _timeRange, _appFilters, _queryTypeFilter, _grouping) { q, range, apps, qt, grp ->
            listOf(q, range, apps, qt, grp)
        },
        combine(
            combine(appNames, appPackages) { names, pkgs -> names to pkgs },
            _selectionMode,
            _selectedIds,
            whitelistedDomains,
            customBlockedDomains
        ) { (names, pkgs), selMode, selIds, wl, blocked ->
            listOf(names, pkgs, selMode, selIds, wl, blocked)
        },
        combine(
            combine(recordDnsLogs, logRetentionDays, showLogFavicons) { rec, ret, fav -> Triple(rec, ret, fav) },
            blockedFirewallPackages,
            whitelistedApps,
            perAppDomainRules
        ) { (rec, ret, fav), fw, wlApps, perApp ->
            listOf(rec, ret, fav, fw, wlApps, perApp)
        }
    ) { partial, filters, appsAndSel, prefsAndRules ->
        @Suppress("UNCHECKED_CAST")
        partial.copy(
            searchQuery = filters[0] as String,
            timeRange = filters[1] as TimeRange,
            appFilters = filters[2] as Set<String>,
            queryTypeFilter = filters[3] as String,
            grouping = filters[4] as LogGrouping,
            appNames = appsAndSel[0] as List<String>,
            appPackages = appsAndSel[1] as Map<String, String>,
            selectionMode = appsAndSel[2] as Boolean,
            selectedIds = appsAndSel[3] as Set<Long>,
            whitelistedDomains = appsAndSel[4] as Set<String>,
            customBlockedDomains = appsAndSel[5] as Set<String>,
            recordDnsLogs = prefsAndRules[0] as Boolean,
            logRetentionDays = prefsAndRules[1] as Int,
            showLogFavicons = prefsAndRules[2] as Boolean,
            blockedFirewallPackages = prefsAndRules[3] as Set<String>,
            whitelistedApps = prefsAndRules[4] as Set<String>,
            perAppDomainRules = prefsAndRules[5] as Set<Triple<String, String, String>>,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LogsUiState())

    fun onIntent(intent: LogsUiIntent) {
        when (intent) {
            is LogsUiIntent.SetFilterStatus -> setFilterStatus(intent.status)
            is LogsUiIntent.ToggleBlockSource -> toggleBlockSource(intent.source)
            LogsUiIntent.ResetBlockSources -> resetBlockSources()
            is LogsUiIntent.FilterByBlockSourceOnly -> filterByBlockSourceOnly(intent.source)
            is LogsUiIntent.SetSearchQuery -> setSearchQuery(intent.query)
            is LogsUiIntent.SetTimeRange -> setTimeRange(intent.range)
            is LogsUiIntent.SetAppFilter -> setAppFilter(intent.app)
            is LogsUiIntent.ToggleAppFilter -> toggleAppFilter(intent.app)
            is LogsUiIntent.SetAppFilters -> setAppFilters(intent.apps)
            is LogsUiIntent.SetQueryTypeFilter -> setQueryTypeFilter(intent.queryType)
            is LogsUiIntent.SetGrouping -> setGrouping(intent.grouping)
            LogsUiIntent.ClearSubFilters -> clearSubFilters()
            LogsUiIntent.ResetAllFilters -> resetAllFilters()
            is LogsUiIntent.ToggleSelection -> toggleSelection(intent.id)
            is LogsUiIntent.ToggleSelectionIds -> toggleSelectionIds(intent.ids)
            LogsUiIntent.ClearSelection -> clearSelection()
            LogsUiIntent.SelectAllVisible -> selectAllVisible()
            LogsUiIntent.BulkBlockSelected -> bulkBlockSelected()
            LogsUiIntent.BulkWhitelistSelected -> bulkWhitelistSelected()
            LogsUiIntent.ClearLogs -> clearLogs()
            is LogsUiIntent.AddToWhitelist -> addToWhitelist(intent.domain)
            is LogsUiIntent.UndoWhitelist -> undoWhitelist(intent.domain)
            is LogsUiIntent.AddToCustomBlockRules -> addToCustomBlockRules(intent.domain)
            is LogsUiIntent.UndoBlock -> undoBlock(intent.domain)
            is LogsUiIntent.AddWildcardWhitelist -> addWildcardWhitelist(intent.domain)
            is LogsUiIntent.ToggleDomainRuleForApp ->
                toggleDomainRuleForApp(intent.domain, intent.packageName, intent.isBlock)
            is LogsUiIntent.ToggleWhitelistApp -> toggleWhitelistApp(intent.packageName)
            is LogsUiIntent.ToggleAppFirewall -> toggleAppFirewall(intent.packageName)
            LogsUiIntent.ExportLogs -> exportLogs()
            is LogsUiIntent.SetRecordDnsLogs -> setRecordDnsLogs(intent.enabled)
            is LogsUiIntent.SetLogRetentionDays -> setLogRetentionDays(intent.days)
            is LogsUiIntent.SetShowLogFavicons -> setShowLogFavicons(intent.enabled)
        }
    }

    fun toggleBlockSource(source: BlockSource) {
        val allSources = BlockSource.entries.toSet()
        val current = _selectedBlockSources.value
        _selectedBlockSources.value = when {
            current.size == allSources.size -> setOf(source)
            source in current -> (current - source).ifEmpty { allSources }
            else -> current + source
        }
    }

    fun resetBlockSources() {
        _selectedBlockSources.value = BlockSource.entries.toSet()
    }

    fun setFilterStatus(status: LogFilterStatus) {
        _filterStatus.value = status
    }

    fun toggleFilter() {
        _filterStatus.value = when (_filterStatus.value) {
            LogFilterStatus.ALL -> LogFilterStatus.BLOCKED
            LogFilterStatus.BLOCKED -> LogFilterStatus.ALLOWED
            LogFilterStatus.ALLOWED -> LogFilterStatus.ALL
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setTimeRange(range: TimeRange) {
        _timeRange.value = range
    }

    fun setAppFilter(app: String) {
        _appFilters.value = if (app.isBlank()) emptySet() else setOf(app)
    }

    fun setAppFilters(apps: Set<String>) {
        _appFilters.value = apps.filter { it.isNotBlank() }.toSet()
    }

    fun toggleAppFilter(app: String) {
        if (app.isBlank()) return
        val current = _appFilters.value
        val existing = current.firstOrNull { it.equals(app, ignoreCase = true) }
        _appFilters.value = if (existing != null) current - existing else current + app
    }

    fun setQueryTypeFilter(queryType: String) {
        val normalized = queryType.trim()
        _queryTypeFilter.value = if (_queryTypeFilter.value.equals(normalized, ignoreCase = true)) "" else normalized
    }

    fun setGrouping(grouping: LogGrouping) {
        _grouping.value = grouping
    }

    fun filterByBlockSourceOnly(source: BlockSource) {
        if (_filterStatus.value == LogFilterStatus.BLOCKED && _selectedBlockSources.value == setOf(source)) {
            _selectedBlockSources.value = BlockSource.entries.toSet()
        } else {
            _filterStatus.value = LogFilterStatus.BLOCKED
            _selectedBlockSources.value = setOf(source)
        }
    }

    fun clearSubFilters() {
        _appFilters.value = emptySet()
        _queryTypeFilter.value = ""
        _timeRange.value = TimeRange.ALL
        _searchQuery.value = ""
        _selectedBlockSources.value = BlockSource.entries.toSet()
    }

    fun resetAllFilters() {
        clearSubFilters()
        _filterStatus.value = LogFilterStatus.ALL
    }

    fun toggleSelection(id: Long) {
        val current = _selectedIds.value.toMutableSet()
        if (current.contains(id)) current.remove(id) else current.add(id)
        _selectedIds.value = current
        _selectionMode.value = current.isNotEmpty()
    }

    fun toggleSelectionIds(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        val current = _selectedIds.value.toMutableSet()
        if (current.containsAll(ids)) current.removeAll(ids.toSet()) else current.addAll(ids)
        _selectedIds.value = current
        _selectionMode.value = current.isNotEmpty()
    }

    fun clearSelection() {
        _selectedIds.value = emptySet()
        _selectionMode.value = false
    }

    fun selectAllVisible() {
        val visibleIds = logs.value.map { it.id }.toSet()
        if (visibleIds.isEmpty()) return
        if (_selectedIds.value.containsAll(visibleIds)) {
            clearSelection()
        } else {
            _selectedIds.value = visibleIds
            _selectionMode.value = true
        }
    }

    fun bulkBlockSelected() {
        val selected = _selectedIds.value
        if (selected.isEmpty()) return
        val entries = logs.value.filter { it.id in selected }
        clearSelection()
        viewModelScope.launch(Dispatchers.IO) { ruleHelper.bulkBlock(entries) }
    }

    fun bulkWhitelistSelected() {
        val selected = _selectedIds.value
        if (selected.isEmpty()) return
        val entries = logs.value.filter { it.id in selected }
        clearSelection()
        viewModelScope.launch(Dispatchers.IO) { ruleHelper.bulkWhitelist(entries) }
    }

    fun clearLogs() {
        viewModelScope.launch { dnsLogDao.clearAll() }
    }

    fun addToWhitelist(domain: String) {
        viewModelScope.launch { ruleHelper.addToWhitelist(domain) }
    }

    fun undoWhitelist(domain: String) {
        viewModelScope.launch { ruleHelper.undoWhitelist(domain) }
    }

    fun addToCustomBlockRules(domain: String) {
        viewModelScope.launch { ruleHelper.addToCustomBlockRules(domain) }
    }

    fun undoBlock(domain: String) {
        viewModelScope.launch { ruleHelper.undoBlock(domain) }
    }

    fun toggleDomainRuleForApp(domain: String, packageName: String, isBlock: Boolean) {
        viewModelScope.launch { ruleHelper.toggleDomainRuleForApp(domain, packageName, isBlock) }
    }

    fun addDomainRuleForApp(domain: String, packageName: String, isBlock: Boolean) =
        toggleDomainRuleForApp(domain, packageName, isBlock)

    fun toggleWhitelistApp(packageName: String) {
        viewModelScope.launch { ruleHelper.toggleWhitelistApp(packageName) }
    }

    fun toggleAppFirewall(packageName: String) {
        viewModelScope.launch { ruleHelper.toggleAppFirewall(packageName) }
    }

    fun getBlockingFilterLists(domain: String, onResult: (List<String>) -> Unit) {
        viewModelScope.launch { onResult(filterListRepository.findBlockingFilterLists(domain)) }
    }

    fun addWildcardWhitelist(domain: String) {
        viewModelScope.launch { ruleHelper.addWildcardWhitelist(domain) }
    }

    fun exportLogs() {
        viewModelScope.launch(Dispatchers.IO) {
            val currentLogs = if (_selectionMode.value && _selectedIds.value.isNotEmpty()) {
                logs.value.filter { it.id in _selectedIds.value }
            } else {
                logs.value
            }
            ruleHelper.exportCsv(currentLogs, filterNames.value)
        }
    }

    fun setRecordDnsLogs(enabled: Boolean) {
        viewModelScope.launch { appPrefs.setRecordDnsLogs(enabled) }
    }

    fun setShowLogFavicons(enabled: Boolean) {
        viewModelScope.launch { appPrefs.setShowLogFavicons(enabled) }
    }

    fun setLogRetentionDays(days: Int) {
        viewModelScope.launch {
            appPrefs.setLogRetentionDays(days)
            LogCleanupWorker.syncSchedule(application.applicationContext, days)
            if (days > 0) pruneExpiredLogs(days)
        }
    }

    private suspend fun pruneExpiredLogs(days: Int) {
        val cutoff = clock() - (days.toLong() * LogCleanupWorker.MILLIS_PER_DAY)
        dnsLogDao.deleteLogsOlderThan(cutoff)
    }
}
