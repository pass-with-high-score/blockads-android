package app.pwhs.blockads.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.pwhs.blockads.testutil.FakeRootShell
import app.pwhs.blockads.testutil.FakeRootShell.FakeResult
import app.pwhs.blockads.utils.LibsuRootShell
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** IptablesManager's shell choreography, run against [FakeRootShell]. */
@RunWith(RobolectricTestRunner::class)
class IptablesManagerShellTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val uid get() = context.applicationInfo.uid
    private var chainListed = true
    private var firewallChainListed = true
    private var ipv6FilterSupported = true
    private var ipv6FirewallChainListed = true
    private val failing = mutableSetOf<String>()
    private val failingPredicates = mutableListOf<(String) -> Boolean>()
    private val shell = FakeRootShell(respond = { cmd ->
        when {
            cmd in failing || failingPredicates.any { it(cmd) } ->
                FakeResult(isSuccess = false, err = listOf("denied"))
            cmd.startsWith("iptables -w -t nat -L OUTPUT") ->
                FakeResult(out = if (chainListed) listOf("BLOCKADS_DNS  all  --  0.0.0.0/0") else emptyList())
            cmd.startsWith("iptables -w -t filter -L OUTPUT") ->
                FakeResult(out = if (firewallChainListed) listOf("BLOCKADS_FIREWALL  all  --  0.0.0.0/0") else emptyList())
            cmd.startsWith("ip6tables -w -t filter -L OUTPUT") ->
                if (!ipv6FilterSupported) {
                    FakeResult(isSuccess = false)
                } else {
                    FakeResult(
                        isSuccess = true,
                        out = if (ipv6FirewallChainListed) listOf("BLOCKADS_FIREWALL  all  --  ::/0") else emptyList()
                    )
                }
            else -> FakeResult()
        }
    })

    @Before
    fun setUp() {
        IptablesManager.shell = shell
    }

    @After
    fun tearDown() {
        IptablesManager.shell = LibsuRootShell
    }

    @Test
    fun `a cached root shell is reused as is`() {
        shell.rootAfterBuilds = 0
        val rootShell = shell.mainShell() as FakeRootShell.FakeHandle
        assertTrue(IptablesManager.ensureRootShell())
        assertFalse(rootShell.closed)
        assertEquals(1, shell.builds)
    }

    @Test
    fun `a poisoned non-root shell is closed and rebuilt`() {
        shell.rootAfterBuilds = 1
        val poisoned = shell.mainShell() as FakeRootShell.FakeHandle
        assertFalse(poisoned.isRoot)

        assertTrue(IptablesManager.ensureRootShell())
        assertTrue(poisoned.closed)
        assertEquals(2, shell.builds)
    }

    @Test
    fun `with nothing cached a fresh shell is built and its root status returned`() {
        shell.rootAfterBuilds = 5
        assertFalse(IptablesManager.ensureRootShell())
        assertEquals(1, shell.builds)
    }

    @Test
    fun `a close failure is swallowed and the stale shell is reported`() {
        shell.rootAfterBuilds = 1
        shell.mainShell()
        shell.closeThrows = true
        assertFalse(IptablesManager.ensureRootShell())
    }

    @Test
    fun `isRootAvailable requires su -c id to report uid 0`() {
        shell.respond = { FakeResult(out = listOf("uid=0(root) gid=0(root)")) }
        assertTrue(IptablesManager.isRootAvailable())
        assertEquals(listOf("su -c id"), shell.commands)

        shell.respond = { FakeResult(out = listOf("uid=10234(u0_a234)")) }
        assertFalse(IptablesManager.isRootAvailable())
        shell.respond = { FakeResult(isSuccess = false, out = listOf("uid=0(root)")) }
        assertFalse(IptablesManager.isRootAvailable())
    }

    @Test
    fun `setup tears down, disables Private DNS, applies v4 then v6 one by one and verifies`() {
        assertTrue(IptablesManager.setupRules(context, whitelistUids = listOf(10200)))

        val expected = listOf(IptablesManager.teardownCommands()) +
            listOf(listOf("settings put global private_dns_mode off")) +
            IptablesManager.buildIpv4Commands(uid, true, listOf(10200)).map { listOf(it) } +
            IptablesManager.buildIpv6Commands(uid, true, listOf(10200)).map { listOf(it) } +
            listOf(listOf("iptables -w -t nat -L OUTPUT -n 2>/dev/null | grep BLOCKADS_DNS"))
        assertEquals(expected, shell.batches)
    }

    @Test
    fun `an IPv4 failure fails setup but the remaining rules are still applied`() {
        val v4 = IptablesManager.buildIpv4Commands(uid, true, emptyList())
        failing += v4[1]
        assertFalse(IptablesManager.setupRules(context))
        assertTrue(shell.commands.containsAll(v4.drop(2)))
    }

    @Test
    fun `rules missing after setup fail it`() {
        chainListed = false
        assertFalse(IptablesManager.setupRules(context))
    }

    @Test
    fun `IPv6 failures are ignored and setup still succeeds`() {
        failing += IptablesManager.buildIpv6Commands(uid, true, emptyList())
        assertTrue(IptablesManager.setupRules(context))
    }

    @Ignore("known bug: ip6tables failures are ignored so IPv6 DNS silently bypasses the filter")
    @Test
    fun `setup fails closed when the IPv6 redirect cannot be installed`() {
        failing += IptablesManager.buildIpv6Commands(uid, true, emptyList())
        assertFalse(IptablesManager.setupRules(context))
    }

    @Test
    fun `teardown runs as a single batch and always reports success`() {
        shell.respond = { FakeResult(isSuccess = false) }
        assertTrue(IptablesManager.teardownRules())
        assertEquals(listOf(IptablesManager.teardownCommands()), shell.batches)
    }

    @Test
    fun `isActive looks for the chain in the OUTPUT listing`() {
        assertTrue(IptablesManager.isActive())
        chainListed = false
        assertFalse(IptablesManager.isActive())
    }

    @Test
    fun `setup with blockedUids installs BLOCKADS_FIREWALL v4 and v6 atomically and verifies`() {
        assertTrue(IptablesManager.setupRules(context, whitelistUids = listOf(10200), blockedUids = listOf(10308)))

        val expected = listOf(IptablesManager.teardownCommands()) +
            listOf(listOf("settings put global private_dns_mode off")) +
            IptablesManager.buildIpv4Commands(uid, true, listOf(10200)).map { listOf(it) } +
            IptablesManager.buildIpv6Commands(uid, true, listOf(10200)).map { listOf(it) } +
            listOf(listOf(IptablesManager.buildFirewallRestoreShellCommand("iptables", "iptables-restore", uid, listOf(10308), waitFlag = true)!!)) +
            listOf(listOf(IptablesManager.buildFirewallRestoreShellCommand("ip6tables", "ip6tables-restore", uid, listOf(10308), waitFlag = true)!!)) +
            listOf(listOf("iptables -w -t nat -L OUTPUT -n 2>/dev/null | grep BLOCKADS_DNS")) +
            listOf(listOf("iptables -w -t filter -L OUTPUT -n 2>/dev/null | grep BLOCKADS_FIREWALL")) +
            listOf(listOf("ip6tables -w -t filter -L OUTPUT -n 2>/dev/null"))
        assertEquals(expected, shell.batches)
    }

    @Test
    fun `setup fails when BLOCKADS_FIREWALL is missing after applying blockedUids`() {
        firewallChainListed = false
        assertFalse(IptablesManager.setupRules(context, blockedUids = listOf(10308)))
    }

    @Test
    fun `setup fails when ip6tables filter is supported and IPv6 BLOCKADS_FIREWALL fails`() {
        ipv6FilterSupported = true
        failing += IptablesManager.buildFirewallRestoreShellCommand("ip6tables", "ip6tables-restore", uid, listOf(10308), waitFlag = true)!!
        failing += IptablesManager.buildFirewallRestoreShellCommand("ip6tables", "ip6tables-restore", uid, listOf(10308), waitFlag = false)!!
        failing += IptablesManager.buildFirewallIpv6Commands(uid, listOf(10308))
        assertFalse(IptablesManager.setupRules(context, blockedUids = listOf(10308)))
    }

    @Test
    fun `syncFirewallRules updates only BLOCKADS_FIREWALL atomically without upfront teardown`() {
        assertTrue(IptablesManager.syncFirewallRules(context, listOf(10308)))

        val expected = listOf(
            listOf(IptablesManager.buildFirewallRestoreShellCommand("iptables", "iptables-restore", uid, listOf(10308), waitFlag = true)!!),
            listOf(IptablesManager.buildFirewallRestoreShellCommand("ip6tables", "ip6tables-restore", uid, listOf(10308), waitFlag = true)!!),
            listOf("iptables -w -t filter -L OUTPUT -n 2>/dev/null | grep BLOCKADS_FIREWALL"),
            listOf("ip6tables -w -t filter -L OUTPUT -n 2>/dev/null"),
        )
        assertEquals(expected, shell.batches)
        assertTrue(shell.batches.none { it == IptablesManager.firewallTeardownCommands() })
        assertTrue(shell.commands.none { "BLOCKADS_DNS" in it || "BLOCKADS_DOT" in it || "private_dns_mode" in it })
    }

    @Test
    fun `syncFirewallRules with empty or protected-only uids tears down and succeeds`() {
        firewallChainListed = false
        assertTrue(IptablesManager.syncFirewallRules(context, listOf(0, 1000, 1073)))
        assertEquals(listOf(IptablesManager.firewallTeardownCommands()), shell.batches)
    }

    @Test
    fun `syncFirewallRules falls back to no-wait restore and individual -w commands with retry`() {
        val v4WaitRestore = IptablesManager.buildFirewallRestoreShellCommand(
            "iptables", "iptables-restore", uid, listOf(10308), waitFlag = true
        )!!
        failing += v4WaitRestore
        assertTrue(IptablesManager.syncFirewallRules(context, listOf(10308)))
        assertTrue(
            shell.commands.contains(
                IptablesManager.buildFirewallRestoreShellCommand(
                    "iptables", "iptables-restore", uid, listOf(10308), waitFlag = false
                )!!
            )
        )

        shell.batches.clear()
        failing.clear()
        failing += v4WaitRestore
        failing += IptablesManager.buildFirewallRestoreShellCommand(
            "iptables", "iptables-restore", uid, listOf(10308), waitFlag = false
        )!!
        val rejectCmd = IptablesManager.buildFirewallIpv4Commands(uid, listOf(10308))
            .first { "--uid-owner 10308 -j REJECT" in it }
        var rejectAttempts = 0
        failingPredicates += { cmd -> cmd == rejectCmd && rejectAttempts++ == 0 }

        assertTrue(IptablesManager.syncFirewallRules(context, listOf(10308)))
        assertEquals(2, rejectAttempts)
        assertTrue(shell.batches.any { it == IptablesManager.firewallTeardownCommandsFor("iptables") })
        assertTrue(shell.commands.containsAll(IptablesManager.buildFirewallIpv4Commands(uid, listOf(10308))))
    }

    @Test
    fun `syncFirewallRules tolerates missing ip6tables filter support`() {
        ipv6FilterSupported = false
        failing += IptablesManager.buildFirewallRestoreShellCommand("ip6tables", "ip6tables-restore", uid, listOf(10308), waitFlag = true)!!
        failing += IptablesManager.buildFirewallRestoreShellCommand("ip6tables", "ip6tables-restore", uid, listOf(10308), waitFlag = false)!!
        failing += IptablesManager.buildFirewallIpv6Commands(uid, listOf(10308))

        assertTrue(IptablesManager.syncFirewallRules(context, listOf(10308)))
    }

    @Test
    fun `syncFirewallRules returns false when ip6tables filter is supported and IPv6 firewall fails`() {
        ipv6FilterSupported = true
        failing += IptablesManager.buildFirewallRestoreShellCommand("ip6tables", "ip6tables-restore", uid, listOf(10308), waitFlag = true)!!
        failing += IptablesManager.buildFirewallRestoreShellCommand("ip6tables", "ip6tables-restore", uid, listOf(10308), waitFlag = false)!!
        failing += IptablesManager.buildFirewallIpv6Commands(uid, listOf(10308))

        assertFalse(IptablesManager.syncFirewallRules(context, listOf(10308)))
    }

    @Test
    fun `syncFirewallRules fails on IPv4 failure or verification failure`() {
        failing += IptablesManager.buildFirewallRestoreShellCommand("iptables", "iptables-restore", uid, listOf(10308), waitFlag = true)!!
        failing += IptablesManager.buildFirewallRestoreShellCommand("iptables", "iptables-restore", uid, listOf(10308), waitFlag = false)!!
        failing += IptablesManager.buildFirewallIpv4Commands(uid, listOf(10308)).last()
        assertFalse(IptablesManager.syncFirewallRules(context, listOf(10308)))

        failing.clear()
        firewallChainListed = false
        assertFalse(IptablesManager.syncFirewallRules(context, listOf(10308)))

        firewallChainListed = true
        ipv6FilterSupported = true
        ipv6FirewallChainListed = false
        assertFalse(IptablesManager.syncFirewallRules(context, listOf(10308)))
    }

    @Test
    fun `isFirewallActive checks IPv6 when ip6tables filter is supported and skips IPv6 when unsupported`() {
        assertTrue(IptablesManager.isFirewallActive())

        ipv6FirewallChainListed = false
        assertFalse(IptablesManager.isFirewallActive())

        ipv6FilterSupported = false
        assertTrue(IptablesManager.isFirewallActive())

        firewallChainListed = false
        assertFalse(IptablesManager.isFirewallActive())
    }
}
