package app.pwhs.blockads.protonvpn.data

import app.pwhs.blockads.protonvpn.ui.ProtonCountryUtils

data class ProtonWireGuardConfigPayload(
    val profileName: String,
    val configText: String,
)

/**
 * Snapshot of active Proton key and online servers passed to `:app` so previously
 * imported Proton WireGuard profiles can be repaired when keys rotate or nodes change IPs.
 */
data class ProtonSyncSnapshot(
    val privateKeyBase64: String,
    val serversByName: Map<String, ProtonServerEndpointInfo>,
    val fastestFreeServer: ProtonServerEndpointInfo?,
)

data class ProtonServerEndpointInfo(
    val serverName: String,
    val countryCode: String,
    val endpoint: String,
    val peerPublicKey: String,
)

/**
 * Formats a Proton VPN logical server and registered X25519 private key
 * into a standard WireGuard `.conf` string compatible with BlockAds.
 */
object ProtonWireGuardConfigBuilder {

    private const val PROTON_WG_CLIENT_ADDRESS = "10.2.0.2/32"
    private const val PROTON_WG_DNS = "10.2.0.1"

    fun defaultProfileName(server: ProtonLogicalServer): String {
        val flag = ProtonCountryUtils.countryCodeToFlag(server.exitCountry)
        val citySuffix = server.city?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        return "$flag Proton ${server.name}$citySuffix"
    }

    fun build(
        privateKeyBase64: String,
        server: ProtonLogicalServer,
        customProfileName: String? = null,
        includeProtonDns: Boolean = false,
    ): ProtonWireGuardConfigPayload? {
        if (privateKeyBase64.isBlank()) return null
        val physical = server.firstAvailablePhysical() ?: return null
        val entryIp = physical.wireGuardEntryIp ?: return null
        val peerPublicKey = physical.x25519PublicKey?.takeIf { it.isNotBlank() } ?: return null
        val port = physical.wireGuardPort

        val profileName = customProfileName?.trim()?.takeIf { it.isNotEmpty() }
            ?: defaultProfileName(server)

        val configText = buildString {
            appendLine("[Interface]")
            appendLine("PrivateKey = $privateKeyBase64")
            appendLine("Address = $PROTON_WG_CLIENT_ADDRESS")
            if (includeProtonDns) {
                appendLine("DNS = $PROTON_WG_DNS")
            }
            appendLine()
            appendLine("[Peer]")
            appendLine("PublicKey = $peerPublicKey")
            appendLine("AllowedIPs = 0.0.0.0/0, ::/0")
            appendLine("Endpoint = $entryIp:$port")
            appendLine("PersistentKeepalive = 25")
        }

        return ProtonWireGuardConfigPayload(
            profileName = profileName,
            configText = configText,
        )
    }

    fun buildSyncSnapshot(
        privateKeyBase64: String,
        servers: List<ProtonLogicalServer>,
    ): ProtonSyncSnapshot {
        val onlineEntries = servers
            .asSequence()
            .filter { it.isOnline }
            .mapNotNull { server ->
                val physical = server.firstAvailablePhysical() ?: return@mapNotNull null
                val ip = physical.wireGuardEntryIp ?: return@mapNotNull null
                val pub = physical.x25519PublicKey?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                server to ProtonServerEndpointInfo(
                    serverName = server.name,
                    countryCode = server.exitCountry,
                    endpoint = "$ip:${physical.wireGuardPort}",
                    peerPublicKey = pub,
                )
            }
            .toList()

        val byName = onlineEntries.associate { (srv, info) -> srv.name.uppercase() to info }
        val fastestFree = onlineEntries
            .filter { (srv, _) -> srv.tier == 0 }
            .minWithOrNull(compareBy<Pair<ProtonLogicalServer, ProtonServerEndpointInfo>> { it.first.load }.thenBy { it.first.score })
            ?.second

        return ProtonSyncSnapshot(
            privateKeyBase64 = privateKeyBase64,
            serversByName = byName,
            fastestFreeServer = fastestFree,
        )
    }
}
