package app.pwhs.blockads.utils

import android.net.IpPrefix
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.RouteInfo
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.Inet6Address
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
class NetworkInfoHelperTest {

    private fun linkAddressOf(ip: String): LinkAddress = mockk {
        every { address } returns InetAddress.getByName(ip)
    }

    private fun routeOf(ip: String, isDefault: Boolean): RouteInfo = mockk {
        val prefix = mockk<IpPrefix> {
            every { address } returns InetAddress.getByName(ip)
        }
        every { destination } returns prefix
        every { isDefaultRoute } returns isDefault
    }

    private fun linkProperties(
        addrs: List<String>,
        routes: List<Pair<String, Boolean>>
    ): LinkProperties = mockk {
        every { linkAddresses } returns addrs.map { linkAddressOf(it) }
        every { this@mockk.routes } returns routes.map { (ip, def) -> routeOf(ip, def) }
    }

    @Test
    fun `isGlobalUnicastIpv6 rejects ULA, link-local, loopback, and accepts global`() {
        assertFalse(NetworkInfoHelper.isGlobalUnicastIpv6(InetAddress.getByName("fd00::2") as Inet6Address))
        assertFalse(NetworkInfoHelper.isGlobalUnicastIpv6(InetAddress.getByName("fc12:3456::1") as Inet6Address))
        assertFalse(NetworkInfoHelper.isGlobalUnicastIpv6(InetAddress.getByName("fe80::1") as Inet6Address))
        assertFalse(NetworkInfoHelper.isGlobalUnicastIpv6(InetAddress.getByName("::1") as Inet6Address))
        assertTrue(NetworkInfoHelper.isGlobalUnicastIpv6(InetAddress.getByName("2401:4900:1c2a::1") as Inet6Address))
        assertTrue(NetworkInfoHelper.isGlobalUnicastIpv6(InetAddress.getByName("2001:4860:4860::8888") as Inet6Address))
    }

    @Test
    fun `hasRoutableIpv6 returns false for ULA-only LAN IPv6`() {
        val lp = linkProperties(
            addrs = listOf("192.168.1.10", "fd00:1234::5"),
            routes = listOf("0.0.0.0" to true, "::" to true)
        )
        assertFalse(NetworkInfoHelper.hasRoutableIpv6(lp))
    }

    @Test
    fun `hasRoutableIpv6 returns false when global IPv6 has no default route`() {
        val lp = linkProperties(
            addrs = listOf("192.168.1.10", "2401:4900::1234"),
            routes = listOf("0.0.0.0" to true, "2401:4900::" to false)
        )
        assertFalse(NetworkInfoHelper.hasRoutableIpv6(lp))
    }

    @Test
    fun `hasRoutableIpv6 returns true when global IPv6 and default IPv6 route exist`() {
        val lp = linkProperties(
            addrs = listOf("192.168.1.10", "fe80::1", "2401:4900::1234"),
            routes = listOf("0.0.0.0" to true, "::" to true)
        )
        assertTrue(NetworkInfoHelper.hasRoutableIpv6(lp))
    }
}
