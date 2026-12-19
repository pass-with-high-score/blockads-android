package app.pwhs.blockads.data.entities

import app.pwhs.blockads.data.datastore.AppPreferences
import kotlinx.serialization.Serializable

@Serializable
enum class BackupCategory {
    RULES_AND_FILTERS,
    DNS,
    SNI_PROXY,
    HTTPS_FILTERING,
    FIREWALL,
    TRUSTED_NETWORKS,
    ROUTING_AND_PROXY,
    APPEARANCE_AND_APP
}

@Serializable
data class SettingsBackup(
    val version: Int = 1,
    val upstreamDns: String = AppPreferences.Companion.DEFAULT_UPSTREAM_DNS,
    val fallbackDns: String = AppPreferences.Companion.DEFAULT_FALLBACK_DNS,
    val autoReconnect: Boolean = true,
    val themeMode: String = AppPreferences.Companion.THEME_SYSTEM,
    val appLanguage: String = AppPreferences.Companion.LANGUAGE_SYSTEM,
    val dnsResponseType: String = AppPreferences.Companion.DNS_RESPONSE_CUSTOM_IP,
    val safeSearchEnabled: Boolean = false,
    val youtubeRestrictedMode: Boolean = false,
    val dailySummaryEnabled: Boolean = true,
    val milestoneNotificationsEnabled: Boolean = false,
    val activeProfileType: String = "",
    val highContrast: Boolean = false,
    val firewallEnabled: Boolean = false,
    val filterLists: List<FilterListBackup> = emptyList(),
    val whitelistDomains: List<String> = emptyList(),
    val blocklistDomains: List<String> = emptyList(),
    val whitelistedApps: List<String> = emptyList(),
    val customRules: List<String> = emptyList(),
    val firewallRules: List<FirewallRuleBackup> = emptyList(),
    val configProfiles: List<ConfigProfileBackup> = emptyList(),
    val includedCategories: List<String> = emptyList(),
    val fullConfig: FullAppConfigBackup? = null
)

@Serializable
data class FullAppConfigBackup(
    val dns: DnsBackupConfig = DnsBackupConfig(),
    val sniProxyRulesJson: String = "",
    val https: HttpsBackupConfig = HttpsBackupConfig(),
    val firewall: FirewallBackupConfig = FirewallBackupConfig(),
    val filters: FilterBackupConfig = FilterBackupConfig(),
    val trustedNetworks: TrustedNetworksBackupConfig = TrustedNetworksBackupConfig(),
    val routing: RoutingBackupConfig = RoutingBackupConfig(),
    val appearance: AppearanceBackupConfig = AppearanceBackupConfig()
)

@Serializable
data class DnsBackupConfig(
    val dnsProviderId: String? = null,
    val upstreamDns: String = AppPreferences.DEFAULT_UPSTREAM_DNS,
    val fallbackDns: String = AppPreferences.DEFAULT_FALLBACK_DNS,
    val dnsProtocol: String = DnsProtocol.PLAIN.name,
    val dohUrl: String = "",
    val odohRelayUrl: String = "",
    val dnsResponseType: String = AppPreferences.DNS_RESPONSE_CUSTOM_IP,
    val splitDnsZones: String = "",
    val blockDohBypass: Boolean = false,
    val blockWebRtcLeak: Boolean = false,
    val preferredIpType: String = AppPreferences.PREFERRED_IP_AUTO
)

@Serializable
data class HttpsBackupConfig(
    val enabled: Boolean = false,
    val filterHttp3: Boolean = true,
    val useBuiltInRules: Boolean = true,
    val selectedBrowsers: List<String>? = null,
    val elementRules: List<ElementRuleBackup> = emptyList()
)

@Serializable
data class ElementRuleBackup(
    val domain: String,
    val cssSelector: String,
    val createdAt: Long = 0L
)

@Serializable
data class FirewallBackupConfig(
    val enabled: Boolean = false,
    val promptEnabled: Boolean = false,
    val blockNewApps: Boolean = false,
    val rules: List<FirewallRuleBackup> = emptyList()
)

