package app.pwhs.blockads.service.vpn

import android.Manifest
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import androidx.test.core.app.ApplicationProvider
import app.pwhs.blockads.data.dao.FirewallRuleDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.DnsProtocol
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.service.GoTunnelAdapter
import app.pwhs.blockads.service.TrustedNetworkManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowWifiInfo
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
class VpnEngineCoordinatorDnsTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        TrustedNetworkManager.resetObservedWifiInfoForTest()
    }

    private fun connectWifi(ssid: String) {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val info = ShadowWifiInfo.newInstance()
        shadowOf(info).setSSID("\"$ssid\"")
        shadowOf(app.getSystemService(Context.WIFI_SERVICE) as WifiManager).setConnectionInfo(info)
    }

    private fun mockContextWithNetworks(
        networks: List<Triple<Network, NetworkCapabilities, LinkProperties>>
    ): Context {
        val cm = mockk<ConnectivityManager>(relaxed = true)
        every { cm.allNetworks } returns networks.map { it.first }.toTypedArray()
        for ((net, caps, lp) in networks) {
            every { cm.getNetworkCapabilities(net) } returns caps
            every { cm.getLinkProperties(net) } returns lp
        }
        every { cm.activeNetwork } returns networks.firstOrNull()?.first
        return mockk(relaxed = true) {
            every { applicationContext } returns app
            every { getSystemService(Context.CONNECTIVITY_SERVICE) } returns cm
            every { checkPermission(any(), any(), any()) } returns android.content.pm.PackageManager.PERMISSION_GRANTED
        }
    }

    private fun caps(transport: Int, isVpn: Boolean = false): NetworkCapabilities = mockk {
        every { hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) } returns !isVpn
        every { hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } returns true
        every { hasTransport(any()) } answers { firstArg<Int>() == transport }
    }

    private fun linkProps(vararg ips: String): LinkProperties = mockk(relaxed = true) {
        every { dnsServers } returns ips.map { InetAddress.getByName(it) }
    }

    @Test
    fun getSystemDnsServers_prioritizesWifiOverCellular() {
        val cellNet = mockk<Network>()
        val wifiNet = mockk<Network>()
        val ctx = mockContextWithNetworks(
            listOf(
                Triple(cellNet, caps(NetworkCapabilities.TRANSPORT_CELLULAR), linkProps("8.8.4.4")),
                Triple(wifiNet, caps(NetworkCapabilities.TRANSPORT_WIFI), linkProps("192.168.1.50")),
            )
        )

        val coordinator = VpnEngineCoordinator(
            context = ctx,
            appPrefs = mockk(relaxed = true),
            filterRepo = mockk<FilterListRepository>(relaxed = true),
            firewallRuleDao = mockk<FirewallRuleDao>(relaxed = true),
        )

        val servers = coordinator.getSystemDnsServers(ctx)
        assertEquals(listOf("192.168.1.50"), servers)
    }

    @Test
    fun handleLinkPropertiesChanged_ignoresEmptyVpnOnlyDnsAndKeepsPihole() = runTest {
        connectWifi("HomeWiFi")
        val wifiNet = mockk<Network>()
        val ctx = mockContextWithNetworks(
            listOf(
                Triple(wifiNet, caps(NetworkCapabilities.TRANSPORT_WIFI), linkProps("100.64.100.1")),
            )
        )
        val prefs = mockk<AppPreferences>(relaxed = true) {
            every { dnsProviderId } returns flowOf("adguard")
            every { fallbackDns } returns flowOf("1.1.1.1")
            every { dohUrl } returns flowOf("https://dns.adguard-dns.com/dns-query")
            every { odohRelayUrl } returns flowOf("")
            coEvery { getUseSystemDnsOnTrustedEnabledSnapshot() } returns true
            coEvery { getTrustedSsidsSnapshot() } returns setOf("HomeWiFi")
        }
        val adapter = mockk<GoTunnelAdapter>(relaxed = true)
        val coordinator = VpnEngineCoordinator(ctx, prefs, mockk(relaxed = true), mockk(relaxed = true))

        coordinator.handleLinkPropertiesChanged(adapter, linkProps("100.64.100.1"))

        verify(exactly = 0) { adapter.configureDns(any(), any(), any(), any(), any()) }
    }

    @Test
    fun handleLinkPropertiesChanged_restoresConfiguredDnsWhenLeavingTrustedWifi() = runTest {
        connectWifi("CoffeeShop")
        val wifiNet = mockk<Network>()
        val ctx = mockContextWithNetworks(
            listOf(
                Triple(wifiNet, caps(NetworkCapabilities.TRANSPORT_WIFI), linkProps("192.168.10.1")),
            )
        )
        val prefs = mockk<AppPreferences>(relaxed = true) {
            every { dnsProviderId } returns flowOf("adguard")
            every { upstreamDns } returns flowOf("94.140.14.14")
            every { fallbackDns } returns flowOf("94.140.15.15")
            every { dnsProtocol } returns flowOf(DnsProtocol.DOH)
            every { dohUrl } returns flowOf("https://dns.adguard-dns.com/dns-query")
            every { odohRelayUrl } returns flowOf("")
            coEvery { getUseSystemDnsOnTrustedEnabledSnapshot() } returns true
            coEvery { getTrustedSsidsSnapshot() } returns setOf("HomeWiFi")
        }
        val adapter = mockk<GoTunnelAdapter>(relaxed = true)
        val coordinator = VpnEngineCoordinator(ctx, prefs, mockk(relaxed = true), mockk(relaxed = true))

        coordinator.handleLinkPropertiesChanged(adapter, linkProps("192.168.10.1"))

        verify(exactly = 1) {
            adapter.configureDns(
                protocol = "DOH",
                primary = "94.140.14.14",
                fallback = "94.140.15.15",
                dohUrl = "https://dns.adguard-dns.com/dns-query",
                odohRelayUrl = ""
            )
        }
    }
}
