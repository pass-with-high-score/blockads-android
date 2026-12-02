package app.pwhs.blockads.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

class IptablesCommandsTest {

    @Test
    fun `ipv4 rules exempt own and whitelisted uids before redirecting DNS`() {
        val cmds = IptablesManager.buildIpv4Commands(uid = 10123, blockDoT = true, whitelistUids = listOf(10200))
        assertEquals(
            listOf(
                "iptables -t nat -N BLOCKADS_DNS 2>/dev/null || true",
                "iptables -t nat -A BLOCKADS_DNS -m owner --uid-owner 10123 -j RETURN",
                "iptables -t nat -A BLOCKADS_DNS -m owner --uid-owner 10200 -j RETURN",
                "iptables -t nat -A BLOCKADS_DNS -p udp --dport 53 -j REDIRECT --to-ports 15353",
                "iptables -t nat -A BLOCKADS_DNS -p tcp --dport 53 -j REDIRECT --to-ports 15353",
                "iptables -t nat -A OUTPUT -j BLOCKADS_DNS",
                "iptables -t filter -N BLOCKADS_DOT 2>/dev/null || true",
                "iptables -t filter -A BLOCKADS_DOT -m owner --uid-owner 10123 -j RETURN",
                "iptables -t filter -A BLOCKADS_DOT -m owner --uid-owner 10200 -j RETURN",
                "iptables -t filter -A BLOCKADS_DOT -p tcp --dport 853 -j REJECT",
                "iptables -t filter -A OUTPUT -j BLOCKADS_DOT",
            ),
            cmds
        )
    }

    @Test
    fun `ipv6 rules mirror ipv4 and skip DoT blocking when disabled`() {
        val v4 = IptablesManager.buildIpv4Commands(10123, blockDoT = false, whitelistUids = emptyList())
        val v6 = IptablesManager.buildIpv6Commands(10123, blockDoT = false, whitelistUids = emptyList())
        assertEquals(v4.map { it.replaceFirst("iptables", "ip6tables") }, v6)
        assertTrue(v6.none { "853" in it })
    }

    @Test
    fun `teardown removes every chain it created`() {
        val cmds = IptablesManager.teardownCommands()
        for (bin in listOf("iptables", "ip6tables")) {
            assertTrue(cmds.contains("$bin -t nat -X BLOCKADS_DNS 2>/dev/null"))
            assertTrue(cmds.contains("$bin -t filter -X BLOCKADS_DOT 2>/dev/null"))
            assertTrue(cmds.contains("while $bin -t filter -D OUTPUT -j BLOCKADS_FIREWALL 2>/dev/null; do :; done"))
            assertTrue(cmds.contains("$bin -t filter -F BLOCKADS_FIREWALL 2>/dev/null"))
            assertTrue(cmds.contains("$bin -t filter -X BLOCKADS_FIREWALL 2>/dev/null"))
        }
        assertEquals("settings put global private_dns_mode opportunistic", cmds.last())
    }

    @Test
    fun `firewall rules place safeguards in order and reject filtered sorted uids`() {
        val cmds = IptablesManager.buildFirewallIpv4Commands(
            uid = 10123,
            blockedUids = listOf(10308, 10200, 10308, 0, -5, 1000, 1073, 10123)
        )
        assertEquals(
            listOf(
                "iptables -t filter -N BLOCKADS_FIREWALL 2>/dev/null || true",
                "iptables -t filter -A BLOCKADS_FIREWALL -o lo -j RETURN",
                "iptables -t filter -A BLOCKADS_FIREWALL -m owner --uid-owner 10123 -j RETURN",
                "iptables -t filter -A BLOCKADS_FIREWALL -m owner --uid-owner 0 -j RETURN",
                "iptables -t filter -A BLOCKADS_FIREWALL -m owner --uid-owner 1000 -j RETURN",
                "iptables -t filter -A BLOCKADS_FIREWALL -m owner --uid-owner 1073 -j RETURN",
                "iptables -t filter -A BLOCKADS_FIREWALL -m owner --uid-owner 10200 -j REJECT",
                "iptables -t filter -A BLOCKADS_FIREWALL -m owner --uid-owner 10308 -j REJECT",
                "iptables -t filter -A OUTPUT -j BLOCKADS_FIREWALL",
            ),
            cmds
        )
    }

    @Test
    fun `ipv6 firewall rules mirror ipv4 and return empty when no eligible blocked uids remain`() {
        val v4 = IptablesManager.buildFirewallIpv4Commands(10123, listOf(10308, 10200))
        val v6 = IptablesManager.buildFirewallIpv6Commands(10123, listOf(10308, 10200))
        assertEquals(v4.map { it.replaceFirst("iptables", "ip6tables") }, v6)

        assertEquals(emptyList<String>(), IptablesManager.buildFirewallIpv4Commands(10123, emptyList()))
        assertEquals(
            emptyList<String>(),
            IptablesManager.buildFirewallIpv6Commands(10123, listOf(0, -1, 1000, 1073, 10123))
        )
    }

    @Test
    fun `build commands append firewall chain only when eligible blocked uids are provided`() {
        val baseV4 = IptablesManager.buildIpv4Commands(10123, blockDoT = true, whitelistUids = listOf(10200))
        val protectedOnlyV4 = IptablesManager.buildIpv4Commands(
            10123,
            blockDoT = true,
            whitelistUids = listOf(10200),
            blockedUids = listOf(0, 1000, 1073, 10123)
        )
        assertEquals(baseV4, protectedOnlyV4)

        val withFwV4 = IptablesManager.buildIpv4Commands(
            10123,
            blockDoT = true,
            whitelistUids = listOf(10200),
            blockedUids = listOf(10308)
        )
        assertEquals(baseV4 + IptablesManager.buildFirewallIpv4Commands(10123, listOf(10308)), withFwV4)

        val baseV6 = IptablesManager.buildIpv6Commands(10123, blockDoT = true, whitelistUids = listOf(10200))
        val withFwV6 = IptablesManager.buildIpv6Commands(
            10123,
            blockDoT = true,
            whitelistUids = listOf(10200),
            blockedUids = listOf(10308)
        )
        assertEquals(baseV6 + IptablesManager.buildFirewallIpv6Commands(10123, listOf(10308)), withFwV6)
    }

    @Ignore("which Private DNS mode to restore (saved value vs system default) needs a decision")
    @Test
    fun `teardown does not overwrite the user's Private DNS mode`() {
        val forced = IptablesManager.teardownCommands().filter { it.startsWith("settings put global private_dns_mode") }
        assertFalse(
            "teardown forces a Private DNS mode regardless of what the user had set: $forced",
            forced.any { it.endsWith(" opportunistic") }
        )
    }
}
