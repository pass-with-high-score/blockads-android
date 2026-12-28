package app.pwhs.blockads.service

import app.pwhs.blockads.utils.RootShell
import timber.log.Timber

data class TunnelRuleSpec(
    val uid: Int,
    val whitelistUids: List<Int>,
    val ipv4Cidrs: List<String>,
    val ipv6Cidrs: List<String>,
    val routeAllPublicTcp: Boolean,
    val routeAllPublicUdp: Boolean,
    val enableUdpTproxy: Boolean,
)

/**
 * Manages Root-mode iptables/ip6tables rules for:
 * - WebRTC STUN leak protection (`BLOCKADS_STUN`)
 * - Transparent TCP redirect to `Engine.StartTransparentProxy` (`BLOCKADS_TUNNEL_NAT`)
 * - QUIC (UDP 443) rejection for tunnel destinations (`BLOCKADS_TUN_FLT`)
 * - Transparent UDP TPROXY to `RootTproxyDnsService` (`BLOCKADS_TUN4_*` / `BLOCKADS_TUN6_*`)
 */
object IptablesTunnelRules {

    const val LOCAL_TUNNEL_TCP_PORT = 15358
    const val LOCAL_TUNNEL_UDP_TPROXY_PORT = 15359
    const val LOCAL_TUNNEL_UDP_LOOPBACK_PORT = 15360

    internal const val CHAIN_TUNNEL_NAT = "BLOCKADS_TUNNEL_NAT"
    internal const val CHAIN_TUNNEL_FILTER = "BLOCKADS_TUN_FLT"
    internal const val CHAIN_TUNNEL_MANGLE4_OUT = "BLOCKADS_TUN4_OUT"
    internal const val CHAIN_TUNNEL_MANGLE4_PRE = "BLOCKADS_TUN4_PRE"
    internal const val CHAIN_TUNNEL_MANGLE6_OUT = "BLOCKADS_TUN6_OUT"
    internal const val CHAIN_TUNNEL_MANGLE6_PRE = "BLOCKADS_TUN6_PRE"
    internal const val CHAIN_STUN = "BLOCKADS_STUN"

    @Volatile
    var activeSpec: TunnelRuleSpec? = null
        private set

    fun clearActiveSpec() {
        activeSpec = null
    }

    private const val TPROXY_MARK = "0x200000/0x200000"
    private const val TPROXY_BYPASS_MARK = "0x400000/0x400000"
    private const val TPROXY_ROUTE_TABLE = "153"
    private const val TUNNEL_TPROXY_RULE_PREF = "5001"
    private const val LEGACY_TUNNEL_TPROXY_RULE_PREF = "10501"

    private val LAN_CIDRS_V4 = listOf(
        "10.0.0.0/8",
        "172.16.0.0/12",
        "192.168.0.0/16",
        "169.254.0.0/16",
        "224.0.0.0/4",
        "255.255.255.255/32",
    )
    private val LAN_CIDRS_V6 = listOf(
        "fc00::/7",
        "fe80::/10",
        "ff00::/8",
    )

    internal fun buildStunCommands(
        bin: String,
        uid: Int,
        whitelistUids: Collection<Int>,
        blockWebRtc: Boolean,
    ): List<String> {
        if (!blockWebRtc) return emptyList()
        return buildList {
            add("$bin -w -t filter -N $CHAIN_STUN 2>/dev/null || true")
            add("$bin -w -t filter -A $CHAIN_STUN -o lo -j RETURN")
            add("$bin -w -t filter -A $CHAIN_STUN -m owner --uid-owner $uid -j RETURN")
            for (wUid in whitelistUids.distinct().sorted()) {
                add("$bin -w -t filter -A $CHAIN_STUN -m owner --uid-owner $wUid -j RETURN")
            }
            add("$bin -w -t filter -A $CHAIN_STUN -p udp --dport 3478 -j REJECT")
            add("$bin -w -t filter -A $CHAIN_STUN -p udp --dport 5349 -j REJECT")
            add("$bin -w -t filter -A $CHAIN_STUN -p udp --dport 19302:19309 -j REJECT")
            add("$bin -w -t filter -A OUTPUT -j $CHAIN_STUN")
        }
    }

