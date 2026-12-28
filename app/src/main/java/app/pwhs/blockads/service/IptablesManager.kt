package app.pwhs.blockads.service

import android.content.Context
import app.pwhs.blockads.utils.LibsuRootShell
import app.pwhs.blockads.utils.RootShell
import timber.log.Timber

/**
 * Manages iptables rules for Root/Proxy mode.
 * Redirects all outbound DNS traffic (port 53 UDP/TCP) to the local
 * Go engine at 127.0.0.1:15353, excluding this app's own UID to prevent
 * infinite redirect loops.
 *
 * Uses a custom chain (BLOCKADS_DNS) for clean setup/teardown.
 *
 * Architecture:
 * - nat table:    REDIRECT port 53 → 15353 (DNS interception)
 * - filter table: REJECT port 853 (block DoT to force plain DNS)
 * - filter table: BLOCKADS_FIREWALL per-app UID REJECT enforcement
 * - settings:     Disable Android Private DNS (forces port 53 fallback)
 */
object IptablesManager {

    private const val CHAIN = "BLOCKADS_DNS"
    private const val CHAIN_FILTER = "BLOCKADS_DOT"
    private const val CHAIN_HTTP = "BLOCKADS_HTTP"
    private const val CHAIN_HTTP_FILTER = "BLOCKADS_HTTP_FILTER"
    private const val CHAIN_HTTP_V6 = "BLOCKADS_HTTP6"
    private const val CHAIN_DNS4_OUT = "BLOCKADS_DNS4_OUT"
    private const val CHAIN_DNS4_PRE = "BLOCKADS_DNS4_PRE"
    private const val CHAIN_DNS6_OUT = "BLOCKADS_DNS6_OUT"
    private const val CHAIN_DNS6_PRE = "BLOCKADS_DNS6_PRE"
    internal const val CHAIN_FIREWALL = "BLOCKADS_FIREWALL"
    private const val LOCAL_DNS_PORT = 15353
    private const val LOCAL_HTTP_PORT = 15354
    internal const val LOCAL_DNS6_TPROXY_PORT = 15355
    internal const val LOCAL_DNS_BYPASS_PORT = 15356
    internal const val LOCAL_DNS_UID_PORT = 15357
    private const val TPROXY_MARK = "0x200000/0x200000"
    private const val TPROXY_BYPASS_MARK = "0x400000/0x400000"
    private const val TPROXY_ROUTE_TABLE = "153"
    private const val TPROXY_RULE_PREF = "5000"
    private const val LEGACY_TPROXY_RULE_PREF = "10500"
    private val PROTECTED_FIREWALL_UIDS = setOf(0, 1000, 1073)

    @Volatile
    internal var shell: RootShell = LibsuRootShell

    @Volatile
    var lastIpv4TproxyActive: Boolean = false
        private set

    @Volatile
    var lastIpv6TproxyActive: Boolean = false
        private set

    /**
     * Ensure the cached libsu main shell actually has root.
     *
     * libsu creates the main shell once and caches it for the process
     * lifetime. If the first shell was created while the su daemon wasn't
     * ready yet (typical right after boot), a non-root `sh` gets cached and
     * every subsequent command silently runs without root — retries can
     * never succeed. Closing the poisoned shell forces libsu to build a
     * fresh one that attempts `su` again.
     */
    fun ensureRootShell(): Boolean {
        val cached = shell.cachedShell()
        if (cached != null && cached.isRoot) return true

        if (cached != null) {
            try {
                cached.close()
            } catch (e: Exception) {
                Timber.w(e, "Failed to close non-root shell")
            }
        }

        val fresh = shell.mainShell()
        Timber.d("Recreated libsu main shell, isRoot=${fresh.isRoot}")
        return fresh.isRoot
    }

    /**
     * Actively request root access. This will trigger the Magisk/KernelSU
     * permission prompt if it hasn't been granted yet.
     */
    fun isRootAvailable(): Boolean {
        // Explicitly trigger 'su' so Magisk/KernelSU shows the permission prompt
        val result = shell.exec("su -c id")
        return result.isSuccess && result.out.any { it.contains("uid=0") }
    }

    /**
     * Apply iptables rules to redirect DNS traffic and enforce per-app firewall rules.
     *
     * @param context App context (used to get UID)
     * @param blockDoT If true, blocks DoT (port 853) to force DNS fallback to port 53
     * @param whitelistUids UIDs of whitelisted apps whose DNS must bypass the
     *        redirect entirely — the Root-mode equivalent of VPN mode's
     *        addDisallowedApplication (#150)
     * @param blockedUids UIDs of apps blocked by the firewall in `filter OUTPUT`
     * @return true if at least IPv4 rules succeeded
     */
    private val LAN_CIDRS_V4 = listOf(
        "10.0.0.0/8",
        "172.16.0.0/12",
        "192.168.0.0/16",
        "169.254.0.0/16",
        "224.0.0.0/4",
        "255.255.255.255/32"
    )
    private val LAN_CIDRS_V6 = listOf(
        "fc00::/7",
        "fe80::/10",
        "ff00::/8"
    )

