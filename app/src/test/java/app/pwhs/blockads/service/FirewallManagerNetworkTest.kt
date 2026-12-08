package app.pwhs.blockads.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import android.os.Build
import app.pwhs.blockads.data.dao.FirewallRuleDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.FirewallRule
import app.pwhs.blockads.utils.FirewallScheduleTimes
import app.pwhs.blockads.utils.ScheduleTimeRange
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class FirewallManagerNetworkTest {

    private enum class Net { NONE, NO_CAPS, WIFI, CELLULAR, CELLULAR_ROAMING, ETHERNET }

    private var net = Net.WIFI
    private val network: Network = mockk()
    @Suppress("DEPRECATION")
    private val activeInfo: NetworkInfo = mockk {
        every { isRoaming } answers { net == Net.CELLULAR_ROAMING }
    }
    @Suppress("DEPRECATION")
    private val cm: ConnectivityManager = mockk {
        every { activeNetwork } answers { if (net == Net.NONE) null else network }
        every { activeNetworkInfo } answers { if (net == Net.NONE) null else activeInfo }
        every { getNetworkCapabilities(network) } answers {
            if (net == Net.NO_CAPS) null else mockk<NetworkCapabilities> {
                every { hasTransport(any()) } returns false
                every { hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } returns (net == Net.WIFI)
                every { hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } returns (net == Net.CELLULAR || net == Net.CELLULAR_ROAMING)
                every { hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING) } returns (net != Net.CELLULAR_ROAMING)
            }
        }
    }
    private val context: Context = mockk { every { getSystemService(Context.CONNECTIVITY_SERVICE) } returns cm }
    private var rules = listOf<FirewallRule>()
    private val dao: FirewallRuleDao = mockk { coEvery { getAllSnapshot() } answers { rules } }

    private suspend fun manager(vararg r: FirewallRule) = FirewallManager(context, dao).also {
        rules = r.toList()
        it.loadRules()
    }

    private fun rule(
        pkg: String = "app",
        wifi: Boolean = true,
        mobile: Boolean = true,
        roaming: Boolean = false,
        enabled: Boolean = true
    ) = FirewallRule(
        packageName = pkg,
        blockWifi = wifi,
        blockMobileData = mobile,
        blockRoaming = roaming,
        isEnabled = enabled
    )

    @Test
    fun `unknown, empty and disabled packages pass`() = runTest {
        val m = manager(rule(enabled = false, pkg = "off"))
        assertFalse(m.shouldBlock(""))
        assertFalse(m.shouldBlock("unknown"))
        assertFalse(m.shouldBlock("off"))
    }

    @Test
    fun `wifi and cellular follow their own flags`() = runTest {
        val m = manager(rule("wifiOnly", wifi = true, mobile = false), rule("mobileOnly", wifi = false, mobile = true))
        net = Net.WIFI
        assertTrue(m.shouldBlock("wifiOnly"))
        assertFalse(m.shouldBlock("mobileOnly"))
        net = Net.CELLULAR
        assertFalse(m.shouldBlock("wifiOnly"))
        assertTrue(m.shouldBlock("mobileOnly"))
    }

    @Test
    fun `roaming rule blocks only on roaming cellular when mobile is allowed`() = runTest {
        val m = manager(rule("roamOnly", wifi = false, mobile = false, roaming = true))
        net = Net.WIFI
        assertFalse(m.shouldBlock("roamOnly"))
        net = Net.CELLULAR
        assertFalse(m.shouldBlock("roamOnly"))
        net = Net.CELLULAR_ROAMING
        assertTrue(m.shouldBlock("roamOnly"))
    }

    @Test
    fun `getLanBlockedPackages returns enabled blockLan packages respecting schedule`() = runTest {
        val now = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
        val away = (now + 180) % 1440
        val m = manager(
            FirewallRule(packageName = "lanOnly", blockWifi = false, blockMobileData = false, blockLan = true, isEnabled = true),
            FirewallRule(packageName = "lanDisabled", blockLan = true, isEnabled = false),
            FirewallRule(packageName = "noLan", blockLan = false, isEnabled = true),
            FirewallRule(
                packageName = "lanOutsideSchedule",
                blockLan = true,
                scheduleEnabled = true,
                scheduleStartHour = away / 60,
                scheduleStartMinute = away % 60,
                scheduleEndHour = away / 60,
                scheduleEndMinute = away % 60,
                isEnabled = true
            )
        )
        assertEquals(setOf("lanOnly"), m.getLanBlockedPackages())
    }

    @Test
    fun `isCellularRoaming checks NET_CAPABILITY_NOT_ROAMING on API 28+ and activeNetworkInfo below`() = runTest {
        val m = manager()
        net = Net.CELLULAR_ROAMING
        val roamingCaps = cm.getNetworkCapabilities(network)!!
        assertTrue(m.isCellularRoaming(cm, roamingCaps, sdkInt = Build.VERSION_CODES.P))
        assertTrue(m.isCellularRoaming(cm, roamingCaps, sdkInt = Build.VERSION_CODES.O))

        net = Net.CELLULAR
        val homeCaps = cm.getNetworkCapabilities(network)!!
        assertFalse(m.isCellularRoaming(cm, homeCaps, sdkInt = Build.VERSION_CODES.P))
        assertFalse(m.isCellularRoaming(cm, homeCaps, sdkInt = Build.VERSION_CODES.O))
    }

    @Test
    fun `other transports block when either flag is set`() = runTest {
        val m = manager(rule("either", wifi = false, mobile = true), rule("neither", wifi = false, mobile = false))
        net = Net.ETHERNET
        assertTrue(m.shouldBlock("either"))
        assertFalse(m.shouldBlock("neither"))
    }

    @Test
    fun `no network or no capabilities blocks`() = runTest {
        val m = manager(rule(wifi = false, mobile = false))
        net = Net.NONE
        assertTrue(m.shouldBlock("app"))
        net = Net.NO_CAPS
        assertTrue(m.shouldBlock("app"))
    }

    @Test
    fun `schedule is limited to selected weekdays`() {
        val rule = rule().copy(
            scheduleEnabled = true,
            scheduleStartHour = 9,
            scheduleStartMinute = 0,
            scheduleEndHour = 17,
            scheduleEndMinute = 0,
            scheduleDays = FirewallRule.DAY_MONDAY or FirewallRule.DAY_WEDNESDAY
        )

        assertTrue(FirewallManager.isWithinSchedule(rule, 10 * 60, Calendar.MONDAY))
        assertFalse(FirewallManager.isWithinSchedule(rule, 10 * 60, Calendar.TUESDAY))
        assertTrue(FirewallManager.isWithinSchedule(rule, 10 * 60, Calendar.WEDNESDAY))
    }

    @Test
    fun `overnight schedule carries into the next day only when previous day is selected`() {
        val rule = rule().copy(
            scheduleEnabled = true,
            scheduleStartHour = 22,
            scheduleEndHour = 6,
            scheduleDays = FirewallRule.DAY_MONDAY
        )

        assertTrue(FirewallManager.isWithinSchedule(rule, 23 * 60, Calendar.MONDAY))
        assertTrue(FirewallManager.isWithinSchedule(rule, 5 * 60, Calendar.TUESDAY))
        assertFalse(FirewallManager.isWithinSchedule(rule, 5 * 60, Calendar.WEDNESDAY))
    }

    @Test
    fun `each selected weekday uses its own time window`() {
        val overrides = FirewallScheduleTimes.setForDay(
            FirewallScheduleTimes.setForDay("", Calendar.MONDAY, ScheduleTimeRange(8, 0, 10, 0)),
            Calendar.TUESDAY,
            ScheduleTimeRange(15, 0, 18, 0)
        )
        val rule = rule().copy(
            scheduleEnabled = true,
            scheduleDays = FirewallRule.DAY_MONDAY or FirewallRule.DAY_TUESDAY,
            scheduleDayOverrides = overrides
        )

        assertTrue(FirewallManager.isWithinSchedule(rule, 9 * 60, Calendar.MONDAY))
        assertFalse(FirewallManager.isWithinSchedule(rule, 16 * 60, Calendar.MONDAY))
        assertTrue(FirewallManager.isWithinSchedule(rule, 16 * 60, Calendar.TUESDAY))
        assertFalse(FirewallManager.isWithinSchedule(rule, 9 * 60, Calendar.TUESDAY))
    }

    @Test
    fun `overnight per-day window ends at the previous days end time`() {
        val overrides = FirewallScheduleTimes.setForDay(
            FirewallScheduleTimes.setForDay("", Calendar.MONDAY, ScheduleTimeRange(22, 0, 6, 0)),
            Calendar.TUESDAY,
            ScheduleTimeRange(12, 0, 14, 0)
        )
        val rule = rule().copy(
            scheduleEnabled = true,
            scheduleDays = FirewallRule.DAY_MONDAY or FirewallRule.DAY_TUESDAY,
            scheduleDayOverrides = overrides
        )

        assertTrue(FirewallManager.isWithinSchedule(rule, 5 * 60, Calendar.TUESDAY))
        assertFalse(FirewallManager.isWithinSchedule(rule, 7 * 60, Calendar.TUESDAY))
        assertTrue(FirewallManager.isWithinSchedule(rule, 13 * 60, Calendar.TUESDAY))
    }

    @Test
    fun `schedule gates an otherwise matching rule`() = runTest {
        val now = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
        val away = (now + 180) % 1440
        val allDay = rule("allDay").copy(scheduleEnabled = true, scheduleStartHour = 0, scheduleStartMinute = 0, scheduleEndHour = 23, scheduleEndMinute = 59)
        val elsewhen = rule("elsewhen").copy(
            scheduleEnabled = true,
            scheduleStartHour = away / 60, scheduleStartMinute = away % 60,
            scheduleEndHour = away / 60, scheduleEndMinute = away % 60,
        )
        val m = manager(allDay, elsewhen)
        assertTrue(m.shouldBlock("allDay"))
        assertFalse(m.shouldBlock("elsewhen"))
    }

    @Test
    fun `reloading replaces the cached rules`() = runTest {
        val m = manager(rule("first"))
        rules = listOf(rule("second"))
        m.loadRules()
        assertFalse(m.shouldBlock("first"))
        assertTrue(m.shouldBlock("second"))
        assertEquals(setOf("second"), m.getBlockedPackages())
    }

    @Test
    fun `getBlockedPackages filters by network and schedule without triggering prompt mode`() = runTest {
        val now = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
        val away = (now + 180) % 1440
        val prompt: FirewallPromptManager = mockk(relaxed = true)
        rules = listOf(
            rule("wifiOnly", wifi = true, mobile = false),
            rule("mobileOnly", wifi = false, mobile = true),
            rule("allowed", wifi = true, mobile = true, enabled = false),
            rule("outsideSchedule").copy(
                scheduleEnabled = true,
                scheduleStartHour = away / 60,
                scheduleStartMinute = away % 60,
                scheduleEndHour = away / 60,
                scheduleEndMinute = away % 60,
            )
        )
        val m = FirewallManager(context, dao, promptEnabled = true, promptManager = prompt).also {
            it.loadRules()
        }

        net = Net.WIFI
        assertEquals(setOf("wifiOnly"), m.getBlockedPackages())

        net = Net.CELLULAR
        assertEquals(setOf("mobileOnly"), m.getBlockedPackages())

        verify(exactly = 0) { prompt.onUndecidedRequest(any()) }
    }

    @Test
    fun `create rethrows CancellationException from firewallPromptEnabled`() = runTest {
        val appPrefs: AppPreferences = mockk {
            every { firewallPromptEnabled } returns flow {
                throw CancellationException("cancelled")
            }
        }
        var caught: CancellationException? = null
        try {
            FirewallManager.create(context, dao, appPrefs, promptManager = null)
        } catch (e: CancellationException) {
            caught = e
        }
        assertTrue(caught != null)
    }
}
