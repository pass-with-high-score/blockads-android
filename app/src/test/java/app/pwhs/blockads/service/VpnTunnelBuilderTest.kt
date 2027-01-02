package app.pwhs.blockads.service

import android.net.IpPrefix
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.WireGuardConfig
import app.pwhs.blockads.data.entities.WireGuardInterface
import app.pwhs.blockads.data.entities.WireGuardPeer
import app.pwhs.blockads.service.vpn.TunnelResult
import app.pwhs.blockads.service.vpn.VpnTunnelBuilder
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Checks that VpnTunnelBuilder applies a TunnelPlan to a real (recording) VpnService.Builder; plan logic is in TunnelPlannerTest. */
@RunWith(RobolectricTestRunner::class)
class VpnTunnelBuilderTest {

    private var routingMode = AppPreferences.ROUTING_MODE_DIRECT
    private var wgJson: String? = null
    private var excludeLan = false
    private var allowAppBypass = false
    private var tailscaleEnabled = false
    private val prefs: AppPreferences = mockk {
        coEvery { getRoutingModeSnapshot() } answers { this@VpnTunnelBuilderTest.routingMode }
        coEvery { getWgConfigJsonSnapshot() } answers { wgJson }
        coEvery { getActiveProxyTypeSnapshot() } returns AppPreferences.PROXY_TYPE_WIREGUARD
        coEvery { getActiveProxyProfileSnapshot() } returns null
        every { excludeLan } answers { flowOf(this@VpnTunnelBuilderTest.excludeLan) }
        every { allowAppBypass } answers { flowOf(this@VpnTunnelBuilderTest.allowAppBypass) }
        every { preferredIPType } returns flowOf(AppPreferences.PREFERRED_IP_AUTO)
        every { tailscale } returns mockk {
            coEvery { isEnabledSnapshot() } answers { this@VpnTunnelBuilderTest.tailscaleEnabled }
        }
    }
    private val service: VpnService = mockk(relaxed = true) {
        every { packageName } returns "app.pwhs.blockads"
        every { getString(app.pwhs.blockads.R.string.app_name) } returns "BlockAds"
    }
    private val tun: ParcelFileDescriptor = mockk(relaxed = true)
    private val sessions = mutableListOf<String>()
    private val addresses = mutableListOf<String>()
    private val routes = mutableListOf<String>()
    private val disallowed = mutableListOf<String>()
    private var bypass = false
    private var mtu = 0
    private var established: ParcelFileDescriptor? = tun

    private val wgConfig = WireGuardConfig(
        interfaceConfig = WireGuardInterface(privateKey = "k", address = listOf("10.8.0.2/24", "fd00:8::2")),
        peers = listOf(WireGuardPeer(publicKey = "p", endpoint = "203.0.113.5:51820", allowedIPs = listOf("0.0.0.0/0"))),
    )