    fun setupRules(
        context: Context,
        blockDoT: Boolean = true,
        whitelistUids: Collection<Int> = emptyList(),
        blockedUids: Collection<Int> = emptyList(),
        lanBlockedUids: Collection<Int> = emptyList(),
        httpsFiltering: Boolean = false,
        browserUids: Collection<Int> = emptyList(),
        ipv6TproxyActive: Boolean = false,
        ipv4TproxyActive: Boolean = false,
        blockQuic: Boolean = true,
        blockWebRtc: Boolean = false,
    ): Boolean {
        val uid = context.applicationInfo.uid
        val targetBlockedUids = filterBlockedUids(uid, blockedUids)
        val targetLanUids = filterBlockedUids(uid, lanBlockedUids).filterNot { it in targetBlockedUids }
        Timber.d(
            "Setting up iptables rules for UID=$uid, blockDoT=$blockDoT, https=$httpsFiltering, " +
                "browsers=${browserUids.size}, whitelistUids=$whitelistUids, blockedUidsCount=${targetBlockedUids.size}, lanBlockedUidsCount=${targetLanUids.size}"
        )

        // Always teardown first (idempotent)
        teardownRules()
        lastIpv4TproxyActive = false
        lastIpv6TproxyActive = false

        // ══════════════════════════════════════════════════════════════
        // Step 0: Disable Android Private DNS so system uses port 53
        // This is CRITICAL — without this, Android 9+ uses DoT (853)
        // and our port 53 redirect never sees traffic.
        // ══════════════════════════════════════════════════════════════
        shell.exec("settings put global private_dns_mode off")
        Timber.d("Disabled Android Private DNS (forced plain DNS mode)")

        // ══════════════════════════════════════════════════════════════
        // Step 1: nat table — REDIRECT port 53 → local engine
        //
        // NOTE: We run each iptables command individually so that a single
        // failure (e.g. chain already exists) doesn't abort the entire setup.
        // ══════════════════════════════════════════════════════════════
        var ipv4TproxyOk = false
        if (ipv4TproxyActive) {
            val tproxy4Commands = buildIpv4TproxyCommands(
                uid = uid,
                whitelistUids = whitelistUids,
                tproxyPort = LOCAL_DNS6_TPROXY_PORT,
                exemptWhitelistedUids = false,
            )
            ipv4TproxyOk = true
            for (cmd in tproxy4Commands) {
                val result = shell.exec(cmd)
                if (!result.isSuccess) {
                    Timber.e("IPv4 TPROXY cmd FAILED: [$cmd] err=${result.err} out=${result.out}")
                    ipv4TproxyOk = false
                }
            }
            if (ipv4TproxyOk) {
                Timber.d("IPv4 TPROXY DNS setup SUCCESS (port $LOCAL_DNS6_TPROXY_PORT)")
            } else {
                Timber.w("IPv4 TPROXY DNS setup failed — falling back to iptables nat REDIRECT")
                shell.exec(
                    "iptables -w -t mangle -D OUTPUT -j $CHAIN_DNS4_OUT 2>/dev/null",
                    "iptables -w -t mangle -F $CHAIN_DNS4_OUT 2>/dev/null",
                    "iptables -w -t mangle -X $CHAIN_DNS4_OUT 2>/dev/null",
                    "iptables -w -t mangle -D PREROUTING -j $CHAIN_DNS4_PRE 2>/dev/null",
                    "iptables -w -t mangle -F $CHAIN_DNS4_PRE 2>/dev/null",
                    "iptables -w -t mangle -X $CHAIN_DNS4_PRE 2>/dev/null",
                    "while ip -4 rule del pref $TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done",
                    "while ip -4 rule del pref $LEGACY_TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done",
                    "ip -4 route flush table $TPROXY_ROUTE_TABLE 2>/dev/null",
                )
            }
        }
        lastIpv4TproxyActive = ipv4TproxyOk

        val ipv4Commands = buildIpv4Commands(
            uid = uid,
            blockDoT = blockDoT,
            whitelistUids = whitelistUids,
            httpsFiltering = httpsFiltering,
            browserUids = browserUids,
            includeDnsRedirect = !ipv4TproxyOk,
            blockQuic = blockQuic,
        )

        var ipv4Success = true
        for (cmd in ipv4Commands) {
            val result = shell.exec(cmd)
            if (!result.isSuccess) {
                Timber.e("IPv4 iptables cmd FAILED: [$cmd] err=${result.err} out=${result.out}")
                ipv4Success = false
                // Don't break — continue applying remaining rules so partial state is maximised
            }
        }

        if (ipv4Success) {
            Timber.d("IPv4 iptables setup SUCCESS")
        } else {
            Timber.e("IPv4 iptables setup had failures (see individual logs above)")
        }

        // ══════════════════════════════════════════════════════════════
        // IPv6 — when TPROXY is active, prefer mangle+TPROXY so NETLINK_SOCK_DIAG
        // per-app whitelisting works uniformly on IPv6 too (even if nat exists).
        // On TPROXY failure, roll back partial mangle/policy-route rules and
        // fall back to ip6tables -t nat REDIRECT when supported.
        // ══════════════════════════════════════════════════════════════
        var ipv6TproxyOk = false
        if (ipv6TproxyActive) {
            val tproxyCommands = buildIpv6TproxyCommands(
                uid = uid,
                whitelistUids = whitelistUids,
                tproxyPort = LOCAL_DNS6_TPROXY_PORT,
                exemptWhitelistedUids = false,
            )
            ipv6TproxyOk = true
            for (cmd in tproxyCommands) {
                val result = shell.exec(cmd)
                if (!result.isSuccess) {
                    Timber.e("IPv6 TPROXY cmd FAILED: [$cmd] err=${result.err} out=${result.out}")
                    ipv6TproxyOk = false
                }
            }
            if (ipv6TproxyOk) {
                Timber.d("IPv6 TPROXY DNS setup SUCCESS (port $LOCAL_DNS6_TPROXY_PORT)")
            } else {
                Timber.w("IPv6 TPROXY DNS setup failed — rolling back and trying ip6tables nat fallback")
                shell.exec(
                    "ip6tables -w -t mangle -D OUTPUT -j $CHAIN_DNS6_OUT 2>/dev/null",
                    "ip6tables -w -t mangle -F $CHAIN_DNS6_OUT 2>/dev/null",
                    "ip6tables -w -t mangle -X $CHAIN_DNS6_OUT 2>/dev/null",
                    "ip6tables -w -t mangle -D PREROUTING -j $CHAIN_DNS6_PRE 2>/dev/null",
                    "ip6tables -w -t mangle -F $CHAIN_DNS6_PRE 2>/dev/null",
                    "ip6tables -w -t mangle -X $CHAIN_DNS6_PRE 2>/dev/null",
                    "while ip -6 rule del pref $TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done",
                    "while ip -6 rule del pref $LEGACY_TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done",
                    "ip -6 route flush table $TPROXY_ROUTE_TABLE 2>/dev/null",
                )
            }
        }
        lastIpv6TproxyActive = ipv6TproxyOk

        val ipv6Commands = buildIpv6Commands(
            uid = uid,
            blockDoT = blockDoT,
            whitelistUids = whitelistUids,
            httpsFiltering = httpsFiltering,
            browserUids = browserUids,
            includeDnsRedirect = !ipv6TproxyOk,
            blockQuic = blockQuic,
        )

        for (cmd in ipv6Commands) {
            val result = shell.exec(cmd)
            if (!result.isSuccess) {
                Timber.w("IPv6 ip6tables cmd FAILED (ignoring): [$cmd] err=${result.err}")
            }
        }

        val hasFirewallRules = targetBlockedUids.isNotEmpty() || targetLanUids.isNotEmpty()
        val firewallOk = if (!hasFirewallRules) {
            true
        } else {
            applyFirewallRules(uid, targetBlockedUids, targetLanUids)
        }

        if (blockWebRtc) {
            IptablesTunnelRules.syncStunRules(uid, whitelistUids, true, shell)
        }
        IptablesTunnelRules.activeSpec?.let { IptablesTunnelRules.syncTunnelRules(it, shell) }

        // Verify rules are actually in place
        val verified = isActive() && (!hasFirewallRules || isFirewallActive())
        if (verified) {
            Timber.d("iptables rules verified active")
        } else {
            Timber.e("iptables rules NOT active after setup — root may have been denied")
        }

        return ipv4Success && firewallOk && verified
    }

