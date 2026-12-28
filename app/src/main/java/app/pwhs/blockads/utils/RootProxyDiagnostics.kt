package app.pwhs.blockads.utils

import app.pwhs.blockads.service.IptablesManager
import app.pwhs.blockads.service.RootProxyService
import app.pwhs.blockads.service.RootTproxyClient

/**
 * Collects Root Proxy service state and read-only iptables/routing snapshots for
 * diagnostic reports without ever spawning a new `su` prompt.
 */
internal object RootProxyDiagnostics {

    fun collectStatusLines(): String {
        val state = RootProxyService.state.value
        val startTs = RootProxyService.startTimestamp
        val uptime = if (startTs > 0L) {
            ProcessExitDiagnostics.formatDuration((System.currentTimeMillis() - startTs).coerceAtLeast(0L))
        } else {
            "N/A"
        }
        return buildString {
            appendLine("  Root Proxy State: $state")
            appendLine("  Root Proxy Uptime: $uptime")
            appendLine(
                "  Root TPROXY:      ipv4=${RootProxyService.isIpv4TproxyActiveSnapshot}, " +
                    "ipv6=${RootProxyService.isIpv6TproxyActiveSnapshot}, " +
                    "connected=${RootTproxyClient.isConnected}, " +
                    "liveWhitelist=${RootProxyService.isLiveWhitelistActive}"
            )
        }
    }

    /**
     * Captures read-only private DNS, `ip -4 rule`, and packet counters for BlockAds
     * DNS chains ONLY when a cached root shell already exists (never prompts for root).
     */
    fun collectIptablesSnapshot(): String? {
        val cached = runCatching { IptablesManager.shell.cachedShell() }.getOrNull()
        if (cached == null || !cached.isRoot) return null

        val cmd = listOf(
            "echo 'private_dns_mode='$(settings get global private_dns_mode 2>/dev/null)",
            "echo '--- ip -4 rule (top 20) ---'",
            "ip -4 rule show 2>/dev/null | head -n 20",
            "echo '--- iptables mangle DNS4 ---'",
            "iptables -w -t mangle -L BLOCKADS_DNS4_OUT -v -n 2>/dev/null || echo '(no BLOCKADS_DNS4_OUT)'",
            "iptables -w -t mangle -L BLOCKADS_DNS4_PRE -v -n 2>/dev/null || echo '(no BLOCKADS_DNS4_PRE)'",
            "echo '--- iptables nat DNS ---'",
            "iptables -w -t nat -L BLOCKADS_DNS -v -n 2>/dev/null || echo '(no BLOCKADS_DNS)'",
        ).joinToString("; ")

        val result = runCatching { IptablesManager.shell.exec(cmd) }.getOrNull() ?: return null
        if (result.out.isEmpty()) return null
        return result.out.joinToString("\n")
    }
}
