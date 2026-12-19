package app.pwhs.blockads.ui.data

import app.pwhs.blockads.utils.AnalyticsTracker.TrackedScreen

fun resolveTrackedScreen(activeKey: Any?, currentTab: BottomBarScreen): TrackedScreen =
    when (activeKey) {
        is HomeKey -> TrackedScreen.HOME
        is FilterKey, is FilterDetailKey, is FilterOverlapKey -> TrackedScreen.FILTER_SETUP
        is ProxyVpnKey, is ProxyEditKey, is WireGuardEditKey, is WireGuardImportKey, is ProtonVpnKey, is VpnSettingsKey -> TrackedScreen.PROXY_VPN
        is FireWallKey, is FirewallSettingsKey -> TrackedScreen.FIREWALL
        is DomainRulesKey -> TrackedScreen.DOMAIN_RULES
        is LogsKey -> TrackedScreen.LOGS
        is StatisticsKey -> TrackedScreen.STATISTICS
        is DnsProviderKey -> TrackedScreen.DNS_PROVIDER
        is AiShieldKey -> TrackedScreen.AI_SHIELD
        is AppManagementKey -> TrackedScreen.APP_MANAGEMENT
        is HttpsFilteringKey, is HttpsSettingsKey, is HttpsDebugLogsKey, is HttpsSkippedDomainsKey, is CertInstallationWizardKey -> TrackedScreen.HTTPS_FILTERING
        is TailscaleKey -> TrackedScreen.TAILSCALE
        is GeoIpKey -> TrackedScreen.GEO_IP
        is TrustedNetworksKey -> TrackedScreen.TRUSTED_NETWORKS
        is SettingsKey -> TrackedScreen.SETTINGS
        is UpdatesKey -> TrackedScreen.UPDATES
        is AppearanceThemeKey, is AppearanceNavigationKey, is AppearanceLanguageKey -> TrackedScreen.APPEARANCE
        is AboutKey -> TrackedScreen.ABOUT
        is BrowserKey, is ElementRulesKey -> TrackedScreen.BROWSER
        else -> when (currentTab) {
            BottomBarScreen.Home -> TrackedScreen.HOME
            BottomBarScreen.FilterSetup -> TrackedScreen.FILTER_SETUP
            BottomBarScreen.Proxy -> TrackedScreen.PROXY_VPN
            BottomBarScreen.Firewall -> TrackedScreen.FIREWALL
            BottomBarScreen.DomainRule -> TrackedScreen.DOMAIN_RULES
            BottomBarScreen.Logs -> TrackedScreen.LOGS
            BottomBarScreen.Statistics -> TrackedScreen.STATISTICS
            BottomBarScreen.Dns -> TrackedScreen.DNS_PROVIDER
            BottomBarScreen.AiShield -> TrackedScreen.AI_SHIELD
            BottomBarScreen.AppManagement -> TrackedScreen.APP_MANAGEMENT
            BottomBarScreen.HttpsFiltering -> TrackedScreen.HTTPS_FILTERING
            BottomBarScreen.Tailscale -> TrackedScreen.TAILSCALE
            BottomBarScreen.GeoIp -> TrackedScreen.GEO_IP
            BottomBarScreen.TrustedNetworks -> TrackedScreen.TRUSTED_NETWORKS
            BottomBarScreen.Settings -> TrackedScreen.SETTINGS
        }
    }
