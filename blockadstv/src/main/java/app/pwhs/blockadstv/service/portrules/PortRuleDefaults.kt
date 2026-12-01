package app.pwhs.blockadstv.service.portrules

import app.pwhs.blockadstv.data.entities.PortAction
import app.pwhs.blockadstv.data.entities.PortDirection
import app.pwhs.blockadstv.data.entities.PortProtocol

enum class FirewallPlatform(val id: String, val label: String) {
    ANDROID("android", "Android"),
    FIRE_OS("fire_os", "Fire OS"),
    WINDOWS("windows", "Windows"),
    LINUX("linux", "Linux"),
    DEBIAN("debian", "Debian"),
    MACOS("macos", "macOS"),
    IOS("ios", "iOS");

    companion object {
        fun fromId(id: String): FirewallPlatform = entries.firstOrNull { it.id == id } ?: ANDROID
    }
}

data class PresetPortRule(
    val direction: PortDirection,
    val protocol: PortProtocol,
    val portStart: Int,
    val portEnd: Int = portStart,
    val action: PortAction,
    val note: String
)

/**
 * Pre-built allow/deny rules for the ports everyday services use. The Android
 * build seeds the Android/Fire OS set; the other sets ship so the same catalog
 * governs traffic forwarded from a desktop or iOS client through the proxy.
 */
object PortRuleDefaults {

    const val PRESET_CORE = "preset_core"
    const val PRESET_TRUSTED_APP = "preset_trusted_app"

    /** Packages that must reach the network unhindered or the device misbehaves. */
    val TRUSTED_APPS = listOf(
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.android.vending",
        "com.android.systemui",
        "com.android.phone",
        "com.android.settings",
        "com.android.bluetooth",
        "com.google.android.permissioncontroller",
        "com.google.android.apps.nexuslauncher",
        "com.google.android.tvlauncher",
        "com.google.android.tv",
        "org.torproject.android",
        "pan.alexander.tordnscrypt.stable"
    )

