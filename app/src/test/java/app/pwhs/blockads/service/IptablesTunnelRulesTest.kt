package app.pwhs.blockads.service

import org.junit.Assert.assertTrue
import org.junit.Test

class IptablesTunnelRulesTest {

    @Test
    fun `STUN commands reject WebRTC discovery ports and exempt own and whitelisted uids`() {
        val cmds = IptablesTunnelRules.buildStunCommands(
            bin = "iptables",
            uid = 10123,
            whitelistUids = listOf(10200),
            blockWebRtc = true,
        )
        assertTrue(cmds.contains("iptables -w -t filter -A BLOCKADS_STUN -m owner --uid-owner 10123 -j RETURN"))
        assertTrue(cmds.contains("iptables -w -t filter -A BLOCKADS_STUN -m owner --uid-owner 10200 -j RETURN"))
        assertTrue(cmds.contains("iptables -w -t filter -A BLOCKADS_STUN -p udp --dport 3478 -j REJECT"))
        assertTrue(cmds.contains("iptables -w -t filter -A BLOCKADS_STUN -p udp --dport 5349 -j REJECT"))
        assertTrue(cmds.contains("iptables -w -t filter -A BLOCKADS_STUN -p udp --dport 19302:19309 -j REJECT"))
        assertTrue(IptablesTunnelRules.buildStunCommands("iptables", 10123, emptyList(), false).isEmpty())
    }

    @Test
    fun `tunnel TCP NAT places Tailscale RFC1918 subnet route before LAN exemptions`() {
        val spec = TunnelRuleSpec(
            uid = 10123,
            whitelistUids = listOf(10200),
            ipv4Cidrs = listOf("100.64.0.0/10", "172.26.0.0/20"),
            ipv6Cidrs = emptyList(),
            routeAllPublicTcp = true,
            routeAllPublicUdp = false,
            enableUdpTproxy = false,
        )
        val cmds = IptablesTunnelRules.buildTunnelTcpNatCommands(spec)
        val subnetIdx = cmds.indexOf("iptables -w -t nat -A BLOCKADS_TUNNEL_NAT -p tcp -d 172.26.0.0/20 -j REDIRECT --to-ports 15358")
        val lanIdx = cmds.indexOf("iptables -w -t nat -A BLOCKADS_TUNNEL_NAT -d 172.16.0.0/12 -j RETURN")
        val defaultIdx = cmds.indexOf("iptables -w -t nat -A BLOCKADS_TUNNEL_NAT -p tcp -j REDIRECT --to-ports 15358")
        assertTrue("expected subnet redirect rule", subnetIdx >= 0)
        assertTrue("expected LAN return rule", lanIdx > subnetIdx)
        assertTrue("expected default redirect after LAN return", defaultIdx > lanIdx)
    }

    @Test
    fun `tunnel UDPv4 TPROXY uses separate rule pref 5001 and skips DNS and QUIC`() {
        val spec = TunnelRuleSpec(
            uid = 10123,
            whitelistUids = listOf(10200),
            ipv4Cidrs = listOf("100.64.0.0/10"),
            ipv6Cidrs = emptyList(),
            routeAllPublicTcp = false,
            routeAllPublicUdp = false,
            enableUdpTproxy = true,
        )
        val cmds = IptablesTunnelRules.buildTunnelUdpTproxyV4Commands(spec)
        assertTrue(cmds.contains("ip -4 rule add pref 5001 fwmark 0x200000/0x200000 lookup 153"))
        assertTrue(cmds.contains("iptables -w -t mangle -A BLOCKADS_TUN4_OUT -p udp --dport 53 -j RETURN"))
        assertTrue(cmds.contains("iptables -w -t mangle -A BLOCKADS_TUN4_OUT -p udp --dport 443 -j RETURN"))
        assertTrue(cmds.contains("iptables -w -t mangle -A BLOCKADS_TUN4_OUT -p udp -d 100.64.0.0/10 -j MARK --set-xmark 0x200000/0x200000"))
        assertTrue(cmds.contains("iptables -w -t mangle -A BLOCKADS_TUN4_PRE -i lo -p udp ! --dport 53 -m mark --mark 0x200000/0x200000 -j TPROXY --on-port 15359 --tproxy-mark 0x200000/0x200000"))
    }

    @Test
    fun `teardown cleans STUN, NAT, filter, mangle, and pref 5001 plus legacy 10501`() {
        val cmds = IptablesTunnelRules.teardownCommands()
        assertTrue(cmds.contains("iptables -w -t filter -X BLOCKADS_STUN 2>/dev/null"))
        assertTrue(cmds.contains("ip6tables -w -t filter -X BLOCKADS_STUN 2>/dev/null"))
        assertTrue(cmds.contains("iptables -w -t nat -X BLOCKADS_TUNNEL_NAT 2>/dev/null"))
        assertTrue(cmds.contains("iptables -w -t filter -X BLOCKADS_TUN_FLT 2>/dev/null"))
        assertTrue(cmds.contains("while ip -4 rule del pref 5001 fwmark 0x200000/0x200000 lookup 153 2>/dev/null; do :; done"))
        assertTrue(cmds.contains("while ip -4 rule del pref 10501 fwmark 0x200000/0x200000 lookup 153 2>/dev/null; do :; done"))
        assertTrue(cmds.contains("while ip -6 rule del pref 5001 fwmark 0x200000/0x200000 lookup 153 2>/dev/null; do :; done"))
        assertTrue(cmds.contains("while ip -6 rule del pref 10501 fwmark 0x200000/0x200000 lookup 153 2>/dev/null; do :; done"))
    }
}