    fun stunTeardownCommands(): List<String> = listOf(
        "while iptables -w -t filter -D OUTPUT -j $CHAIN_STUN 2>/dev/null; do :; done",
        "iptables -w -t filter -F $CHAIN_STUN 2>/dev/null",
        "iptables -w -t filter -X $CHAIN_STUN 2>/dev/null",
        "while ip6tables -w -t filter -D OUTPUT -j $CHAIN_STUN 2>/dev/null; do :; done",
        "ip6tables -w -t filter -F $CHAIN_STUN 2>/dev/null",
        "ip6tables -w -t filter -X $CHAIN_STUN 2>/dev/null",
    )

    fun syncStunRules(
        uid: Int,
        whitelistUids: Collection<Int>,
        blockWebRtc: Boolean,
        shell: RootShell = IptablesManager.shell,
    ) {
        for (cmd in stunTeardownCommands()) {
            shell.exec(cmd)
        }
        if (!blockWebRtc) return
        for (cmd in buildStunCommands("iptables", uid, whitelistUids, true)) {
            shell.exec(cmd)
        }
        for (cmd in buildStunCommands("ip6tables", uid, whitelistUids, true)) {
            shell.exec(cmd)
        }
    }

    internal fun buildTunnelTcpNatCommands(spec: TunnelRuleSpec): List<String> {
        if (spec.ipv4Cidrs.isEmpty() && !spec.routeAllPublicTcp) return emptyList()
        return buildList {
            add("iptables -w -t nat -N $CHAIN_TUNNEL_NAT 2>/dev/null || true")
            add("iptables -w -t nat -A $CHAIN_TUNNEL_NAT -m owner --uid-owner ${spec.uid} -j RETURN")
            add("iptables -w -t nat -A $CHAIN_TUNNEL_NAT -m owner --uid-owner 0 -j RETURN")
            for (wUid in spec.whitelistUids.distinct().sorted()) {
                add("iptables -w -t nat -A $CHAIN_TUNNEL_NAT -m owner --uid-owner $wUid -j RETURN")
            }
            add("iptables -w -t nat -A $CHAIN_TUNNEL_NAT -d 127.0.0.0/8 -j RETURN")
            add("iptables -w -t nat -A $CHAIN_TUNNEL_NAT -p tcp --dport 53 -j RETURN")
            // Specific Tailscale CIDRs (including RFC1918 subnet routes) MUST precede LAN exemptions.
            for (cidr in spec.ipv4Cidrs) {
                add("iptables -w -t nat -A $CHAIN_TUNNEL_NAT -p tcp -d $cidr -j REDIRECT --to-ports $LOCAL_TUNNEL_TCP_PORT")
            }
            if (spec.routeAllPublicTcp) {
                for (lan in LAN_CIDRS_V4) {
                    add("iptables -w -t nat -A $CHAIN_TUNNEL_NAT -d $lan -j RETURN")
                }
                add("iptables -w -t nat -A $CHAIN_TUNNEL_NAT -p tcp -j REDIRECT --to-ports $LOCAL_TUNNEL_TCP_PORT")
            }
            add("iptables -w -t nat -A OUTPUT -j $CHAIN_TUNNEL_NAT")
        }
    }

    internal fun buildTunnelQuicFilterCommands(spec: TunnelRuleSpec): List<String> {
        if (spec.ipv4Cidrs.isEmpty() && !spec.routeAllPublicTcp) return emptyList()
        return buildList {
            add("iptables -w -t filter -N $CHAIN_TUNNEL_FILTER 2>/dev/null || true")
            add("iptables -w -t filter -A $CHAIN_TUNNEL_FILTER -m owner --uid-owner ${spec.uid} -j RETURN")
            add("iptables -w -t filter -A $CHAIN_TUNNEL_FILTER -m owner --uid-owner 0 -j RETURN")
            for (wUid in spec.whitelistUids.distinct().sorted()) {
                add("iptables -w -t filter -A $CHAIN_TUNNEL_FILTER -m owner --uid-owner $wUid -j RETURN")
            }
            add("iptables -w -t filter -A $CHAIN_TUNNEL_FILTER -d 127.0.0.0/8 -j RETURN")
            for (cidr in spec.ipv4Cidrs) {
                add("iptables -w -t filter -A $CHAIN_TUNNEL_FILTER -p udp -d $cidr --dport 443 -j REJECT")
            }
            if (spec.routeAllPublicTcp) {
                for (lan in LAN_CIDRS_V4) {
                    add("iptables -w -t filter -A $CHAIN_TUNNEL_FILTER -d $lan -j RETURN")
                }
                add("iptables -w -t filter -A $CHAIN_TUNNEL_FILTER -p udp --dport 443 -j REJECT")
            }
            add("iptables -w -t filter -A OUTPUT -j $CHAIN_TUNNEL_FILTER")
        }
    }