    /**
     * Atomically update only the DoT-blocking [CHAIN_FILTER] chain (IPv4 and IPv6)
     * when whitelisted apps change live without restarting the Root Proxy engine.
     */
    fun syncDotWhitelistRules(
        context: Context,
        whitelistUids: Collection<Int>,
    ): Boolean {
        val uid = context.applicationInfo.uid
        val sanitized = whitelistUids.asSequence()
            .filter { it > 0 && it != uid }
            .distinct()
            .sorted()
            .toList()
        val v4Ok = applyDotChain("iptables", "iptables-restore", uid, sanitized)
        val v6AttemptedOk = applyDotChain("ip6tables", "ip6tables-restore", uid, sanitized)
        val v6Ok = v6AttemptedOk || !isIpv6FilterSupported()
        return v4Ok && v6Ok
    }

    private fun applyDotChain(
        bin: String,
        restoreBin: String,
        uid: Int,
        whitelistUids: List<Int>,
    ): Boolean {
        val waitCmd = buildDotRestoreShellCommand(bin, restoreBin, uid, whitelistUids, waitFlag = true)
        if (shell.exec(waitCmd).isSuccess) return true
        val noWaitCmd = buildDotRestoreShellCommand(bin, restoreBin, uid, whitelistUids, waitFlag = false)
        if (shell.exec(noWaitCmd).isSuccess) return true

        val fallback = buildList {
            add("$bin -w -t filter -N $CHAIN_FILTER 2>/dev/null || true")
            add("$bin -w -t filter -F $CHAIN_FILTER")
            add("$bin -w -t filter -A $CHAIN_FILTER -m owner --uid-owner $uid -j RETURN")
            for (wUid in whitelistUids) {
                add("$bin -w -t filter -A $CHAIN_FILTER -m owner --uid-owner $wUid -j RETURN")
            }
            add("$bin -w -t filter -A $CHAIN_FILTER -p tcp --dport 853 -j REJECT")
            add("$bin -w -t filter -C OUTPUT -j $CHAIN_FILTER 2>/dev/null || $bin -w -t filter -A OUTPUT -j $CHAIN_FILTER")
        }
        return fallback.all { shell.exec(it).isSuccess }
    }

    internal fun buildDotRestoreShellCommand(
        bin: String,
        restoreBin: String,
        uid: Int,
        whitelistUids: Collection<Int>,
        waitFlag: Boolean = true,
    ): String {
        val sanitized = whitelistUids.asSequence()
            .filter { it > 0 && it != uid }
            .distinct()
            .sorted()
            .toList()
        val restoreArgs = if (waitFlag) "--noflush -w" else "--noflush"
        fun rules(includeJump: Boolean) = buildList {
            add("*filter")
            add(":$CHAIN_FILTER - [0:0]")
            add("-A $CHAIN_FILTER -m owner --uid-owner $uid -j RETURN")
            for (wUid in sanitized) {
                add("-A $CHAIN_FILTER -m owner --uid-owner $wUid -j RETURN")
            }
            add("-A $CHAIN_FILTER -p tcp --dport 853 -j REJECT")
            if (includeJump) {
                add("-A OUTPUT -j $CHAIN_FILTER")
            }
            add("COMMIT")
        }.joinToString("\n")
        return buildString {
            appendLine("if $bin -w -t filter -C OUTPUT -j $CHAIN_FILTER 2>/dev/null; then")
            appendLine("$restoreBin $restoreArgs <<'BLOCKADS_EOF'")
            appendLine(rules(includeJump = false))
            appendLine("BLOCKADS_EOF")
            appendLine("else")
            appendLine("$restoreBin $restoreArgs <<'BLOCKADS_EOF'")
            appendLine(rules(includeJump = true))
            appendLine("BLOCKADS_EOF")
            append("fi")
        }
    }

    /**
     * Atomically update only the per-app [CHAIN_FIREWALL] chain (IPv4 and IPv6)
     * without disturbing [CHAIN], [CHAIN_FILTER], or Android Private DNS settings.
     */
    fun syncFirewallRules(
        context: Context,
        blockedUids: Collection<Int>,
        lanBlockedUids: Collection<Int> = emptyList()
    ): Boolean {
        val uid = context.applicationInfo.uid
        val targetUids = filterBlockedUids(uid, blockedUids)
        val targetLanUids = filterBlockedUids(uid, lanBlockedUids).filterNot { it in targetUids }
        Timber.d("Syncing $CHAIN_FIREWALL rules for ownUid=$uid, targetUidsCount=${targetUids.size}, lanUidsCount=${targetLanUids.size}")

        if (targetUids.isEmpty() && targetLanUids.isEmpty()) {
            val teardown = firewallTeardownCommands()
            shell.exec(*teardown.toTypedArray())
            return true
        }

        val applied = applyFirewallRules(uid, targetUids, targetLanUids)
        val verified = isFirewallActive()
        if (!verified) {
            Timber.e("$CHAIN_FIREWALL rules NOT active after sync")
        }
        return applied && verified
    }

