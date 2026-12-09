package app.pwhs.blockads.protonvpn.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ProtonHumanVerificationDetails(
    @SerialName("HumanVerificationToken") val humanVerificationToken: String = "",
    @SerialName("HumanVerificationMethods") val humanVerificationMethods: List<String> = emptyList(),
    @SerialName("WebUrl") val webUrl: String? = null,
)

data class ProtonHumanVerificationChallenge(
    val startToken: String,
    val methods: List<String>,
    val webUrl: String? = null,
    val unauthSession: ProtonSession? = null,
)

@Serializable
data class ProtonApiError(
    @SerialName("Code") val code: Int = 0,
    @SerialName("Error") val error: String = "",
    @SerialName("Details") val details: ProtonHumanVerificationDetails? = null,
)

@Serializable
data class ProtonUnauthSessionResponse(
    @SerialName("Code") val code: Int = 0,
    @SerialName("Error") val error: String? = null,
    @SerialName("UID") val uid: String = "",
    @SerialName("AccessToken") val accessToken: String = "",
    @SerialName("RefreshToken") val refreshToken: String = "",
)

@Serializable
data class ProtonAuthInfoRequest(
    @SerialName("Username") val username: String,
)

@Serializable
data class ProtonAuthInfoResponse(
    @SerialName("Code") val code: Int = 0,
    @SerialName("Error") val error: String? = null,
    @SerialName("Details") val details: ProtonHumanVerificationDetails? = null,
    @SerialName("Modulus") val modulus: String = "",
    @SerialName("ServerEphemeral") val serverEphemeral: String = "",
    @SerialName("Version") val version: Int = 4,
    @SerialName("Salt") val salt: String = "",
    @SerialName("SRPSession") val srpSession: String = "",
)

@Serializable
data class ProtonAuthRequest(
    @SerialName("Username") val username: String,
    @SerialName("ClientEphemeral") val clientEphemeral: String,
    @SerialName("ClientProof") val clientProof: String,
    @SerialName("SRPSession") val srpSession: String,
)

@Serializable
data class ProtonTwoFactorInfo(
    @SerialName("Enabled") val enabled: Int = 0,
)

@Serializable
data class ProtonAuthResponse(
    @SerialName("Code") val code: Int = 0,
    @SerialName("Error") val error: String? = null,
    @SerialName("Details") val details: ProtonHumanVerificationDetails? = null,
    @SerialName("UID") val uid: String = "",
    @SerialName("AccessToken") val accessToken: String = "",
    @SerialName("RefreshToken") val refreshToken: String = "",
    @SerialName("ServerProof") val serverProof: String = "",
    @SerialName("2FA") val twoFactor: ProtonTwoFactorInfo? = null,
) {
    val requiresTotp: Boolean
        get() = ((twoFactor?.enabled ?: 0) and 1) != 0
}

@Serializable
data class ProtonTwoFactorRequest(
    @SerialName("TwoFactorCode") val twoFactorCode: String,
)

@Serializable
data class ProtonRefreshRequest(
    @SerialName("UID") val uid: String,
    @SerialName("RefreshToken") val refreshToken: String,
    @SerialName("ResponseType") val responseType: String = "token",
    @SerialName("GrantType") val grantType: String = "refresh_token",
    @SerialName("RedirectURI") val redirectUri: String = "https://protonvpn.com",
)

@Serializable
data class ProtonRefreshResponse(
    @SerialName("Code") val code: Int = 0,
    @SerialName("Error") val error: String? = null,
    @SerialName("UID") val uid: String = "",
    @SerialName("AccessToken") val accessToken: String = "",
    @SerialName("RefreshToken") val refreshToken: String = "",
)

@Serializable
data class ProtonVpnInfoResponse(
    @SerialName("Code") val code: Int = 0,
    @SerialName("Error") val error: String? = null,
    @SerialName("VPN") val vpn: ProtonVpnAccount? = null,
)