    internal fun buildTunnelUdpTproxyV4Commands(spec: TunnelRuleSpec): List<String> {
        if (!spec.enableUdpTproxy || (spec.ipv4Cidrs.isEmpty() && !spec.routeAllPublicUdp)) return emptyList()
        return buildList {
            add("ip -4 route replace local 0.0.0.0/0 dev lo table $TPROXY_ROUTE_TABLE")
            add("ip -4 rule add pref $TUNNEL_TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE")
            add("iptables -w -t mangle -N $CHAIN_TUNNEL_MANGLE4_OUT 2>/dev/null || true")
            add("iptables -w -t mangle -A $CHAIN_TUNNEL_MANGLE4_OUT -m owner --uid-owner ${spec.uid} -j RETURN")
            add("iptables -w -t mangle -A $CHAIN_TUNNEL_MANGLE4_OUT -m owner --uid-owner 0 -j RETURN")
            add("iptables -w -t mangle -A $CHAIN_TUNNEL_MANGLE4_OUT -m mark --mark $TPROXY_BYPASS_MARK -j RETURN")
            for (wUid in spec.whitelistUids.distinct().sorted()) {
                add("iptables -w -t mangle -A $CHAIN_TUNNEL_MANGLE4_OUT -m owner --uid-owner $wUid -j RETURN")
            }
            add("iptables -w -t mangle -A $CHAIN_TUNNEL_MANGLE4_OUT -d 127.0.0.0/8 -j RETURN")
            add("iptables -w -t mangle -A $CHAIN_TUNNEL_MANGLE4_OUT -p udp --dport 53 -j RETURN")
            add("iptables -w -t mangle -A $CHAIN_TUNNEL_MANGLE4_OUT -p udp --dport 443 -j RETURN")
            for (cidr in spec.ipv4Cidrs) {
                add("iptables -w -t mangle -A $CHAIN_TUNNEL_MANGLE4_OUT -p udp -d $cidr -j MARK --set-xmark $TPROXY_MARK")
            }
            if (spec.routeAllPublicUdp) {
                for (lan in LAN_CIDRS_V4) {
                    add("iptables -w -t mangle -A $CHAIN_TUNNEL_MANGLE4_OUT -d $lan -j RETURN")
                }
                add("iptables -w -t mangle -A $CHAIN_TUNNEL_MANGLE4_OUT -p udp -j MARK --set-xmark $TPROXY_MARK")
            }
            add("iptables -w -t mangle -A OUTPUT -j $CHAIN_TUNNEL_MANGLE4_OUT")
            add("iptables -w -t mangle -N $CHAIN_TUNNEL_MANGLE4_PRE 2>/dev/null || true")
            add("iptables -w -t mangle -A $CHAIN_TUNNEL_MANGLE4_PRE -i lo -p udp ! --dport 53 -m mark --mark $TPROXY_MARK -j TPROXY --on-port $LOCAL_TUNNEL_UDP_TPROXY_PORT --tproxy-mark $TPROXY_MARK")
            add("iptables -w -t mangle -A PREROUTING -j $CHAIN_TUNNEL_MANGLE4_PRE")
        }
    }