    private fun applyFirewallRules(uid: Int, targetUids: List<Int>, targetLanUids: List<Int> = emptyList()): Boolean {
        val ipv4Ok = applyFirewallChain("iptables", "iptables-restore", uid, targetUids, targetLanUids, isIpv6 = false)
        val ipv6AttemptedOk = applyFirewallChain("ip6tables", "ip6tables-restore", uid, targetUids, targetLanUids, isIpv6 = true)
        val ipv6Ok = ipv6AttemptedOk || !isIpv6FilterSupported()
        if (!ipv6Ok) {
            Timber.e("IPv6 $CHAIN_FIREWALL update failed while ip6tables filter is supported")
        }
        return ipv4Ok && ipv6Ok
    }

    private fun applyFirewallChain(
        bin: String,
        restoreBin: String,
        uid: Int,
        targetUids: List<Int>,
        targetLanUids: List<Int>,
        isIpv6: Boolean
    ): Boolean {
        val restoreWaitCmd = buildFirewallRestoreShellCommand(bin, restoreBin, uid, targetUids, waitFlag = true, lanBlockedUids = targetLanUids, isIpv6 = isIpv6)
            ?: return true
        val restoreWaitResult = shell.exec(restoreWaitCmd)
        if (restoreWaitResult.isSuccess) return true
        Timber.w(
            "$restoreBin --noflush -w failed, retrying without -w: err=${restoreWaitResult.err} out=${restoreWaitResult.out}"
        )

        val restoreNoWaitCmd = buildFirewallRestoreShellCommand(bin, restoreBin, uid, targetUids, waitFlag = false, lanBlockedUids = targetLanUids, isIpv6 = isIpv6)
            ?: return true
        val restoreNoWaitResult = shell.exec(restoreNoWaitCmd)
        if (restoreNoWaitResult.isSuccess) return true
        Timber.w(
            "$restoreBin --noflush failed, falling back to individual $bin commands: " +
                "err=${restoreNoWaitResult.err} out=${restoreNoWaitResult.out}"
        )

        shell.exec(*firewallTeardownCommandsFor(bin).toTypedArray())
        val commands = buildFirewallCommands(bin, uid, targetUids, targetLanUids, isIpv6)
        var allSucceeded = true
        for (cmd in commands) {
            var result = shell.exec(cmd)
            if (!result.isSuccess) {
                Timber.w("$bin firewall cmd failed, retrying once: [$cmd] err=${result.err} out=${result.out}")
                result = shell.exec(cmd)
                if (!result.isSuccess) {
                    Timber.e("$bin firewall cmd FAILED after retry: [$cmd] err=${result.err} out=${result.out}")
                    allSucceeded = false
                }
            }
        }
        return allSucceeded
    }

    private fun isIpv6FilterSupported(): Boolean =
        shell.exec("ip6tables -w -t filter -L OUTPUT -n >/dev/null 2>&1").isSuccess

    /**
     * Check whether the kernel supports the IPv6 `nat` table (`CONFIG_IP6_NF_NAT`).
     * Stock Android GKI kernels generally return false here.
     */
    fun isIpv6NatSupported(): Boolean =
        shell.exec("ip6tables -w -t nat -L OUTPUT -n >/dev/null 2>&1").isSuccess

    /**
     * Remove all BlockAds iptables rules and restore Private DNS.
     * Safe to call multiple times. Uses 2>/dev/null to suppress errors.
     */
    fun teardownRules(): Boolean {
        lastIpv4TproxyActive = false
        lastIpv6TproxyActive = false
        val commands = teardownCommands()
        shell.exec(*commands.toTypedArray())
        Timber.d("iptables teardown done, Private DNS restored")
        return true
    }

    internal fun filterBlockedUids(ownUid: Int, blockedUids: Collection<Int>): List<Int> =
        blockedUids.asSequence()
            .filter { it > 0 && it != ownUid && it !in PROTECTED_FIREWALL_UIDS }
            .distinct()
            .sorted()
            .toList()

    internal fun buildIpv4Commands(
        uid: Int,
        blockDoT: Boolean,
        whitelistUids: Collection<Int>,
        blockedUids: Collection<Int> = emptyList(),
        httpsFiltering: Boolean = false,
        browserUids: Collection<Int> = emptyList(),
        includeDnsRedirect: Boolean = true,
        blockQuic: Boolean = true,
    ): List<String> = buildList {
        if (includeDnsRedirect) {
            // Create chain (may fail if leftover — that's OK)
            add("iptables -w -t nat -N $CHAIN 2>/dev/null || true")
            // Skip our own app's traffic (prevents infinite loop)
            add("iptables -w -t nat -A $CHAIN -m owner --uid-owner $uid -j RETURN")
            // Skip whitelisted apps — their DNS goes straight upstream
            for (wUid in whitelistUids) {
                add("iptables -w -t nat -A $CHAIN -m owner --uid-owner $wUid -j RETURN")
            }
            // Redirect UDP DNS → local engine
            add("iptables -w -t nat -A $CHAIN -p udp --dport 53 -j REDIRECT --to-ports $LOCAL_DNS_PORT")
            // Redirect TCP DNS → local engine
            add("iptables -w -t nat -A $CHAIN -p tcp --dport 53 -j REDIRECT --to-ports $LOCAL_DNS_PORT")
            // Hook into OUTPUT chain
            add("iptables -w -t nat -A OUTPUT -j $CHAIN")
        }

        if (httpsFiltering && browserUids.isNotEmpty()) {
            add("iptables -w -t nat -N $CHAIN_HTTP 2>/dev/null || true")
            add("iptables -w -t nat -A $CHAIN_HTTP -m owner --uid-owner $uid -j RETURN")
            for (wUid in whitelistUids) {
                add("iptables -w -t nat -A $CHAIN_HTTP -m owner --uid-owner $wUid -j RETURN")
            }
            for (bUid in browserUids) {
                add("iptables -w -t nat -A $CHAIN_HTTP -m owner --uid-owner $bUid -p tcp --dport 80 -j REDIRECT --to-ports $LOCAL_HTTP_PORT")
                add("iptables -w -t nat -A $CHAIN_HTTP -m owner --uid-owner $bUid -p tcp --dport 443 -j REDIRECT --to-ports $LOCAL_HTTP_PORT")
            }
            add("iptables -w -t nat -A OUTPUT -j $CHAIN_HTTP")

            if (blockQuic) {
                // Dedicated filter chain for rejecting QUIC (UDP 443) so teardown removes every rule cleanly.
                add("iptables -w -t filter -N $CHAIN_HTTP_FILTER 2>/dev/null || true")
                add("iptables -w -t filter -A $CHAIN_HTTP_FILTER -m owner --uid-owner $uid -j RETURN")
                for (wUid in whitelistUids) {
                    add("iptables -w -t filter -A $CHAIN_HTTP_FILTER -m owner --uid-owner $wUid -j RETURN")
                }
                for (bUid in browserUids) {
                    add("iptables -w -t filter -A $CHAIN_HTTP_FILTER -m owner --uid-owner $bUid -p udp --dport 443 -j REJECT")
                }
                add("iptables -w -t filter -A OUTPUT -j $CHAIN_HTTP_FILTER")
            }
        }

        if (blockDoT) {
            // filter table — DROP port 853 (DoT)
            add("iptables -w -t filter -N $CHAIN_FILTER 2>/dev/null || true")
            add("iptables -w -t filter -A $CHAIN_FILTER -m owner --uid-owner $uid -j RETURN")
            for (wUid in whitelistUids) {
                add("iptables -w -t filter -A $CHAIN_FILTER -m owner --uid-owner $wUid -j RETURN")
            }
            add("iptables -w -t filter -A $CHAIN_FILTER -p tcp --dport 853 -j REJECT")
            add("iptables -w -t filter -A OUTPUT -j $CHAIN_FILTER")
        }

        addAll(buildFirewallIpv4Commands(uid, blockedUids))
    }

