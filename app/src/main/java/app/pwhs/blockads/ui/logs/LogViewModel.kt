package app.pwhs.blockads.ui.logs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.R
import app.pwhs.shared.data.dao.CustomDnsRuleDao
import app.pwhs.shared.data.dao.DnsLogDao
import app.pwhs.shared.data.dao.FilterListDao
import app.pwhs.shared.data.entities.DnsLogEntry
import app.pwhs.shared.data.entities.FilterList
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.shared.data.entities.WhitelistDomain
import app.pwhs.shared.data.dao.WhitelistDomainDao
import app.pwhs.blockads.data.logging.DnsLogRetention
import app.pwhs.blockads.ui.event.UiEvent
import app.pwhs.blockads.ui.event.toast
import app.pwhs.blockads.ui.logs.data.BlockSource
import app.pwhs.blockads.ui.logs.data.LogFilterStatus
import app.pwhs.blockads.ui.logs.data.LogGrouping
import app.pwhs.blockads.ui.logs.data.TimeRange
import app.pwhs.blockads.utils.CustomRuleParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale
import app.pwhs.shared.data.dao.FirewallRuleDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.shared.data.entities.FirewallRule
import app.pwhs.blockads.data.repository.PlatformRepository

sealed interface LogUndoEvent {
    data class Whitelisted(val domain: String) : LogUndoEvent
    data class Blocked(val domain: String) : LogUndoEvent
}

