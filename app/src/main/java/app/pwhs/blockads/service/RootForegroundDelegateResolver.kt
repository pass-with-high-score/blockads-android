package app.pwhs.blockads.service

import android.content.Context
import android.os.SystemClock
import tunnel.ForegroundDelegateChecker
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Resolves transient ad-SDK delegate bypasses in Root Proxy mode.
 *
 * When a user whitelists an app (for example, a game that shows rewarded ads),
 * ad requests are often issued by system/Play-Services helper processes
 * (`com.google.android.gms`, `com.android.vending`, WebView, `android`, or
 * unattributed `netd` UID 0) rather than the whitelisted app's own UID.
 *
 * Those helper processes are NEVER globally whitelisted: blocked queries from
 * them are allowed only while a whitelisted app is actively focused in the
 * foreground, and always answered with TTL=0 so Android's shared `netd` DNS
 * cache never leaks them to non-whitelisted apps.
 */
class RootForegroundDelegateResolver(
    private val context: Context,
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
) : ForegroundDelegateChecker {

    @Volatile
    private var whitelistedPackages: Set<String> = emptySet()

    private val delegateUidCache = ConcurrentHashMap<Int, Boolean>()

    // Guards in-memory cache fields only (never held across root shell calls
    // so main-thread clearCache() / onDestroy() never blocks).
    private val foregroundLock = Any()

    // Serializes background dumpsys refreshes so concurrent DNS queries share one shell call.
    private val refreshLock = Any()

    private val cacheGeneration = AtomicLong(0L)

    @Volatile
    private var cachedForegroundPkg: String? = null

    @Volatile
    private var cachedForegroundAtMs: Long = -1L

    fun updateWhitelistedPackages(packages: Set<String>) {
        whitelistedPackages = packages.toSet()
        if (packages.isEmpty()) {
            cacheGeneration.incrementAndGet()
            synchronized(foregroundLock) {
                cachedForegroundPkg = null
                cachedForegroundAtMs = -1L
            }
        }
    }

    fun clearCache() {
        delegateUidCache.clear()
        cacheGeneration.incrementAndGet()
        synchronized(foregroundLock) {
            cachedForegroundPkg = null
            cachedForegroundAtMs = -1L
        }
    }

    override fun checkDelegateBypass(uid: Long): String {
        val wl = whitelistedPackages
        if (wl.isEmpty()) return ""

        val uidInt = uid.toInt()
        if (uidInt < 0 || !isAdDelegateUid(uidInt)) return ""

        val fg = getForegroundPackageCached() ?: return ""
        return if (fg in wl) fg else ""
    }

    internal fun isAdDelegateUid(uid: Int): Boolean {
        if (uid == 0) return true
        delegateUidCache[uid]?.let { return it }

        val pm = context.packageManager
        val pkgs = runCatching { pm.getPackagesForUid(uid) }.getOrNull().orEmpty()
        val fallbackPkgs = if (pkgs.isEmpty() && uid >= 100_000) {
            runCatching { pm.getPackagesForUid(uid % 100_000) }.getOrNull().orEmpty()
        } else {
            emptyArray()
        }
        val isDelegate = pkgs.any { it in AD_DELEGATE_PACKAGES } ||
            fallbackPkgs.any { it in AD_DELEGATE_PACKAGES }
        if (delegateUidCache.size < MAX_DELEGATE_CACHE) {
            delegateUidCache[uid] = isDelegate
        }
        return isDelegate
    }

    private fun getForegroundPackageCached(): String? {
        val now = clockMs()
        val cachedAt = cachedForegroundAtMs
        if (cachedAt >= 0L && now - cachedAt < FOREGROUND_CACHE_TTL_MS) {
            return cachedForegroundPkg
        }
        synchronized(refreshLock) {
            val recheckNow = clockMs()
            val recheckAt = cachedForegroundAtMs
            if (recheckAt >= 0L && recheckNow - recheckAt < FOREGROUND_CACHE_TTL_MS) {
                return cachedForegroundPkg
            }
            val gen = cacheGeneration.get()
            val fg = runCatching {
                val res = IptablesManager.shell.exec(DUMPSYS_FOCUS_CMD)
                parseFocusedPackage(res.out)
            }.getOrNull()
            synchronized(foregroundLock) {
                if (cacheGeneration.get() == gen) {
                    cachedForegroundPkg = fg
                    cachedForegroundAtMs = clockMs()
                }
            }
            return fg
        }
    }

    companion object {
        internal const val FOREGROUND_CACHE_TTL_MS = 1_500L
        private const val MAX_DELEGATE_CACHE = 512
        internal const val DUMPSYS_FOCUS_CMD =
            "dumpsys window displays 2>/dev/null | grep -E 'mFocusedApp|mCurrentFocus'"

        internal val AD_DELEGATE_PACKAGES = setOf(
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.android.vending",
            "com.google.android.webview",
            "com.android.webview",
            "com.google.android.adservices.api",
            "com.android.adservices.api",
            "com.google.android.trichromelibrary",
            "android",
        )

        private val FOCUSED_APP_RE =
            Regex("""mFocusedApp=ActivityRecord\{[^}]*\s+u\d+\s+([a-zA-Z0-9._]+)/""")
        private val CURRENT_FOCUS_RE =
            Regex("""mCurrentFocus=Window\{[^}]*\s+u\d+\s+([a-zA-Z0-9._]+)/""")

        /**
         * Extracts the active foreground app package from `dumpsys window displays`.
         * Prefers `mFocusedApp` over `mCurrentFocus` so pulling down the notification
         * shade or showing a system dialog still identifies the underlying app.
         */
        internal fun parseFocusedPackage(lines: List<String>): String? {
            var currentFocusFallback: String? = null
            for (line in lines) {
                val focused = FOCUSED_APP_RE.find(line)?.groupValues?.getOrNull(1)
                if (!focused.isNullOrBlank()) return focused
                if (currentFocusFallback == null) {
                    val cur = CURRENT_FOCUS_RE.find(line)?.groupValues?.getOrNull(1)
                    if (!cur.isNullOrBlank()) currentFocusFallback = cur
                }
            }
            return currentFocusFallback
        }
    }
}
