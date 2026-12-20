package app.pwhs.blockads.domain

import app.pwhs.blockads.data.datastore.AppPreferences
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingCapabilitiesTest {

    @Test
    fun `isRootCaptureMode matches only ROOT`() {
        assertTrue(RoutingCapabilities.isRootCaptureMode(AppPreferences.ROUTING_MODE_ROOT))
        assertFalse(RoutingCapabilities.isRootCaptureMode(AppPreferences.ROUTING_MODE_DIRECT))
        assertFalse(RoutingCapabilities.isRootCaptureMode(AppPreferences.ROUTING_MODE_PROXY_VPN))
        assertFalse(RoutingCapabilities.isRootCaptureMode(AppPreferences.ROUTING_MODE_WIREGUARD))
    }

    @Test
    fun `isProxyTunnelActive supports both VPN proxy modes and Root outbound flag`() {
        assertFalse(RoutingCapabilities.isProxyTunnelActive(AppPreferences.ROUTING_MODE_DIRECT, false))
        assertFalse(RoutingCapabilities.isProxyTunnelActive(AppPreferences.ROUTING_MODE_ROOT, false))
        assertTrue(RoutingCapabilities.isProxyTunnelActive(AppPreferences.ROUTING_MODE_ROOT, true))
        assertTrue(RoutingCapabilities.isProxyTunnelActive(AppPreferences.ROUTING_MODE_PROXY_VPN, false))
        assertTrue(RoutingCapabilities.isProxyTunnelActive(AppPreferences.ROUTING_MODE_WIREGUARD, false))
        assertTrue(RoutingCapabilities.isProxyTunnelActive(AppPreferences.ROUTING_MODE_SHADOWSOCKS, false))
    }

    @Test
    fun `HTTPS filtering is blocked only when WireGuard is active`() {
        assertTrue(
            RoutingCapabilities.isHttpsFilteringBlockedByWireGuard(
                AppPreferences.ROUTING_MODE_WIREGUARD,
                AppPreferences.PROXY_TYPE_NODE,
            )
        )
        assertTrue(
            RoutingCapabilities.isHttpsFilteringBlockedByWireGuard(
                AppPreferences.ROUTING_MODE_PROXY_VPN,
                AppPreferences.PROXY_TYPE_WIREGUARD,
            )
        )
        assertFalse(
            RoutingCapabilities.isHttpsFilteringBlockedByWireGuard(
                AppPreferences.ROUTING_MODE_PROXY_VPN,
                AppPreferences.PROXY_TYPE_NODE,
            )
        )
        assertFalse(
            RoutingCapabilities.isHttpsFilteringBlockedByWireGuard(
                AppPreferences.ROUTING_MODE_PROXY_VPN,
                AppPreferences.PROXY_TYPE_SHADOWSOCKS,
            )
        )
        assertFalse(
            RoutingCapabilities.isHttpsFilteringBlockedByWireGuard(
                AppPreferences.ROUTING_MODE_SHADOWSOCKS,
                AppPreferences.PROXY_TYPE_SHADOWSOCKS,
            )
        )
        assertFalse(
            RoutingCapabilities.isHttpsFilteringBlockedByWireGuard(
                AppPreferences.ROUTING_MODE_ROOT,
                AppPreferences.PROXY_TYPE_WIREGUARD,
            )
        )
    }
}