class LogViewModel(
    private val dnsLogDao: DnsLogDao,
    private val filterListDao: FilterListDao,
    private val whitelistDomainDao: WhitelistDomainDao,
    private val customDnsRuleDao: CustomDnsRuleDao,
    private val filterListRepository: FilterListRepository,
    private val appPrefs: AppPreferences,
    private val platform: PlatformRepository,
    private val firewallRuleDao: FirewallRuleDao? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val _filterStatus = MutableStateFlow(LogFilterStatus.ALL)
    val filterStatus: StateFlow<LogFilterStatus> = _filterStatus.asStateFlow()

    val showBlockedOnly: StateFlow<Boolean> = _filterStatus
        .map { it == LogFilterStatus.BLOCKED }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    private val _timeRange = MutableStateFlow(TimeRange.ALL)
    val timeRange: StateFlow<TimeRange> = _timeRange.asStateFlow()

    private val _appFilter = MutableStateFlow("")
    val appFilter: StateFlow<String> = _appFilter.asStateFlow()

    private val _queryTypeFilter = MutableStateFlow("")
    val queryTypeFilter: StateFlow<String> = _queryTypeFilter.asStateFlow()

    private val _grouping = MutableStateFlow(LogGrouping.NONE)
    val grouping: StateFlow<LogGrouping> = _grouping.asStateFlow()

    val recordDnsLogs: StateFlow<Boolean> = appPrefs.recordDnsLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val logRetentionDays: StateFlow<Int> = appPrefs.logRetentionDays
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    init {
        viewModelScope.launch {
            val days = appPrefs.logRetentionDays.firstOrNull() ?: DnsLogRetention.DEFAULT_DAYS
            pruneExpiredLogs(days)
        }
    }

    private val _selectionMode = MutableStateFlow(false)
    val selectionMode: StateFlow<Boolean> = _selectionMode.asStateFlow()

    private val _undoEvents = MutableSharedFlow<LogUndoEvent>(extraBufferCapacity = 1)
    val undoEvents: SharedFlow<LogUndoEvent> = _undoEvents.asSharedFlow()

    private val _selectedIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedIds: StateFlow<Set<Long>> = _selectedIds.asStateFlow()

    val whitelistedDomains: StateFlow<Set<String>> = whitelistDomainDao.getAll()
        .map { list -> list.filter { it.isEnabled }.map { it.domain.lowercase() }.toSet() }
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

    fun toggleWhitelistApp(packageName: String) {
        if (packageName.isBlank()) return
        viewModelScope.launch {
            appPrefs.toggleWhitelistedApp(packageName)
            platform.requestRestart()
        }
    }

    fun toggleAppFirewall(packageName: String) {
        if (packageName.isBlank() || firewallRuleDao == null) return
        viewModelScope.launch {
            val existing = firewallRuleDao.getByPackageName(packageName)
            when {
                existing == null -> firewallRuleDao.insert(FirewallRule(packageName = packageName))
                !existing.isEnabled -> firewallRuleDao.insert(existing.copy(isEnabled = true))
                else -> firewallRuleDao.deleteByPackageName(packageName)
            }
            platform.requestRestart()
        }
    }

    val securityFilterIds: StateFlow<Set<String>> = filterListDao.getAll()
        .map { list ->
            list.filter { it.category == FilterList.CATEGORY_SECURITY }
                .map { it.id.toString() }
                .toSet()
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    private val _selectedBlockSources = MutableStateFlow(BlockSource.entries.toSet())
    val selectedBlockSources: StateFlow<Set<BlockSource>> = _selectedBlockSources.asStateFlow()

    fun toggleBlockSource(source: BlockSource) {
        val current = _selectedBlockSources.value
        _selectedBlockSources.value = if (source in current) {
            current - source
        } else {
            current + source
        }
    }

    fun resetBlockSources() {
        _selectedBlockSources.value = BlockSource.entries.toSet()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val logs: StateFlow<List<DnsLogEntry>> = combine(
        _filterStatus,
        _timeRange
    ) { status, range -> Pair(status, range) }
        .flatMapLatest { (status, range) ->
            val since = if (range == TimeRange.ALL) 0L
            else clock() - range.millis
            when (status) {
                LogFilterStatus.ALL -> if (since > 0) dnsLogDao.getAllSince(since) else dnsLogDao.getAll()
                LogFilterStatus.BLOCKED -> if (since > 0) dnsLogDao.getBlockedOnlySince(since) else dnsLogDao.getBlockedOnly()
                LogFilterStatus.ALLOWED -> if (since > 0) dnsLogDao.getAllowedOnlySince(since) else dnsLogDao.getAllowedOnly()
            }
        }
        .combine(_searchQuery) { logs, query ->
            if (query.isBlank()) logs
            else logs.filter {
                it.domain.contains(query.trim(), ignoreCase = true) ||
                        it.appName.contains(query.trim(), ignoreCase = true)
            }
        }
        .combine(_appFilter) { logs, app ->
            if (app.isBlank()) logs
            else logs.filter { it.appName.equals(app, ignoreCase = true) }
        }
        .combine(_queryTypeFilter) { logs, queryType ->
            if (queryType.isBlank()) logs
            else logs.filter { it.queryType.equals(queryType.trim(), ignoreCase = true) }
        }
        .combine(_selectedBlockSources) { logs, sources ->
            Pair(logs, sources)
        }
        .combine(securityFilterIds) { (logs, sources), secIds ->
            if (sources.size == BlockSource.entries.size) {
                logs
            } else {
                logs.filter { entry ->
                    BlockSource.matches(entry, sources, secIds)
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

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
        _appFilter.value = app
    }

    fun setQueryTypeFilter(queryType: String) {
        val normalized = queryType.trim()
        _queryTypeFilter.value = if (_queryTypeFilter.value.equals(normalized, ignoreCase = true)) {
            ""
        } else {
            normalized
        }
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

    fun resetAllFilters() {
        _appFilter.value = ""
        _queryTypeFilter.value = ""
        _timeRange.value = TimeRange.ALL
        _searchQuery.value = ""
        _filterStatus.value = LogFilterStatus.ALL
        _selectedBlockSources.value = BlockSource.entries.toSet()
    }

    fun toggleSelection(id: Long) {
        val current = _selectedIds.value.toMutableSet()
        if (current.contains(id)) current.remove(id) else current.add(id)
        _selectedIds.value = current
        _selectionMode.value = current.isNotEmpty()
    }

    fun clearSelection() {
        _selectedIds.value = emptySet()
        _selectionMode.value = false
    }

    fun clearLogs() {
        viewModelScope.launch {
            dnsLogDao.clearAll()
        }
    }

    fun addToWhitelist(domain: String) {
        viewModelScope.launch {
            val cleanDomain = domain.trim().lowercase()
            val exists = whitelistDomainDao.exists(cleanDomain)
            if (exists == 0) {
                whitelistDomainDao.insert(WhitelistDomain(domain = cleanDomain))
                filterListRepository.loadWhitelist()
                _undoEvents.tryEmit(LogUndoEvent.Whitelisted(cleanDomain))
            } else {
                _events.toast(R.string.log_already_whitelisted)
            }
        }
    }

    fun undoWhitelist(domain: String) {
        viewModelScope.launch {
            whitelistDomainDao.deleteByDomain(domain)
            filterListRepository.loadWhitelist()
        }
    }

    fun addToCustomBlockRules(domain: String) {
        viewModelScope.launch {
            val cleanDomain = domain.trim().lowercase()
            val ruleText = CustomRuleParser.formatBlockRule(cleanDomain)
            val rule = CustomRuleParser.parseRule(ruleText)

            if (rule != null) {
                if (customDnsRuleDao.exists(rule.rule) == 0) {
                    customDnsRuleDao.insert(rule)
                    filterListRepository.loadCustomRules()
                    _undoEvents.tryEmit(LogUndoEvent.Blocked(cleanDomain))
                } else {
                    _events.toast(R.string.rule_added)
                }
            }
        }
    }

    fun undoBlock(domain: String) {
        viewModelScope.launch {
            customDnsRuleDao.deleteBlockRuleByDomain(domain)
            filterListRepository.loadCustomRules()
        }
    }

    fun addDomainRuleForApp(domain: String, packageName: String, isBlock: Boolean) {
        viewModelScope.launch {
            val cleanDomain = domain.trim().lowercase()
            val cleanPackage = packageName.trim()
            if (cleanDomain.isBlank() || cleanPackage.isBlank()) return@launch
            val ruleType = if (isBlock) {
                app.pwhs.shared.data.entities.RuleType.BLOCK
            } else {
                app.pwhs.shared.data.entities.RuleType.ALLOW
            }
            val policy = if (isBlock) "reject" else "direct"
            val ruleText = "host-suffix, $cleanDomain, $policy"
            if (customDnsRuleDao.existsForApp(cleanDomain, ruleType.name, cleanPackage) == 0) {
                customDnsRuleDao.insert(
                    app.pwhs.shared.data.entities.CustomDnsRule(
                        rule = ruleText,
                        ruleType = ruleType,
                        domain = cleanDomain,
                        packageName = cleanPackage
                    )
                )
                filterListRepository.loadCustomRules()
                val toastRes = if (isBlock) R.string.blocklist_domain_added else R.string.whitelist_domain_added
                _events.toast(toastRes, listOf(cleanDomain))
            } else {
                _events.toast(R.string.blocklist_domain_already_exists)
            }
        }
    }

    fun getBlockingFilterLists(domain: String, onResult: (List<String>) -> Unit) {
        viewModelScope.launch {
            val lists = filterListRepository.findBlockingFilterLists(domain)
            onResult(lists)
        }
    }

    fun addWildcardWhitelist(domain: String) {
        viewModelScope.launch {
            val cleanDomain = domain.trim().lowercase()

            val domainRuleText = "@@||$cleanDomain^"
            val wildcardRuleText = "@@||*.$cleanDomain^"

            var addedAny = false

            if (customDnsRuleDao.exists(domainRuleText) == 0) {
                val domainRule = CustomRuleParser.parseRule(domainRuleText)
                if (domainRule != null) {
                    customDnsRuleDao.insert(domainRule)
                    addedAny = true
                }
            }

            if (customDnsRuleDao.exists(wildcardRuleText) == 0) {
                val wildcardRule = CustomRuleParser.parseRule(wildcardRuleText)
                if (wildcardRule != null) {
                    customDnsRuleDao.insert(wildcardRule)
                    addedAny = true
                }
            }

            if (addedAny) {
                filterListRepository.loadCustomRules()
                _events.toast(R.string.log_wildcard_whitelisted, listOf(cleanDomain))
            } else {
                _events.toast(R.string.log_wildcard_whitelisted, listOf(cleanDomain))
            }
        }
    }

    fun exportLogs() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val currentLogs = if (_selectionMode.value && _selectedIds.value.isNotEmpty()) {
                    logs.value.filter { it.id in _selectedIds.value }
                } else {
                    logs.value
                }
                if (currentLogs.isEmpty()) {
                    _events.tryEmit(UiEvent.ToastRes(R.string.logs_empty))
                    return@launch
                }

                val logsDir = java.io.File(platform.cacheDir(), "logs")
                if (!logsDir.exists()) logsDir.mkdirs()

                val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(java.util.Date(clock()))
                val fileName = "blockads_dns_logs_$timeStamp.csv"
                val file = java.io.File(logsDir, fileName)

                file.bufferedWriter().use { writer ->
                    DnsLogExporter.writeCsv(
                        writer = writer,
                        logs = currentLogs,
                        filterNames = filterNames.value
                    )
                }

                val uri = platform.fileProviderUri(file)

                _events.tryEmit(UiEvent.ShareFile(uri, "text/csv"))
            } catch (e: Exception) {
                e.printStackTrace()
                _events.tryEmit(UiEvent.ToastText("Failed to export logs: ${e.message}"))
            }
        }
    }

    fun setRecordDnsLogs(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.setRecordDnsLogs(enabled)
        }
    }

    fun setLogRetentionDays(days: Int) {
        viewModelScope.launch {
            appPrefs.setLogRetentionDays(days)
            platform.syncLogCleanupSchedule(days)
            pruneExpiredLogs(days)
        }
    }

    private suspend fun pruneExpiredLogs(days: Int) {
        DnsLogRetention.prune(dnsLogDao, days, source = "LogViewModel")
    }

    fun onIntent(intent: LogUiIntent) {
        when (intent) {
            is LogUiIntent.SetFilterStatus -> setFilterStatus(intent.status)
            LogUiIntent.ToggleFilter -> toggleFilter()
            is LogUiIntent.SetSearchQuery -> setSearchQuery(intent.query)
            is LogUiIntent.SetTimeRange -> setTimeRange(intent.range)
            is LogUiIntent.SetAppFilter -> setAppFilter(intent.app)
            is LogUiIntent.SetQueryTypeFilter -> setQueryTypeFilter(intent.queryType)
            is LogUiIntent.SetGrouping -> setGrouping(intent.grouping)
            is LogUiIntent.FilterByBlockSourceOnly -> filterByBlockSourceOnly(intent.source)
            is LogUiIntent.ToggleBlockSource -> toggleBlockSource(intent.source)
            LogUiIntent.ResetBlockSources -> resetBlockSources()
            LogUiIntent.ResetAllFilters -> resetAllFilters()
            is LogUiIntent.ToggleSelection -> toggleSelection(intent.id)
            LogUiIntent.ClearSelection -> clearSelection()
            LogUiIntent.ClearLogs -> clearLogs()
            is LogUiIntent.AddToWhitelist -> addToWhitelist(intent.domain)
            is LogUiIntent.UndoWhitelist -> undoWhitelist(intent.domain)
            is LogUiIntent.AddToCustomBlockRules -> addToCustomBlockRules(intent.domain)
            is LogUiIntent.UndoBlock -> undoBlock(intent.domain)
            is LogUiIntent.AddDomainRuleForApp -> addDomainRuleForApp(intent.domain, intent.packageName, intent.isBlock)
            is LogUiIntent.AddWildcardWhitelist -> addWildcardWhitelist(intent.domain)
            LogUiIntent.ExportLogs -> exportLogs()
            is LogUiIntent.SetRecordDnsLogs -> setRecordDnsLogs(intent.enabled)
            is LogUiIntent.SetLogRetentionDays -> setLogRetentionDays(intent.days)
            is LogUiIntent.ToggleWhitelistApp -> toggleWhitelistApp(intent.packageName)
            is LogUiIntent.ToggleAppFirewall -> toggleAppFirewall(intent.packageName)
        }
    }

}
