package app.pwhs.blockads.service.vpn

import android.app.Application
import android.net.LinkProperties
import androidx.test.core.app.ApplicationProvider
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.DnsProtocol
import app.pwhs.blockads.service.GoTunnelAdapter
import app.pwhs.blockads.service.TrustedNetworkManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
class UpstreamDnsResolverTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val prefs: AppPreferences = mockk(relaxed = true)
    private val adapter: GoTunnelAdapter = mockk(relaxed = true)
    private lateinit var resolver: UpstreamDnsResolver

    @Before
    fun setUp() {
        mockkObject(TrustedNetworkManager)
        every { prefs.dnsProviderId } returns flowOf("cloudflare")
        every { prefs.dnsProtocol } returns flowOf(DnsProtocol.DOH)
        every { prefs.upstreamDns } returns flowOf("1.1.1.1")
        every { prefs.fallbackDns } returns flowOf("9.9.9.9")
        every { prefs.dohUrl } returns flowOf("https://cloudflare-dns.com/dns-query")
        every { prefs.odohRelayUrl } returns flowOf("")
        coEvery { prefs.getUseSystemDnsOnTrustedEnabledSnapshot() } returns false
        coEvery { prefs.getTrustedSsidsSnapshot() } returns emptySet()
        every { TrustedNetworkManager.currentWifiInfo(any()) } returns null
        resolver = UpstreamDnsResolver(app, prefs)
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `resolveSystemDnsPair filters synthetic VPN DNS and prefers IPv4 primary`() {
        assertEquals(
            "192.168.1.1" to "2001:4860:4860::8888",
            resolver.resolveSystemDnsPair(
                listOf("100.64.100.1", "fd00::1", "2001:4860:4860::8888", "192.168.1.1"),
                "9.9.9.9",
            ),
        )
        assertEquals(
            "8.8.8.8" to "9.9.9.9",
            resolver.resolveSystemDnsPair(listOf("100.64.100.1", "fd00::1"), "9.9.9.9"),
        )
    }

    @Test
    fun `resolveAndConfigureDns uses configured DoH when not system or trusted`() = runTest {
        resolver.resolveAndConfigureDns(adapter)
        verify {
            adapter.configureDns(
                protocol = "DOH",
                primary = "1.1.1.1",
                fallback = "9.9.9.9",
                dohUrl = "https://cloudflare-dns.com/dns-query",
                odohRelayUrl = "",
            )
        }
    }

    @Test
    fun `resolveAndConfigureDns switches to PLAIN system DNS when provider is system`() = runTest {
        every { prefs.dnsProviderId } returns flowOf("system")
        resolver.resolveAndConfigureDns(adapter)
        verify {
            adapter.configureDns(
                protocol = "PLAIN",
                primary = any(),
                fallback = any(),
                dohUrl = "https://cloudflare-dns.com/dns-query",
                odohRelayUrl = "",
            )
        }
    }

    @Test
    fun `handleLinkPropertiesChanged switches to system DNS on trusted Wi-Fi and restores when leaving`() = runTest {
        coEvery { prefs.getUseSystemDnsOnTrustedEnabledSnapshot() } returns true
        coEvery { prefs.getTrustedSsidsSnapshot() } returns setOf("HomeWiFi")
        every { TrustedNetworkManager.currentWifiInfo(any()) } returns ("HomeWiFi" to "aa:bb:cc:dd:ee:ff")
        every { TrustedNetworkManager.isTrusted(any(), any(), any()) } returns true

        val lp = LinkProperties().apply {
            setDnsServers(
                listOf(
                    InetAddress.getByName("192.168.1.53"),
                    InetAddress.getByName("100.64.100.1"),
                )
            )
        }
        resolver.handleLinkPropertiesChanged(adapter, lp)
        verify {
            adapter.configureDns(
                protocol = "PLAIN",
                primary = "192.168.1.53",
                fallback = "9.9.9.9",
                dohUrl = "https://cloudflare-dns.com/dns-query",
                odohRelayUrl = "",
            )
        }

        every { TrustedNetworkManager.currentWifiInfo(any()) } returns ("CafeWiFi" to "11:22:33:44:55:66")
        every { TrustedNetworkManager.isTrusted(any(), any(), any()) } returns false
        resolver.handleLinkPropertiesChanged(adapter, null)
        verify {
            adapter.configureDns(
                protocol = "DOH",
                primary = "1.1.1.1",
                fallback = "9.9.9.9",
                dohUrl = "https://cloudflare-dns.com/dns-query",
                odohRelayUrl = "",
            )
        }
    }
}