    internal fun buildIpv6Commands(
        uid: Int,
        blockDoT: Boolean,
        whitelistUids: Collection<Int>,
        blockedUids: Collection<Int> = emptyList(),
        httpsFiltering: Boolean = false,
        browserUids: Collection<Int> = emptyList(),
        includeDnsRedirect: Boolean = true,
        blockQuic: Boolean = true,
    ): List<String> = buildList {
        if (includeDnsRedirect) {
            add("ip6tables -w -t nat -N $CHAIN 2>/dev/null || true")
            add("ip6tables -w -t nat -A $CHAIN -m owner --uid-owner $uid -j RETURN")
            for (wUid in whitelistUids) {
                add("ip6tables -w -t nat -A $CHAIN -m owner --uid-owner $wUid -j RETURN")
            }
            add("ip6tables -w -t nat -A $CHAIN -p udp --dport 53 -j REDIRECT --to-ports $LOCAL_DNS_PORT")
            add("ip6tables -w -t nat -A $CHAIN -p tcp --dport 53 -j REDIRECT --to-ports $LOCAL_DNS_PORT")
            add("ip6tables -w -t nat -A OUTPUT -j $CHAIN")
        }

        if (blockDoT) {
            add("ip6tables -w -t filter -N $CHAIN_FILTER 2>/dev/null || true")
            add("ip6tables -w -t filter -A $CHAIN_FILTER -m owner --uid-owner $uid -j RETURN")
            for (wUid in whitelistUids) {
                add("ip6tables -w -t filter -A $CHAIN_FILTER -m owner --uid-owner $wUid -j RETURN")
            }
            add("ip6tables -w -t filter -A $CHAIN_FILTER -p tcp --dport 853 -j REJECT")
            add("ip6tables -w -t filter -A OUTPUT -j $CHAIN_FILTER")
        }

        if (httpsFiltering && browserUids.isNotEmpty()) {
            add("ip6tables -w -t filter -N $CHAIN_HTTP_V6 2>/dev/null || true")
            add("ip6tables -w -t filter -A $CHAIN_HTTP_V6 -m owner --uid-owner $uid -j RETURN")
            for (wUid in whitelistUids) {
                add("ip6tables -w -t filter -A $CHAIN_HTTP_V6 -m owner --uid-owner $wUid -j RETURN")
            }
            for (bUid in browserUids) {
                add("ip6tables -w -t filter -A $CHAIN_HTTP_V6 -m owner --uid-owner $bUid -p tcp -m multiport --dports 80,443 -j REJECT --reject-with tcp-reset")
                if (blockQuic) {
                    add("ip6tables -w -t filter -A $CHAIN_HTTP_V6 -m owner --uid-owner $bUid -p udp --dport 443 -j REJECT --reject-with icmp6-port-unreachable")
                }
            }
            add("ip6tables -w -t filter -A OUTPUT -j $CHAIN_HTTP_V6")
        }

        addAll(buildFirewallIpv6Commands(uid, blockedUids))
    }

    internal fun buildIpv4TproxyCommands(
        uid: Int,
        whitelistUids: Collection<Int>,
        tproxyPort: Int = LOCAL_DNS6_TPROXY_PORT,
        exemptWhitelistedUids: Boolean = true,
    ): List<String> = buildList {
        add("ip -4 route replace local 0.0.0.0/0 dev lo table $TPROXY_ROUTE_TABLE")
        add("ip -4 rule add pref $TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE")
        add("iptables -w -t mangle -N $CHAIN_DNS4_OUT 2>/dev/null || true")
        add("iptables -w -t mangle -A $CHAIN_DNS4_OUT -m owner --uid-owner $uid -j RETURN")
        add("iptables -w -t mangle -A $CHAIN_DNS4_OUT -m mark --mark $TPROXY_BYPASS_MARK -j RETURN")
        if (exemptWhitelistedUids) {
            for (wUid in whitelistUids) {
                add("iptables -w -t mangle -A $CHAIN_DNS4_OUT -m owner --uid-owner $wUid -j RETURN")
            }
        }
        add("iptables -w -t mangle -A $CHAIN_DNS4_OUT -d 127.0.0.0/8 -j RETURN")
        add("iptables -w -t mangle -A $CHAIN_DNS4_OUT -p udp --dport 53 -j MARK --set-xmark $TPROXY_MARK")
        add("iptables -w -t mangle -A $CHAIN_DNS4_OUT -p tcp --dport 53 -j MARK --set-xmark $TPROXY_MARK")
        add("iptables -w -t mangle -A OUTPUT -j $CHAIN_DNS4_OUT")
        add("iptables -w -t mangle -N $CHAIN_DNS4_PRE 2>/dev/null || true")
        add("iptables -w -t mangle -A $CHAIN_DNS4_PRE -i lo -p udp --dport 53 -m mark --mark $TPROXY_MARK -j TPROXY --on-port $tproxyPort --tproxy-mark $TPROXY_MARK")
        add("iptables -w -t mangle -A $CHAIN_DNS4_PRE -i lo -p tcp --dport 53 -m mark --mark $TPROXY_MARK -j TPROXY --on-port $tproxyPort --tproxy-mark $TPROXY_MARK")
        add("iptables -w -t mangle -A PREROUTING -j $CHAIN_DNS4_PRE")
    }

