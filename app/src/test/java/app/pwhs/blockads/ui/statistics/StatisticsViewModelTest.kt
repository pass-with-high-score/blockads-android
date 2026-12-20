package app.pwhs.blockads.ui.statistics

import app.pwhs.blockads.data.dao.DnsLogDao
import app.pwhs.blockads.data.dao.FilterListDao
import app.pwhs.blockads.data.entities.AppStat
import app.pwhs.blockads.data.entities.BlockReasonRawStat
import app.pwhs.blockads.data.entities.FilterList
import app.pwhs.blockads.data.entities.TopBlockedDomain
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.ui.MainDispatcherRule
import app.pwhs.blockads.ui.keepHot
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import java.util.TimeZone

class StatisticsViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val originalZone = TimeZone.getDefault()
    private val day = 86_400_000L
    private val midnight = 20_000 * day
    private var now = midnight + day - 60_000 // 23:59 UTC
    private val dao: DnsLogDao = mockk(relaxed = true)
    private val filterListDao: FilterListDao = mockk(relaxed = true)

    @Before
    fun setUp() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    @After
    fun tearDown() = TimeZone.setDefault(originalZone)

    @Test
    fun `today counters query from local midnight`() {
        StatisticsViewModel(dao, filterListDao) { now }
        verify { dao.getTotalCountSince(midnight) }
        verify { dao.getBlockedCountSince(midnight) }
    }

    @Test
    fun `every stat mirrors its DAO flow`() = runTest {
        every { dao.getTotalCount() } returns flowOf(10)
        every { dao.getBlockedCount() } returns flowOf(4)
        every { dao.getTotalCountSince(any()) } returns flowOf(3)
        every { dao.getBlockedCountSince(any()) } returns flowOf(2)
        every { dao.getTopBlockedDomains(any()) } returns flowOf(listOf(TopBlockedDomain("ads.com", 9)))
        every { dao.getTopApps(any()) } returns flowOf(listOf(AppStat("Chrome", "com.android.chrome", 5, 2)))
        val vm = StatisticsViewModel(dao, filterListDao) { now }
        keepHot(
            vm.totalCount, vm.blockedCount, vm.todayTotal, vm.todayBlocked,
            vm.hourlyStats, vm.dailyStats, vm.weeklyStats, vm.monthlyStats,
            vm.topBlockedDomains, vm.topApps,
        )
        assertEquals(listOf(10, 4, 3, 2), listOf(vm.totalCount, vm.blockedCount, vm.todayTotal, vm.todayBlocked).map { it.value })
        assertEquals("ads.com", vm.topBlockedDomains.value.single().domain)
        assertEquals("Chrome", vm.topApps.value.single().appName)
    }

    @Test
    fun `countryTopDomains emits empty when no country selected and queries DAO when selected`() = runTest {
        val topList = listOf(app.pwhs.blockads.data.entities.CountryTopDomain("google.com", 20, 2))
        every { dao.getCountryTopDomainsSince("US", any()) } returns flowOf(topList)
        val vm = StatisticsViewModel(dao, filterListDao) { now }
        keepHot(vm.countryTopDomains, vm.selectedCountryIso)

        assertEquals(emptyList<app.pwhs.blockads.data.entities.CountryTopDomain>(), vm.countryTopDomains.value)
        assertEquals(null, vm.selectedCountryIso.value)

        vm.selectCountry("US")
        assertEquals("US", vm.selectedCountryIso.value)
        assertEquals("google.com", vm.countryTopDomains.value.single().domain)
        assertEquals(20, vm.countryTopDomains.value.single().count)
        assertEquals(2, vm.countryTopDomains.value.single().blockedCount)
    }

    @Test
    fun `blockReasons maps filter lists correctly including AD category`() = runTest {
        val filter1 = FilterList(id = 101, name = "AdGuard Base", url = "https://example.com/adguard", category = "AD")
        val filter2 = FilterList(id = 202, name = "EasyPrivacy", url = "https://example.com/easyprivacy", category = "PRIVACY")
        every { filterListDao.getAll() } returns flowOf(listOf(filter1, filter2))
        every { dao.getBlockReasonStatsSince(any()) } returns flowOf(
            listOf(
                BlockReasonRawStat(blockedBy = "101", count = 50),
                BlockReasonRawStat(blockedBy = "202", count = 30),
                BlockReasonRawStat(blockedBy = "firewall", count = 10)
            )
        )

        val vm = StatisticsViewModel(dao, filterListDao) { now }
        keepHot(vm.blockReasons)

        val reasons = vm.blockReasons.value
        assertEquals(3, reasons.size)

        val adReason = reasons.find { it.reasonKey == "101" }!!
        assertEquals("AdGuard Base", adReason.displayName)
        assertEquals(101L, adReason.filterId)
        assertEquals("AD", adReason.category)
        assertEquals(50, adReason.count)

        val privacyReason = reasons.find { it.reasonKey == "202" }!!
        assertEquals("EasyPrivacy", privacyReason.displayName)
        assertEquals(202L, privacyReason.filterId)
        assertEquals("PRIVACY", privacyReason.category)
        assertEquals(30, privacyReason.count)

        val firewallReason = reasons.find { it.reasonKey == "firewall" }!!
        assertEquals("App Firewall", firewallReason.displayName)
        assertEquals(null, firewallReason.filterId)
        assertEquals("FIREWALL", firewallReason.category)
        assertEquals(10, firewallReason.count)
    }

    @Test
    fun `blockReasons merges comma-containing custom rules into one entry and splits filter ids`() = runTest {
        val filter1 = FilterList(id = 101, name = "AdGuard Base", url = "https://example.com/adguard", category = "AD")
        val filter2 = FilterList(id = 202, name = "EasyPrivacy", url = "https://example.com/easyprivacy", category = "PRIVACY")
        every { filterListDao.getAll() } returns flowOf(listOf(filter1, filter2))
        every { dao.getBlockReasonStatsSince(any()) } returns flowOf(
            listOf(
                BlockReasonRawStat(blockedBy = "custom_rule:((NETWORK,UDP),(DST-PORT,443))", count = 1800),
                BlockReasonRawStat(blockedBy = "custom_rule:DOMAIN-SUFFIX,ads.com", count = 200),
                BlockReasonRawStat(blockedBy = "custom", count = 50),
                BlockReasonRawStat(blockedBy = "custom_rule", count = 25),
                BlockReasonRawStat(blockedBy = "101, 202", count = 40),
                BlockReasonRawStat(blockedBy = "101", count = 10)
            )
        )

        val vm = StatisticsViewModel(dao, filterListDao) { now }
        keepHot(vm.blockReasons)

        val reasons = vm.blockReasons.value
        assertEquals(3, reasons.size)

        val custom = reasons[0]
        assertEquals(BlockReasonAggregator.CUSTOM_RULE_KEY, custom.reasonKey)
        assertEquals("Custom Rules", custom.displayName)
        assertEquals("CUSTOM", custom.category)
        assertEquals(2075, custom.count)

        val ad = reasons.find { it.reasonKey == "101" }!!
        assertEquals(50, ad.count)
        val privacy = reasons.find { it.reasonKey == "202" }!!
        assertEquals(40, privacy.count)
    }

    @Ignore("known bug: todayStart is computed once, so 'today' counters keep counting from yesterday after midnight")
    @Test
    fun `today counters roll over at midnight`() = runTest {
        val vm = StatisticsViewModel(dao, filterListDao) { now }
        keepHot(vm.todayTotal)
        now += 120_000
        keepHot(vm.todayTotal)
        verify { dao.getTotalCountSince(midnight + day) }
    }
}

