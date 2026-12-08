package app.pwhs.blockads.service

import app.pwhs.blockads.data.entities.FirewallRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanFirewallRuleBuilderTest {

    @Test
    fun `returns empty when firewall is disabled`() {
        val rules = listOf(FirewallRule(packageName = "com.app", blockLan = true, isEnabled = true))
        val lines = LanFirewallRuleBuilder.buildRulesetLines(
            firewallEnabled = false,
            rules = rules,
            uidResolver = { 10123 }
        )
        assertTrue(lines.isEmpty())
    }

    @Test
    fun `generates rules only for enabled blockLan apps and skips system and own UIDs`() {
        val uids = mapOf(
            "com.lan.one" to 10200,
            "com.lan.two" to 10100,
            "com.lan.shared" to 10100,
            "com.disabled" to 10300,
            "com.no.lan" to 10400,
            "com.own" to 10500,
            "com.sys" to 1000
        )
        val rules = listOf(
            FirewallRule(packageName = "com.lan.one", blockWifi = false, blockMobileData = false, blockLan = true, isEnabled = true),
            FirewallRule(packageName = "com.lan.two", blockLan = true, isEnabled = true),
            FirewallRule(packageName = "com.lan.shared", blockLan = true, isEnabled = true),
            FirewallRule(packageName = "com.disabled", blockLan = true, isEnabled = false),
            FirewallRule(packageName = "com.no.lan", blockLan = false, isEnabled = true),
            FirewallRule(packageName = "com.own", blockLan = true, isEnabled = true),
            FirewallRule(packageName = "com.sys", blockLan = true, isEnabled = true),
            FirewallRule(packageName = "com.missing", blockLan = true, isEnabled = true)
        )

        val lines = LanFirewallRuleBuilder.buildRulesetLines(
            firewallEnabled = true,
            rules = rules,
            uidResolver = { uids[it] },
            ownUid = 10500
        )

        assertEquals(
            listOf(
                "AND,((UID,10100),(OR,((GEOIP,LAN),(IP-CIDR,224.0.0.0/4),(IP-CIDR,255.255.255.255/32)))),REJECT-DROP",
                "AND,((UID,10200),(OR,((GEOIP,LAN),(IP-CIDR,224.0.0.0/4),(IP-CIDR,255.255.255.255/32)))),REJECT-DROP"
            ),
            lines
        )
    }

    @Test
    fun `iptables builds per-UID LAN reject rules for IPv4 and IPv6 and skips fully blocked UIDs`() {
        val v4 = IptablesManager.buildFirewallRestoreRules(
            uid = 10050,
            blockedUids = listOf(10100),
            includeOutputJump = true,
            lanBlockedUids = listOf(10100, 10200),
            isIpv6 = false
        )
        val chain = IptablesManager.CHAIN_FIREWALL
        assertTrue(v4.contains("-A $chain -m owner --uid-owner 10100 -j REJECT"))
        assertFalse(v4.any { it.contains("--uid-owner 10100 -d ") })
        assertTrue(v4.contains("-A $chain -m owner --uid-owner 10200 -d 192.168.0.0/16 -j REJECT"))
        assertTrue(v4.contains("-A $chain -m owner --uid-owner 10200 -d 10.0.0.0/8 -j REJECT"))
        assertTrue(v4.contains("-A $chain -m owner --uid-owner 10200 -d 224.0.0.0/4 -j REJECT"))

        val v6 = IptablesManager.buildFirewallRestoreRules(
            uid = 10050,
            blockedUids = emptyList(),
            includeOutputJump = true,
            lanBlockedUids = listOf(10200),
            isIpv6 = true
        )
        assertTrue(v6.contains("-A $chain -m owner --uid-owner 10200 -d fe80::/10 -j REJECT"))
        assertTrue(v6.contains("-A $chain -m owner --uid-owner 10200 -d fc00::/7 -j REJECT"))
        assertTrue(v6.contains("-A $chain -m owner --uid-owner 10200 -d ff00::/8 -j REJECT"))
    }
}