    internal fun buildIpv6TproxyCommands(
        uid: Int,
        whitelistUids: Collection<Int>,
        tproxyPort: Int = LOCAL_DNS6_TPROXY_PORT,
        exemptWhitelistedUids: Boolean = true,
    ): List<String> = buildList {
        add("ip -6 route replace local ::/0 dev lo table $TPROXY_ROUTE_TABLE")
        add("ip -6 rule add pref $TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE")
        add("ip6tables -w -t mangle -N $CHAIN_DNS6_OUT 2>/dev/null || true")
        add("ip6tables -w -t mangle -A $CHAIN_DNS6_OUT -m owner --uid-owner $uid -j RETURN")
        add("ip6tables -w -t mangle -A $CHAIN_DNS6_OUT -m mark --mark $TPROXY_BYPASS_MARK -j RETURN")
        if (exemptWhitelistedUids) {
            for (wUid in whitelistUids) {
                add("ip6tables -w -t mangle -A $CHAIN_DNS6_OUT -m owner --uid-owner $wUid -j RETURN")
            }
        }
        add("ip6tables -w -t mangle -A $CHAIN_DNS6_OUT -d ::1/128 -j RETURN")
        add("ip6tables -w -t mangle -A $CHAIN_DNS6_OUT -p udp --dport 53 -j MARK --set-xmark $TPROXY_MARK")
        add("ip6tables -w -t mangle -A $CHAIN_DNS6_OUT -p tcp --dport 53 -j MARK --set-xmark $TPROXY_MARK")
        add("ip6tables -w -t mangle -A OUTPUT -j $CHAIN_DNS6_OUT")
        add("ip6tables -w -t mangle -N $CHAIN_DNS6_PRE 2>/dev/null || true")
        add("ip6tables -w -t mangle -A $CHAIN_DNS6_PRE -i lo -p udp --dport 53 -m mark --mark $TPROXY_MARK -j TPROXY --on-port $tproxyPort --tproxy-mark $TPROXY_MARK")
        add("ip6tables -w -t mangle -A $CHAIN_DNS6_PRE -i lo -p tcp --dport 53 -m mark --mark $TPROXY_MARK -j TPROXY --on-port $tproxyPort --tproxy-mark $TPROXY_MARK")
        add("ip6tables -w -t mangle -A PREROUTING -j $CHAIN_DNS6_PRE")
    }

    internal fun buildFirewallIpv4Commands(
        uid: Int,
        blockedUids: Collection<Int>,
        lanBlockedUids: Collection<Int> = emptyList()
    ): List<String> = buildFirewallCommands("iptables", uid, blockedUids, lanBlockedUids, isIpv6 = false)

    internal fun buildFirewallIpv6Commands(
        uid: Int,
        blockedUids: Collection<Int>,
        lanBlockedUids: Collection<Int> = emptyList()
    ): List<String> = buildFirewallCommands("ip6tables", uid, blockedUids, lanBlockedUids, isIpv6 = true)

    private fun buildFirewallCommands(
        bin: String,
        uid: Int,
        blockedUids: Collection<Int>,
        lanBlockedUids: Collection<Int> = emptyList(),
        isIpv6: Boolean = false
    ): List<String> {
        val targetUids = filterBlockedUids(uid, blockedUids)
        val targetLanUids = filterBlockedUids(uid, lanBlockedUids).filterNot { it in targetUids }
        if (targetUids.isEmpty() && targetLanUids.isEmpty()) return emptyList()
        val lanCidrs = if (isIpv6) LAN_CIDRS_V6 else LAN_CIDRS_V4
        return buildList {
            add("$bin -w -t filter -N $CHAIN_FIREWALL 2>/dev/null || true")
            add("$bin -w -t filter -A $CHAIN_FIREWALL -o lo -j RETURN")
            add("$bin -w -t filter -A $CHAIN_FIREWALL -m owner --uid-owner $uid -j RETURN")
            add("$bin -w -t filter -A $CHAIN_FIREWALL -m owner --uid-owner 0 -j RETURN")
            add("$bin -w -t filter -A $CHAIN_FIREWALL -m owner --uid-owner 1000 -j RETURN")
            add("$bin -w -t filter -A $CHAIN_FIREWALL -m owner --uid-owner 1073 -j RETURN")
            for (bUid in targetUids) {
                add("$bin -w -t filter -A $CHAIN_FIREWALL -m owner --uid-owner $bUid -j REJECT")
            }
            for (lUid in targetLanUids) {
                for (cidr in lanCidrs) {
                    add("$bin -w -t filter -A $CHAIN_FIREWALL -m owner --uid-owner $lUid -d $cidr -j REJECT")
                }
            }
            add("$bin -w -t filter -A OUTPUT -j $CHAIN_FIREWALL")
        }
    }