@Serializable
data class ProtonVpnAccount(
    @SerialName("PlanName") val planName: String? = null,
    @SerialName("PlanTitle") val planTitle: String? = null,
    @SerialName("MaxTier") val maxTier: Int? = null,
    @SerialName("MaxConnect") val maxConnect: Int = 1,
) {
    val resolvedMaxTier: Int
        get() = maxTier ?: if (maxConnect > 1) 2 else 0

    val resolvedPlanTitle: String
        get() = planTitle?.takeIf { it.isNotBlank() }
            ?: planName?.takeIf { it.isNotBlank() }
            ?: if (resolvedMaxTier >= 2) "Proton VPN Plus" else "Proton VPN Free"
}

@Serializable
data class ProtonLogicalsResponse(
    @SerialName("Code") val code: Int = 0,
    @SerialName("Error") val error: String? = null,
    @SerialName("LogicalServers") val logicalServers: List<ProtonLogicalServer> = emptyList(),
)

@Serializable
data class ProtonLogicalServer(
    @SerialName("ID") val id: String = "",
    @SerialName("Name") val name: String = "",
    @SerialName("EntryCountry") val entryCountry: String = "",
    @SerialName("ExitCountry") val exitCountry: String = "",
    @SerialName("City") val city: String? = null,
    @SerialName("Tier") val tier: Int = 0,
    @SerialName("Features") val features: Int = 0,
    @SerialName("Load") val load: Int = 0,
    @SerialName("Score") val score: Double = 0.0,
    // /vpn/v2/logicals omits Status on logical servers; default to 1 (online).
    @SerialName("Status") val status: Int = 1,
    @SerialName("Servers") val servers: List<ProtonPhysicalServer> = emptyList(),
) {
    val isOnline: Boolean
        get() = status == 1 && firstAvailablePhysical() != null

    fun firstAvailablePhysical(): ProtonPhysicalServer? =
        servers.firstOrNull {
            it.status == 1 && !it.x25519PublicKey.isNullOrBlank() && it.wireGuardEntryIp != null
        }
}

@Serializable
data class ProtonPhysicalServer(
    @SerialName("ID") val id: String? = null,
    @SerialName("EntryIP") val entryIp: String? = null,
    @SerialName("ExitIP") val exitIp: String? = null,
    @SerialName("Domain") val domain: String? = null,
    @SerialName("Status") val status: Int = 1,
    @SerialName("X25519PublicKey") val x25519PublicKey: String? = null,
    @SerialName("EntryPerProtocol") val entryPerProtocol: Map<String, ProtonProtocolEntry>? = null,
) {
    val wireGuardEntryIp: String?
        get() {
            val protoIp = entryPerProtocol?.get("WireGuardUDP")?.ipv4
            return protoIp?.takeIf { it.isNotBlank() } ?: entryIp?.takeIf { it.isNotBlank() }
        }

    val wireGuardPort: Int
        get() = entryPerProtocol?.get("WireGuardUDP")?.ports?.firstOrNull() ?: 51820
}

@Serializable
data class ProtonProtocolEntry(
    @SerialName("IPv4") val ipv4: String? = null,
    @SerialName("Ports") val ports: List<Int>? = null,
)

@Serializable
data class ProtonCertificateRequest(
    @SerialName("ClientPublicKey") val clientPublicKey: String,
    @SerialName("ClientPublicKeyMode") val clientPublicKeyMode: String = "EC",
    @SerialName("DeviceName") val deviceName: String = "BlockAds Android",
    @SerialName("Mode") val mode: String = "persistent",
    @SerialName("Features") val features: List<String> = emptyList(),
)

@Serializable
data class ProtonCertificateResponse(
    @SerialName("Code") val code: Int = 0,
    @SerialName("Error") val error: String? = null,
    @SerialName("Certificate") val certificate: String = "",
    @SerialName("ExpirationTime") val expirationTime: Long = 0L,
    @SerialName("RefreshTime") val refreshTime: Long = 0L,
    @SerialName("ClientKeyFingerprint") val clientKeyFingerprint: String = "",
)

@Serializable
data class ProtonSession(
    val username: String,
    val uid: String,
    val accessToken: String,
    val refreshToken: String,
    val planTitle: String = "Proton VPN Free",
    val maxTier: Int = 0,
    val x25519PrivateKey: String = "",
    val certExpiresAtEpochSec: Long = 0L,
    val lastRefreshedAtEpochSec: Long = 0L,
)
