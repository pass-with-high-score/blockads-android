package app.pwhs.blockads.ui.data

import androidx.navigation3.runtime.NavKey
import app.pwhs.blockads.ui.logs.data.LogFilterStatus
import kotlinx.serialization.Serializable

@Serializable
data object SplashKey : NavKey

@Serializable
data object OnboardingKey : NavKey

@Serializable
data object HomeAppKey : NavKey

@Serializable
data object HomeKey : NavKey

@Serializable
data object FilterKey : NavKey

@Serializable
data object FireWallKey : NavKey

@Serializable
data object DnsProviderKey : NavKey

@Serializable
data object SettingsKey : NavKey

@Serializable
data object StatisticsKey : NavKey

@Serializable
data class LogsKey(
    val filterStatus: LogFilterStatus = LogFilterStatus.ALL,
    val searchQuery: String = ""
) : NavKey

@Serializable
data class FilterDetailKey(val filterId: Long) : NavKey

@Serializable
data object FilterOverlapKey : NavKey

@Serializable
data object AboutKey : NavKey

@Serializable
data object AppManagementKey : NavKey

@Serializable
data object TrustedNetworksKey : NavKey

@Serializable
data object AppearanceThemeKey : NavKey

@Serializable
data object AppearanceNavigationKey : NavKey

@Serializable
data object AppearanceLanguageKey : NavKey

@Serializable
data object DomainRulesKey : NavKey

@Serializable
data object WireGuardImportKey : NavKey

@Serializable
data object ProxyVpnKey : NavKey

@Serializable
data object ProtonVpnKey : NavKey

@Serializable
data class WireGuardEditKey(val profileId: String? = null) : NavKey

@Serializable
data class ProxyEditKey(val profileId: String? = null) : NavKey

@Serializable
data object HttpsFilteringKey : NavKey

@Serializable
data object HttpsDebugLogsKey : NavKey

@Serializable
data object HttpsSettingsKey : NavKey

@Serializable
data object HttpsSkippedDomainsKey : NavKey

@Serializable
data class BrowserKey(val initialUrl: String = "https://m.youtube.com") : NavKey

@Serializable
data object ElementRulesKey : NavKey

@Serializable
data object CertInstallationWizardKey : NavKey

@Serializable
data object GeoIpKey : NavKey

@Serializable
data object AiShieldKey : NavKey

@Serializable
data object VpnSettingsKey : NavKey

@Serializable
data object TailscaleKey : NavKey

@Serializable
data object FirewallSettingsKey : NavKey

@Serializable
data object UpdatesKey : NavKey
