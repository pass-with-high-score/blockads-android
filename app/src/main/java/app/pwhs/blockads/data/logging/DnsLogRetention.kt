package app.pwhs.blockads.data.logging

import app.pwhs.blockads.data.dao.DnsLogDao
import timber.log.Timber

/**
 * The one DNS log retention policy. Every prune path — the periodic cleanup
 * worker, the daily maintenance pass and the log/settings screens — resolves its
 * cutoff here, so the stored setting means the same thing everywhere.
 */
object DnsLogRetention {

    /** Window used when the preference has not been set: short, never "keep everything". */
    const val DEFAULT_DAYS = 7

    /** Stored value for the explicit "keep everything" choice. */
    const val KEEP_ALL_DAYS = 0

    const val MILLIS_PER_DAY = 24L * 60 * 60 * 1000

    fun hasRetention(days: Int): Boolean = days > KEEP_ALL_DAYS

    fun cutoffMillis(days: Int, now: Long = System.currentTimeMillis()): Long =
        now - days.toLong() * MILLIS_PER_DAY

    /**
     * Deletes logs older than [days] and returns how many rows went away.
     * A no-op for the explicit keep-all choice, so no caller prunes behind the user's back.
     */
    suspend fun prune(dnsLogDao: DnsLogDao, days: Int, source: String): Int {
        if (!hasRetention(days)) return 0
        val pruned = dnsLogDao.deleteLogsOlderThan(cutoffMillis(days))
        if (pruned > 0) {
            Timber.d("%s: pruned %d DNS logs older than %d days", source, pruned, days)
        }
        return pruned
    }
}
