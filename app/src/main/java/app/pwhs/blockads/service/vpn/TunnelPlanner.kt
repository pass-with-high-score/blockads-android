package app.pwhs.blockads.service.vpn

import android.os.Build
import app.pwhs.blockads.BuildConfig
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.WireGuardConfig
import app.pwhs.blockads.utils.SubnetDecomposer
import timber.log.Timber

/** Pure computation of the tunnel shape; endpoint DNS resolution is injected so tests stay offline. */
object TunnelPlanner {

    private val APP_NAME = if (BuildConfig.IS_STORE) "ZephyrNG" else "BlockAds"
    private val SESSION_DIRECT = APP_NAME
    private val SESSION_WIREGUARD = "$APP_NAME WireGuard"
    private const val MTU_DIRECT = 1350
    private const val MTU_WIREGUARD = 1280
    private val LAN_EXCLUDES = listOf(
        Cidr("10.0.0.0", 8),
        Cidr("172.16.0.0", 12),
        Cidr("192.168.0.0", 16),
        Cidr("169.254.0.0", 16),
    )

    fun plan(
        input: TunnelPlanInput,
        resolveEndpoints: (WireGuardConfig) -> WireGuardConfig = { it },
    ): TunnelPlan {
        val isWireGuardMode = input.routingMode == AppPreferences.ROUTING_MODE_WIREGUARD
        var resolvedWgConfigJson = ""
        val wgConfig: WireGuardConfig? = if (isWireGuardMode) {
            input.wgConfigJson?.let {
                try {
                    val resolved = resolveEndpoints(WireGuardConfig.fromJson(it))
                    resolvedWgConfigJson = resolved.toJson()
                    resolved
                } catch (e: Exception) {
                    Timber.e(e, "Failed to parse WireGuard config, falling back to direct")
                    null
                }
            }
        } else null

        val base = if (wgConfig != null) wireGuardPlan(wgConfig, input) else directPlan(input)
        return base.copy(
            disallowedApps = listOf(input.ownPackage) + input.whitelistedApps,
            // Fail closed: the Android Auto style bypass is a filtering hole, so it
            // only opens when the user opts in explicitly.
            allowBypass = input.allowAppBypass,
            resolvedWgConfigJson = resolvedWgConfigJson,
            fellBackToDirect = isWireGuardMode && wgConfig == null,
        )
    }

    private fun wireGuardPlan(config: WireGuardConfig, input: TunnelPlanInput): TunnelPlan {
        val addresses = config.interfaceConfig.address.map { addr ->
            val parts = addr.split("/")
            val ip = parts[0]
            val prefix = parts.getOrNull(1)?.toIntOrNull()
            Cidr(ip, prefix ?: if (ip.contains(":")) 128 else 32)
        } + Cidr("100.64.100.2", 32)

        val excludes = if (input.excludeLan && input.sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            LAN_EXCLUDES.map { TunnelRoute(it, excluded = true) }
        } else emptyList()
        val routes = ipv4Routes(input.excludeLan) +
            TunnelRoute(Cidr("::", 0)) +
            excludes +
            TunnelRoute(Cidr("100.64.100.1", 32))

        return TunnelPlan(
            session = SESSION_WIREGUARD,
            mtu = MTU_WIREGUARD,
            addresses = addresses,
            routes = routes,
            dnsServers = listOf("100.64.100.1"),
            disallowedApps = emptyList(),
            allowBypass = false,
            resolvedWgConfigJson = "",
            isWireGuard = true,
            fellBackToDirect = false,
        )
    }

    private fun directPlan(input: TunnelPlanInput): TunnelPlan {
        // The family preference only suppresses answers; it never takes a family out
        // of the tunnel while the device can actually use it.
        val allowIpv6 = input.preferredIpType == AppPreferences.PREFERRED_IP_IPV6 || input.hasIpv6Provider
        val allowIpv4 = input.preferredIpType != AppPreferences.PREFERRED_IP_IPV6
        return TunnelPlan(
            session = SESSION_DIRECT,
            mtu = MTU_DIRECT,
            addresses = buildList {
                add(Cidr("100.64.100.2", 32))
                if (allowIpv6) add(Cidr("fd00::2", 128))
            },
            routes = buildList {
                add(TunnelRoute(Cidr("100.64.100.1", 32)))
                if (allowIpv6) add(TunnelRoute(Cidr("fd00::1", 128)))
                if (allowIpv4) addAll(ipv4Routes(input.excludeLan))
                if (allowIpv6) addAll(ipv6Routes(input.excludeLan, input.sdkInt))
            },
            dnsServers = buildList {
                add("100.64.100.1")
                if (allowIpv6) add("fd00::1")
            },
            disallowedApps = emptyList(),
            allowBypass = input.allowAppBypass,
            resolvedWgConfigJson = "",
            isWireGuard = false,
            fellBackToDirect = false,
        )
    }

    private fun ipv6Routes(excludeLan: Boolean, sdkInt: Int): List<TunnelRoute> =
        if (excludeLan && sdkInt < Build.VERSION_CODES.TIRAMISU) {
            // Below API 33 there is no excludeRoute, so the IPv6 LAN stays inside.
            listOf(TunnelRoute(Cidr("2000::", 3)))
        } else {
            listOf(TunnelRoute(Cidr("::", 0)))
        }

    private fun ipv4Routes(excludeLan: Boolean): List<TunnelRoute> =
        if (excludeLan) {
            SubnetDecomposer.lanBypassRoutes.map { TunnelRoute(Cidr(it.ipString, it.prefix)) }
        } else {
            listOf(TunnelRoute(Cidr("0.0.0.0", 0)))
        }
}
