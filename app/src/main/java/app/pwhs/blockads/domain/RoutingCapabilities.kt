package app.pwhs.blockads.domain

import app.pwhs.blockads.data.datastore.AppPreferences

/**
 * Pure capability rules separating CaptureMode (VPN vs Root) from outbound
 * tunnel features (Proxy Node, WireGuard, Tailscale, HTTPS filtering).
 */
object RoutingCapabilities {

    fun isRootCaptureMode(routingMode: String): Boolean =
        routingMode == AppPreferences.ROUTING_MODE_ROOT

    fun isProxyTunnelActive(
        routingMode: String,
        rootOutboundProxyEnabled: Boolean,
    ): Boolean = when (routingMode) {
        AppPreferences.ROUTING_MODE_PROXY_VPN,
        AppPreferences.ROUTING_MODE_WIREGUARD,
        AppPreferences.ROUTING_MODE_SHADOWSOCKS -> true
        AppPreferences.ROUTING_MODE_ROOT -> rootOutboundProxyEnabled
        else -> false
    }

    fun isWireGuardActive(
        routingMode: String,
        activeProxyType: String,
    ): Boolean = when (routingMode) {
        AppPreferences.ROUTING_MODE_WIREGUARD -> true
        AppPreferences.ROUTING_MODE_PROXY_VPN -> activeProxyType == AppPreferences.PROXY_TYPE_WIREGUARD
        else -> false
    }

    fun isHttpsFilteringBlockedByWireGuard(
        routingMode: String,
        activeProxyType: String,
    ): Boolean = isWireGuardActive(routingMode, activeProxyType)

    fun isNonWireGuardProxyProfileActive(
        routingMode: String,
        activeProxyType: String,
    ): Boolean = when (routingMode) {
        AppPreferences.ROUTING_MODE_SHADOWSOCKS -> true
        AppPreferences.ROUTING_MODE_PROXY_VPN -> activeProxyType != AppPreferences.PROXY_TYPE_WIREGUARD
        else -> false
    }
}
