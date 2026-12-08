package app.pwhs.blockads.utils

import app.pwhs.blockads.data.entities.FirewallRule

/** One recurring daily window. Start/end are inclusive at minute precision. */
data class ScheduleTimeRange(
    val startHour: Int,
    val startMinute: Int,
    val endHour: Int,
    val endMinute: Int
) {
    init {
        require(startHour in 0..23 && endHour in 0..23)
        require(startMinute in 0..59 && endMinute in 0..59)
    }

    val startTime: Int get() = startHour * 60 + startMinute
    val endTime: Int get() = endHour * 60 + endMinute
}

/** Stores optional day-specific windows in a compact, backward-compatible Room TEXT field. */
object FirewallScheduleTimes {
    fun getForDay(rule: FirewallRule, calendarDay: Int): ScheduleTimeRange =
        getForDays(rule, calendarDay).getValue(calendarDay)

    /** Resolves multiple days from a single parse for the firewall's hot path. */
    fun getForDays(rule: FirewallRule, vararg calendarDays: Int): Map<Int, ScheduleTimeRange> {
        val overrides = parse(rule.scheduleDayOverrides)
        val fallback = ScheduleTimeRange(
            rule.scheduleStartHour.coerceIn(0, 23),
            rule.scheduleStartMinute.coerceIn(0, 59),
            rule.scheduleEndHour.coerceIn(0, 23),
            rule.scheduleEndMinute.coerceIn(0, 59)
        )
        return calendarDays.associateWith { day -> overrides[dayIndex(day)] ?: fallback }
    }

    fun setForDay(encoded: String, calendarDay: Int, window: ScheduleTimeRange): String {
        val values = parse(encoded).toMutableMap()
        values[dayIndex(calendarDay)] = window
        return encode(values)
    }

    fun normalize(encoded: String): String = encode(parse(encoded))

    private fun dayIndex(calendarDay: Int): Int {
        require(calendarDay in 1..7) { "Calendar day must be in 1..7" }
        // java.util.Calendar uses Sunday=1; persisted indices are Monday=0 through Sunday=6.
        return (calendarDay + 5) % 7
    }

    private fun parse(encoded: String): Map<Int, ScheduleTimeRange> = encoded
        .split('|')
        .mapNotNull { entry ->
            val index = entry.substringBefore('=', "").toIntOrNull()?.takeIf { it in 0..6 } ?: return@mapNotNull null
            val times = entry.substringAfter('=', "").split('-', limit = 2)
            if (times.size != 2) return@mapNotNull null
            val start = parseTime(times[0]) ?: return@mapNotNull null
            val end = parseTime(times[1]) ?: return@mapNotNull null
            index to ScheduleTimeRange(start.first, start.second, end.first, end.second)
        }
        .toMap()

    private fun parseTime(value: String): Pair<Int, Int>? {
        val parts = value.split(':', limit = 2)
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull()?.takeIf { it in 0..23 } ?: return null
        val minute = parts[1].toIntOrNull()?.takeIf { it in 0..59 } ?: return null
        return hour to minute
    }

    private fun encode(values: Map<Int, ScheduleTimeRange>): String = values
        .toSortedMap()
        .entries
        .joinToString("|") { (day, window) ->
            String.format(
                java.util.Locale.ROOT,
                "%d=%02d:%02d-%02d:%02d",
                day,
                window.startHour,
                window.startMinute,
                window.endHour,
                window.endMinute
            )
        }
}