    private val CORE = listOf(
        // Everyday encrypted web + name resolution.
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 80, 80, PortAction.ALLOW, "HTTP"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 443, 443, PortAction.ALLOW, "HTTPS"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.UDP, 443, 443, PortAction.ALLOW, "HTTP/3 (QUIC)"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.UDP, 53, 53, PortAction.ALLOW, "DNS"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 53, 53, PortAction.ALLOW, "DNS over TCP"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 853, 853, PortAction.ALLOW, "DNS over TLS"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.UDP, 123, 123, PortAction.ALLOW, "NTP"),
        // Mail clients (IMAPS, SMTPS, submission, POP3S).
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 465, 465, PortAction.ALLOW, "SMTPS"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 587, 587, PortAction.ALLOW, "SMTP submission"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 993, 993, PortAction.ALLOW, "IMAPS"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 995, 995, PortAction.ALLOW, "POP3S"),
        // Calls and screen sharing.
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.UDP, 3478, 3479, PortAction.ALLOW, "STUN/TURN"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.UDP, 5349, 5349, PortAction.ALLOW, "TURN over TLS"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.UDP, 19302, 19309, PortAction.ALLOW, "WebRTC media"),
        // VPN transports.
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 1194, 1194, PortAction.ALLOW, "OpenVPN TCP"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.UDP, 1194, 1194, PortAction.ALLOW, "OpenVPN UDP"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.UDP, 51820, 51820, PortAction.ALLOW, "WireGuard"),
        // Legacy or lateral-movement surfaces stay closed by default.
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 23, 23, PortAction.BLOCK, "Telnet"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 25, 25, PortAction.BLOCK, "SMTP relay"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 69, 69, PortAction.BLOCK, "TFTP"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.UDP, 69, 69, PortAction.BLOCK, "TFTP"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 135, 135, PortAction.BLOCK, "MS RPC"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 137, 139, PortAction.BLOCK, "NetBIOS"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 445, 445, PortAction.BLOCK, "SMB"),
        PresetPortRule(PortDirection.OUTBOUND, PortProtocol.UDP, 161, 161, PortAction.BLOCK, "SNMP"),
        // Nothing should connect into the device on these ports.
        PresetPortRule(PortDirection.INBOUND, PortProtocol.TCP, 22, 22, PortAction.BLOCK, "SSH"),
        PresetPortRule(PortDirection.INBOUND, PortProtocol.TCP, 23, 23, PortAction.BLOCK, "Telnet"),
        PresetPortRule(PortDirection.INBOUND, PortProtocol.TCP, 135, 135, PortAction.BLOCK, "MS RPC"),
        PresetPortRule(PortDirection.INBOUND, PortProtocol.TCP, 137, 139, PortAction.BLOCK, "NetBIOS"),
        PresetPortRule(PortDirection.INBOUND, PortProtocol.UDP, 137, 139, PortAction.BLOCK, "NetBIOS"),
        PresetPortRule(PortDirection.INBOUND, PortProtocol.TCP, 445, 445, PortAction.BLOCK, "SMB"),
        PresetPortRule(PortDirection.INBOUND, PortProtocol.UDP, 161, 161, PortAction.BLOCK, "SNMP"),
        PresetPortRule(PortDirection.INBOUND, PortProtocol.TCP, 3389, 3389, PortAction.BLOCK, "RDP"),
        PresetPortRule(PortDirection.INBOUND, PortProtocol.TCP, 5900, 5900, PortAction.BLOCK, "VNC"),
        PresetPortRule(PortDirection.INBOUND, PortProtocol.TCP, 5985, 5986, PortAction.BLOCK, "WinRM")
    )

    private val PLATFORM_EXTRAS = mapOf(
        FirewallPlatform.ANDROID to listOf(
            PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 5228, 5230, PortAction.ALLOW, "Google push (FCM)"),
            PresetPortRule(PortDirection.OUTBOUND, PortProtocol.UDP, 1900, 1900, PortAction.ALLOW, "SSDP / Cast discovery")
        ),
        FirewallPlatform.FIRE_OS to listOf(
            PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 5228, 5230, PortAction.ALLOW, "Amazon + Google push"),
            PresetPortRule(PortDirection.OUTBOUND, PortProtocol.UDP, 1900, 1900, PortAction.ALLOW, "SSDP / Cast discovery")
        ),
        FirewallPlatform.WINDOWS to listOf(
            PresetPortRule(PortDirection.OUTBOUND, PortProtocol.UDP, 1900, 1900, PortAction.ALLOW, "SSDP"),
            PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 2869, 2869, PortAction.ALLOW, "UPnP"),
            PresetPortRule(PortDirection.OUTBOUND, PortProtocol.UDP, 5353, 5353, PortAction.ALLOW, "mDNS")
        ),
        FirewallPlatform.LINUX to listOf(
            PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 22, 22, PortAction.ALLOW, "SSH client")
        ),
        FirewallPlatform.DEBIAN to listOf(
            PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 22, 22, PortAction.ALLOW, "SSH client"),
            PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 80, 80, PortAction.ALLOW, "APT over HTTP")
        ),
        FirewallPlatform.MACOS to listOf(
            PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 5223, 5223, PortAction.ALLOW, "Apple push (APNs)"),
            PresetPortRule(PortDirection.OUTBOUND, PortProtocol.UDP, 5353, 5353, PortAction.ALLOW, "Bonjour / mDNS")
        ),
        FirewallPlatform.IOS to listOf(
            PresetPortRule(PortDirection.OUTBOUND, PortProtocol.TCP, 5223, 5223, PortAction.ALLOW, "Apple push (APNs)"),
            PresetPortRule(PortDirection.OUTBOUND, PortProtocol.UDP, 5353, 5353, PortAction.ALLOW, "Bonjour / mDNS")
        )
    )

    fun presets(platform: FirewallPlatform): List<PresetPortRule> =
        CORE + PLATFORM_EXTRAS.getValue(platform)

    fun platformFor(sdkLabel: String): FirewallPlatform =
        if (sdkLabel.contains("fire", ignoreCase = true)) FirewallPlatform.FIRE_OS else FirewallPlatform.ANDROID
}
