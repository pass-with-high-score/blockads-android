package app.pwhs.blockads.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import app.pwhs.blockads.data.dao.FirewallRuleDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.FirewallRule
import app.pwhs.blockads.utils.FirewallScheduleTimes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.koin.core.context.GlobalContext
import timber.log.Timber
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

enum class FirewallDecision { BLOCKED, ALLOWED, UNDECIDED }

/**
 * Manages firewall rules and determines whether a given app's traffic
 * should be blocked based on network type (Wi-Fi/Mobile), schedule, and
 * (optionally) an interactive per-app permission prompt.
 */
class FirewallManager(
    private val context: Context,
    private val firewallRuleDao: FirewallRuleDao,
    private val promptEnabled: Boolean = false,
    private val promptManager: FirewallPromptManager? = null
) {

    // isEnabled = true -> blocked, isEnabled = false -> explicitly allowed by the user
    private val rulesCache = ConcurrentHashMap<String, FirewallRule>()
    @Volatile
    private var hasLoggedInitialLoad = false

    init {
        if (promptEnabled) promptManager?.attach(this)
    }

    /** Load all firewall rules (blocked and explicitly allowed) into memory. */
    suspend fun loadRules() {
        val snapshot = firewallRuleDao.getAllSnapshot()
        val activeKeys = HashSet<String>(snapshot.size)
        var changed = false
        for (rule in snapshot) {
            if (rulesCache.put(rule.packageName, rule) != rule) {
                changed = true
            }
            activeKeys.add(rule.packageName)
        }
        if (rulesCache.keys.retainAll(activeKeys)) {
            changed = true
        }
        if (!hasLoggedInitialLoad || changed) {
            hasLoggedInitialLoad = true
            Timber.d("Loaded ${rulesCache.size} firewall rules (prompt=$promptEnabled)")
        }
    }

    /** True when the engine must consult [shouldBlock]: a blocking rule exists or prompt mode is on. */
    fun hasActiveRules(): Boolean = promptEnabled || rulesCache.values.any {
        it.isEnabled && it.hasBlockingNetwork()
    }

    /**
     * Returns package names currently blocked by enabled rules for the active network
     * and schedule, without triggering interactive prompt-mode side effects.
     */
    fun getBlockedPackages(): Set<String> = buildSet {
        for (rule in rulesCache.values) {
            if (rule.isEnabled &&
                isBlockedOnCurrentNetwork(rule) &&
                (!rule.scheduleEnabled || isWithinSchedule(rule))
            ) {
                add(rule.packageName)
            }
        }
    }

    /** Returns package names currently blocked from accessing local network (LAN) ranges. */
    fun getLanBlockedPackages(): Set<String> = buildSet {
        for (rule in rulesCache.values) {
            if (rule.isEnabled &&
                rule.blockLan &&
                (!rule.scheduleEnabled || isWithinSchedule(rule))
            ) {
                add(rule.packageName)
            }
        }
    }

    fun decisionFor(packageName: String): FirewallDecision {
        val rule = rulesCache[packageName] ?: return FirewallDecision.UNDECIDED
        return if (rule.isEnabled) FirewallDecision.BLOCKED else FirewallDecision.ALLOWED
    }

    /** Applies a user decision in memory so it takes effect without a VPN restart. */
    fun applyRule(rule: FirewallRule) {
        rulesCache[rule.packageName] = rule
    }

    /**
     * Check if a given app (by package name) should be blocked right now.
     * @return true if the app should be blocked
     */
    fun shouldBlock(packageName: String): Boolean {
        if (packageName.isEmpty()) return false
        val rule = rulesCache[packageName] ?: return shouldBlockUndecided(packageName)
        if (!rule.isEnabled) return false
        if (!isBlockedOnCurrentNetwork(rule)) return false
        if (rule.scheduleEnabled && !isWithinSchedule(rule)) return false
        return true
    }

    // Undecided apps are held back until the user answers the prompt.
    private fun shouldBlockUndecided(packageName: String): Boolean {
        if (!promptEnabled) return false
        return promptManager?.onUndecidedRequest(packageName) ?: false
    }

    private fun isBlockedOnCurrentNetwork(rule: FirewallRule): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return true // No network → block
        val caps = cm.getNetworkCapabilities(network) ?: return true

        val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val isCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)

        return when {
            isWifi -> rule.blockWifi
            isCellular -> rule.blockMobileData || (rule.blockRoaming && isCellularRoaming(cm, caps))
            else -> rule.blockWifi || rule.blockMobileData // Other transports: block if either is set
        }
    }

    @Suppress("DEPRECATION")
    internal fun isCellularRoaming(
        cm: ConnectivityManager,
        caps: NetworkCapabilities,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Boolean = if (sdkInt >= Build.VERSION_CODES.P) {
        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING)
    } else {
        cm.activeNetworkInfo?.isRoaming == true
    }

    private fun isWithinSchedule(rule: FirewallRule): Boolean {
        val now = Calendar.getInstance()
        return isWithinSchedule(
            rule,
            now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE),
            now.get(Calendar.DAY_OF_WEEK)
        )
    }

    companion object {
        /** Builds a manager wired to the interactive prompt preference and loads its rules. */
        suspend fun create(
            context: Context,
            firewallRuleDao: FirewallRuleDao,
            appPrefs: AppPreferences,
            promptManager: FirewallPromptManager? = defaultPromptManager()
        ): FirewallManager {
            val promptEnabled = try {
                appPrefs.firewallPromptEnabled.first()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            return FirewallManager(context, firewallRuleDao, promptEnabled, promptManager).also { it.loadRules() }
        }

        // Null when Koin is not started (e.g. unit tests); prompt mode then degrades to allow.
        private fun defaultPromptManager(): FirewallPromptManager? =
            runCatching { GlobalContext.getOrNull()?.getOrNull<FirewallPromptManager>() }.getOrNull()

        internal fun isWithinSchedule(
            rule: FirewallRule,
            currentTime: Int,
            calendarDay: Int = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        ): Boolean {
            // java.util.Calendar: Sunday=1 ... Saturday=7. Convert to Monday-first bitmask.
            val todayIndex = (calendarDay + 5) % 7
            val todaySelected = (rule.scheduleDays and (1 shl todayIndex)) != 0
            val previousDayIndex = (todayIndex + 6) % 7
            val previousDaySelected = (rule.scheduleDays and (1 shl previousDayIndex)) != 0
            val previousCalendarDay = if (calendarDay == Calendar.SUNDAY) Calendar.SATURDAY else calendarDay - 1
            val windows = FirewallScheduleTimes.getForDays(rule, calendarDay, previousCalendarDay)
            val todayWindow = windows.getValue(calendarDay)
            val previousWindow = windows.getValue(previousCalendarDay)
            val continuesFromPreviousDay = previousDaySelected &&
                previousWindow.startTime > previousWindow.endTime &&
                currentTime <= previousWindow.endTime

            val activeToday = todaySelected && if (todayWindow.startTime <= todayWindow.endTime) {
                currentTime in todayWindow.startTime..todayWindow.endTime
            } else {
                // An overnight window belongs to the day it started on.
                currentTime >= todayWindow.startTime
            }
            return activeToday || continuesFromPreviousDay
        }
    }
}
