package app.pwhs.blockads.data.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "firewall_rules",
    indices = [Index(value = ["packageName"], unique = true)]
)
data class FirewallRule(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val packageName: String,
    val blockWifi: Boolean = true,
    val blockMobileData: Boolean = true,
    val blockRoaming: Boolean = false,
    val blockLan: Boolean = false,
    val scheduleEnabled: Boolean = false,
    val scheduleStartHour: Int = 22,
    val scheduleStartMinute: Int = 0,
    val scheduleEndHour: Int = 6,
    val scheduleEndMinute: Int = 0,
    /** Monday-first bitmask; all days preserves the legacy every-day schedule. */
    val scheduleDays: Int = ALL_DAYS,
    val isEnabled: Boolean = true,
    /** Optional per-day windows encoded as 0=08:00-12:00|1=22:00-06:00 (Monday-first). */
    val scheduleDayOverrides: String = ""
) {
    fun hasBlockingNetwork(): Boolean = blockWifi || blockMobileData || blockRoaming || blockLan

    companion object {
        const val DAY_MONDAY = 1 shl 0
        const val DAY_TUESDAY = 1 shl 1
        const val DAY_WEDNESDAY = 1 shl 2
        const val DAY_THURSDAY = 1 shl 3
        const val DAY_FRIDAY = 1 shl 4
        const val DAY_SATURDAY = 1 shl 5
        const val DAY_SUNDAY = 1 shl 6
        const val ALL_DAYS = DAY_MONDAY or DAY_TUESDAY or DAY_WEDNESDAY or DAY_THURSDAY or DAY_FRIDAY or DAY_SATURDAY or DAY_SUNDAY
    }
}