    internal fun buildFirewallRestoreRules(
        uid: Int,
        blockedUids: Collection<Int>,
        includeOutputJump: Boolean,
        lanBlockedUids: Collection<Int> = emptyList(),
        isIpv6: Boolean = false
    ): List<String> {
        val targetUids = filterBlockedUids(uid, blockedUids)
        val targetLanUids = filterBlockedUids(uid, lanBlockedUids).filterNot { it in targetUids }
        if (targetUids.isEmpty() && targetLanUids.isEmpty()) return emptyList()
        val lanCidrs = if (isIpv6) LAN_CIDRS_V6 else LAN_CIDRS_V4
        return buildList {
            add("*filter")
            add(":$CHAIN_FIREWALL - [0:0]")
            add("-A $CHAIN_FIREWALL -o lo -j RETURN")
            add("-A $CHAIN_FIREWALL -m owner --uid-owner $uid -j RETURN")
            add("-A $CHAIN_FIREWALL -m owner --uid-owner 0 -j RETURN")
            add("-A $CHAIN_FIREWALL -m owner --uid-owner 1000 -j RETURN")
            add("-A $CHAIN_FIREWALL -m owner --uid-owner 1073 -j RETURN")
            for (bUid in targetUids) {
                add("-A $CHAIN_FIREWALL -m owner --uid-owner $bUid -j REJECT")
            }
            for (lUid in targetLanUids) {
                for (cidr in lanCidrs) {
                    add("-A $CHAIN_FIREWALL -m owner --uid-owner $lUid -d $cidr -j REJECT")
                }
            }
            if (includeOutputJump) {
                add("-A OUTPUT -j $CHAIN_FIREWALL")
            }
            add("COMMIT")
        }
    }

    internal fun buildFirewallRestoreShellCommand(
        bin: String,
        restoreBin: String,
        uid: Int,
        blockedUids: Collection<Int>,
        waitFlag: Boolean = true,
        lanBlockedUids: Collection<Int> = emptyList(),
        isIpv6: Boolean = false
    ): String? {
        val rulesWithJump = buildFirewallRestoreRules(uid, blockedUids, includeOutputJump = true, lanBlockedUids = lanBlockedUids, isIpv6 = isIpv6)
        if (rulesWithJump.isEmpty()) return null
        val rulesWithoutJump = buildFirewallRestoreRules(uid, blockedUids, includeOutputJump = false, lanBlockedUids = lanBlockedUids, isIpv6 = isIpv6)
        val restoreArgs = if (waitFlag) "--noflush -w" else "--noflush"
        val payloadWithJump = rulesWithJump.joinToString("\n")
        val payloadWithoutJump = rulesWithoutJump.joinToString("\n")
        return buildString {
            appendLine("if $bin -w -t filter -C OUTPUT -j $CHAIN_FIREWALL 2>/dev/null; then")
            appendLine("$restoreBin $restoreArgs <<'BLOCKADS_EOF'")
            appendLine(payloadWithoutJump)
            appendLine("BLOCKADS_EOF")
            appendLine("else")
            appendLine("$restoreBin $restoreArgs <<'BLOCKADS_EOF'")
            appendLine(payloadWithJump)
            appendLine("BLOCKADS_EOF")
            append("fi")
        }
    }

    internal fun firewallTeardownCommandsFor(bin: String): List<String> = listOf(
        "while $bin -w -t filter -D OUTPUT -j $CHAIN_FIREWALL 2>/dev/null; do :; done",
        "$bin -w -t filter -F $CHAIN_FIREWALL 2>/dev/null",
        "$bin -w -t filter -X $CHAIN_FIREWALL 2>/dev/null",
    )

    internal fun firewallTeardownCommands(): List<String> =
        firewallTeardownCommandsFor("iptables") + firewallTeardownCommandsFor("ip6tables")

    internal fun teardownCommands(): List<String> = listOf(
        // IPv4 nat chain
        "iptables -w -t nat -D OUTPUT -j $CHAIN 2>/dev/null",
        "iptables -w -t nat -F $CHAIN 2>/dev/null",
        "iptables -w -t nat -X $CHAIN 2>/dev/null",
        // IPv4 mangle TPROXY DNS chains & policy routing
        "iptables -w -t mangle -D OUTPUT -j $CHAIN_DNS4_OUT 2>/dev/null",
        "iptables -w -t mangle -F $CHAIN_DNS4_OUT 2>/dev/null",
        "iptables -w -t mangle -X $CHAIN_DNS4_OUT 2>/dev/null",
        "iptables -w -t mangle -D PREROUTING -j $CHAIN_DNS4_PRE 2>/dev/null",
        "iptables -w -t mangle -F $CHAIN_DNS4_PRE 2>/dev/null",
        "iptables -w -t mangle -X $CHAIN_DNS4_PRE 2>/dev/null",
        "while ip -4 rule del pref $TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done",
        "while ip -4 rule del pref $LEGACY_TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done",
        "ip -4 route flush table $TPROXY_ROUTE_TABLE 2>/dev/null",
        // IPv4 HTTP/HTTPS nat & QUIC filter chains
        "iptables -w -t nat -D OUTPUT -j $CHAIN_HTTP 2>/dev/null",
        "iptables -w -t nat -F $CHAIN_HTTP 2>/dev/null",
        "iptables -w -t nat -X $CHAIN_HTTP 2>/dev/null",
        "iptables -w -t filter -D OUTPUT -j $CHAIN_HTTP_FILTER 2>/dev/null",
        "iptables -w -t filter -F $CHAIN_HTTP_FILTER 2>/dev/null",
        "iptables -w -t filter -X $CHAIN_HTTP_FILTER 2>/dev/null",
        // IPv4 filter chain (DoT blocking)
        "iptables -w -t filter -D OUTPUT -j $CHAIN_FILTER 2>/dev/null",
        "iptables -w -t filter -F $CHAIN_FILTER 2>/dev/null",
        "iptables -w -t filter -X $CHAIN_FILTER 2>/dev/null",
        // IPv6 nat chain
        "ip6tables -w -t nat -D OUTPUT -j $CHAIN 2>/dev/null",
        "ip6tables -w -t nat -F $CHAIN 2>/dev/null",
        "ip6tables -w -t nat -X $CHAIN 2>/dev/null",
        // IPv6 mangle TPROXY DNS chains & policy routing
        "ip6tables -w -t mangle -D OUTPUT -j $CHAIN_DNS6_OUT 2>/dev/null",
        "ip6tables -w -t mangle -F $CHAIN_DNS6_OUT 2>/dev/null",
        "ip6tables -w -t mangle -X $CHAIN_DNS6_OUT 2>/dev/null",
        "ip6tables -w -t mangle -D PREROUTING -j $CHAIN_DNS6_PRE 2>/dev/null",
        "ip6tables -w -t mangle -F $CHAIN_DNS6_PRE 2>/dev/null",
        "ip6tables -w -t mangle -X $CHAIN_DNS6_PRE 2>/dev/null",
        "while ip -6 rule del pref $TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done",
        "while ip -6 rule del pref $LEGACY_TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done",
        "ip -6 route flush table $TPROXY_ROUTE_TABLE 2>/dev/null",
        // IPv6 filter chain (HTTP/HTTPS & QUIC browser reject)
        "ip6tables -w -t filter -D OUTPUT -j $CHAIN_HTTP_V6 2>/dev/null",
        "ip6tables -w -t filter -F $CHAIN_HTTP_V6 2>/dev/null",
        "ip6tables -w -t filter -X $CHAIN_HTTP_V6 2>/dev/null",
        // IPv6 filter chain (DoT blocking)
        "ip6tables -w -t filter -D OUTPUT -j $CHAIN_FILTER 2>/dev/null",
        "ip6tables -w -t filter -F $CHAIN_FILTER 2>/dev/null",
        "ip6tables -w -t filter -X $CHAIN_FILTER 2>/dev/null",
    ) + firewallTeardownCommands() + IptablesTunnelRules.teardownCommands() + listOf(
        // Restore Android Private DNS to automatic mode
        "settings put global private_dns_mode opportunistic",
    )