@Serializable
data class FilterBackupConfig(
    val autoUpdateEnabled: Boolean = true,
    val autoUpdateFrequency: String = "daily",
    val autoUpdateWifiOnly: Boolean = true,
    val autoUpdateNotification: String = "silent",
    val protectionLevel: String = AppPreferences.PROTECTION_STANDARD,
    val safeSearchEnabled: Boolean = false,
    val youtubeRestrictedMode: Boolean = false,
    val starredFilterUrls: List<String> = emptyList(),
    val geoIpCustomUrl: String = "",
    val geoIpAutoUpdate: Boolean = true,
    val filterBuildMode: String = AppPreferences.BUILD_MODE_ONLINE,
    val customFilterTags: List<String> = emptyList(),
    val customFilterLists: List<FilterListBackup> = emptyList()
)

@Serializable
data class TrustedNetworksBackupConfig(
    val trustedSsids: List<String> = emptyList(),
    val pauseOnTrusted: Boolean = false,
    val useSystemDnsOnTrusted: Boolean = false
)

@Serializable
data class RoutingBackupConfig(
    val routingMode: String = AppPreferences.ROUTING_MODE_DIRECT,
    val excludeLan: Boolean = true,
    val allowAppBypass: Boolean = true,
    val activeProxyType: String = AppPreferences.PROXY_TYPE_WIREGUARD,
    val wgProfilesJson: String = "",
    val wgActiveProfileId: String? = null,
    val proxyProfilesJson: String = "",
    val proxyActiveProfileId: String? = null,
    val proxySubscriptionsJson: String = "",
    val ssProfilesJson: String = "",
    val ssActiveProfileId: String? = null,
    val tailscaleEnabled: Boolean = false,
    val tailscaleControlUrl: String = "",
    val tailscaleExitNodeId: Long = 0L,
    val tailscaleAdvertiseExitNode: Boolean = false,
    val tailscaleAdblockEnabled: Boolean = true,
    val tailscaleAutoMagicDns: Boolean = true,
    val tailscalePinnedPeers: List<Long> = emptyList()
)

@Serializable
data class AppearanceBackupConfig(
    val themeMode: String = AppPreferences.THEME_SYSTEM,
    val appLanguage: String = AppPreferences.LANGUAGE_SYSTEM,
    val accentColor: String = AppPreferences.ACCENT_GREEN,
    val showBottomNavLabels: Boolean = true,
    val bottomNavSecondaryTab: String = AppPreferences.BOTTOM_NAV_TAB_AUTO,
    val bottomNavTabs: String? = null,
    val bottomNavLabelMode: String? = null,
    val bottomNavStartTab: String = "home",
    val navRailPosition: String = AppPreferences.NAV_POSITION_LEFT,
    val floatingCapsuleNav: Boolean = true,
    val liquidGlassPreset: String = AppPreferences.GLASS_PRESET_BALANCED,
    val homeWidgets: String? = null,
    val homeTipsEnabled: Boolean = true,
    val hideFromRecents: Boolean = false,
    val recordDnsLogs: Boolean = true,
    val logRetentionDays: Int = 7,
    val updateChannel: String? = null,
    val autoReconnect: Boolean = true,
    val dailySummaryEnabled: Boolean = true,
    val milestoneNotificationsEnabled: Boolean = false
)

@Serializable
data class ConfigProfileBackup(
    val name: String,
    val content: String,
    val remoteUrl: String? = null,
    val autoUpdate: Boolean = false,
    val isActive: Boolean = false,
    val isBuiltIn: Boolean = false,
    val icon: String? = null
)

@Serializable
data class FilterListBackup(
    val name: String,
    val url: String,
    val isEnabled: Boolean = true
)

@Serializable
data class FirewallRuleBackup(
    val packageName: String,
    val blockWifi: Boolean = true,
    val blockMobileData: Boolean = true,
    val blockRoaming: Boolean = false,
    val blockLan: Boolean = false,
    val scheduleEnabled: Boolean = false,
    val scheduleStartHour: Int = 22,
    val scheduleStartMinute: Int = 0,
    val scheduleEndHour: Int = 6,
    val scheduleEndMinute: Int = 0,
    val scheduleDays: Int = FirewallRule.ALL_DAYS,
    val isEnabled: Boolean = true,
    val scheduleDayOverrides: String = ""
)
