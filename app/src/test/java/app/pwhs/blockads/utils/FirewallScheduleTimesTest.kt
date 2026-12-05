package app.pwhs.blockads.utils

import app.pwhs.blockads.data.entities.FirewallRule
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class FirewallScheduleTimesTest {
    @Test
    fun `per-day windows override legacy hours only for that weekday`() {
        val override = FirewallScheduleTimes.setForDay(
            encoded = "",
            calendarDay = Calendar.MONDAY,
            window = ScheduleTimeRange(8, 30, 12, 0)
        )
        val rule = FirewallRule(packageName = "app", scheduleDayOverrides = override)

        assertEquals(ScheduleTimeRange(8, 30, 12, 0), FirewallScheduleTimes.getForDay(rule, Calendar.MONDAY))
        assertEquals(ScheduleTimeRange(22, 0, 6, 0), FirewallScheduleTimes.getForDay(rule, Calendar.TUESDAY))
    }

    @Test
    fun `updating one weekday preserves other weekday overrides`() {
        val monday = ScheduleTimeRange(8, 0, 9, 0)
        val tuesday = ScheduleTimeRange(15, 0, 19, 30)
        val overrides = FirewallScheduleTimes.setForDay(
            FirewallScheduleTimes.setForDay("", Calendar.MONDAY, monday),
            Calendar.TUESDAY,
            tuesday
        )
        val updated = FirewallScheduleTimes.setForDay(overrides, Calendar.MONDAY, ScheduleTimeRange(7, 0, 8, 0))
        val rule = FirewallRule(packageName = "app", scheduleDayOverrides = updated)

        assertEquals(ScheduleTimeRange(7, 0, 8, 0), FirewallScheduleTimes.getForDay(rule, Calendar.MONDAY))
        assertEquals(tuesday, FirewallScheduleTimes.getForDay(rule, Calendar.TUESDAY))
    }
}