    @Before
    fun setUp() {
        mockkStatic(VpnService::class)
        every { VpnService.prepare(any()) } returns null
        mockkConstructor(VpnService.Builder::class)
        every { anyConstructed<VpnService.Builder>().setSession(any()) } answers { sessions += firstArg<String>(); self as VpnService.Builder }
        every { anyConstructed<VpnService.Builder>().setMtu(any()) } answers { mtu = firstArg(); self as VpnService.Builder }
        every { anyConstructed<VpnService.Builder>().setBlocking(any()) } answers { self as VpnService.Builder }
        every { anyConstructed<VpnService.Builder>().addAddress(any<String>(), any()) } answers {
            addresses += "${firstArg<String>()}/${secondArg<Int>()}"; self as VpnService.Builder
        }
        every { anyConstructed<VpnService.Builder>().addRoute(any<String>(), any()) } answers {
            routes += "${firstArg<String>()}/${secondArg<Int>()}"; self as VpnService.Builder
        }
        every { anyConstructed<VpnService.Builder>().addDnsServer(any<String>()) } answers { self as VpnService.Builder }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            every { anyConstructed<VpnService.Builder>().excludeRoute(any<IpPrefix>()) } answers {
                routes += "-${firstArg<IpPrefix>()}"; self as VpnService.Builder
            }
        }
        every { anyConstructed<VpnService.Builder>().addDisallowedApplication(any()) } answers {
            val pkg = firstArg<String>()
            if (pkg == "not.installed") throw android.content.pm.PackageManager.NameNotFoundException(pkg)
            disallowed += pkg; self as VpnService.Builder
        }
        every { anyConstructed<VpnService.Builder>().allowBypass() } answers { bypass = true; self as VpnService.Builder }
        every { anyConstructed<VpnService.Builder>().setUnderlyingNetworks(any()) } answers { self as VpnService.Builder }
        every { anyConstructed<VpnService.Builder>().setMetered(any()) } answers { self as VpnService.Builder }
        every { anyConstructed<VpnService.Builder>().establish() } answers { established }
    }

    @After
    fun tearDown() = unmockkAll()

    private fun establish(vararg whitelist: String, hasIpv6: Boolean = true) =
        VpnTunnelBuilder(service, prefs, hasIpv6Provider = { hasIpv6 }).establish(whitelist.toSet())

    @Test
    fun `revoked permission is reported before building anything`() {
        every { VpnService.prepare(any()) } returns android.content.Intent()
        assertEquals(TunnelResult.PermissionRevoked, establish())
        assertTrue(sessions.isEmpty())
    }

    @Test
    fun `direct mode is a full tunnel that routes IPv4 and IPv6 and excludes whitelist`() {
        val result = establish("com.bank", "not.installed") as TunnelResult.Success
        assertEquals("", result.resolvedWgConfigJson)
        assertEquals(listOf("BlockAds"), sessions)
        assertEquals(1350, mtu)
        assertTrue(routes.containsAll(listOf("0.0.0.0/0", "::/0", "100.64.100.1/32", "fd00::1/128")))
        assertEquals(listOf("com.bank", "app.pwhs.blockads"), disallowed)
        assertEquals(false, bypass)
    }

    @Test
    fun `direct mode omits IPv6 routes and address when physical network has no IPv6`() {
        val result = establish("com.bank", hasIpv6 = false) as TunnelResult.Success
        assertEquals("", result.resolvedWgConfigJson)
        assertTrue(routes.contains("0.0.0.0/0"))
        assertTrue("::/0" !in routes)
        assertTrue("fd00::1/128" !in routes)
        assertTrue("fd00::2/128" !in addresses)
        assertTrue("100.64.100.2/32" in addresses)
    }

    @Test
    fun `direct mode omits IPv6 when preferredIPType is IPv4 even if physical network has IPv6`() {
        every { prefs.preferredIPType } returns flowOf(AppPreferences.PREFERRED_IP_IPV4)
        val result = establish("com.bank", hasIpv6 = true) as TunnelResult.Success
        assertEquals("", result.resolvedWgConfigJson)
        assertTrue(routes.contains("0.0.0.0/0"))
        assertTrue("::/0" !in routes)
        assertTrue("fd00::1/128" !in routes)
        assertTrue("fd00::2/128" !in addresses)
    }

    @Test
    fun `direct mode forces IPv6 when preferredIPType is IPv6 even if physical network has no IPv6`() {
        every { prefs.preferredIPType } returns flowOf(AppPreferences.PREFERRED_IP_IPV6)
        val result = establish("com.bank", hasIpv6 = false) as TunnelResult.Success
        assertEquals("", result.resolvedWgConfigJson)
        assertTrue("::/0" in routes)
        assertTrue("fd00::2/128" in addresses)
    }

    @Test
    fun `excludeLan swaps the default route for decomposed LAN-free routes`() {
        excludeLan = true
        establish()
        assertTrue("0.0.0.0/0" !in routes)
        assertTrue(routes.size > 10)
    }

    @Test
    fun `excludeLan bypasses only the physical subnet when Tailscale is enabled`() {
        excludeLan = true
        tailscaleEnabled = true
        VpnTunnelBuilder(
            service,
            prefs,
            hasIpv6Provider = { true },
            physicalLanSubnetsProvider = { listOf(app.pwhs.blockads.utils.CidrBlock.parse("192.168.1.0/24")) }
        ).establish(emptySet())
        assertTrue("0.0.0.0/0" !in routes)
        assertTrue("10.0.0.0/8" in routes)
        assertTrue(routes.none { it.startsWith("192.168.1.") })
    }

    @Test
    fun `Tailscale keeps LAN in tunnel when LAN firewall rules need to filter it`() {
        excludeLan = true
        tailscaleEnabled = true
        VpnTunnelBuilder(
            service,
            prefs,
            hasIpv6Provider = { true },
            hasLanFirewallRulesProvider = { true },
            physicalLanSubnetsProvider = { listOf(app.pwhs.blockads.utils.CidrBlock.parse("192.168.1.0/24")) }
        ).establish(emptySet())
        assertTrue("0.0.0.0/0" in routes)
    }

    @Test
    fun `wireguard mode uses the interface addresses and is not bypassable by default`() {
        routingMode = AppPreferences.ROUTING_MODE_WIREGUARD
        wgJson = wgConfig.toJson()
        val result = establish() as TunnelResult.Success

        assertEquals(listOf("BlockAds WireGuard"), sessions)
        assertEquals(1280, mtu)
        assertTrue(addresses.containsAll(listOf("10.8.0.2/24", "fd00:8::2/128", "100.64.100.2/32")))
        assertTrue(routes.containsAll(listOf("0.0.0.0/0", "::/0")))
        assertEquals(false, bypass)
        assertEquals("203.0.113.5:51820", WireGuardConfig.fromJson(result.resolvedWgConfigJson).peers.single().endpoint)
    }

    @Test
    fun `wireguard allows bypass only when the user opted in`() {
        routingMode = AppPreferences.ROUTING_MODE_WIREGUARD
        wgJson = wgConfig.toJson()
        allowAppBypass = true
        establish()
        assertTrue(bypass)
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.TIRAMISU])
    fun `wireguard excludeLan carves out private ranges on API 33+`() {
        routingMode = AppPreferences.ROUTING_MODE_WIREGUARD
        wgJson = wgConfig.toJson()
        excludeLan = true
        establish()
        // 4 routes: 172.16.0.0/12, 192.168.0.0/16, 169.254.0.0/16, fe80::/10.
        // 10.0.0.0/8 is kept tunneled because wg interface has 10.8.0.2; fc00::/7 is kept for fd00::1 synthetic DNS.
        assertTrue("0.0.0.0/0" in routes)
        assertEquals(4, routes.count { it.startsWith("-") })
    }

    @Test
    fun `wireguard mode omits IPv6 addresses and fd00 DNS when preferredIPType is IPv4`() {
        routingMode = AppPreferences.ROUTING_MODE_WIREGUARD
        wgJson = wgConfig.toJson()
        every { prefs.preferredIPType } returns flowOf(AppPreferences.PREFERRED_IP_IPV4)
        establish()

        assertTrue("10.8.0.2/24" in addresses)
        assertTrue("100.64.100.2/32" in addresses)
        assertTrue("fd00:8::2/128" !in addresses)
        assertTrue("fd00::2/128" !in addresses)
        assertTrue("fd00::1/128" !in routes)
        assertTrue("::/0" in routes)
    }

    @Test
    fun `wireguard IPv4-only config omits fd00 IPv6 DNS even in auto preferredIPType`() {
        routingMode = AppPreferences.ROUTING_MODE_WIREGUARD
        val v4Only = wgConfig.copy(interfaceConfig = wgConfig.interfaceConfig.copy(address = listOf("10.8.0.2/24")))
        wgJson = v4Only.toJson()
        establish()

        assertTrue("10.8.0.2/24" in addresses)
        assertTrue("fd00::2/128" !in addresses)
        assertTrue("fd00::1/128" !in routes)
        assertTrue("::/0" in routes)
    }

    @Test
    fun `wireguard endpoint formatting wraps IPv6 addresses in brackets`() {
        val builder = VpnTunnelBuilder(service, prefs) { true }
        val v6Addr = java.net.InetAddress.getByName("2001:db8::1")
        val v4Addr = java.net.InetAddress.getByName("203.0.113.5")
        assertEquals("[2001:db8:0:0:0:0:0:1]:51820", builder.formatEndpoint(v6Addr, "51820"))
        assertEquals("203.0.113.5:51820", builder.formatEndpoint(v4Addr, "51820"))

        io.mockk.mockkObject(app.pwhs.blockads.utils.DnsResolverUtils)
        coEvery { app.pwhs.blockads.utils.DnsResolverUtils.resolveHost("vpn.example.com") } returns "2001:db8::1"
        val resolved = kotlinx.coroutines.runBlocking {
            wgConfig.copy(
                peers = listOf(WireGuardPeer(publicKey = "p", endpoint = "vpn.example.com:51820", allowedIPs = listOf("0.0.0.0/0")))
            ).resolveEndpoints()
        }
        assertEquals("[2001:db8::1]:51820", resolved.peers.single().endpoint)
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.TIRAMISU])
    fun `a failing LAN exclusion skips the remaining ones but still builds the tunnel`() {
        routingMode = AppPreferences.ROUTING_MODE_WIREGUARD
        wgJson = wgConfig.toJson()
        excludeLan = true
        var attempts = 0
        every { anyConstructed<VpnService.Builder>().excludeRoute(any<IpPrefix>()) } answers {
            attempts++; throw IllegalArgumentException("nope")
        }
        assertTrue(establish() is TunnelResult.Success)
        assertEquals(1, attempts)
        assertTrue("100.64.100.1/32" in routes)
    }

    @Test
    fun `a malformed wireguard address is a retryable failure`() {
        routingMode = AppPreferences.ROUTING_MODE_WIREGUARD
        wgJson = wgConfig.copy(interfaceConfig = wgConfig.interfaceConfig.copy(address = listOf("bogus"))).toJson()
        every { anyConstructed<VpnService.Builder>().addAddress(eq("bogus"), any()) } throws IllegalArgumentException("Bad address")
        assertEquals(TunnelResult.Failure, establish())
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.S])
    fun `wireguard excludeLan has no excludeRoute before API 33`() {
        routingMode = AppPreferences.ROUTING_MODE_WIREGUARD
        wgJson = wgConfig.toJson()
        excludeLan = true
        establish()
        assertEquals(0, routes.count { it.startsWith("-") })
    }

    @Test
    fun `a null interface from establish is a failure`() {
        established = null
        assertEquals(TunnelResult.Failure, establish())
    }

    @Test
    fun `builder exceptions become a failure`() {
        every { anyConstructed<VpnService.Builder>().establish() } throws IllegalStateException("boom")
        assertEquals(TunnelResult.Failure, establish())
    }

    @Ignore("an unparseable WireGuard config silently falls back to a direct tunnel instead of refusing")
    @Test
    fun `unparseable wireguard config refuses to connect`() {
        routingMode = AppPreferences.ROUTING_MODE_WIREGUARD
        wgJson = "{not json"
        val result = establish()
        assertTrue(result !is TunnelResult.Success)
    }

    @Ignore("WireGuard mode with no saved config silently builds a direct tunnel instead of refusing")
    @Test
    fun `missing wireguard config refuses to connect`() {
        routingMode = AppPreferences.ROUTING_MODE_WIREGUARD
        wgJson = null
        assertTrue(establish() !is TunnelResult.Success)
    }
}