    internal fun buildTunnelUdpTproxyV6Commands(spec: TunnelRuleSpec): List<String> {
        if (!spec.enableUdpTproxy || (spec.ipv6Cidrs.isEmpty() && !spec.routeAllPublicUdp)) return emptyList()
        return buildList {
            add("ip -6 route replace local ::/0 dev lo table $TPROXY_ROUTE_TABLE")
            add("ip -6 rule add pref $TUNNEL_TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE")
            add("ip6tables -w -t mangle -N $CHAIN_TUNNEL_MANGLE6_OUT 2>/dev/null || true")
            add("ip6tables -w -t mangle -A $CHAIN_TUNNEL_MANGLE6_OUT -m owner --uid-owner ${spec.uid} -j RETURN")
            add("ip6tables -w -t mangle -A $CHAIN_TUNNEL_MANGLE6_OUT -m owner --uid-owner 0 -j RETURN")
            add("ip6tables -w -t mangle -A $CHAIN_TUNNEL_MANGLE6_OUT -m mark --mark $TPROXY_BYPASS_MARK -j RETURN")
            for (wUid in spec.whitelistUids.distinct().sorted()) {
                add("ip6tables -w -t mangle -A $CHAIN_TUNNEL_MANGLE6_OUT -m owner --uid-owner $wUid -j RETURN")
            }
            add("ip6tables -w -t mangle -A $CHAIN_TUNNEL_MANGLE6_OUT -d ::1/128 -j RETURN")
            add("ip6tables -w -t mangle -A $CHAIN_TUNNEL_MANGLE6_OUT -p udp --dport 53 -j RETURN")
            add("ip6tables -w -t mangle -A $CHAIN_TUNNEL_MANGLE6_OUT -p udp --dport 443 -j RETURN")
            for (cidr in spec.ipv6Cidrs) {
                add("ip6tables -w -t mangle -A $CHAIN_TUNNEL_MANGLE6_OUT -p udp -d $cidr -j MARK --set-xmark $TPROXY_MARK")
            }
            if (spec.routeAllPublicUdp) {
                for (lan in LAN_CIDRS_V6) {
                    add("ip6tables -w -t mangle -A $CHAIN_TUNNEL_MANGLE6_OUT -d $lan -j RETURN")
                }
                add("ip6tables -w -t mangle -A $CHAIN_TUNNEL_MANGLE6_OUT -p udp -j MARK --set-xmark $TPROXY_MARK")
            }
            add("ip6tables -w -t mangle -A OUTPUT -j $CHAIN_TUNNEL_MANGLE6_OUT")
            add("ip6tables -w -t mangle -N $CHAIN_TUNNEL_MANGLE6_PRE 2>/dev/null || true")
            add("ip6tables -w -t mangle -A $CHAIN_TUNNEL_MANGLE6_PRE -i lo -p udp ! --dport 53 -m mark --mark $TPROXY_MARK -j TPROXY --on-port $LOCAL_TUNNEL_UDP_TPROXY_PORT --tproxy-mark $TPROXY_MARK")
            add("ip6tables -w -t mangle -A PREROUTING -j $CHAIN_TUNNEL_MANGLE6_PRE")
        }
    }

    fun tunnelTeardownCommands(): List<String> = listOf(
        "while iptables -w -t nat -D OUTPUT -j $CHAIN_TUNNEL_NAT 2>/dev/null; do :; done",
        "iptables -w -t nat -F $CHAIN_TUNNEL_NAT 2>/dev/null",
        "iptables -w -t nat -X $CHAIN_TUNNEL_NAT 2>/dev/null",
        "while iptables -w -t filter -D OUTPUT -j $CHAIN_TUNNEL_FILTER 2>/dev/null; do :; done",
        "iptables -w -t filter -F $CHAIN_TUNNEL_FILTER 2>/dev/null",
        "iptables -w -t filter -X $CHAIN_TUNNEL_FILTER 2>/dev/null",
        "while iptables -w -t mangle -D OUTPUT -j $CHAIN_TUNNEL_MANGLE4_OUT 2>/dev/null; do :; done",
        "iptables -w -t mangle -F $CHAIN_TUNNEL_MANGLE4_OUT 2>/dev/null",
        "iptables -w -t mangle -X $CHAIN_TUNNEL_MANGLE4_OUT 2>/dev/null",
        "while iptables -w -t mangle -D PREROUTING -j $CHAIN_TUNNEL_MANGLE4_PRE 2>/dev/null; do :; done",
        "iptables -w -t mangle -F $CHAIN_TUNNEL_MANGLE4_PRE 2>/dev/null",
        "iptables -w -t mangle -X $CHAIN_TUNNEL_MANGLE4_PRE 2>/dev/null",
        "while ip -4 rule del pref $TUNNEL_TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done",
        "while ip -4 rule del pref $LEGACY_TUNNEL_TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done",
        "while ip6tables -w -t mangle -D OUTPUT -j $CHAIN_TUNNEL_MANGLE6_OUT 2>/dev/null; do :; done",
        "ip6tables -w -t mangle -F $CHAIN_TUNNEL_MANGLE6_OUT 2>/dev/null",
        "ip6tables -w -t mangle -X $CHAIN_TUNNEL_MANGLE6_OUT 2>/dev/null",
        "while ip6tables -w -t mangle -D PREROUTING -j $CHAIN_TUNNEL_MANGLE6_PRE 2>/dev/null; do :; done",
        "ip6tables -w -t mangle -F $CHAIN_TUNNEL_MANGLE6_PRE 2>/dev/null",
        "ip6tables -w -t mangle -X $CHAIN_TUNNEL_MANGLE6_PRE 2>/dev/null",
        "while ip -6 rule del pref $TUNNEL_TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done",
        "while ip -6 rule del pref $LEGACY_TUNNEL_TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done",
    )