    /**
     * Roll back IPv4 mangle TPROXY DNS rules and install standard IPv4 `nat`
     * `REDIRECT` to :15353 without disturbing DoT, HTTPS, IPv6, or firewall chains.
     */
    internal fun fallbackIpv4TproxyToNatRedirect(
        context: Context,
        whitelistUids: Collection<Int> = emptyList(),
    ): Boolean {
        val uid = context.applicationInfo.uid
        val cleanup = buildList {
            add("iptables -w -t mangle -D OUTPUT -j $CHAIN_DNS4_OUT 2>/dev/null")
            add("iptables -w -t mangle -F $CHAIN_DNS4_OUT 2>/dev/null")
            add("iptables -w -t mangle -X $CHAIN_DNS4_OUT 2>/dev/null")
            add("iptables -w -t mangle -D PREROUTING -j $CHAIN_DNS4_PRE 2>/dev/null")
            add("iptables -w -t mangle -F $CHAIN_DNS4_PRE 2>/dev/null")
            add("iptables -w -t mangle -X $CHAIN_DNS4_PRE 2>/dev/null")
            add("while ip -4 rule del pref $TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done")
            add("while ip -4 rule del pref $LEGACY_TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done")
            if (IptablesTunnelRules.activeSpec?.enableUdpTproxy != true) {
                add("ip -4 route flush table $TPROXY_ROUTE_TABLE 2>/dev/null")
            }
            add("iptables -w -t nat -D OUTPUT -j $CHAIN 2>/dev/null")
            add("iptables -w -t nat -F $CHAIN 2>/dev/null")
            add("iptables -w -t nat -X $CHAIN 2>/dev/null")
        }
        shell.exec(*cleanup.toTypedArray())
        lastIpv4TproxyActive = false

        val natCommands = buildIpv4Commands(
            uid = uid,
            blockDoT = false,
            whitelistUids = whitelistUids,
            httpsFiltering = false,
            includeDnsRedirect = true,
        )
        var allOk = true
        for (cmd in natCommands) {
            val res = shell.exec(cmd)
            if (!res.isSuccess) {
                Timber.e("IPv4 NAT fallback cmd FAILED: [$cmd] err=${res.err}")
                allOk = false
            }
        }
        val active = isActive()
        if (allOk && active) {
            Timber.i("IPv4 DNS switched from TPROXY to iptables NAT REDIRECT :$LOCAL_DNS_PORT")
        } else {
            Timber.e("IPv4 NAT fallback verification failed (allOk=$allOk, active=$active)")
        }
        return allOk && active
    }

    /**
     * Check if our iptables DNS redirect rules are currently active.
     */
    fun isActive(): Boolean {
        val natResult = shell.exec("iptables -w -t nat -L OUTPUT -n 2>/dev/null | grep $CHAIN")
        if (natResult.out.any { it.contains(CHAIN) }) return true
        val out4 = shell.exec("iptables -w -t mangle -L OUTPUT -n 2>/dev/null | grep $CHAIN_DNS4_OUT")
        if (out4.out.none { it.contains(CHAIN_DNS4_OUT) }) return false
        val pre4 = shell.exec("iptables -w -t mangle -L PREROUTING -n 2>/dev/null | grep $CHAIN_DNS4_PRE")
        return pre4.out.any { it.contains(CHAIN_DNS4_PRE) }
    }

    /**
     * Check if our IPv6 mangle TPROXY DNS chains are currently active.
     */
    fun isIpv6TproxyActive(): Boolean {
        val out = shell.exec("ip6tables -w -t mangle -L OUTPUT -n 2>/dev/null | grep $CHAIN_DNS6_OUT")
        if (out.out.none { it.contains(CHAIN_DNS6_OUT) }) return false
        val pre = shell.exec("ip6tables -w -t mangle -L PREROUTING -n 2>/dev/null | grep $CHAIN_DNS6_PRE")
        return pre.out.any { it.contains(CHAIN_DNS6_PRE) }
    }

    /**
     * Check if our per-app firewall chain is currently hooked into `filter OUTPUT`.
     */
    fun isFirewallActive(): Boolean {
        val v4 = shell.exec("iptables -w -t filter -L OUTPUT -n 2>/dev/null | grep $CHAIN_FIREWALL")
        if (v4.out.none { it.contains(CHAIN_FIREWALL) }) return false
        val v6 = shell.exec("ip6tables -w -t filter -L OUTPUT -n 2>/dev/null")
        return !v6.isSuccess || v6.out.any { it.contains(CHAIN_FIREWALL) }
    }
}
