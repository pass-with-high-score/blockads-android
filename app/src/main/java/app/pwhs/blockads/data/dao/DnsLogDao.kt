package app.pwhs.blockads.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.pwhs.blockads.data.entities.AppNamePackage
import app.pwhs.blockads.data.entities.AppStat
import app.pwhs.blockads.data.entities.BlockReasonRawStat
import app.pwhs.blockads.data.entities.CountryStat
import app.pwhs.blockads.data.entities.CountryTopDomain
import app.pwhs.blockads.data.entities.DailyStat
import app.pwhs.blockads.data.entities.TopBlockedDomain
import app.pwhs.blockads.data.entities.DnsLogEntry
import app.pwhs.blockads.data.entities.HourlyStat
import app.pwhs.blockads.data.entities.MonthlyStat
import app.pwhs.blockads.data.entities.WeeklyStat
import app.pwhs.blockads.data.entities.WidgetStats
import kotlinx.coroutines.flow.Flow

@Dao
interface DnsLogDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: DnsLogEntry)

    @Query("SELECT * FROM dns_logs ORDER BY id DESC LIMIT :limit")
    fun getAll(limit: Int = DEFAULT_LOG_LIMIT): Flow<List<DnsLogEntry>>

    @Query("SELECT * FROM dns_logs WHERE isBlocked = 1 ORDER BY id DESC LIMIT :limit")
    fun getBlockedOnly(limit: Int = DEFAULT_LOG_LIMIT): Flow<List<DnsLogEntry>>

    @Query("SELECT * FROM dns_logs WHERE isBlocked = 0 ORDER BY id DESC LIMIT :limit")
    fun getAllowedOnly(limit: Int = DEFAULT_LOG_LIMIT): Flow<List<DnsLogEntry>>

    @Query("SELECT * FROM dns_logs WHERE timestamp > :since ORDER BY id DESC LIMIT :limit")
    fun getAllSince(since: Long, limit: Int = DEFAULT_LOG_LIMIT): Flow<List<DnsLogEntry>>

    @Query("SELECT * FROM dns_logs WHERE isBlocked = 1 AND timestamp > :since ORDER BY id DESC LIMIT :limit")
    fun getBlockedOnlySince(since: Long, limit: Int = DEFAULT_LOG_LIMIT): Flow<List<DnsLogEntry>>

    @Query("SELECT * FROM dns_logs WHERE isBlocked = 0 AND timestamp > :since ORDER BY id DESC LIMIT :limit")
    fun getAllowedOnlySince(since: Long, limit: Int = DEFAULT_LOG_LIMIT): Flow<List<DnsLogEntry>>

    @Query("SELECT DISTINCT appName FROM dns_logs WHERE appName != '' ORDER BY appName ASC")
    fun getDistinctAppNames(): Flow<List<String>>

    @Query("SELECT appName, MAX(packageName) AS packageName FROM dns_logs WHERE appName != '' AND packageName != '' GROUP BY appName")
    fun getDistinctAppPackages(): Flow<List<AppNamePackage>>

    @Query("SELECT * FROM dns_logs ORDER BY id DESC LIMIT :limit")
    fun getRecentLogs(limit: Int): Flow<List<DnsLogEntry>>

    @Query("SELECT COUNT(*) FROM dns_logs WHERE isBlocked = 1")
    fun getBlockedCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM dns_logs")
    fun getTotalCount(): Flow<Int>

    @Query("SELECT COALESCE(SUM(CASE WHEN isBlocked = 1 THEN 1 ELSE 0 END), 0) AS blocked, COUNT(*) AS total FROM dns_logs")
    suspend fun getWidgetStats(): WidgetStats

    @Query("SELECT COALESCE(SUM(CASE WHEN isBlocked = 1 THEN 1 ELSE 0 END), 0) AS blocked, COUNT(*) AS total FROM dns_logs WHERE timestamp > :since")
    suspend fun getWidgetStatsSince(since: Long): WidgetStats

    @Query(
        """
        SELECT (timestamp / 3600000) * 3600000 AS hour,
               COUNT(*) AS total,
               SUM(CASE WHEN isBlocked = 1 THEN 1 ELSE 0 END) AS blocked
        FROM dns_logs
        WHERE timestamp > :since
        GROUP BY hour
        ORDER BY hour ASC
    """
    )
    suspend fun getHourlyStatsForWidget(since: Long): List<HourlyStat>

    @Query(
        """
        SELECT domain, COUNT(*) AS count
        FROM dns_logs
        WHERE isBlocked = 1
        GROUP BY domain
        ORDER BY count DESC
        LIMIT :limit
    """
    )
    suspend fun getTopBlockedDomainsForWidget(limit: Int = 5): List<TopBlockedDomain>

    @Query("DELETE FROM dns_logs")
    suspend fun clearAll()

    @Query("DELETE FROM dns_logs WHERE timestamp < :beforeTimestamp")
    suspend fun deleteLogsOlderThan(beforeTimestamp: Long): Int

    @Query("SELECT * FROM dns_logs WHERE isBlocked = 1 ORDER BY id DESC LIMIT :limit")
    fun getRecentBlocked(limit: Int = 5): Flow<List<DnsLogEntry>>

    @Query(
        """
        SELECT (timestamp / 3600000) * 3600000 AS hour,
               COUNT(*) AS total,
               SUM(CASE WHEN isBlocked = 1 THEN 1 ELSE 0 END) AS blocked
        FROM dns_logs
        WHERE timestamp > :since
        GROUP BY hour
        ORDER BY hour ASC
    """
    )
    fun getHourlyStats(since: Long = System.currentTimeMillis() - 86400000): Flow<List<HourlyStat>>

    @Query(
        """
        SELECT (timestamp / 86400000) * 86400000 AS day,
               COUNT(*) AS total,
               SUM(CASE WHEN isBlocked = 1 THEN 1 ELSE 0 END) AS blocked
        FROM dns_logs
        WHERE timestamp > :since
        GROUP BY day
        ORDER BY day ASC
    """
    )
    fun getDailyStats(
        since: Long = System.currentTimeMillis() - 7 * 86_400_000L // 7 days in ms
    ): Flow<List<DailyStat>>

    @Query(
        """
        SELECT domain, COUNT(*) AS count
        FROM dns_logs
        WHERE isBlocked = 1
        GROUP BY domain
        ORDER BY count DESC
        LIMIT :limit
    """
    )
    fun getTopBlockedDomains(limit: Int = 10): Flow<List<TopBlockedDomain>>

    @Query(
        """
        SELECT appName, packageName,
               COUNT(*) AS totalQueries,
               SUM(CASE WHEN isBlocked = 1 THEN 1 ELSE 0 END) AS blockedQueries
        FROM dns_logs
        WHERE appName != ''
          AND (:since IS NULL OR timestamp > :since)
        GROUP BY appName, packageName
    """
    )
    fun getPerAppStats(since: Long? = null): Flow<List<AppStat>>
    @Query("""
        SELECT strftime('%Y-W%W', timestamp / 1000, 'unixepoch', 'localtime') AS week,
               COUNT(*) AS total,
               SUM(CASE WHEN isBlocked = 1 THEN 1 ELSE 0 END) AS blocked
        FROM dns_logs
        WHERE timestamp > :since
        GROUP BY week
        ORDER BY week ASC
    """
    )
    fun getWeeklyStats(
        since: Long = System.currentTimeMillis() - 28 * 86_400_000L
    ): Flow<List<WeeklyStat>>

    @Query(
        """
        SELECT strftime('%Y-%m', timestamp / 1000, 'unixepoch', 'localtime') AS month,
               COUNT(*) AS total,
               SUM(CASE WHEN isBlocked = 1 THEN 1 ELSE 0 END) AS blocked
        FROM dns_logs
        WHERE timestamp > :since
        GROUP BY month
        ORDER BY month ASC
    """
    )
    fun getMonthlyStats(
        since: Long = System.currentTimeMillis() - 365 * 86_400_000L
    ): Flow<List<MonthlyStat>>

    @Query(
        """
        SELECT appName, packageName, COUNT(*) AS totalQueries,
               SUM(CASE WHEN isBlocked = 1 THEN 1 ELSE 0 END) AS blockedQueries
        FROM dns_logs
        WHERE appName != ''
        GROUP BY appName, packageName
        ORDER BY totalQueries DESC
        LIMIT :limit
    """
    )
    fun getTopApps(limit: Int = 15): Flow<List<AppStat>>

    @Query("SELECT COUNT(*) FROM dns_logs WHERE timestamp > :since")
    fun getTotalCountSince(since: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM dns_logs WHERE isBlocked = 1 AND timestamp > :since")
    fun getBlockedCountSince(since: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM dns_logs WHERE isBlocked = 1 AND timestamp > :since")
    suspend fun getBlockedCountSinceSync(since: Long): Int

    @Query("SELECT COUNT(*) FROM dns_logs WHERE isBlocked = 1")
    suspend fun getBlockedCountSync(): Int
    @Query(
        """
        SELECT COUNT(*) FROM dns_logs WHERE isBlocked = 1
        AND (INSTR(',' || blockedBy || ',', ',' || :reason || ',') > 0
             OR blockedBy IN (SELECT CAST(id AS TEXT) FROM filter_lists WHERE category = :reason)
             OR (:reason = 'custom_rule' AND (LOWER(blockedBy) IN ('custom', 'custom_rule') OR LOWER(blockedBy) LIKE 'custom_rule:%'))
             OR (:reason = 'firewall' AND LOWER(blockedBy) IN ('firewall', 'connection'))
             OR (:reason = 'filter_list' AND LOWER(blockedBy) IN ('filter_list', 'ad', 'security')))
        """
    )
    fun getBlockedCountByReason(reason: String): Flow<Int>

    @Query(
        """
        SELECT COUNT(*) FROM dns_logs WHERE isBlocked = 1 AND timestamp > :since
        AND (INSTR(',' || blockedBy || ',', ',' || :reason || ',') > 0
             OR blockedBy IN (SELECT CAST(id AS TEXT) FROM filter_lists WHERE category = :reason)
             OR (:reason = 'custom_rule' AND (LOWER(blockedBy) IN ('custom', 'custom_rule') OR LOWER(blockedBy) LIKE 'custom_rule:%'))
             OR (:reason = 'firewall' AND LOWER(blockedBy) IN ('firewall', 'connection'))
             OR (:reason = 'filter_list' AND LOWER(blockedBy) IN ('filter_list', 'ad', 'security')))
        """
    )
    fun getBlockedCountByReasonSince(reason: String, since: Long): Flow<Int>

    @Query(
        """
        SELECT * FROM dns_logs WHERE isBlocked = 1
        AND (INSTR(',' || blockedBy || ',', ',' || :reason || ',') > 0
             OR blockedBy IN (SELECT CAST(id AS TEXT) FROM filter_lists WHERE category = :reason)
             OR (:reason = 'custom_rule' AND (LOWER(blockedBy) IN ('custom', 'custom_rule') OR LOWER(blockedBy) LIKE 'custom_rule:%'))
             OR (:reason = 'firewall' AND LOWER(blockedBy) IN ('firewall', 'connection'))
             OR (:reason = 'filter_list' AND LOWER(blockedBy) IN ('filter_list', 'ad', 'security')))
        ORDER BY id DESC
        LIMIT :limit
        """
    )
    fun getBlockedByReason(reason: String, limit: Int = DEFAULT_LOG_LIMIT): Flow<List<DnsLogEntry>>

    @Query(
        """
        SELECT * FROM dns_logs WHERE isBlocked = 1 AND timestamp > :since
        AND (INSTR(',' || blockedBy || ',', ',' || :reason || ',') > 0
             OR blockedBy IN (SELECT CAST(id AS TEXT) FROM filter_lists WHERE category = :reason)
             OR (:reason = 'custom_rule' AND (LOWER(blockedBy) IN ('custom', 'custom_rule') OR LOWER(blockedBy) LIKE 'custom_rule:%'))
             OR (:reason = 'firewall' AND LOWER(blockedBy) IN ('firewall', 'connection'))
             OR (:reason = 'filter_list' AND LOWER(blockedBy) IN ('filter_list', 'ad', 'security')))
        ORDER BY id DESC
        LIMIT :limit
        """
    )
    fun getBlockedByReasonSince(reason: String, since: Long, limit: Int = DEFAULT_LOG_LIMIT): Flow<List<DnsLogEntry>>

    @Query(
        """
        SELECT countryCode, COUNT(*) AS count
        FROM dns_logs
        WHERE countryCode != '' AND timestamp > :since
        GROUP BY countryCode
        ORDER BY count DESC
        """
    )
    fun getCountryStatsSince(since: Long): Flow<List<CountryStat>>

    @Query(
        """
        SELECT countryCode, COUNT(*) AS count
        FROM dns_logs
        WHERE countryCode != ''
        GROUP BY countryCode
        ORDER BY count DESC
        """
    )
    fun getAllCountryStats(): Flow<List<CountryStat>>

    @Query(
        """
        SELECT blockedBy, COUNT(*) AS count
        FROM dns_logs
        WHERE isBlocked = 1 AND blockedBy != '' AND timestamp > :since
        GROUP BY blockedBy
        ORDER BY count DESC
        """
    )
    fun getBlockReasonStatsSince(since: Long): Flow<List<BlockReasonRawStat>>

    @Query(
        """
        SELECT blockedBy, COUNT(*) AS count
        FROM dns_logs
        WHERE isBlocked = 1 AND blockedBy != ''
        GROUP BY blockedBy
        ORDER BY count DESC
        """
    )
    fun getAllBlockReasonStats(): Flow<List<BlockReasonRawStat>>

    @Query(
        """
        SELECT domain, COUNT(*) AS count,
               SUM(CASE WHEN isBlocked = 1 THEN 1 ELSE 0 END) AS blockedCount,
               MAX(appName) AS appName
        FROM dns_logs
        WHERE UPPER(countryCode) = UPPER(:countryCode) AND timestamp > :since
        GROUP BY domain
        ORDER BY (CASE WHEN domain LIKE 'TCP %' OR domain LIKE 'UDP %' THEN 1 ELSE 0 END) ASC, count DESC
        LIMIT :limit
        """
    )
    fun getCountryTopDomainsSince(
        countryCode: String,
        since: Long,
        limit: Int = 10
    ): Flow<List<CountryTopDomain>>

    @Query(
        """
        SELECT domain, COUNT(*) AS count,
               SUM(CASE WHEN isBlocked = 1 THEN 1 ELSE 0 END) AS blockedCount,
               MAX(appName) AS appName
        FROM dns_logs
        WHERE UPPER(countryCode) = UPPER(:countryCode)
        GROUP BY domain
        ORDER BY (CASE WHEN domain LIKE 'TCP %' OR domain LIKE 'UDP %' THEN 1 ELSE 0 END) ASC, count DESC
        LIMIT :limit
        """
    )
    fun getAllCountryTopDomains(
        countryCode: String,
        limit: Int = 10
    ): Flow<List<CountryTopDomain>>
    @Query(
        """
        SELECT domain, COUNT(*) AS count,
               SUM(CASE WHEN isBlocked = 1 THEN 1 ELSE 0 END) AS blockedCount,
               MAX(appName) AS appName
        FROM dns_logs
        WHERE packageName = :packageName
        GROUP BY domain
        ORDER BY blockedCount DESC, count DESC
        LIMIT :limit
        """
    )
    fun getAppTopDomains(
        packageName: String,
        limit: Int = 20
    ): Flow<List<CountryTopDomain>>

    companion object {
        // Caps single-query result size safely below Android's 2MB CursorWindow limit.
        const val DEFAULT_LOG_LIMIT = 1500
    }
}