    fun teardownCommands(): List<String> = stunTeardownCommands() + tunnelTeardownCommands()

    fun syncTunnelRules(
        spec: TunnelRuleSpec,
        shell: RootShell = IptablesManager.shell,
    ): Boolean {
        for (cmd in tunnelTeardownCommands()) {
            shell.exec(cmd)
        }
        if (spec.ipv4Cidrs.isEmpty() && spec.ipv6Cidrs.isEmpty() && !spec.routeAllPublicTcp) {
            activeSpec = null
            return true
        }
        var ok = true
        for (cmd in buildTunnelTcpNatCommands(spec)) {
            val res = shell.exec(cmd)
            if (!res.isSuccess) {
                Timber.w("Tunnel TCP NAT cmd failed: [$cmd] err=${res.err}")
                ok = false
            }
        }
        for (cmd in buildTunnelQuicFilterCommands(spec)) {
            val res = shell.exec(cmd)
            if (!res.isSuccess) {
                Timber.w("Tunnel QUIC filter cmd failed: [$cmd] err=${res.err}")
            }
        }
        if (spec.enableUdpTproxy) {
            var v4Ok = true
            for (cmd in buildTunnelUdpTproxyV4Commands(spec)) {
                val res = shell.exec(cmd)
                if (!res.isSuccess) {
                    Timber.w("Tunnel UDPv4 TPROXY cmd failed: [$cmd] err=${res.err}")
                    v4Ok = false
                }
            }
            if (!v4Ok) {
                listOf(
                    "while iptables -w -t mangle -D OUTPUT -j $CHAIN_TUNNEL_MANGLE4_OUT 2>/dev/null; do :; done",
                    "iptables -w -t mangle -F $CHAIN_TUNNEL_MANGLE4_OUT 2>/dev/null",
                    "iptables -w -t mangle -X $CHAIN_TUNNEL_MANGLE4_OUT 2>/dev/null",
                    "while iptables -w -t mangle -D PREROUTING -j $CHAIN_TUNNEL_MANGLE4_PRE 2>/dev/null; do :; done",
                    "iptables -w -t mangle -F $CHAIN_TUNNEL_MANGLE4_PRE 2>/dev/null",
                    "iptables -w -t mangle -X $CHAIN_TUNNEL_MANGLE4_PRE 2>/dev/null",
                    "while ip -4 rule del pref $TUNNEL_TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done",
        "while ip -4 rule del pref $LEGACY_TUNNEL_TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done",
                ).forEach { shell.exec(it) }
            }
            var v6Ok = true
            for (cmd in buildTunnelUdpTproxyV6Commands(spec)) {
                val res = shell.exec(cmd)
                if (!res.isSuccess) {
                    Timber.w("Tunnel UDPv6 TPROXY cmd failed (ignoring): [$cmd] err=${res.err}")
                    v6Ok = false
                }
            }
            if (!v6Ok) {
                listOf(
                    "while ip6tables -w -t mangle -D OUTPUT -j $CHAIN_TUNNEL_MANGLE6_OUT 2>/dev/null; do :; done",
                    "ip6tables -w -t mangle -F $CHAIN_TUNNEL_MANGLE6_OUT 2>/dev/null",
                    "ip6tables -w -t mangle -X $CHAIN_TUNNEL_MANGLE6_OUT 2>/dev/null",
                    "while ip6tables -w -t mangle -D PREROUTING -j $CHAIN_TUNNEL_MANGLE6_PRE 2>/dev/null; do :; done",
                    "ip6tables -w -t mangle -F $CHAIN_TUNNEL_MANGLE6_PRE 2>/dev/null",
                    "ip6tables -w -t mangle -X $CHAIN_TUNNEL_MANGLE6_PRE 2>/dev/null",
                    "while ip -6 rule del pref $TUNNEL_TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done",
        "while ip -6 rule del pref $LEGACY_TUNNEL_TPROXY_RULE_PREF fwmark $TPROXY_MARK lookup $TPROXY_ROUTE_TABLE 2>/dev/null; do :; done",
                ).forEach { shell.exec(it) }
            }
        }
        activeSpec = spec
        Timber.d(
            "Tunnel iptables synced: v4=${spec.ipv4Cidrs.size}, v6=${spec.ipv6Cidrs.size}, " +
                "allTcp=${spec.routeAllPublicTcp}, allUdp=${spec.routeAllPublicUdp}, udpTproxy=${spec.enableUdpTproxy}, ok=$ok"
        )
        return ok
    }
}
