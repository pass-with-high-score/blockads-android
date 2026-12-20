package app.pwhs.blockads.service

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import app.pwhs.blockads.data.dao.DnsLogDao
import app.pwhs.blockads.data.dao.FirewallRuleDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.DnsProtocol
import app.pwhs.blockads.data.entities.FirewallRule
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.testutil.FakeRootShell
import app.pwhs.blockads.testutil.FakeRootShell.FakeResult
import app.pwhs.blockads.testutil.ServiceStateHack
import app.pwhs.blockads.testutil.ShadowGoSeq
import app.pwhs.blockads.testutil.awaitTrue
import app.pwhs.blockads.utils.LibsuRootShell
import com.topjohnwu.superuser.Shell
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import tunnel.Engine
import tunnel.Tunnel

/** RootProxyService end to end over [FakeRootShell] and a mocked Go engine. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowGoSeq::class], instrumentedPackages = ["go", "tunnel"])
class RootProxyServiceShellTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val engine: Engine = mockk(relaxed = true)
    private val shell = FakeRootShell(respond = { cmd ->
        when {
            cmd.startsWith("iptables -w -t nat -L OUTPUT") -> FakeResult(out = listOf("BLOCKADS_DNS"))
            cmd.startsWith("iptables -w -t filter -L OUTPUT") -> FakeResult(out = listOf("BLOCKADS_FIREWALL"))
            cmd.startsWith("ip6tables -w -t filter -L OUTPUT") -> FakeResult(out = listOf("BLOCKADS_FIREWALL"))
            else -> FakeResult()
        }
    })
    private var whitelist = emptySet<String>()
    private var firewallEnabled = false
    private var firewallRules = emptyList<FirewallRule>()
    private val firewallRuleDao: FirewallRuleDao = mockk(relaxed = true) {
        coEvery { getAllSnapshot() } answers { firewallRules }
    }
    private val prefs: AppPreferences = mockk(relaxed = true) {
        every { recordDnsLogs } returns emptyFlow()
        every { whitelistedApps } returns emptyFlow()
        every { dnsProtocol } returns flowOf(DnsProtocol.PLAIN)
        every { upstreamDns } returns flowOf("1.1.1.1")
        every { fallbackDns } returns flowOf("9.9.9.9")
        every { dohUrl } returns flowOf("")
        every { odohRelayUrl } returns flowOf("")
        every { safeSearchEnabled } returns flowOf(false)
        every { youtubeRestrictedMode } returns flowOf(false)
        every { dnsResponseType } returns flowOf("NXDOMAIN")
        every { dnsProviderId } returns flowOf("cloudflare")
        every { preferredIPType } returns flowOf(AppPreferences.PREFERRED_IP_AUTO)
        every { splitDnsZones } returns flowOf("")
        every { blockWebRtcLeak } returns flowOf(false)
        every { rootOutboundProxyEnabled } returns flowOf(false)
        every { blockDohBypass } returns flowOf(false)
        every { useSystemDnsOnTrustedEnabled } returns flowOf(false)
        every { trustedSsids } returns flowOf(emptySet())
        every { appLanguage } returns flowOf("en")
        every { firewallEnabled } answers { flowOf(this@RootProxyServiceShellTest.firewallEnabled) }
        every { httpsFilteringEnabled } returns flowOf(false)
        coEvery { getWhitelistedAppsSnapshot() } answers { whitelist }
        coEvery { getBlockDohBypassSnapshot() } returns false
        coEvery { getBlockWebRtcLeakSnapshot() } returns false
        coEvery { getRootOutboundProxyEnabledSnapshot() } returns false
        coEvery { getFilterHttp3Snapshot() } returns true
        coEvery { getSelectedBrowsersOrNullSnapshot() } returns null
        coEvery { getUseSystemDnsOnTrustedEnabledSnapshot() } returns false
    }
    private val filterRepo: FilterListRepository = mockk(relaxed = true) {
        coEvery { loadAllEnabledFilters() } returns Result.success(10)
        every { domainCountFlow } returns MutableStateFlow(0)
    }
    private lateinit var controller: ServiceController<RootProxyService>

    @Before
    fun setUp() {
        startKoin {
            modules(module {
                single { prefs }
                single { filterRepo }
                single<DnsLogDao> { mockk(relaxed = true) }
                single<FirewallRuleDao> { firewallRuleDao }
            })
        }
        mockkStatic(Tunnel::class)
        every { Tunnel.newEngine() } returns engine
        // AppNameResolver's /proc/net snapshotter still calls libsu directly.
        mockkStatic(Shell::class)
        every { Shell.cmd(*anyVararg()) } returns mockk { every { exec() } returns mockk(relaxed = true) }
        IptablesManager.shell = shell
        controller = Robolectric.buildService(RootProxyService::class.java).create()
    }

    @After
    fun tearDown() {
        controller.destroy()
        IptablesManager.shell = LibsuRootShell
        ServiceStateHack.reset()
        stopKoin()
        unmockkAll()
    }

    private fun command(action: String) {
        controller.withIntent(Intent(app, RootProxyService::class.java).setAction(action)).startCommand(0, 1)
    }

    private val uid get() = app.applicationInfo.uid

    private fun startRunning() {
        command(RootProxyService.ACTION_START)
        // The service flips to RUNNING a moment before it records the start time, on another thread.
        awaitTrue(message = "RUNNING") { RootProxyService.isRunning && RootProxyService.startTimestamp > 0 }
    }

    private fun installApp(packageName: String, uid: Int) {
        shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            this.packageName = packageName
            applicationInfo = ApplicationInfo().apply {
                this.packageName = packageName
                this.uid = uid
            }
        })
    }

    private fun setActiveTransport(vararg transports: Int) {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = ShadowNetworkCapabilities.newInstance()
        transports.forEach { shadowOf(caps).addTransportType(it) }
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
    }

    @Test
    fun `start brings up the engine on 15353 and installs the redirect`() {
        startRunning()
        verify { engine.startStandalone(15353L) }
        assertTrue(shell.commands.containsAll(IptablesManager.buildIpv4Commands(uid, true, emptyList())))
        assertTrue(RootProxyService.startTimestamp > 0)
    }

    @Test
    fun `whitelisted apps are exempted by uid and unknown packages skipped`() {
        shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName = "com.bank"
            applicationInfo = ApplicationInfo().apply { packageName = "com.bank"; uid = 10444 }
        })
        whitelist = setOf("com.bank", "not.installed")
        startRunning()
        assertTrue(shell.commands.containsAll(IptablesManager.buildIpv4Commands(uid, true, listOf(10444))))
    }

    @Test
    fun `stop tears the rules down and stops the engine`() {
        startRunning()
        command(RootProxyService.ACTION_STOP)
        awaitTrue(message = "root proxy stopped") { RootProxyService.state.value == VpnState.STOPPED }
        awaitTrue(message = "root proxy stopSelf") {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            shadowOf(controller.get()).isStoppedBySelf
        }
        assertEquals(IptablesManager.teardownCommands(), shell.batches.last())
        verify { engine.stop() }
        assertEquals(0L, RootProxyService.startTimestamp)
    }

    @Test
    fun `restart keeps the uptime`() {
        startRunning()
        val startedAt = RootProxyService.startTimestamp
        command(RootProxyService.ACTION_RESTART)
        assertEquals(VpnState.RESTARTING, RootProxyService.state.value)
        awaitTrue(message = "RUNNING again") { RootProxyService.isRunning }
        assertEquals(startedAt, RootProxyService.startTimestamp)
    }

    @Test
    fun `a startup exception tears the rules down and stops the service`() {
        every { prefs.dnsProtocol } throws IllegalStateException("prefs")
        command(RootProxyService.ACTION_START)
        awaitTrue(message = "stopSelf") { shadowOf(controller.get()).isStoppedBySelf }
        assertEquals(IptablesManager.teardownCommands(), shell.batches.last())
    }

    @Ignore("known bug: stop during STARTING does not cancel the start job, which then ends RUNNING")
    @Test
    fun `stop during STARTING ends STOPPED`() {
        val gate = CompletableDeferred<Unit>()
        coEvery { filterRepo.loadWhitelist() } coAnswers { gate.await() }
        command(RootProxyService.ACTION_START)
        command(RootProxyService.ACTION_STOP)
        gate.complete(Unit)
        runCatching { awaitTrue(timeoutMs = 3_000) { RootProxyService.isRunning } }
        assertEquals(VpnState.STOPPED, RootProxyService.state.value)
    }

    @Ignore("known bug: onTaskRemoved removes the iptables rules but the state stays RUNNING")
    @Test
    fun `task removal does not leave a RUNNING state without rules`() {
        startRunning()
        controller.get().onTaskRemoved(null)
        assertEquals(IptablesManager.teardownCommands(), shell.batches.last())
        assertTrue(RootProxyService.state.value != VpnState.RUNNING)
    }

    @Test
    fun `firewall enabled installs BLOCKADS_FIREWALL rules for blocked apps on active transport`() {
        installApp("com.blocked.wifi", 10308)
        installApp("com.blocked.cell", 10309)
        installApp("com.allowed", 10310)
        setActiveTransport(NetworkCapabilities.TRANSPORT_WIFI)
        firewallEnabled = true
        firewallRules = listOf(
            FirewallRule(packageName = "com.blocked.wifi", blockWifi = true, blockMobileData = false, isEnabled = true),
            FirewallRule(packageName = "com.blocked.cell", blockWifi = false, blockMobileData = true, isEnabled = true),
            FirewallRule(packageName = "com.allowed", blockWifi = true, blockMobileData = true, isEnabled = false),
        )

        startRunning()

        val expectedV4Restore = IptablesManager.buildFirewallRestoreShellCommand(
            "iptables", "iptables-restore", uid, listOf(10308), waitFlag = true
        )!!
        val expectedV6Restore = IptablesManager.buildFirewallRestoreShellCommand(
            "ip6tables", "ip6tables-restore", uid, listOf(10308), waitFlag = true
        )!!
        assertTrue(shell.commands.contains(expectedV4Restore))
        assertTrue(shell.commands.contains(expectedV6Restore))
        assertTrue(shell.commands.none { "--uid-owner 10309" in it || "--uid-owner 10310" in it })
    }

    @Test
    fun `network switch callback updates BLOCKADS_FIREWALL without touching DNS redirect`() {
        installApp("com.blocked.wifi", 10308)
        installApp("com.blocked.cell", 10309)
        setActiveTransport(NetworkCapabilities.TRANSPORT_WIFI)
        firewallEnabled = true
        firewallRules = listOf(
            FirewallRule(packageName = "com.blocked.wifi", blockWifi = true, blockMobileData = false, isEnabled = true),
            FirewallRule(packageName = "com.blocked.cell", blockWifi = false, blockMobileData = true, isEnabled = true),
        )

        startRunning()
        val batchesBeforeSwitch = shell.batchesSnapshot().size

        setActiveTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = cm.activeNetwork!!
        val capabilities = cm.getNetworkCapabilities(activeNetwork)!!
        val callbacks = shadowOf(cm).networkCallbacks
        assertTrue(callbacks.isNotEmpty())
        callbacks.forEach { it.onCapabilitiesChanged(activeNetwork, capabilities) }

        val expectedV4Restore = IptablesManager.buildFirewallRestoreShellCommand(
            "iptables", "iptables-restore", uid, listOf(10309), waitFlag = true
        )!!
        val expectedV6Restore = IptablesManager.buildFirewallRestoreShellCommand(
            "ip6tables", "ip6tables-restore", uid, listOf(10309), waitFlag = true
        )!!
        awaitTrue(message = "cellular firewall sync") {
            val cmds = shell.batchesSnapshot().drop(batchesBeforeSwitch).flatten()
            val restoreIdx = cmds.indexOfLast { it == expectedV6Restore }
            val verifyIdx = cmds.indexOfLast { it.startsWith("iptables -w -t filter -L OUTPUT") }
            restoreIdx >= 0 && verifyIdx > restoreIdx
        }

        val switchBatches = shell.batchesSnapshot().drop(batchesBeforeSwitch)
        val switchCommands = switchBatches.flatten()
        assertTrue(switchBatches.none { it == IptablesManager.firewallTeardownCommands() })
        assertTrue(switchCommands.contains(expectedV4Restore))
        assertTrue(switchCommands.contains(expectedV6Restore))
        assertTrue(switchCommands.none { "BLOCKADS_DNS" in it || "BLOCKADS_DOT" in it || "private_dns_mode" in it })
    }

    @Test
    fun `rapid back-to-back network callbacks coalesce without cancelling in-flight sync or tearing down BLOCKADS_FIREWALL`() {
        installApp("com.blocked.wifi", 10308)
        installApp("com.blocked.cell", 10309)
        setActiveTransport(NetworkCapabilities.TRANSPORT_WIFI)
        firewallEnabled = true
        firewallRules = listOf(
            FirewallRule(packageName = "com.blocked.wifi", blockWifi = true, blockMobileData = false, isEnabled = true),
            FirewallRule(packageName = "com.blocked.cell", blockWifi = false, blockMobileData = true, isEnabled = true),
        )

        startRunning()

        val firstSyncEntered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        every { prefs.firewallEnabled } answers {
            flow {
                firstSyncEntered.complete(Unit)
                gate.await()
                emit(this@RootProxyServiceShellTest.firewallEnabled)
            }
        }

        val batchesAfterStart = shell.batchesSnapshot().size
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = cm.activeNetwork!!
        val capabilities = cm.getNetworkCapabilities(activeNetwork)!!
        val callbacks = shadowOf(cm).networkCallbacks
        assertTrue(callbacks.isNotEmpty())

        callbacks.forEach { it.onAvailable(activeNetwork) }
        awaitTrue(message = "first network sync suspended") { firstSyncEntered.isCompleted }

        setActiveTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        val cellCapabilities = cm.getNetworkCapabilities(activeNetwork)!!
        callbacks.forEach {
            it.onCapabilitiesChanged(activeNetwork, cellCapabilities)
            it.onLost(activeNetwork)
        }
        gate.complete(Unit)

        val expectedV4Cell = IptablesManager.buildFirewallRestoreShellCommand(
            "iptables", "iptables-restore", uid, listOf(10309), waitFlag = true
        )!!
        val expectedV6Cell = IptablesManager.buildFirewallRestoreShellCommand(
            "ip6tables", "ip6tables-restore", uid, listOf(10309), waitFlag = true
        )!!
        awaitTrue(message = "coalesced cellular firewall sync") {
            val cmds = shell.batchesSnapshot().drop(batchesAfterStart).flatten()
            cmds.contains(expectedV4Cell) && cmds.contains(expectedV6Cell)
        }

        val switchBatches = shell.batchesSnapshot().drop(batchesAfterStart)
        assertTrue(switchBatches.none { it == IptablesManager.firewallTeardownCommands() })
        coVerify(exactly = 1) { firewallRuleDao.getAllSnapshot() }
    }

    @Test
    fun `stop while network sync is suspended in firewallEnabled does not apply post-stop firewall rules`() {
        installApp("com.blocked.wifi", 10308)
        setActiveTransport(NetworkCapabilities.TRANSPORT_WIFI)
        firewallEnabled = true
        firewallRules = listOf(FirewallRule(packageName = "com.blocked.wifi", isEnabled = true))

        startRunning()

        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        every { prefs.firewallEnabled } answers {
            flow {
                try {
                    entered.complete(Unit)
                    gate.await()
                    emit(this@RootProxyServiceShellTest.firewallEnabled)
                } catch (e: CancellationException) {
                    cancelled.complete(Unit)
                    throw e
                }
            }
        }

        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = cm.activeNetwork!!
        val capabilities = cm.getNetworkCapabilities(activeNetwork)!!
        shadowOf(cm).networkCallbacks.forEach { it.onCapabilitiesChanged(activeNetwork, capabilities) }
        awaitTrue(message = "sync suspended in firewallEnabled") { entered.isCompleted }

        val batchesBeforeStop = shell.batchesSnapshot().size
        command(RootProxyService.ACTION_STOP)
        gate.complete(Unit)

        awaitTrue(message = "suspended sync cancelled") { cancelled.isCompleted }
        awaitTrue(message = "root proxy stopped") { RootProxyService.state.value == VpnState.STOPPED }
        val postStopBatches = shell.batchesSnapshot().drop(batchesBeforeStop)
        assertEquals(IptablesManager.teardownCommands(), shell.batchesSnapshot().last())
        assertTrue(
            postStopBatches.flatten().none {
                "BLOCKADS_FIREWALL" in it && ("iptables-restore" in it || "ip6tables-restore" in it)
            }
        )
    }

    @Test
    fun `stop unregisters network callback and tears down BLOCKADS_FIREWALL`() {
        installApp("com.blocked.wifi", 10308)
        setActiveTransport(NetworkCapabilities.TRANSPORT_WIFI)
        firewallEnabled = true
        firewallRules = listOf(FirewallRule(packageName = "com.blocked.wifi", isEnabled = true))

        startRunning()
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        assertTrue(shadowOf(cm).networkCallbacks.isNotEmpty())

        command(RootProxyService.ACTION_STOP)

        assertTrue(shadowOf(cm).networkCallbacks.isEmpty())
        awaitTrue(message = "root proxy stopped") { RootProxyService.state.value == VpnState.STOPPED }
        awaitTrue(message = "teardown batch executed") {
            shell.batchesSnapshot().lastOrNull() == IptablesManager.teardownCommands()
        }
        val lastBatch = shell.batchesSnapshot().last()
        assertTrue(lastBatch.contains("iptables -w -t filter -X BLOCKADS_FIREWALL 2>/dev/null"))
        assertTrue(lastBatch.contains("ip6tables -w -t filter -X BLOCKADS_FIREWALL 2>/dev/null"))
    }

    @Test
    fun `start applies preferredIPType and blockDohBypass to engine`() {
        every { prefs.preferredIPType } returns flowOf(AppPreferences.PREFERRED_IP_IPV4)
        coEvery { prefs.getBlockDohBypassSnapshot() } returns true

        startRunning()

        verify { engine.setPreferredIPType(AppPreferences.PREFERRED_IP_IPV4) }
        verify { engine.setDoHBlocklistFromFd(any(), any(), any()) }
    }

    @Test
    fun `start configures PLAIN system DNS when dnsProviderId is system`() {
        every { prefs.dnsProviderId } returns flowOf("system")
        every { prefs.dnsProtocol } returns flowOf(DnsProtocol.DOH)
        every { prefs.dohUrl } returns flowOf("https://cloudflare-dns.com/dns-query")

        startRunning()

        verify { engine.setDNS("PLAIN", any(), any(), "https://cloudflare-dns.com/dns-query") }
    }

    @Test
    fun `start with httpsFiltering uses selectedBrowsers and skips QUIC reject when filterHttp3 is false`() {
        installApp("com.custom.browser", 10420)
        every { prefs.httpsFilteringEnabled } returns flowOf(true)
        coEvery { prefs.getFilterHttp3Snapshot() } returns false
        coEvery { prefs.getSelectedBrowsersOrNullSnapshot() } returns setOf("com.custom.browser")

        startRunning()

        verify { engine.setMitmAllowedUIDs("10420") }
        verify { engine.setFilterHttp3(false) }
        assertTrue(
            shell.commands.any {
                it.contains("BLOCKADS_HTTP") && it.contains("--uid-owner 10420") && it.contains("--dport 443 -j REDIRECT")
            }
        )
        assertTrue(
            shell.commands.none {
                it.contains("-A BLOCKADS_HTTP_FILTER") ||
                    (it.contains("--uid-owner 10420") && it.contains("-p udp --dport 443 -j REJECT"))
            }
        )
    }

    @Test
    fun `live watchers update blockDohBypass and preferredIPType while running`() {
        val dohFlow = MutableStateFlow(false)
        val ipFlow = MutableStateFlow(AppPreferences.PREFERRED_IP_AUTO)
        every { prefs.blockDohBypass } returns dohFlow
        every { prefs.preferredIPType } returns ipFlow
        coEvery { prefs.getBlockDohBypassSnapshot() } returns false

        startRunning()
        awaitTrue(message = "live watchers subscribed") {
            dohFlow.subscriptionCount.value > 0 && ipFlow.subscriptionCount.value > 0
        }

        dohFlow.value = true
        ipFlow.value = AppPreferences.PREFERRED_IP_IPV4

        awaitTrue(message = "live engine updates applied") {
            runCatching {
                verify { engine.setDoHBlocklistFromFd(any(), any(), any()) }
                verify { engine.setPreferredIPType(AppPreferences.PREFERRED_IP_IPV4) }
                true
            }.getOrDefault(false)
        }
    }

    @Test
    fun `start launches transparent TCP and UDP proxies, STUN block, and Tailscale routes`() {
        coEvery { prefs.getBlockWebRtcLeakSnapshot() } returns true
        coEvery { prefs.tailscale.isEnabledSnapshot() } returns true
        coEvery { prefs.tailscale.getStateJsonSnapshot() } returns """{"node_key":"k","machine_key":"m"}"""
        coEvery { prefs.tailscale.getControlUrlSnapshot() } returns "https://controlplane.tailscale.com"
        coEvery { prefs.tailscale.getAuthKeySnapshot() } returns ""
        every { engine.isTailscaleActive } returns true
        every { engine.tailscaleRoutesJSON } returns
            """{"ipv4":["100.64.0.0/10","172.26.0.0/20"],"ipv6":[],"exitNodeActive":false}"""

        startRunning()

        verify { engine.startTransparentProxy(IptablesTunnelRules.LOCAL_TUNNEL_TCP_PORT.toLong()) }
        verify { engine.startStandaloneUDPProxy(IptablesTunnelRules.LOCAL_TUNNEL_UDP_LOOPBACK_PORT.toLong()) }
        verify { engine.setBlockWebRTC(true) }
        assertTrue(shell.commands.any { it.contains("BLOCKADS_STUN") && it.contains("--dport 3478 -j REJECT") })
        assertTrue(
            shell.commands.any {
                it.contains("BLOCKADS_TUNNEL_NAT") &&
                    it.contains("-d 172.26.0.0/20 -j REDIRECT --to-ports 15358")
            }
        )
    }
}
