package app.pwhs.blockads.ui.settings.component

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ContactSupport
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoDelete
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Rule
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import app.pwhs.blockads.BuildConfig
import app.pwhs.blockads.R
import app.pwhs.blockads.data.datastore.AppPreferences

@Composable
fun rememberSettingsSearchItems(
    autoReconnect: Boolean,
    safeSearchEnabled: Boolean,
    youtubeRestrictedMode: Boolean,
    aiDomainShieldEnabled: Boolean,
    dnsResponseType: String,
    upstreamDNS: String,
    routingMode: String,
    excludeLan: Boolean,
    autoUpdateEnabled: Boolean,
    autoUpdateWifiOnly: Boolean,
    filterBuildMode: String,
    logRetentionDays: Int,
    dailySummaryEnabled: Boolean,
    milestoneNotificationsEnabled: Boolean,
    homeTipsEnabled: Boolean,
    crashReportingEnabled: Boolean,
    hideFromRecents: Boolean,
    diagnosticLoggingEnabled: Boolean,
    onSetAutoReconnect: (Boolean) -> Unit,
    onSetSafeSearchEnabled: (Boolean) -> Unit,
    onSetYoutubeRestrictedMode: (Boolean) -> Unit,
    onNavigateToAiShield: () -> Unit,
    onShowDnsResponseTypeDialog: () -> Unit,
    onNavigateToDNSProvider: () -> Unit,
    onSetRoutingMode: (Boolean) -> Unit,
    onNavigateToHttpsFiltering: () -> Unit,
    onNavigateToWireGuardImport: () -> Unit,
    onNavigateToTailscale: () -> Unit,
    onNavigateToAppManagement: () -> Unit,
    onNavigateToFirewall: () -> Unit,
    onNavigateToTrustedNetworks: () -> Unit,
    onSetExcludeLan: (Boolean) -> Unit,
    onNavigateToFilterSetup: () -> Unit,
    onNavigateToDomainRules: () -> Unit,
    onSetAutoUpdateEnabled: (Boolean) -> Unit,
    onSetAutoUpdateWifiOnly: (Boolean) -> Unit,
    onOpenFrequency: () -> Unit,
    onOpenNotification: () -> Unit,
    onOpenBuildMode: () -> Unit,
    onNavigateToGeoIp: () -> Unit,
    onNavigateToTheme: () -> Unit,
    onNavigateToNavigation: () -> Unit,
    onNavigateToLanguage: () -> Unit,
    onOpenWidgetsSheet: () -> Unit,
    onSetDailySummaryEnabled: (Boolean) -> Unit,
    onSetMilestoneNotificationsEnabled: (Boolean) -> Unit,
    onSetHomeTipsEnabled: (Boolean) -> Unit,
    onSetHideFromRecents: (Boolean) -> Unit,
    onSetCrashReportingEnabled: (Boolean) -> Unit,
    onSetDiagnosticLoggingEnabled: (Boolean) -> Unit,
    onExportLogs: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onOpenLogRetention: () -> Unit,
    onClearLogs: () -> Unit,
    onResetSettings: () -> Unit,
    onOpenSupportSheet: () -> Unit,
    onNavigateToUpdates: () -> Unit,
    onNavigateToAbout: () -> Unit,
    onOpenDonate: () -> Unit,
): List<SettingsSearchItem> {
    val secProtection = stringResource(R.string.settings_category_protection)
    val secAdvanced = stringResource(R.string.settings_category_advanced)
    val secApps = stringResource(R.string.settings_category_apps)
    val secFilters = stringResource(R.string.settings_category_filters)
    val secInterface = stringResource(R.string.settings_category_interface)
    val secNotifs = stringResource(R.string.settings_category_notifications)
    val secPrivacy = stringResource(R.string.settings_privacy_diagnostics_title)
    val secData = stringResource(R.string.settings_category_data)
    val secInfo = stringResource(R.string.settings_category_info)

    val dnsRespLabel = when (dnsResponseType) {
        AppPreferences.DNS_RESPONSE_NXDOMAIN -> stringResource(R.string.dns_response_nxdomain)
        AppPreferences.DNS_RESPONSE_REFUSED -> stringResource(R.string.dns_response_refused)
        else -> stringResource(R.string.dns_response_custom_ip)
    }
    val retentionLabel = when (logRetentionDays) {
        1 -> stringResource(R.string.log_retention_1d)
        3 -> stringResource(R.string.log_retention_3d)
        7 -> stringResource(R.string.log_retention_7d)
        else -> stringResource(R.string.log_retention_off)
    }
    val buildModeLabel = if (filterBuildMode == AppPreferences.BUILD_MODE_LOCAL) {
        stringResource(R.string.filter_build_mode_local)
    } else {
        stringResource(R.string.filter_build_mode_server)
    }
    val filterTitle = if (BuildConfig.IS_STORE) {
        stringResource(R.string.settings_category_filters)
    } else {
        stringResource(R.string.filter_setup_title)
    }

    return listOf(
        // Protection
        SettingsSearchItem(
            id = "dns_provider", sectionTitle = secProtection,
            title = stringResource(R.string.dns_provider_title),
            description = upstreamDNS,
            keywords = "dns doh dot doq odoh server resolver custom adguard cloudflare nextdns",
            icon = Icons.Default.Dns, iconTint = Color(0xFF2563EB), onClick = onNavigateToDNSProvider,
        ),
        SettingsSearchItem(
            id = "dns_response", sectionTitle = secProtection,
            title = stringResource(R.string.settings_dns_response_type),
            description = dnsRespLabel,
            keywords = "dns nxdomain refused ip response block mode",
            icon = Icons.Default.Tune, iconTint = Color(0xFFEA580C), onClick = onShowDnsResponseTypeDialog,
        ),
        SettingsSearchItem(
            id = "auto_reconnect", sectionTitle = secProtection,
            title = stringResource(R.string.settings_auto_reconnect),
            description = stringResource(R.string.settings_auto_reconnect_desc),
            keywords = "reconnect vpn boot restart watchdog",
            icon = Icons.Default.Refresh, iconTint = Color(0xFF2563EB),
            toggleChecked = autoReconnect, onToggle = onSetAutoReconnect,
        ),
        SettingsSearchItem(
            id = "safe_search", sectionTitle = secProtection,
            title = stringResource(R.string.settings_safe_search),
            description = stringResource(R.string.settings_safe_search_desc),
            keywords = "safe search google bing adult family filter",
            icon = Icons.Default.Shield, iconTint = Color(0xFF059669),
            toggleChecked = safeSearchEnabled, onToggle = onSetSafeSearchEnabled,
        ),
        SettingsSearchItem(
            id = "youtube_restricted", sectionTitle = secProtection,
            title = stringResource(R.string.settings_youtube_restricted),
            description = stringResource(R.string.settings_youtube_restricted_desc),
            keywords = "youtube restricted kids family",
            icon = Icons.Default.Security, iconTint = Color(0xFFE11D48),
            toggleChecked = youtubeRestrictedMode, onToggle = onSetYoutubeRestrictedMode,
        ),
        SettingsSearchItem(
            id = "ai_shield", sectionTitle = secProtection,
            title = stringResource(R.string.settings_ai_domain_shield),
            description = stringResource(R.string.settings_ai_domain_shield_desc),
            keywords = "ai ml domain shield model ${if (aiDomainShieldEnabled) "on" else "off"}",
            icon = Icons.Rounded.AutoAwesome, iconTint = Color(0xFF7C3AED), onClick = onNavigateToAiShield,
        ),
        // Advanced
        SettingsSearchItem(
            id = "https_filtering", sectionTitle = secAdvanced,
            title = stringResource(R.string.https_filtering_title) + " (BETA)",
            description = stringResource(R.string.https_filtering_settings_desc),
            keywords = "https mitm ssl certificate ca cosmetic scriptlet youtube ads",
            icon = Icons.Default.Lock, iconTint = Color(0xFF7C3AED), onClick = onNavigateToHttpsFiltering,
        ),
        SettingsSearchItem(
            id = "proxy_vpn", sectionTitle = secAdvanced,
            title = stringResource(R.string.proxy_vpn_title),
            description = stringResource(R.string.proxy_vpn_subtitle),
            keywords = "vpn proxy wireguard awg amneziawg vless vmess trojan shadowsocks hysteria socks5 ssh",
            icon = Icons.Default.VpnKey, iconTint = Color(0xFF7C3AED), onClick = onNavigateToWireGuardImport,
        ),
        SettingsSearchItem(
            id = "tailscale", sectionTitle = secAdvanced,
            title = stringResource(R.string.tailscale_title),
            description = stringResource(R.string.tailscale_subtitle),
            keywords = "tailscale taildrop mesh exit node magicdns",
            icon = Icons.Default.Public, iconTint = Color(0xFF4F46E5), onClick = onNavigateToTailscale,
        ),
        SettingsSearchItem(
            id = "root_proxy", sectionTitle = secAdvanced,
            title = stringResource(R.string.settings_root_proxy),
            description = stringResource(R.string.settings_root_proxy_desc),
            keywords = "root proxy tproxy iptables su magisk kernelsu",
            icon = Icons.Default.Shield, iconTint = Color(0xFF7C3AED),
            toggleChecked = routingMode == AppPreferences.ROUTING_MODE_ROOT, onToggle = onSetRoutingMode,
        ),
        // Applications
        SettingsSearchItem(
            id = "app_management", sectionTitle = secApps,
            title = stringResource(R.string.app_management_title),
            description = stringResource(R.string.app_management_desc),
            keywords = "apps bypass whitelist exclude split tunnel",
            icon = Icons.Default.Apps, iconTint = Color(0xFFEA580C), onClick = onNavigateToAppManagement,
        ),
        SettingsSearchItem(
            id = "firewall", sectionTitle = secApps,
            title = stringResource(R.string.firewall_title),
            description = stringResource(R.string.backup_cat_firewall_desc),
            keywords = "firewall block wifi cellular mobile data network rules",
            icon = Icons.Default.Security, iconTint = Color(0xFFDC2626), onClick = onNavigateToFirewall,
        ),
        SettingsSearchItem(
            id = "trusted_networks", sectionTitle = secApps,
            title = stringResource(R.string.trusted_networks_title),
            description = stringResource(R.string.trusted_networks_settings_desc),
            keywords = "wifi ssid trusted network pause home location",
            icon = Icons.Default.Wifi, iconTint = Color(0xFF059669), onClick = onNavigateToTrustedNetworks,
        ),
        SettingsSearchItem(
            id = "exclude_lan", sectionTitle = secApps,
            title = stringResource(R.string.exclude_lan_title),
            description = stringResource(R.string.exclude_lan_description),
            keywords = "lan local network chromecast printer router bypass",
            icon = Icons.Default.Lan, iconTint = Color(0xFF059669),
            toggleChecked = excludeLan, onToggle = onSetExcludeLan,
        ),
        // Filters
        SettingsSearchItem(
            id = "filter_lists", sectionTitle = secFilters,
            title = filterTitle,
            description = stringResource(R.string.settings_category_filters_desc),
            keywords = "filter list blocklist easylist oisd hagezi adblock hosts",
            icon = Icons.Default.FilterList, iconTint = Color(0xFF7C3AED), onClick = onNavigateToFilterSetup,
        ),
        SettingsSearchItem(
            id = "domain_rules", sectionTitle = secFilters,
            title = stringResource(R.string.domain_rules_title),
            description = stringResource(R.string.domain_rules_import_desc),
            keywords = "domain custom rules allowlist whitelist blocklist regex",
            icon = Icons.Default.Rule, iconTint = Color(0xFF2563EB), onClick = onNavigateToDomainRules,
        ),
        SettingsSearchItem(
            id = "auto_update_enabled", sectionTitle = secFilters,
            title = stringResource(R.string.settings_auto_update_enabled),
            description = stringResource(R.string.settings_auto_update_enabled_desc),
            keywords = "auto update filter sync schedule",
            icon = Icons.Default.Sync, iconTint = Color(0xFF059669),
            toggleChecked = autoUpdateEnabled, onToggle = onSetAutoUpdateEnabled,
        ),
        SettingsSearchItem(
            id = "auto_update_frequency", sectionTitle = secFilters,
            title = stringResource(R.string.settings_auto_update_frequency),
            keywords = "update interval hours frequency schedule",
            icon = Icons.Default.Schedule, iconTint = Color(0xFF059669), onClick = onOpenFrequency,
        ),
        SettingsSearchItem(
            id = "auto_update_wifi", sectionTitle = secFilters,
            title = stringResource(R.string.settings_auto_update_wifi_only),
            description = stringResource(R.string.settings_auto_update_wifi_only_desc),
            keywords = "wifi only metered update",
            icon = Icons.Default.Wifi, iconTint = Color(0xFF059669),
            toggleChecked = autoUpdateWifiOnly, onToggle = onSetAutoUpdateWifiOnly,
        ),
        SettingsSearchItem(
            id = "auto_update_notif", sectionTitle = secFilters,
            title = stringResource(R.string.settings_auto_update_notification),
            keywords = "update notification silent",
            icon = Icons.Default.Notifications, iconTint = Color(0xFF059669), onClick = onOpenNotification,
        ),
        SettingsSearchItem(
            id = "filter_build_mode", sectionTitle = secFilters,
            title = stringResource(R.string.filter_build_mode),
            description = buildModeLabel,
            keywords = "build mode compile server local bloom",
            icon = Icons.Default.Tune, iconTint = Color(0xFFD97706), onClick = onOpenBuildMode,
        ),
        SettingsSearchItem(
            id = "geoip", sectionTitle = secFilters,
            title = stringResource(R.string.settings_geoip_title),
            description = stringResource(R.string.settings_geoip_subtitle),
            keywords = "geoip country database flag mmdb",
            icon = Icons.Default.Public, iconTint = Color(0xFF2563EB), onClick = onNavigateToGeoIp,
        ),
        // Interface
        SettingsSearchItem(
            id = "theme", sectionTitle = secInterface,
            title = stringResource(R.string.settings_theme_and_colors),
            description = stringResource(R.string.settings_theme_and_colors_desc),
            keywords = "theme dark light oled dynamic color accent app icon logo",
            icon = Icons.Default.Palette, iconTint = Color(0xFF8B5CF6), onClick = onNavigateToTheme,
        ),
        SettingsSearchItem(
            id = "navigation", sectionTitle = secInterface,
            title = stringResource(R.string.settings_navigation),
            description = stringResource(R.string.settings_navigation_desc),
            keywords = "navigation bottom bar tabs reorder start tab",
            icon = Icons.Default.Menu, iconTint = Color(0xFF059669), onClick = onNavigateToNavigation,
        ),
        SettingsSearchItem(
            id = "language", sectionTitle = secInterface,
            title = stringResource(R.string.settings_language),
            description = stringResource(R.string.settings_language_desc),
            keywords = "language locale translation",
            icon = Icons.Default.Language, iconTint = Color(0xFF2563EB), onClick = onNavigateToLanguage,
        ),
        SettingsSearchItem(
            id = "widgets", sectionTitle = secInterface,
            title = stringResource(R.string.settings_widgets_title),
            description = stringResource(R.string.settings_widgets_desc),
            keywords = "widget quick tile shortcut home screen pin",
            icon = Icons.Default.Widgets, iconTint = Color(0xFF16A34A), onClick = onOpenWidgetsSheet,
        ),
        // Notifications
        SettingsSearchItem(
            id = "daily_summary", sectionTitle = secNotifs,
            title = stringResource(R.string.settings_daily_summary),
            description = stringResource(R.string.settings_daily_summary_desc),
            keywords = "daily summary notification stats report",
            icon = Icons.Default.Notifications, iconTint = Color(0xFF3B82F6),
            toggleChecked = dailySummaryEnabled, onToggle = onSetDailySummaryEnabled,
        ),
        SettingsSearchItem(
            id = "milestones", sectionTitle = secNotifs,
            title = stringResource(R.string.settings_milestone_notifications),
            description = stringResource(R.string.settings_milestone_notifications_desc),
            keywords = "milestone badge achievement notification",
            icon = Icons.Default.EmojiEvents, iconTint = Color(0xFFF59E0B),
            toggleChecked = milestoneNotificationsEnabled, onToggle = onSetMilestoneNotificationsEnabled,
        ),
        SettingsSearchItem(
            id = "home_tips", sectionTitle = secNotifs,
            title = stringResource(R.string.settings_home_tips),
            description = stringResource(R.string.settings_home_tips_desc),
            keywords = "tips hints home card",
            icon = Icons.Default.Lightbulb, iconTint = Color(0xFF10B981),
            toggleChecked = homeTipsEnabled, onToggle = onSetHomeTipsEnabled,
        ),
        // Privacy & Diagnostics
        SettingsSearchItem(
            id = "hide_recents", sectionTitle = secPrivacy,
            title = stringResource(R.string.settings_hide_from_recents_title),
            description = stringResource(R.string.settings_hide_from_recents_subtitle),
            keywords = "hide recents privacy switcher overview",
            icon = Icons.Default.VisibilityOff, iconTint = Color(0xFF64748B),
            toggleChecked = hideFromRecents, onToggle = onSetHideFromRecents,
        ),
        SettingsSearchItem(
            id = "crash_reporting", sectionTitle = secPrivacy,
            title = stringResource(R.string.settings_crash_reporting_title),
            description = stringResource(R.string.settings_crash_reporting_subtitle),
            keywords = "crash report sentry diagnostics telemetry",
            icon = Icons.Default.BugReport, iconTint = Color(0xFF64748B),
            toggleChecked = crashReportingEnabled, onToggle = onSetCrashReportingEnabled,
        ),
        SettingsSearchItem(
            id = "local_logging", sectionTitle = secPrivacy,
            title = stringResource(R.string.settings_local_logging_title),
            description = stringResource(R.string.settings_local_logging_subtitle),
            keywords = "log file logging debug timber",
            icon = Icons.Default.BugReport, iconTint = Color(0xFF64748B),
            toggleChecked = diagnosticLoggingEnabled, onToggle = onSetDiagnosticLoggingEnabled,
        ),
        SettingsSearchItem(
            id = "export_logs", sectionTitle = secPrivacy,
            title = stringResource(R.string.settings_export_logs_title),
            description = stringResource(R.string.settings_export_logs_subtitle),
            keywords = "export share logcat diagnostics txt",
            icon = Icons.Default.Upload, iconTint = Color(0xFF64748B), onClick = onExportLogs,
        ),
        // Data
        SettingsSearchItem(
            id = "export_backup", sectionTitle = secData,
            title = stringResource(R.string.settings_export),
            keywords = "export backup json save",
            icon = Icons.Default.Upload, iconTint = Color(0xFF64748B), onClick = onExportBackup,
        ),
        SettingsSearchItem(
            id = "import_backup", sectionTitle = secData,
            title = stringResource(R.string.settings_import),
            keywords = "import restore backup json",
            icon = Icons.Default.Download, iconTint = Color(0xFF64748B), onClick = onImportBackup,
        ),
        SettingsSearchItem(
            id = "log_retention", sectionTitle = secData,
            title = stringResource(R.string.log_retention_title),
            description = retentionLabel,
            keywords = "log retention auto delete days storage cleanup",
            icon = Icons.Default.AutoDelete, iconTint = Color(0xFF0EA5E9), onClick = onOpenLogRetention,
        ),
        SettingsSearchItem(
            id = "clear_logs", sectionTitle = secData,
            title = stringResource(R.string.settings_clear_logs),
            keywords = "clear delete logs history",
            icon = Icons.Default.DeleteOutline, iconTint = Color(0xFFE11D48), onClick = onClearLogs,
        ),
        SettingsSearchItem(
            id = "reset_settings", sectionTitle = secData,
            title = stringResource(R.string.settings_reset),
            keywords = "reset factory default restore",
            icon = Icons.Default.RestartAlt, iconTint = Color(0xFFE11D48), onClick = onResetSettings,
        ),
        // Information
        SettingsSearchItem(
            id = "support", sectionTitle = secInfo,
            title = stringResource(R.string.support_sheet_title),
            description = stringResource(R.string.support_entry_desc),
            keywords = "support help feedback bug feature missed ad sentry faq rate",
            icon = Icons.AutoMirrored.Filled.ContactSupport, iconTint = Color(0xFF16A34A),
            onClick = onOpenSupportSheet,
        ),
        SettingsSearchItem(
            id = "updates", sectionTitle = secInfo,
            title = stringResource(R.string.updates_title),
            description = stringResource(R.string.update_check_desc),
            keywords = "update version release beta nightly stable channel",
            icon = Icons.Default.SystemUpdate, iconTint = Color(0xFF0EA5E9), onClick = onNavigateToUpdates,
        ),
        SettingsSearchItem(
            id = "about", sectionTitle = secInfo,
            title = stringResource(R.string.settings_about),
            description = stringResource(R.string.settings_about_desc),
            keywords = "about version license open source github",
            icon = Icons.Default.Info, iconTint = Color(0xFF64748B), onClick = onNavigateToAbout,
        ),
        SettingsSearchItem(
            id = "donate", sectionTitle = secInfo,
            title = stringResource(R.string.settings_sponsor),
            description = stringResource(R.string.settings_sponsor_desc),
            keywords = "donate sponsor coffee support github",
            icon = Icons.Default.Favorite, iconTint = Color(0xFFE11D48), onClick = onOpenDonate,
        ),
    )
}
