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
    internal const val CHAIN_FIREWALL = "BLOCKADS_FIREWALL"
    private const val LOCAL_DNS_PORT = 15353
    private val PROTECTED_FIREWALL_UIDS = setOf(0, 1000, 1073)

    @Volatile
    internal var shell: RootShell = LibsuRootShell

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
    fun setupRules(
        context: Context,
        blockDoT: Boolean = true,
        whitelistUids: Collection<Int> = emptyList(),
        blockedUids: Collection<Int> = emptyList()
    ): Boolean {
        val uid = context.applicationInfo.uid
        val targetBlockedUids = filterBlockedUids(uid, blockedUids)
        Timber.d(
            "Setting up iptables rules for UID=$uid, blockDoT=$blockDoT, " +
                "whitelistUids=$whitelistUids, blockedUidsCount=${targetBlockedUids.size}"
        )

        // Always teardown first (idempotent)
        teardownRules()

        // ══════════════════════════════════════════════════════════════
        // Step 0: Disable Android Private DNS so system uses port 53
        // This is CRITICAL — without this, Android 9+ uses DoT (853)
        // and our port 53 redirect never sees traffic.
        // ══════════════════════════════════════════════════════════════
        shell.exec("settings put global private_dns_mode off")
        Timber.d("Disabled Android Private DNS (forced plain DNS mode)")

        // ══════════════════════════════════════════════════════════════
        // Step 1: nat table — REDIRECT port 53 → local engine (+ optional firewall)
        //
        // NOTE: We run each iptables command individually so that a single
        // failure (e.g. chain already exists) doesn't abort the entire setup.
        // ══════════════════════════════════════════════════════════════
        val ipv4Commands = buildIpv4Commands(uid, blockDoT, whitelistUids, targetBlockedUids)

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
        // IPv6 — try independently, many Android kernels lack ip6tables nat
        // ══════════════════════════════════════════════════════════════
        val ipv6Commands = buildIpv6Commands(uid, blockDoT, whitelistUids, targetBlockedUids)

        for (cmd in ipv6Commands) {
            val result = shell.exec(cmd)
            if (!result.isSuccess) {
                Timber.w("IPv6 ip6tables cmd FAILED (ignoring): [$cmd] err=${result.err}")
            }
        }

        // Verify rules are actually in place
        val verified = isActive() && (targetBlockedUids.isEmpty() || isFirewallActive())
        if (verified) {
            Timber.d("iptables rules verified active")
        } else {
            Timber.e("iptables rules NOT active after setup — root may have been denied")
        }

        return ipv4Success && verified
    }

    /**
     * Atomically update only the per-app [CHAIN_FIREWALL] chain (IPv4 and IPv6)
     * without disturbing [CHAIN], [CHAIN_FILTER], or Android Private DNS settings.
     */
    fun syncFirewallRules(context: Context, blockedUids: Collection<Int>): Boolean {
        val uid = context.applicationInfo.uid
        val targetUids = filterBlockedUids(uid, blockedUids)
        Timber.d("Syncing $CHAIN_FIREWALL rules for ownUid=$uid, targetUidsCount=${targetUids.size}")

        val teardown = firewallTeardownCommands()
        shell.exec(*teardown.toTypedArray())

        if (targetUids.isEmpty()) {
            return true
        }

        val ipv4Commands = buildFirewallIpv4Commands(uid, targetUids)
        var ipv4Success = true
        for (cmd in ipv4Commands) {
            val result = shell.exec(cmd)
            if (!result.isSuccess) {
                Timber.e("IPv4 firewall iptables cmd FAILED: [$cmd] err=${result.err} out=${result.out}")
                ipv4Success = false
            }
        }

        val ipv6Commands = buildFirewallIpv6Commands(uid, targetUids)
        for (cmd in ipv6Commands) {
            val result = shell.exec(cmd)
            if (!result.isSuccess) {
                Timber.w("IPv6 firewall ip6tables cmd FAILED (ignoring): [$cmd] err=${result.err}")
            }
        }

        val verified = isFirewallActive()
        if (!verified) {
            Timber.e("$CHAIN_FIREWALL rules NOT active after sync")
        }
        return ipv4Success && verified
    }

    /**
     * Remove all BlockAds iptables rules and restore Private DNS.
     * Safe to call multiple times. Uses 2>/dev/null to suppress errors.
     */
    fun teardownRules(): Boolean {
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
        blockedUids: Collection<Int> = emptyList()
    ): List<String> = buildList {
        // Create chain (may fail if leftover — that's OK)
        add("iptables -t nat -N $CHAIN 2>/dev/null || true")
        // Skip our own app's traffic (prevents infinite loop)
        add("iptables -t nat -A $CHAIN -m owner --uid-owner $uid -j RETURN")
        // Skip whitelisted apps — their DNS goes straight upstream
        for (wUid in whitelistUids) {
            add("iptables -t nat -A $CHAIN -m owner --uid-owner $wUid -j RETURN")
        }
        // Redirect UDP DNS → local engine
        add("iptables -t nat -A $CHAIN -p udp --dport 53 -j REDIRECT --to-ports $LOCAL_DNS_PORT")
        // Redirect TCP DNS → local engine
        add("iptables -t nat -A $CHAIN -p tcp --dport 53 -j REDIRECT --to-ports $LOCAL_DNS_PORT")
        // Hook into OUTPUT chain
        add("iptables -t nat -A OUTPUT -j $CHAIN")

        if (blockDoT) {
            // filter table — DROP port 853 (DoT)
            add("iptables -t filter -N $CHAIN_FILTER 2>/dev/null || true")
            add("iptables -t filter -A $CHAIN_FILTER -m owner --uid-owner $uid -j RETURN")
            for (wUid in whitelistUids) {
                add("iptables -t filter -A $CHAIN_FILTER -m owner --uid-owner $wUid -j RETURN")
            }
            add("iptables -t filter -A $CHAIN_FILTER -p tcp --dport 853 -j REJECT")
            add("iptables -t filter -A OUTPUT -j $CHAIN_FILTER")
        }

        addAll(buildFirewallIpv4Commands(uid, blockedUids))
    }

    internal fun buildIpv6Commands(
        uid: Int,
        blockDoT: Boolean,
        whitelistUids: Collection<Int>,
        blockedUids: Collection<Int> = emptyList()
    ): List<String> = buildList {
        add("ip6tables -t nat -N $CHAIN 2>/dev/null || true")
        add("ip6tables -t nat -A $CHAIN -m owner --uid-owner $uid -j RETURN")
        for (wUid in whitelistUids) {
            add("ip6tables -t nat -A $CHAIN -m owner --uid-owner $wUid -j RETURN")
        }
        add("ip6tables -t nat -A $CHAIN -p udp --dport 53 -j REDIRECT --to-ports $LOCAL_DNS_PORT")
        add("ip6tables -t nat -A $CHAIN -p tcp --dport 53 -j REDIRECT --to-ports $LOCAL_DNS_PORT")
        add("ip6tables -t nat -A OUTPUT -j $CHAIN")

        if (blockDoT) {
            add("ip6tables -t filter -N $CHAIN_FILTER 2>/dev/null || true")
            add("ip6tables -t filter -A $CHAIN_FILTER -m owner --uid-owner $uid -j RETURN")
            for (wUid in whitelistUids) {
                add("ip6tables -t filter -A $CHAIN_FILTER -m owner --uid-owner $wUid -j RETURN")
            }
            add("ip6tables -t filter -A $CHAIN_FILTER -p tcp --dport 853 -j REJECT")
            add("ip6tables -t filter -A OUTPUT -j $CHAIN_FILTER")
        }

        addAll(buildFirewallIpv6Commands(uid, blockedUids))
    }

    internal fun buildFirewallIpv4Commands(uid: Int, blockedUids: Collection<Int>): List<String> =
        buildFirewallCommands("iptables", uid, blockedUids)

    internal fun buildFirewallIpv6Commands(uid: Int, blockedUids: Collection<Int>): List<String> =
        buildFirewallCommands("ip6tables", uid, blockedUids)

    private fun buildFirewallCommands(bin: String, uid: Int, blockedUids: Collection<Int>): List<String> {
        val targetUids = filterBlockedUids(uid, blockedUids)
        if (targetUids.isEmpty()) return emptyList()
        return buildList {
            add("$bin -t filter -N $CHAIN_FIREWALL 2>/dev/null || true")
            add("$bin -t filter -A $CHAIN_FIREWALL -o lo -j RETURN")
            add("$bin -t filter -A $CHAIN_FIREWALL -m owner --uid-owner $uid -j RETURN")
            add("$bin -t filter -A $CHAIN_FIREWALL -m owner --uid-owner 0 -j RETURN")
            add("$bin -t filter -A $CHAIN_FIREWALL -m owner --uid-owner 1000 -j RETURN")
            add("$bin -t filter -A $CHAIN_FIREWALL -m owner --uid-owner 1073 -j RETURN")
            for (bUid in targetUids) {
                add("$bin -t filter -A $CHAIN_FIREWALL -m owner --uid-owner $bUid -j REJECT")
            }
            add("$bin -t filter -A OUTPUT -j $CHAIN_FIREWALL")
        }
    }

    internal fun firewallTeardownCommands(): List<String> = listOf(
        // IPv4 filter chain (per-app firewall)
        "while iptables -t filter -D OUTPUT -j $CHAIN_FIREWALL 2>/dev/null; do :; done",
        "iptables -t filter -F $CHAIN_FIREWALL 2>/dev/null",
        "iptables -t filter -X $CHAIN_FIREWALL 2>/dev/null",
        // IPv6 filter chain (per-app firewall)
        "while ip6tables -t filter -D OUTPUT -j $CHAIN_FIREWALL 2>/dev/null; do :; done",
        "ip6tables -t filter -F $CHAIN_FIREWALL 2>/dev/null",
        "ip6tables -t filter -X $CHAIN_FIREWALL 2>/dev/null",
    )

    internal fun teardownCommands(): List<String> = listOf(
        // IPv4 nat chain
        "iptables -t nat -D OUTPUT -j $CHAIN 2>/dev/null",
        "iptables -t nat -F $CHAIN 2>/dev/null",
        "iptables -t nat -X $CHAIN 2>/dev/null",
        // IPv4 filter chain (DoT blocking)
        "iptables -t filter -D OUTPUT -j $CHAIN_FILTER 2>/dev/null",
        "iptables -t filter -F $CHAIN_FILTER 2>/dev/null",
        "iptables -t filter -X $CHAIN_FILTER 2>/dev/null",
        // IPv6 nat chain
        "ip6tables -t nat -D OUTPUT -j $CHAIN 2>/dev/null",
        "ip6tables -t nat -F $CHAIN 2>/dev/null",
        "ip6tables -t nat -X $CHAIN 2>/dev/null",
        // IPv6 filter chain (DoT blocking)
        "ip6tables -t filter -D OUTPUT -j $CHAIN_FILTER 2>/dev/null",
        "ip6tables -t filter -F $CHAIN_FILTER 2>/dev/null",
        "ip6tables -t filter -X $CHAIN_FILTER 2>/dev/null",
    ) + firewallTeardownCommands() + listOf(
        // Restore Android Private DNS to automatic mode
        "settings put global private_dns_mode opportunistic",
    )

    /**
     * Check if our iptables DNS redirect rules are currently active.
     */
    fun isActive(): Boolean {
        val result = shell.exec("iptables -t nat -L OUTPUT -n 2>/dev/null | grep $CHAIN")
        return result.out.any { it.contains(CHAIN) }
    }

    /**
     * Check if our per-app firewall chain is currently hooked into `filter OUTPUT`.
     */
    fun isFirewallActive(): Boolean {
        val result = shell.exec("iptables -t filter -L OUTPUT -n 2>/dev/null | grep $CHAIN_FIREWALL")
        return result.out.any { it.contains(CHAIN_FIREWALL) }
    }
}
