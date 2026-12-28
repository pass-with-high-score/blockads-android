package app.pwhs.blockads.service

import android.content.Context
import android.content.pm.ApplicationInfo
import app.pwhs.blockads.testutil.FakeRootShell
import app.pwhs.blockads.testutil.FakeRootShell.FakeResult
import app.pwhs.blockads.utils.LibsuRootShell
import io.mockk.every
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

class IptablesCommandsTest {

    @After
    fun tearDown() {
        IptablesManager.shell = LibsuRootShell
    }

    @Test
    fun `ipv4 rules exempt own and whitelisted uids before redirecting DNS`() {
        val cmds = IptablesManager.buildIpv4Commands(uid = 10123, blockDoT = true, whitelistUids = listOf(10200))
        assertEquals(
            listOf(
                "iptables -w -t nat -N BLOCKADS_DNS 2>/dev/null || true",
                "iptables -w -t nat -A BLOCKADS_DNS -m owner --uid-owner 10123 -j RETURN",
                "iptables -w -t nat -A BLOCKADS_DNS -m owner --uid-owner 10200 -j RETURN",
                "iptables -w -t nat -A BLOCKADS_DNS -p udp --dport 53 -j REDIRECT --to-ports 15353",
                "iptables -w -t nat -A BLOCKADS_DNS -p tcp --dport 53 -j REDIRECT --to-ports 15353",
                "iptables -w -t nat -A OUTPUT -j BLOCKADS_DNS",
                "iptables -w -t filter -N BLOCKADS_DOT 2>/dev/null || true",
                "iptables -w -t filter -A BLOCKADS_DOT -m owner --uid-owner 10123 -j RETURN",
                "iptables -w -t filter -A BLOCKADS_DOT -m owner --uid-owner 10200 -j RETURN",
                "iptables -w -t filter -A BLOCKADS_DOT -p tcp --dport 853 -j REJECT",
                "iptables -w -t filter -A OUTPUT -j BLOCKADS_DOT",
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
            assertTrue(cmds.contains("$bin -w -t nat -X BLOCKADS_DNS 2>/dev/null"))
            assertTrue(cmds.contains("$bin -w -t filter -X BLOCKADS_DOT 2>/dev/null"))
            assertTrue(cmds.contains("while $bin -w -t filter -D OUTPUT -j BLOCKADS_FIREWALL 2>/dev/null; do :; done"))
            assertTrue(cmds.contains("$bin -w -t filter -F BLOCKADS_FIREWALL 2>/dev/null"))
            assertTrue(cmds.contains("$bin -w -t filter -X BLOCKADS_FIREWALL 2>/dev/null"))
        }
        assertTrue(cmds.contains("iptables -w -t nat -X BLOCKADS_HTTP 2>/dev/null"))
        assertTrue(cmds.contains("iptables -w -t filter -X BLOCKADS_HTTP_FILTER 2>/dev/null"))
        assertTrue(cmds.contains("ip6tables -w -t filter -X BLOCKADS_HTTP6 2>/dev/null"))
        assertTrue(cmds.contains("iptables -w -t mangle -X BLOCKADS_DNS4_OUT 2>/dev/null"))
        assertTrue(cmds.contains("iptables -w -t mangle -X BLOCKADS_DNS4_PRE 2>/dev/null"))
        assertTrue(cmds.contains("ip6tables -w -t mangle -X BLOCKADS_DNS6_OUT 2>/dev/null"))
        assertTrue(cmds.contains("ip6tables -w -t mangle -X BLOCKADS_DNS6_PRE 2>/dev/null"))
        assertTrue(cmds.contains("while ip -4 rule del pref 5000 fwmark 0x200000/0x200000 lookup 153 2>/dev/null; do :; done"))
        assertTrue(cmds.contains("while ip -4 rule del pref 10500 fwmark 0x200000/0x200000 lookup 153 2>/dev/null; do :; done"))
        assertTrue(cmds.contains("while ip -6 rule del pref 5000 fwmark 0x200000/0x200000 lookup 153 2>/dev/null; do :; done"))
        assertTrue(cmds.contains("while ip -6 rule del pref 10500 fwmark 0x200000/0x200000 lookup 153 2>/dev/null; do :; done"))
        assertEquals("settings put global private_dns_mode opportunistic", cmds.last())
    }

    @Test
    fun `ipv4 tproxy commands set up policy route and mangle rules exempting own, whitelisted, and loopback`() {
        val cmds = IptablesManager.buildIpv4TproxyCommands(uid = 10123, whitelistUids = listOf(10200), tproxyPort = 15355)
        assertEquals(
            listOf(
                "ip -4 route replace local 0.0.0.0/0 dev lo table 153",
                "ip -4 rule add pref 5000 fwmark 0x200000/0x200000 lookup 153",
                "iptables -w -t mangle -N BLOCKADS_DNS4_OUT 2>/dev/null || true",
                "iptables -w -t mangle -A BLOCKADS_DNS4_OUT -m owner --uid-owner 10123 -j RETURN",
                "iptables -w -t mangle -A BLOCKADS_DNS4_OUT -m mark --mark 0x400000/0x400000 -j RETURN",
                "iptables -w -t mangle -A BLOCKADS_DNS4_OUT -m owner --uid-owner 10200 -j RETURN",
                "iptables -w -t mangle -A BLOCKADS_DNS4_OUT -d 127.0.0.0/8 -j RETURN",
                "iptables -w -t mangle -A BLOCKADS_DNS4_OUT -p udp --dport 53 -j MARK --set-xmark 0x200000/0x200000",
                "iptables -w -t mangle -A BLOCKADS_DNS4_OUT -p tcp --dport 53 -j MARK --set-xmark 0x200000/0x200000",
                "iptables -w -t mangle -A OUTPUT -j BLOCKADS_DNS4_OUT",
                "iptables -w -t mangle -N BLOCKADS_DNS4_PRE 2>/dev/null || true",
                "iptables -w -t mangle -A BLOCKADS_DNS4_PRE -i lo -p udp --dport 53 -m mark --mark 0x200000/0x200000 -j TPROXY --on-port 15355 --tproxy-mark 0x200000/0x200000",
                "iptables -w -t mangle -A BLOCKADS_DNS4_PRE -i lo -p tcp --dport 53 -m mark --mark 0x200000/0x200000 -j TPROXY --on-port 15355 --tproxy-mark 0x200000/0x200000",
                "iptables -w -t mangle -A PREROUTING -j BLOCKADS_DNS4_PRE",
            ),
            cmds
        )
    }

    @Test
    fun `ipv6 tproxy commands set up policy route and mangle rules exempting own and whitelisted uids`() {
        val cmds = IptablesManager.buildIpv6TproxyCommands(uid = 10123, whitelistUids = listOf(10200), tproxyPort = 15355)
        assertEquals(
            listOf(
                "ip -6 route replace local ::/0 dev lo table 153",
                "ip -6 rule add pref 5000 fwmark 0x200000/0x200000 lookup 153",
                "ip6tables -w -t mangle -N BLOCKADS_DNS6_OUT 2>/dev/null || true",
                "ip6tables -w -t mangle -A BLOCKADS_DNS6_OUT -m owner --uid-owner 10123 -j RETURN",
                "ip6tables -w -t mangle -A BLOCKADS_DNS6_OUT -m mark --mark 0x400000/0x400000 -j RETURN",
                "ip6tables -w -t mangle -A BLOCKADS_DNS6_OUT -m owner --uid-owner 10200 -j RETURN",
                "ip6tables -w -t mangle -A BLOCKADS_DNS6_OUT -d ::1/128 -j RETURN",
                "ip6tables -w -t mangle -A BLOCKADS_DNS6_OUT -p udp --dport 53 -j MARK --set-xmark 0x200000/0x200000",
                "ip6tables -w -t mangle -A BLOCKADS_DNS6_OUT -p tcp --dport 53 -j MARK --set-xmark 0x200000/0x200000",
                "ip6tables -w -t mangle -A OUTPUT -j BLOCKADS_DNS6_OUT",
                "ip6tables -w -t mangle -N BLOCKADS_DNS6_PRE 2>/dev/null || true",
                "ip6tables -w -t mangle -A BLOCKADS_DNS6_PRE -i lo -p udp --dport 53 -m mark --mark 0x200000/0x200000 -j TPROXY --on-port 15355 --tproxy-mark 0x200000/0x200000",
                "ip6tables -w -t mangle -A BLOCKADS_DNS6_PRE -i lo -p tcp --dport 53 -m mark --mark 0x200000/0x200000 -j TPROXY --on-port 15355 --tproxy-mark 0x200000/0x200000",
                "ip6tables -w -t mangle -A PREROUTING -j BLOCKADS_DNS6_PRE",
            ),
            cmds
        )
    }

    @Test
    fun `https filtering redirects browser HTTP and isolates QUIC reject rules in dedicated chain`() {
        val cmds = IptablesManager.buildIpv4Commands(
            uid = 10123,
            blockDoT = false,
            whitelistUids = listOf(10200),
            httpsFiltering = true,
            browserUids = listOf(10300),
        )
        assertTrue(cmds.contains("iptables -w -t nat -A BLOCKADS_HTTP -m owner --uid-owner 10300 -p tcp --dport 443 -j REDIRECT --to-ports 15354"))
        assertTrue(cmds.contains("iptables -w -t filter -A BLOCKADS_HTTP_FILTER -m owner --uid-owner 10300 -p udp --dport 443 -j REJECT"))
        assertTrue(cmds.contains("iptables -w -t filter -A OUTPUT -j BLOCKADS_HTTP_FILTER"))
        assertFalse(cmds.any { it.startsWith("iptables -w -t filter -A OUTPUT -m owner") })
    }

    @Test
    fun `firewall rules place safeguards in order and reject filtered sorted uids`() {
        val cmds = IptablesManager.buildFirewallIpv4Commands(
            uid = 10123,
            blockedUids = listOf(10308, 10200, 10308, 0, -5, 1000, 1073, 10123)
        )
        assertEquals(
            listOf(
                "iptables -w -t filter -N BLOCKADS_FIREWALL 2>/dev/null || true",
                "iptables -w -t filter -A BLOCKADS_FIREWALL -o lo -j RETURN",
                "iptables -w -t filter -A BLOCKADS_FIREWALL -m owner --uid-owner 10123 -j RETURN",
                "iptables -w -t filter -A BLOCKADS_FIREWALL -m owner --uid-owner 0 -j RETURN",
                "iptables -w -t filter -A BLOCKADS_FIREWALL -m owner --uid-owner 1000 -j RETURN",
                "iptables -w -t filter -A BLOCKADS_FIREWALL -m owner --uid-owner 1073 -j RETURN",
                "iptables -w -t filter -A BLOCKADS_FIREWALL -m owner --uid-owner 10200 -j REJECT",
                "iptables -w -t filter -A BLOCKADS_FIREWALL -m owner --uid-owner 10308 -j REJECT",
                "iptables -w -t filter -A OUTPUT -j BLOCKADS_FIREWALL",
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

    @Test
    fun `firewall restore rules place safeguards in order and toggle OUTPUT jump`() {
        val withJump = IptablesManager.buildFirewallRestoreRules(
            uid = 10123,
            blockedUids = listOf(10308, 10200, 10308, 0, -5, 1000, 1073, 10123),
            includeOutputJump = true
        )
        assertEquals(
            listOf(
                "*filter",
                ":BLOCKADS_FIREWALL - [0:0]",
                "-A BLOCKADS_FIREWALL -o lo -j RETURN",
                "-A BLOCKADS_FIREWALL -m owner --uid-owner 10123 -j RETURN",
                "-A BLOCKADS_FIREWALL -m owner --uid-owner 0 -j RETURN",
                "-A BLOCKADS_FIREWALL -m owner --uid-owner 1000 -j RETURN",
                "-A BLOCKADS_FIREWALL -m owner --uid-owner 1073 -j RETURN",
                "-A BLOCKADS_FIREWALL -m owner --uid-owner 10200 -j REJECT",
                "-A BLOCKADS_FIREWALL -m owner --uid-owner 10308 -j REJECT",
                "-A OUTPUT -j BLOCKADS_FIREWALL",
                "COMMIT",
            ),
            withJump
        )

        val withoutJump = IptablesManager.buildFirewallRestoreRules(
            uid = 10123,
            blockedUids = listOf(10308, 10200),
            includeOutputJump = false
        )
        assertEquals(withJump.filterNot { it == "-A OUTPUT -j BLOCKADS_FIREWALL" }, withoutJump)
    }

    @Test
    fun `firewall restore rules and shell command return empty or null when no eligible uids remain`() {
        assertEquals(emptyList<String>(), IptablesManager.buildFirewallRestoreRules(10123, emptyList(), true))
        assertEquals(
            emptyList<String>(),
            IptablesManager.buildFirewallRestoreRules(10123, listOf(0, -1, 1000, 1073, 10123), false)
        )
        assertNull(IptablesManager.buildFirewallRestoreShellCommand("iptables", "iptables-restore", 10123, emptyList()))
        assertNull(
            IptablesManager.buildFirewallRestoreShellCommand(
                "ip6tables",
                "ip6tables-restore",
                10123,
                listOf(0, 1000, 1073, 10123)
            )
        )
    }

    @Test
    fun `firewall restore shell command checks OUTPUT jump and toggles -w flag`() {
        val withWait = IptablesManager.buildFirewallRestoreShellCommand(
            bin = "iptables",
            restoreBin = "iptables-restore",
            uid = 10123,
            blockedUids = listOf(10308),
            waitFlag = true
        )!!
        assertTrue(withWait.contains("if iptables -w -t filter -C OUTPUT -j BLOCKADS_FIREWALL 2>/dev/null; then"))
        assertTrue(withWait.contains("iptables-restore --noflush -w <<'BLOCKADS_EOF'"))
        assertTrue(withWait.contains("-A OUTPUT -j BLOCKADS_FIREWALL"))
        assertTrue(withWait.contains("COMMIT"))
        assertFalse(withWait.contains("-X BLOCKADS_FIREWALL"))

        val withoutWait = IptablesManager.buildFirewallRestoreShellCommand(
            bin = "ip6tables",
            restoreBin = "ip6tables-restore",
            uid = 10123,
            blockedUids = listOf(10308),
            waitFlag = false
        )!!
        assertTrue(withoutWait.contains("if ip6tables -w -t filter -C OUTPUT -j BLOCKADS_FIREWALL 2>/dev/null; then"))
        assertTrue(withoutWait.contains("ip6tables-restore --noflush <<'BLOCKADS_EOF'"))
        assertFalse(withoutWait.contains("ip6tables-restore --noflush -w"))
    }

    @Test
    fun `dot restore shell command exempts own and whitelisted uids and blocks port 853`() {
        val cmd = IptablesManager.buildDotRestoreShellCommand(
            bin = "iptables",
            restoreBin = "iptables-restore",
            uid = 10123,
            whitelistUids = listOf(10300, 10200, 10200, 0, 10123),
            waitFlag = true,
        )
        assertTrue(cmd.contains("if iptables -w -t filter -C OUTPUT -j BLOCKADS_DOT 2>/dev/null; then"))
        assertTrue(cmd.contains("iptables-restore --noflush -w <<'BLOCKADS_EOF'"))
        assertTrue(cmd.contains("-A BLOCKADS_DOT -m owner --uid-owner 10123 -j RETURN"))
        assertTrue(cmd.contains("-A BLOCKADS_DOT -m owner --uid-owner 10200 -j RETURN"))
        assertTrue(cmd.contains("-A BLOCKADS_DOT -m owner --uid-owner 10300 -j RETURN"))
        assertTrue(cmd.contains("-A BLOCKADS_DOT -p tcp --dport 853 -j REJECT"))
    }

    @Test
    fun `ipv6 tproxy failure rolls back mangle rules and falls back to ipv6 nat redirect`() {
        val appInfo = ApplicationInfo().apply { uid = 10123 }
        val ctx = mockk<Context>()
        every { ctx.applicationInfo } returns appInfo

        val shell = FakeRootShell(respond = { cmd ->
            when {
                cmd.contains("TPROXY") -> FakeResult(isSuccess = false, err = listOf("No chain/target/match"))
                cmd.startsWith("iptables -w -t nat -L OUTPUT") -> FakeResult(out = listOf("BLOCKADS_DNS"))
                else -> FakeResult(isSuccess = true)
            }
        })
        IptablesManager.shell = shell

        val ok = IptablesManager.setupRules(
            context = ctx,
            whitelistUids = listOf(10200),
            ipv6TproxyActive = true,
            ipv4TproxyActive = true,
        )
        assertTrue(ok)
        assertFalse(IptablesManager.lastIpv4TproxyActive)
        assertFalse(IptablesManager.lastIpv6TproxyActive)
        assertTrue(shell.commands.any { it.contains("ip6tables -w -t mangle -X BLOCKADS_DNS6_PRE") })
        assertTrue(shell.commands.any { it.contains("ip6tables -w -t nat -A BLOCKADS_DNS -p udp --dport 53 -j REDIRECT") })
        assertTrue(shell.commands.any { it.contains("iptables -w -t nat -A BLOCKADS_DNS -p udp --dport 53 -j REDIRECT") })
    }

    @Test
    fun `fallbackIpv4TproxyToNatRedirect removes mangle DNS4 rules and installs nat REDIRECT`() {
        val appInfo = ApplicationInfo().apply { uid = 10123 }
        val ctx = mockk<Context>()
        every { ctx.applicationInfo } returns appInfo

        val shell = FakeRootShell(respond = { cmd ->
            when {
                cmd.startsWith("iptables -w -t nat -L OUTPUT") -> FakeResult(out = listOf("BLOCKADS_DNS"))
                else -> FakeResult(isSuccess = true)
            }
        })
        IptablesManager.shell = shell

        val ok = IptablesManager.fallbackIpv4TproxyToNatRedirect(ctx, whitelistUids = listOf(10200))
        assertTrue(ok)
        assertFalse(IptablesManager.lastIpv4TproxyActive)
        assertTrue(shell.commands.any { it.contains("iptables -w -t mangle -X BLOCKADS_DNS4_PRE") })
        assertTrue(shell.commands.any { it.contains("ip -4 rule del pref 5000 fwmark 0x200000/0x200000 lookup 153") })
        assertTrue(shell.commands.any { it.contains("ip -4 rule del pref 10500 fwmark 0x200000/0x200000 lookup 153") })
        assertTrue(shell.commands.any { it == "iptables -w -t nat -A BLOCKADS_DNS -m owner --uid-owner 10200 -j RETURN" })
        assertTrue(shell.commands.any { it == "iptables -w -t nat -A BLOCKADS_DNS -p udp --dport 53 -j REDIRECT --to-ports 15353" })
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
