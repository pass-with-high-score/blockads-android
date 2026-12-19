package app.pwhs.blockads.ui.logs

import android.app.Application
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.pwhs.blockads.R
import app.pwhs.blockads.data.dao.DnsLogDao
import app.pwhs.blockads.data.dao.FilterListDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.DnsLogEntry
import app.pwhs.blockads.data.entities.FilterList
import app.pwhs.blockads.data.entities.RuleType
import app.pwhs.blockads.data.entities.WhitelistDomain
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.ui.FakeCustomDnsRuleDao
import app.pwhs.blockads.ui.FakeWhitelistDomainDao
import app.pwhs.blockads.ui.MainDispatcherRule
import app.pwhs.blockads.ui.event.UiEvent
import app.pwhs.blockads.ui.keepHot
import app.pwhs.blockads.ui.logs.data.BlockSource
import app.pwhs.blockads.ui.logs.data.LogFilterStatus
import app.pwhs.blockads.ui.logs.data.LogGrouping
import app.pwhs.blockads.ui.logs.data.TimeRange
import app.pwhs.blockads.ui.settle
import app.pwhs.blockads.utils.APP_FILTER_UNKNOWN
import app.pwhs.blockads.utils.extractFaviconRootDomain
import app.pwhs.blockads.utils.splitDomainForDisplay
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class LogViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private var now = 10_000_000_000L
    private val table = MutableStateFlow<List<DnsLogEntry>>(emptyList())
    private val sinceArgs = mutableListOf<Long>()

    private fun since(cutoff: Long) = table.map { rows -> rows.filter { it.timestamp >= cutoff } }

    private val dnsLogDao: DnsLogDao = mockk(relaxed = true) {
        every { getAll() } returns table
        every { getBlockedOnly() } returns table.map { rows -> rows.filter { it.isBlocked } }
        every { getAllowedOnly() } returns table.map { rows -> rows.filter { !it.isBlocked } }
        every { getBlockedByReason(FilterListRepository.BLOCK_REASON_SECURITY) } returns
            table.map { rows -> rows.filter { it.blockedBy == FilterListRepository.BLOCK_REASON_SECURITY } }
        every { getAllSince(any()) } answers { sinceArgs += firstArg<Long>(); since(firstArg()) }
        every { getBlockedOnlySince(any()) } answers {
            sinceArgs += firstArg<Long>(); since(firstArg<Long>()).map { rows -> rows.filter { it.isBlocked } }
        }
        every { getAllowedOnlySince(any()) } answers {
            sinceArgs += firstArg<Long>(); since(firstArg<Long>()).map { rows -> rows.filter { !it.isBlocked } }
        }
        every { getBlockedByReasonSince(any(), any()) } answers {
            sinceArgs += secondArg<Long>(); since(secondArg<Long>()).map { rows -> rows.filter { it.blockedBy == firstArg() } }
        }
        every { getDistinctAppNames() } returns flowOf(listOf("Chrome"))
        every { getDistinctAppPackages() } returns flowOf(emptyList())
    }
    private val filterListDao: FilterListDao = mockk(relaxed = true) {
        every { getAll() } returns flowOf(listOf(FilterList(id = 7, name = "EasyList", url = "u")))
    }
    private val whitelistDao = FakeWhitelistDomainDao()
    private val ruleDao = FakeCustomDnsRuleDao()
    private val repo: FilterListRepository = mockk(relaxed = true)
    private val recordLogs = MutableStateFlow(true)
    private val appPrefs: AppPreferences = mockk(relaxed = true) {
        every { recordDnsLogs } returns recordLogs
        every { logRetentionDays } returns flowOf(0)
    }

    private val vm by lazy { LogViewModel(dnsLogDao, filterListDao, whitelistDao, ruleDao, repo, appPrefs, app) { now } }

    @Before
    fun resetFileProviderCache() {
        // FileProvider caches its roots statically; each Robolectric test gets a new data dir.
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
        File(app.cacheDir, "logs").deleteRecursively()
    }

    private fun entry(
        id: Long, domain: String, blocked: Boolean, app: String = "", at: Long = now, by: String = "",
    ) = DnsLogEntry(id = id, domain = domain, timestamp = at, isBlocked = blocked, appName = app, blockedBy = by)

    @Test
    fun `status filter picks blocked-only queries`() = runTest {
        table.value = listOf(
            entry(1, "ok.com", false),
            entry(2, "ad.com", true, by = "7"),
            entry(3, "mal.com", true, by = FilterListRepository.BLOCK_REASON_SECURITY),
        )
        keepHot(vm.logs, vm.showBlockedOnly)
        assertEquals(listOf(1L, 2L, 3L), vm.logs.value.map { it.id })

        vm.toggleFilter()
        assertTrue(vm.showBlockedOnly.value)
        assertEquals(listOf(2L, 3L), vm.logs.value.map { it.id })

        vm.setFilterStatus(LogFilterStatus.BLOCKED)
        vm.toggleFilter()
        assertEquals(LogFilterStatus.ALLOWED, vm.filterStatus.value)
        vm.toggleFilter()
        assertEquals(LogFilterStatus.ALL, vm.filterStatus.value)
    }

    @Test
    fun `status filter picks allowed-only queries`() = runTest {
        table.value = listOf(
            entry(1, "ok.com", false),
            entry(2, "ad.com", true, by = "7"),
            entry(3, "another-ok.com", false),
        )
        keepHot(vm.logs)
        vm.setFilterStatus(LogFilterStatus.ALLOWED)
        assertEquals(listOf(1L, 3L), vm.logs.value.map { it.id })
    }

    @Test
    fun `time range queries from now minus the range for every status`() = runTest {
        keepHot(vm.logs)
        vm.setTimeRange(TimeRange.HOUR_1)
        vm.setFilterStatus(LogFilterStatus.BLOCKED)
        assertEquals(List(2) { now - TimeRange.HOUR_1.millis }, sinceArgs)
    }

    @Test
    fun `search matches domain or app, trimmed and case-insensitive, combined with the app filter`() = runTest {
        table.value = listOf(
            entry(1, "Tracker.example", true, app = "Chrome"),
            entry(2, "cdn.example", false, app = "TrackerApp"),
            entry(3, "other.org", false, app = "Chrome"),
        )
        keepHot(vm.logs)

        vm.setSearchQuery("  tracker ")
        assertEquals(listOf(1L, 2L), vm.logs.value.map { it.id })

        vm.setAppFilter("chrome")
        assertEquals(listOf(1L), vm.logs.value.map { it.id })

        vm.setSearchQuery("")
        assertEquals(listOf(1L, 3L), vm.logs.value.map { it.id })
        assertEquals("chrome", vm.appFilter.value)
    }

    @Ignore("known bug: the time-range cutoff is computed once, so 'last hour' never slides")
    @Test
    fun `the last-hour window slides as time passes`() = runTest {
        table.value = listOf(entry(1, "old.com", false, at = now - 30 * 60_000))
        keepHot(vm.logs)
        vm.setTimeRange(TimeRange.HOUR_1)
        assertEquals(listOf(1L), vm.logs.value.map { it.id })

        now += 2 * 3_600_000L
        table.value = table.value + entry(2, "new.com", false, at = now)

        assertEquals(listOf(2L), vm.logs.value.map { it.id })
    }

    @Test
    fun `lookup flows expose lowercased whitelist, filter names and app names`() = runTest {
        whitelistDao.domains.value = listOf(WhitelistDomain(id = 1, domain = "MiXed.com"))
        keepHot(vm.whitelistedDomains, vm.filterNames, vm.appNames, vm.recordDnsLogs)
        assertEquals(setOf("mixed.com"), vm.whitelistedDomains.value)
        assertEquals(mapOf("7" to "EasyList"), vm.filterNames.value)
        assertEquals(listOf("Chrome"), vm.appNames.value)

        recordLogs.value = false
        assertFalse(vm.recordDnsLogs.value)
    }

    @Test
    fun `selection toggles ids in and out`() {
        vm.toggleSelection(4)
        vm.toggleSelection(5)
        vm.toggleSelection(4)
        assertEquals(setOf(5L), vm.selectedIds.value)
    }

    @Test
    fun `clearing logs and toggling recording hit storage`() {
        vm.clearLogs()
        vm.setRecordDnsLogs(false)
        coVerify { dnsLogDao.clearAll() }
        coVerify { appPrefs.setRecordDnsLogs(false) }
    }

    @Test
    fun `whitelisting lowercases, reloads and refuses duplicates`() = runTest {
        vm.undoEvents.test {
            vm.addToWhitelist("  Ads.Example ")
            assertEquals(LogUndoEvent.Whitelisted("ads.example"), awaitItem())
        }
        vm.events.test {
            vm.addToWhitelist("ADS.example")
            assertEquals(UiEvent.ToastRes(R.string.log_already_whitelisted), awaitItem())
        }
        assertEquals(listOf("ads.example"), whitelistDao.domains.value.map { it.domain })
        coVerify(exactly = 1) { repo.loadWhitelist() }
    }

    @Test
    fun `blocking from the log adds one lowercased block rule`() = runTest {
        vm.undoEvents.test {
            vm.addToCustomBlockRules(" Ads.Example ")
            assertEquals(LogUndoEvent.Blocked("ads.example"), awaitItem())
        }
        assertEquals(listOf("||ads.example^" to RuleType.BLOCK), ruleDao.rules.value.map { it.rule to it.ruleType })
        coVerify(exactly = 1) { repo.loadCustomRules() }
    }

    @Ignore("known bug: blocking a domain that is already blocked still toasts 'rule added'")
    @Test
    fun `blocking an already blocked domain does not claim it was added`() = runTest {
        vm.addToCustomBlockRules("ads.example")
        vm.events.test {
            vm.addToCustomBlockRules("ads.example")
            assertNotEquals(UiEvent.ToastRes(R.string.rule_added), awaitItem())
        }
    }

    @Test
    fun `wildcard whitelist adds the domain and its subdomains once`() = runTest {
        vm.events.test {
            vm.addWildcardWhitelist("Example.com")
            assertEquals(UiEvent.ToastRes(R.string.log_wildcard_whitelisted, listOf("example.com")), awaitItem())
            vm.addWildcardWhitelist("example.com")
            awaitItem()
        }
        assertEquals(
            listOf("@@||example.com^", "@@||*.example.com^"),
            ruleDao.rules.value.map { it.rule },
        )
        assertTrue(ruleDao.rules.value.all { it.ruleType == RuleType.ALLOW })
        coVerify(exactly = 1) { repo.loadCustomRules() }
    }

    @Test
    fun `blocking filter lookup hands back the repository result`() {
        coEvery { repo.findBlockingFilterLists("x.com") } returns listOf("EasyList")
        var result: List<String>? = null
        vm.getBlockingFilterLists("x.com") { result = it }
        assertEquals(listOf("EasyList"), result)
    }

    @Test
    fun `exporting nothing says the log is empty`() = runTest {
        vm.events.test {
            vm.settle { exportLogs() }
            assertEquals(UiEvent.ToastRes(R.string.logs_empty), awaitItem())
        }
    }

    private fun exportedCsv(): List<String> {
        val dir = File(app.cacheDir, "logs")
        return dir.listFiles()!!.maxByOrNull { it.lastModified() }!!.readLines()
    }

    @Test
    fun `exporting writes a CSV and offers it for sharing`() = runTest {
        table.value = listOf(entry(1, "a.com", true, app = "Chrome", by = "7"))
        keepHot(vm.logs, vm.filterNames)
        vm.events.test {
            vm.settle { exportLogs() }
            val event = awaitItem()
            assertTrue("got $event", event is UiEvent.ShareFile)
            assertEquals("text/csv", (event as UiEvent.ShareFile).mimeType)
        }
        val lines = exportedCsv()
        assertEquals(
            "Time,Domain,Status,Block Reason,App,Package Name,Query Type,Response Time (ms),Resolved IP,Country",
            lines[0]
        )
        assertTrue(lines[1].contains("a.com,Blocked,EasyList,Chrome"))
    }

    @Test
    fun `exported CSV rows keep proper columns when a value holds a comma`() = runTest {
        table.value = listOf(entry(1, "a.com", true, app = "Acme, Inc"))
        keepHot(vm.logs)
        vm.settle { exportLogs() }
        assertTrue(exportedCsv()[1].contains("\"Acme, Inc\""))
    }

    @Test
    fun `exported CSV neutralizes spreadsheet formulas`() = runTest {
        table.value = listOf(entry(1, "a.com", true, app = "=HYPERLINK(\"x\")"))
        keepHot(vm.logs)
        vm.settle { exportLogs() }
        assertFalse(exportedCsv()[1].contains(",=HYPERLINK"))
    }

    @Test
    fun `exporting with selection only exports selected entries`() = runTest {
        table.value = listOf(
            entry(1, "a.com", false, app = "AppA"),
            entry(2, "b.com", true, app = "AppB")
        )
        keepHot(vm.logs)
        vm.toggleSelection(2)
        assertTrue(vm.selectionMode.value)
        vm.settle { exportLogs() }
        val lines = exportedCsv()
        assertEquals(2, lines.size)
        assertTrue(lines[1].contains("b.com"))
        assertFalse(lines[1].contains("a.com"))
    }

    @Test
    fun `selection mode starts off`() {
        assertFalse(vm.selectionMode.value)
        verify(exactly = 0) { dnsLogDao.getAllSince(any()) }
    }

    @Test
    fun `block source filter selects single source on first tap and multi-selects on subsequent taps`() = runTest {
        table.value = listOf(
            entry(1, "firewall.com", true, by = FilterListRepository.BLOCK_REASON_FIREWALL),
            entry(2, "ad.com", true, by = "7"),
            entry(3, "custom.com", true, by = FilterListRepository.BLOCK_REASON_CUSTOM_RULE),
            entry(4, "allowed.com", false, by = "")
        )
        keepHot(vm.logs, vm.selectedBlockSources, vm.uiState)
        vm.setFilterStatus(LogFilterStatus.BLOCKED)
        assertEquals(listOf(1L, 2L, 3L), vm.logs.value.map { it.id })

        // First tap from "All" selects ONLY FIREWALL (1-tap filter!)
        vm.toggleBlockSource(BlockSource.FIREWALL)
        assertEquals(setOf(BlockSource.FIREWALL), vm.selectedBlockSources.value)
        assertEquals(listOf(1L), vm.logs.value.map { it.id })

        // Tapping a second source adds it (multi-select)
        vm.toggleBlockSource(BlockSource.CUSTOM_RULE)
        assertEquals(setOf(BlockSource.FIREWALL, BlockSource.CUSTOM_RULE), vm.selectedBlockSources.value)
        assertEquals(listOf(1L, 3L), vm.logs.value.map { it.id })

        // Switching to ALL tab does not silently hide other blocked sources
        vm.setFilterStatus(LogFilterStatus.ALL)
        assertEquals(listOf(1L, 2L, 3L, 4L), vm.logs.value.map { it.id })

        // Back on BLOCKED tab, deselecting down to empty snaps back to All sources
        vm.setFilterStatus(LogFilterStatus.BLOCKED)
        vm.toggleBlockSource(BlockSource.FIREWALL)
        assertEquals(setOf(BlockSource.CUSTOM_RULE), vm.selectedBlockSources.value)
        vm.toggleBlockSource(BlockSource.CUSTOM_RULE)
        assertEquals(BlockSource.entries.toSet(), vm.selectedBlockSources.value)
        assertEquals(listOf(1L, 2L, 3L), vm.logs.value.map { it.id })
    }

    @Test
    fun `unknown app filter matches blank, uid and unknown entries while keeping real app counts`() = runTest {
        table.value = listOf(
            DnsLogEntry(id = 1, domain = "a.com", isBlocked = false, appName = ""),
            DnsLogEntry(id = 2, domain = "b.com", isBlocked = true, appName = "uid:10241"),
            DnsLogEntry(id = 3, domain = "c.com", isBlocked = false, appName = "Unknown"),
            DnsLogEntry(id = 4, domain = "d.com", isBlocked = false, appName = "Chrome", resolvedIp = "13.107.139.11")
        )
        keepHot(vm.logs, vm.uiState)

        vm.setAppFilter(APP_FILTER_UNKNOWN)
        assertEquals(listOf(1L, 2L, 3L), vm.logs.value.map { it.id })
        // App query counts remain un-zeroed for Chrome even while filtering Unknown
        assertEquals(1, vm.uiState.value.appQueryCounts["Chrome"])
        assertEquals(3, vm.uiState.value.appQueryCounts[APP_FILTER_UNKNOWN])

        // Extended search matches resolvedIp
        vm.setAppFilter("")
        vm.setSearchQuery("13.107.139")
        assertEquals(listOf(4L), vm.logs.value.map { it.id })
    }

    @Test
    fun `multi-select app filter matches union of selected apps`() = runTest {
        table.value = listOf(
            entry(1, "a.com", false, app = "Chrome"),
            entry(2, "b.com", false, app = "Firefox"),
            entry(3, "c.com", false, app = "Slack")
        )
        keepHot(vm.logs, vm.appFilters)

        vm.toggleAppFilter("Chrome")
        assertEquals(listOf(1L), vm.logs.value.map { it.id })

        vm.toggleAppFilter("Slack")
        assertEquals(setOf("Chrome", "Slack"), vm.appFilters.value)
        assertEquals(listOf(1L, 3L), vm.logs.value.map { it.id })

        vm.toggleAppFilter("chrome")
        assertEquals(setOf("Slack"), vm.appFilters.value)
        assertEquals(listOf(3L), vm.logs.value.map { it.id })
    }

    @Test
    fun `bulk block skips raw IP and raw TCP entries`() = runTest {
        table.value = listOf(
            entry(1, "13.107.139.11", false),
            entry(2, "TCP 1.1.1.1:443", false),
            entry(3, "ads.example.com", false)
        )
        keepHot(vm.logs)
        vm.selectAllVisible()
        vm.settle { bulkBlockSelected() }
        assertEquals(listOf("||ads.example.com^"), ruleDao.rules.value.map { it.rule })
    }

    @Test
    fun `splitDomainForDisplay and extractFaviconRootDomain handle eTLD+1 and skip IPs or local hosts`() {
        assertEquals("browser.events.data." to "msn.com", splitDomainForDisplay("browser.events.data.msn.com"))
        assertEquals("mask-h2." to "icloud.com", splitDomainForDisplay("mask-h2.icloud.com"))
        assertEquals("" to "msn.com", splitDomainForDisplay("msn.com"))
        assertEquals("ads.news." to "zing.com.vn", splitDomainForDisplay("ads.news.zing.com.vn"))
        assertEquals("" to "13.107.139.11", splitDomainForDisplay("13.107.139.11"))

        assertEquals("msn.com", extractFaviconRootDomain("browser.events.data.msn.com"))
        assertEquals("zing.com.vn", extractFaviconRootDomain("ads.news.zing.com.vn"))
        assertEquals(null, extractFaviconRootDomain("13.107.139.11"))
        assertEquals(null, extractFaviconRootDomain("printer.local"))
        assertEquals(null, extractFaviconRootDomain("TCP 1.1.1.1:443"))
    }

    @Test
    fun `query type filter toggles and filters matching entries`() = runTest {
        table.value = listOf(
            DnsLogEntry(id = 1, domain = "a.com", isBlocked = false, queryType = "A"),
            DnsLogEntry(id = 2, domain = "b.com", isBlocked = true, queryType = "AAAA"),
            DnsLogEntry(id = 3, domain = "c.com", isBlocked = false, queryType = "HTTPS")
        )
        keepHot(vm.logs, vm.queryTypeFilter)

        vm.setQueryTypeFilter("AAAA")
        assertEquals("AAAA", vm.queryTypeFilter.value)
        assertEquals(listOf(2L), vm.logs.value.map { it.id })

        // Tapping same query type again clears it
        vm.setQueryTypeFilter("aaaa")
        assertEquals("", vm.queryTypeFilter.value)
        assertEquals(listOf(1L, 2L, 3L), vm.logs.value.map { it.id })
    }

    @Test
    fun `filterByBlockSourceOnly switches to blocked and toggles back cleanly`() = runTest {
        table.value = listOf(
            entry(1, "fw.com", true, by = FilterListRepository.BLOCK_REASON_FIREWALL),
            entry(2, "ad.com", true, by = "7"),
            entry(3, "ok.com", false, by = "")
        )
        keepHot(vm.logs, vm.filterStatus, vm.selectedBlockSources)

        vm.filterByBlockSourceOnly(BlockSource.FIREWALL)
        assertEquals(LogFilterStatus.BLOCKED, vm.filterStatus.value)
        assertEquals(setOf(BlockSource.FIREWALL), vm.selectedBlockSources.value)
        assertEquals(listOf(1L), vm.logs.value.map { it.id })

        // Calling again with same sole source restores all block sources
        vm.filterByBlockSourceOnly(BlockSource.FIREWALL)
        assertEquals(BlockSource.entries.toSet(), vm.selectedBlockSources.value)
        assertEquals(listOf(1L, 2L), vm.logs.value.map { it.id })
    }

    @Test
    fun `setGrouping updates grouping mode and resetAllFilters clears all filters`() = runTest {
        vm.setGrouping(LogGrouping.BY_DOMAIN)
        assertEquals(LogGrouping.BY_DOMAIN, vm.grouping.value)

        vm.setAppFilter("Chrome")
        vm.setQueryTypeFilter("HTTPS")
        vm.setFilterStatus(LogFilterStatus.BLOCKED)
        vm.setTimeRange(TimeRange.HOUR_1)
        vm.setSearchQuery("ads")
        vm.toggleBlockSource(BlockSource.FIREWALL)

        vm.resetAllFilters()
        assertEquals("", vm.appFilter.value)
        assertEquals("", vm.queryTypeFilter.value)
        assertEquals(LogFilterStatus.ALL, vm.filterStatus.value)
        assertEquals(TimeRange.ALL, vm.timeRange.value)
        assertEquals("", vm.searchQuery.value)
        assertEquals(BlockSource.entries.toSet(), vm.selectedBlockSources.value)
    }
}
