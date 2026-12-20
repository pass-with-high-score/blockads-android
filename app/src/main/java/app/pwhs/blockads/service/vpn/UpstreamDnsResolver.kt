package app.pwhs.blockads.service.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.service.GoTunnelAdapter
import app.pwhs.blockads.service.TrustedNetworkManager
import kotlinx.coroutines.flow.first
import timber.log.Timber

class UpstreamDnsResolver(
    private val context: Context,
    private val appPrefs: AppPreferences,
) {
    suspend fun isTrustedNetworkWithSystemDns(): Boolean {
        if (!appPrefs.getUseSystemDnsOnTrustedEnabledSnapshot()) return false
        val wifiInfo = TrustedNetworkManager.currentWifiInfo(context) ?: return false
        val trusted = appPrefs.getTrustedSsidsSnapshot()
        return TrustedNetworkManager.isTrusted(trusted, wifiInfo.first, wifiInfo.second)
    }

    suspend fun resolveAndConfigureDns(
        goTunnelAdapter: GoTunnelAdapter,
        upstreamDns: String? = null,
        fallbackDns: String? = null,
        dnsProtocol: String? = null,
        dohUrl: String? = null,
        odohRelayUrl: String? = null,
        dnsProviderId: String? = null,
    ) {
        val providerId = dnsProviderId ?: appPrefs.dnsProviderId.first()
        val onTrustedWithSystemDns = isTrustedNetworkWithSystemDns()
        val resolvedFallback = fallbackDns ?: appPrefs.fallbackDns.first()
        val resolvedDohUrl = dohUrl ?: appPrefs.dohUrl.first()
        val resolvedOdohRelay = odohRelayUrl ?: appPrefs.odohRelayUrl.first()

        if (providerId == "system" || onTrustedWithSystemDns) {
            val systemDnsList = getSystemDnsServers(context)
            val (primary, fallback) = resolveSystemDnsPair(systemDnsList, resolvedFallback)
            Timber.d("System DNS resolved to primary: $primary, fallback: $fallback (onTrusted=$onTrustedWithSystemDns)")
            goTunnelAdapter.configureDns(
                protocol = "PLAIN",
                primary = primary,
                fallback = fallback,
                dohUrl = resolvedDohUrl,
                odohRelayUrl = resolvedOdohRelay,
            )
        } else {
            val primary = upstreamDns ?: appPrefs.upstreamDns.first()
            val protocol = dnsProtocol ?: appPrefs.dnsProtocol.first().name
            Timber.d("Configured DNS -> $protocol (primary: $primary, fallback: $resolvedFallback)")
            goTunnelAdapter.configureDns(
                protocol = protocol,
                primary = primary,
                fallback = resolvedFallback,
                dohUrl = resolvedDohUrl,
                odohRelayUrl = resolvedOdohRelay,
            )
        }
    }

    suspend fun handleLinkPropertiesChanged(
        goTunnelAdapter: GoTunnelAdapter,
        linkProperties: LinkProperties?,
    ) {
        val providerId = appPrefs.dnsProviderId.first()
        val onTrustedWithSystemDns = isTrustedNetworkWithSystemDns()
        if (providerId == "system" || onTrustedWithSystemDns) {
            val physicalDns = getSystemDnsServers(context)
            val callbackDns = linkProperties?.dnsServers?.mapNotNull { it.hostAddress }
                ?.filter { it.isNotEmpty() && !isInternalVpnDns(it) } ?: emptyList()
            val resolvedDns = physicalDns.ifEmpty { callbackDns }
            if (resolvedDns.isEmpty()) {
                Timber.d("LinkProperties changed with no non-VPN DNS servers; keeping current upstream DNS")
                return
            }
            val configuredFallback = appPrefs.fallbackDns.first()
            val (primary, fallback) = resolveSystemDnsPair(resolvedDns, configuredFallback)
            Timber.d("Network LinkProperties changed, hot-reloading System DNS primary: $primary, fallback: $fallback (onTrusted=$onTrustedWithSystemDns)")
            goTunnelAdapter.configureDns(
                protocol = "PLAIN",
                primary = primary,
                fallback = fallback,
                dohUrl = appPrefs.dohUrl.first(),
                odohRelayUrl = appPrefs.odohRelayUrl.first(),
            )
        } else if (appPrefs.getUseSystemDnsOnTrustedEnabledSnapshot()) {
            // Left a trusted Wi-Fi network; restore the user's configured upstream DNS.
            resolveAndConfigureDns(goTunnelAdapter)
        }
    }

    internal fun isInternalVpnDns(ip: String): Boolean {
        return ip == "100.64.100.1" || ip == "fd00::1" || ip.startsWith("100.64.100.") || ip.startsWith("fd00:")
    }

    internal fun resolveSystemDnsPair(dnsList: List<String>, configuredFallback: String): Pair<String, String> {
        val filtered = dnsList.filter { !isInternalVpnDns(it) }
        if (filtered.isEmpty()) {
            return Pair("8.8.8.8", configuredFallback.ifEmpty { "1.1.1.1" })
        }
        val ipv4List = filtered.filter { !it.contains(":") }
        val ipv6List = filtered.filter { it.contains(":") }

        // Prefer IPv4 as primary for stability when ISP doesn't prefer or support IPv6
        val primary = ipv4List.firstOrNull() ?: filtered.first()
        val fallback = if (primary in ipv4List) {
            ipv4List.getOrNull(1) ?: ipv6List.firstOrNull() ?: configuredFallback.ifEmpty { "1.1.1.1" }
        } else {
            ipv4List.firstOrNull() ?: filtered.getOrNull(1) ?: configuredFallback.ifEmpty { "1.1.1.1" }
        }
        return Pair(primary, fallback)
    }

    @Suppress("DEPRECATION")
    internal fun getSystemDnsServers(context: Context): List<String> {
        val connectivityManager =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return emptyList()

        // Prefer physical networks (Wi-Fi > Ethernet > Cellular) that are NOT VPN so
        // local Wi-Fi DNS (e.g. Pi-hole) always wins when mobile data is also active.
        try {
            val physicalNetworks = connectivityManager.allNetworks
                .mapNotNull { network ->
                    val caps = connectivityManager.getNetworkCapabilities(network) ?: return@mapNotNull null
                    if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) ||
                        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    ) return@mapNotNull null
                    val priority = when {
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 0
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 1
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 2
                        else -> 3
                    }
                    priority to network
                }
                .sortedBy { it.first }

            for ((_, network) in physicalNetworks) {
                val lp = connectivityManager.getLinkProperties(network) ?: continue
                val servers = lp.dnsServers.mapNotNull { it.hostAddress }
                    .filter { it.isNotEmpty() && !isInternalVpnDns(it) }
                if (servers.isNotEmpty()) {
                    return servers
                }
            }
        } catch (e: Exception) {
            Timber.w(e, "Failed to query physical networks for DNS")
        }

        val activeNetwork = connectivityManager.activeNetwork
        if (activeNetwork != null) {
            val lp = connectivityManager.getLinkProperties(activeNetwork)
            val servers = lp?.dnsServers?.mapNotNull { it.hostAddress }
                ?.filter { it.isNotEmpty() && !isInternalVpnDns(it) }
                ?: emptyList()
            if (servers.isNotEmpty()) {
                return servers
            }
        }

        return emptyList()
    }
}
