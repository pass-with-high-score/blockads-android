package app.pwhs.blockads.utils

import android.content.Context
import app.pwhs.blockads.data.dao.ElementRuleDao
import app.pwhs.blockads.data.dao.FilterListDao
import app.pwhs.blockads.data.dao.FirewallRuleDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.AppearanceBackupConfig
import app.pwhs.blockads.data.entities.BackupCategory
import app.pwhs.blockads.data.entities.DnsBackupConfig
import app.pwhs.blockads.data.entities.DnsProtocol
import app.pwhs.blockads.data.entities.ElementRule
import app.pwhs.blockads.data.entities.ElementRuleBackup
import app.pwhs.blockads.data.entities.FilterBackupConfig
import app.pwhs.blockads.data.entities.FilterList
import app.pwhs.blockads.data.entities.FilterListBackup
import app.pwhs.blockads.data.entities.FirewallBackupConfig
import app.pwhs.blockads.data.entities.FirewallRule
import app.pwhs.blockads.data.entities.FirewallRuleBackup
import app.pwhs.blockads.data.entities.FullAppConfigBackup
import app.pwhs.blockads.data.entities.HttpsBackupConfig
import app.pwhs.blockads.data.entities.RoutingBackupConfig
import app.pwhs.blockads.data.entities.TrustedNetworksBackupConfig
import app.pwhs.blockads.service.IptablesManager
import app.pwhs.blockads.worker.DailySummaryScheduler
import kotlinx.coroutines.flow.firstOrNull
import timber.log.Timber
import java.io.File

internal object SettingsBackupFullConfigHelper {

    suspend fun captureFullConfig(
        appPrefs: AppPreferences,
        filterListDao: FilterListDao,
        firewallRuleDao: FirewallRuleDao,
        elementRuleDao: ElementRuleDao?,
        categories: Set<BackupCategory> = BackupCategory.entries.toSet()
    ): FullAppConfigBackup {
        val dns = if (BackupCategory.DNS in categories) {
            DnsBackupConfig(
                dnsProviderId = appPrefs.dnsProviderId.firstOrNull(),
                upstreamDns = appPrefs.upstreamDns.firstOrNull() ?: AppPreferences.DEFAULT_UPSTREAM_DNS,
                fallbackDns = appPrefs.fallbackDns.firstOrNull() ?: AppPreferences.DEFAULT_FALLBACK_DNS,
                dnsProtocol = (appPrefs.dnsProtocol.firstOrNull() ?: DnsProtocol.PLAIN).name,
                dohUrl = appPrefs.dohUrl.firstOrNull() ?: "",
                odohRelayUrl = appPrefs.odohRelayUrl.firstOrNull() ?: "",
                dnsResponseType = appPrefs.dnsResponseType.firstOrNull() ?: AppPreferences.DNS_RESPONSE_CUSTOM_IP,
                splitDnsZones = appPrefs.splitDnsZones.firstOrNull() ?: "",
                blockDohBypass = appPrefs.blockDohBypass.firstOrNull() ?: false,
                blockWebRtcLeak = appPrefs.blockWebRtcLeak.firstOrNull() ?: false,
                preferredIpType = appPrefs.preferredIPType.firstOrNull() ?: AppPreferences.PREFERRED_IP_AUTO
            )
        } else {
            DnsBackupConfig()
        }

        val https = if (BackupCategory.HTTPS_FILTERING in categories) {
            val elementRules = elementRuleDao?.getAllRules()?.firstOrNull().orEmpty().map {
                ElementRuleBackup(domain = it.domain, cssSelector = it.cssSelector, createdAt = it.createdAt)
            }
            HttpsBackupConfig(
                enabled = appPrefs.httpsFilteringEnabled.firstOrNull() ?: false,
                filterHttp3 = appPrefs.filterHttp3.firstOrNull() ?: true,
                useBuiltInRules = appPrefs.useBuiltInHttpsRules.firstOrNull() ?: true,
                selectedBrowsers = appPrefs.getSelectedBrowsersSnapshot().toList(),
                elementRules = elementRules
            )
        } else {
            HttpsBackupConfig()
        }

        val firewall = if (BackupCategory.FIREWALL in categories) {
            val allFirewallRules = firewallRuleDao.getAllSnapshot().map { r ->
                FirewallRuleBackup(
                    packageName = r.packageName,
                    blockWifi = r.blockWifi,
                    blockMobileData = r.blockMobileData,
                    blockRoaming = r.blockRoaming,
                    blockLan = r.blockLan,
                    scheduleEnabled = r.scheduleEnabled,
                    scheduleStartHour = r.scheduleStartHour,
                    scheduleStartMinute = r.scheduleStartMinute,
                    scheduleEndHour = r.scheduleEndHour,
                    scheduleEndMinute = r.scheduleEndMinute,
                    scheduleDays = r.scheduleDays,
                    isEnabled = r.isEnabled,
                    scheduleDayOverrides = r.scheduleDayOverrides
                )
            }
            FirewallBackupConfig(
                enabled = appPrefs.firewallEnabled.firstOrNull() ?: false,
                promptEnabled = appPrefs.firewallPromptEnabled.firstOrNull() ?: false,
                blockNewApps = appPrefs.firewallBlockNewApps.firstOrNull() ?: false,
                rules = allFirewallRules
            )
        } else {
            FirewallBackupConfig()
        }

        val filters = if (BackupCategory.RULES_AND_FILTERS in categories) {
            val customFilterLists = filterListDao.getAllNonBuiltIn().map {
                FilterListBackup(name = it.name, url = it.url, isEnabled = it.isEnabled)
            }
            FilterBackupConfig(
                autoUpdateEnabled = appPrefs.autoUpdateEnabled.firstOrNull() ?: true,
                autoUpdateFrequency = appPrefs.autoUpdateFrequency.firstOrNull() ?: "daily",
                autoUpdateWifiOnly = appPrefs.autoUpdateWifiOnly.firstOrNull() ?: true,
                autoUpdateNotification = appPrefs.autoUpdateNotification.firstOrNull() ?: "silent",
                protectionLevel = appPrefs.protectionLevel.firstOrNull() ?: AppPreferences.PROTECTION_STANDARD,
                safeSearchEnabled = appPrefs.safeSearchEnabled.firstOrNull() ?: false,
                youtubeRestrictedMode = appPrefs.youtubeRestrictedMode.firstOrNull() ?: false,
                starredFilterUrls = appPrefs.filter.starredFilterUrls.firstOrNull().orEmpty().toList(),
                geoIpCustomUrl = appPrefs.geoIpCustomUrl.firstOrNull() ?: "",
                geoIpAutoUpdate = appPrefs.geoIpAutoUpdate.firstOrNull() ?: true,
                filterBuildMode = appPrefs.filterBuildMode.firstOrNull() ?: AppPreferences.BUILD_MODE_ONLINE,
                customFilterTags = appPrefs.customFilterTags.firstOrNull().orEmpty().toList(),
                customFilterLists = customFilterLists
            )
        } else {
            FilterBackupConfig()
        }

        val trustedNetworks = if (BackupCategory.TRUSTED_NETWORKS in categories) {
            TrustedNetworksBackupConfig(
                trustedSsids = appPrefs.trustedSsids.firstOrNull().orEmpty().toList(),
                pauseOnTrusted = appPrefs.pauseOnTrustedEnabled.firstOrNull() ?: false,
                useSystemDnsOnTrusted = appPrefs.useSystemDnsOnTrustedEnabled.firstOrNull() ?: false
            )
        } else {
            TrustedNetworksBackupConfig()
        }

        val routing = if (BackupCategory.ROUTING_AND_PROXY in categories) {
            RoutingBackupConfig(
                routingMode = appPrefs.routingMode.firstOrNull() ?: AppPreferences.ROUTING_MODE_DIRECT,
                excludeLan = appPrefs.wireguard.excludeLan.firstOrNull() ?: true,
                allowAppBypass = appPrefs.wireguard.allowAppBypass.firstOrNull() ?: true,
                activeProxyType = appPrefs.shadowsocks.activeProxyType.firstOrNull() ?: AppPreferences.PROXY_TYPE_WIREGUARD,
                wgProfilesJson = appPrefs.wireguard.getWgProfilesJsonSnapshot(),
                wgActiveProfileId = appPrefs.wireguard.wgActiveProfileId.firstOrNull(),
                proxyProfilesJson = appPrefs.shadowsocks.getProxyProfilesJsonSnapshot(),
                proxyActiveProfileId = appPrefs.shadowsocks.activeProxyProfileId.firstOrNull(),
                proxySubscriptionsJson = appPrefs.shadowsocks.getSubscriptionsJsonSnapshot(),
                ssProfilesJson = appPrefs.shadowsocks.getLegacySsProfilesJsonSnapshot(),
                ssActiveProfileId = appPrefs.shadowsocks.getLegacySsActiveProfileIdSnapshot(),
                tailscaleEnabled = appPrefs.tailscale.enabled.firstOrNull() ?: false,
                tailscaleControlUrl = appPrefs.tailscale.controlUrl.firstOrNull() ?: "",
                tailscaleExitNodeId = appPrefs.tailscale.exitNodeId.firstOrNull() ?: 0L,
                tailscaleAdvertiseExitNode = appPrefs.tailscale.advertiseExitNode.firstOrNull() ?: false,
                tailscaleAdblockEnabled = appPrefs.tailscale.adblockEnabled.firstOrNull() ?: true,
                tailscaleAutoMagicDns = appPrefs.tailscale.autoMagicDns.firstOrNull() ?: true,
                tailscalePinnedPeers = appPrefs.tailscale.pinnedPeerIds.firstOrNull().orEmpty().toList()
            )
        } else {
            RoutingBackupConfig()
        }

        val appearance = if (BackupCategory.APPEARANCE_AND_APP in categories) {
            AppearanceBackupConfig(
                themeMode = appPrefs.themeMode.firstOrNull() ?: AppPreferences.THEME_SYSTEM,
                appLanguage = appPrefs.appLanguage.firstOrNull() ?: AppPreferences.LANGUAGE_SYSTEM,
                accentColor = appPrefs.accentColor.firstOrNull() ?: AppPreferences.ACCENT_GREEN,
                showBottomNavLabels = appPrefs.showBottomNavLabels.firstOrNull() ?: true,
                bottomNavSecondaryTab = appPrefs.bottomNavSecondaryTab.firstOrNull() ?: AppPreferences.BOTTOM_NAV_TAB_AUTO,
                bottomNavTabs = appPrefs.bottomNavTabs.firstOrNull(),
                bottomNavLabelMode = appPrefs.bottomNavLabelMode.firstOrNull() ?: AppPreferences.NAV_LABEL_MODE_ALWAYS,
                bottomNavStartTab = appPrefs.bottomNavStartTab.firstOrNull() ?: "home",
                navRailPosition = appPrefs.navRailPosition.firstOrNull() ?: AppPreferences.NAV_POSITION_LEFT,
                floatingCapsuleNav = appPrefs.floatingCapsuleNav.firstOrNull() ?: true,
                liquidGlassPreset = appPrefs.liquidGlassPreset.firstOrNull() ?: AppPreferences.GLASS_PRESET_BALANCED,
                homeWidgets = appPrefs.homeWidgets.firstOrNull(),
                homeTipsEnabled = appPrefs.homeTipsEnabled.firstOrNull() ?: true,
                hideFromRecents = appPrefs.hideFromRecents.firstOrNull() ?: false,
                recordDnsLogs = appPrefs.recordDnsLogs.firstOrNull() ?: true,
                logRetentionDays = appPrefs.logRetentionDays.firstOrNull() ?: 7,
                updateChannel = appPrefs.getUpdateChannelSnapshot(),
                autoReconnect = appPrefs.autoReconnect.firstOrNull() ?: true,
                dailySummaryEnabled = appPrefs.dailySummaryEnabled.firstOrNull() ?: true,
                milestoneNotificationsEnabled = appPrefs.milestoneNotificationsEnabled.firstOrNull() ?: false
            )
        } else {
            AppearanceBackupConfig()
        }

        return FullAppConfigBackup(
            dns = dns,
            sniProxyRulesJson = if (BackupCategory.SNI_PROXY in categories) appPrefs.getSniProxyRulesJsonSnapshot() else "",
            https = https,
            firewall = firewall,
            filters = filters,
            trustedNetworks = trustedNetworks,
            routing = routing,
            appearance = appearance
        )
    }

    suspend fun restoreFullConfig(
        config: FullAppConfigBackup,
        context: Context,
        appPrefs: AppPreferences,
        filterListDao: FilterListDao,
        firewallRuleDao: FirewallRuleDao,
        elementRuleDao: ElementRuleDao?,
        categories: Set<BackupCategory> = BackupCategory.entries.toSet(),
        isRootAvailable: () -> Boolean = { IptablesManager.isRootAvailable() },
        isHttpsCaInstalled: () -> Boolean = { checkLocalCaInstalled(context) }
    ) {
        if (BackupCategory.DNS in categories) {
            val dns = config.dns
            appPrefs.setDnsProviderId(dns.dnsProviderId)
            appPrefs.setUpstreamDns(dns.upstreamDns)
            appPrefs.setFallbackDns(dns.fallbackDns)
            runCatching { DnsProtocol.valueOf(dns.dnsProtocol) }.getOrNull()?.let {
                appPrefs.setDnsProtocol(it)
            }
            appPrefs.setDohUrl(dns.dohUrl)
            appPrefs.setOdohRelayUrl(dns.odohRelayUrl)
            appPrefs.setDnsResponseType(dns.dnsResponseType)
            appPrefs.setSplitDnsZones(dns.splitDnsZones)
            appPrefs.setBlockDohBypass(dns.blockDohBypass)
            appPrefs.setBlockWebRtcLeak(dns.blockWebRtcLeak)
            appPrefs.setPreferredIPType(dns.preferredIpType)
        }

        if (BackupCategory.SNI_PROXY in categories && config.sniProxyRulesJson.isNotBlank()) {
            appPrefs.setSniProxyRulesJson(config.sniProxyRulesJson)
        }

        val routing = config.routing
        val effectiveRoutingMode = if (BackupCategory.ROUTING_AND_PROXY in categories) {
            if (routing.routingMode == AppPreferences.ROUTING_MODE_ROOT && !isRootAvailable()) {
                Timber.w("Backup requested ROOT mode but device is not rooted; falling back to DIRECT")
                AppPreferences.ROUTING_MODE_DIRECT
            } else {
                routing.routingMode
            }
        } else {
            appPrefs.routingMode.firstOrNull() ?: AppPreferences.ROUTING_MODE_DIRECT
        }

        if (BackupCategory.HTTPS_FILTERING in categories) {
            val https = config.https
            val isProxyRouting = effectiveRoutingMode == AppPreferences.ROUTING_MODE_PROXY_VPN ||
                effectiveRoutingMode == AppPreferences.ROUTING_MODE_WIREGUARD ||
                effectiveRoutingMode == AppPreferences.ROUTING_MODE_SHADOWSOCKS
            val canEnableHttps = https.enabled && !isProxyRouting && isHttpsCaInstalled()
            if (https.enabled && !canEnableHttps) {
                Timber.w("Backup requested HTTPS filtering but CA cert is missing or proxy VPN conflicts; keeping disabled")
            }
            appPrefs.setHttpsFilteringEnabled(canEnableHttps)
            appPrefs.setFilterHttp3(https.filterHttp3)
            appPrefs.setUseBuiltInHttpsRules(https.useBuiltInRules)
            https.selectedBrowsers?.let { appPrefs.setSelectedBrowsers(it.toSet()) }
            if (elementRuleDao != null && https.elementRules.isNotEmpty()) {
                val existing = elementRuleDao.getAllRules().firstOrNull().orEmpty()
                    .map { it.domain to it.cssSelector }.toSet()
                https.elementRules.forEach { rule ->
                    if ((rule.domain to rule.cssSelector) !in existing) {
                        elementRuleDao.insert(
                            ElementRule(
                                domain = rule.domain,
                                cssSelector = rule.cssSelector,
                                createdAt = rule.createdAt.takeIf { it > 0L } ?: System.currentTimeMillis()
                            )
                        )
                    }
                }
            }
        }

        if (BackupCategory.FIREWALL in categories) {
            val firewall = config.firewall
            appPrefs.setFirewallEnabled(firewall.enabled)
            appPrefs.setFirewallPromptEnabled(firewall.promptEnabled)
            appPrefs.setFirewallBlockNewApps(firewall.blockNewApps)
            firewall.rules.forEach { r ->
                firewallRuleDao.insert(
                    FirewallRule(
                        packageName = r.packageName,
                        blockWifi = r.blockWifi,
                        blockMobileData = r.blockMobileData,
                        blockRoaming = r.blockRoaming,
                        blockLan = r.blockLan,
                        scheduleEnabled = r.scheduleEnabled,
                        scheduleStartHour = r.scheduleStartHour,
                        scheduleStartMinute = r.scheduleStartMinute,
                        scheduleEndHour = r.scheduleEndHour,
                        scheduleEndMinute = r.scheduleEndMinute,
                        scheduleDays = r.scheduleDays,
                        isEnabled = r.isEnabled,
                        scheduleDayOverrides = r.scheduleDayOverrides
                    )
                )
            }
        }

        if (BackupCategory.RULES_AND_FILTERS in categories) {
            val filters = config.filters
            appPrefs.setAutoUpdateEnabled(filters.autoUpdateEnabled)
            appPrefs.setAutoUpdateFrequency(filters.autoUpdateFrequency)
            appPrefs.setAutoUpdateWifiOnly(filters.autoUpdateWifiOnly)
            appPrefs.setAutoUpdateNotification(filters.autoUpdateNotification)
            appPrefs.setProtectionLevel(filters.protectionLevel)
            appPrefs.setSafeSearchEnabled(filters.safeSearchEnabled)
            appPrefs.setYoutubeRestrictedMode(filters.youtubeRestrictedMode)
            appPrefs.filter.setStarredFilterUrls(filters.starredFilterUrls.toSet())
            appPrefs.setGeoIpCustomUrl(filters.geoIpCustomUrl)
            appPrefs.setGeoIpAutoUpdate(filters.geoIpAutoUpdate)
            appPrefs.setFilterBuildMode(filters.filterBuildMode)
            appPrefs.filter.setCustomFilterTags(filters.customFilterTags.toSet())
            val existingFilters = filterListDao.getAllSync().toMutableList()
            filters.customFilterLists.forEach { f ->
                val existing = ProfileUnifiedConfigHelper.findMatchingFilter(existingFilters, f.url, f.name)
                    ?: filterListDao.getByUrl(f.url)
                    ?: filterListDao.getByOriginalUrl(f.url)
                if (existing != null) {
                    if (existing.isEnabled != f.isEnabled) {
                        filterListDao.setEnabled(existing.id, f.isEnabled)
                    }
                } else {
                    val inserted = FilterList(name = f.name, url = f.url, isEnabled = f.isEnabled, isBuiltIn = false)
                    val newId = filterListDao.insert(inserted)
                    existingFilters.add(inserted.copy(id = newId))
                }
            }
        }

        if (BackupCategory.TRUSTED_NETWORKS in categories) {
            val trusted = config.trustedNetworks
            appPrefs.setTrustedSsids(trusted.trustedSsids.toSet())
            appPrefs.setPauseOnTrustedEnabled(trusted.pauseOnTrusted)
            appPrefs.setUseSystemDnsOnTrustedEnabled(trusted.useSystemDnsOnTrusted)
        }

        if (BackupCategory.ROUTING_AND_PROXY in categories) {
            appPrefs.setRoutingMode(effectiveRoutingMode)
            appPrefs.wireguard.setExcludeLan(routing.excludeLan)
            appPrefs.wireguard.setAllowAppBypass(routing.allowAppBypass)
            appPrefs.shadowsocks.setActiveProxyType(routing.activeProxyType)
            if (routing.wgProfilesJson.isNotBlank()) {
                appPrefs.wireguard.setWgProfilesJson(routing.wgProfilesJson)
                routing.wgActiveProfileId?.takeIf { it.isNotBlank() }?.let {
                    appPrefs.wireguard.setActiveWgProfile(it)
                }
            }
            if (routing.proxyProfilesJson.isNotBlank()) {
                appPrefs.shadowsocks.setProxyProfilesJson(routing.proxyProfilesJson)
                routing.proxyActiveProfileId?.takeIf { it.isNotBlank() }?.let {
                    appPrefs.shadowsocks.setActiveProxyProfileId(it)
                }
            }
            if (routing.proxySubscriptionsJson.isNotBlank()) {
                appPrefs.shadowsocks.setSubscriptionsJson(routing.proxySubscriptionsJson)
            }
            if (routing.ssProfilesJson.isNotBlank()) {
                appPrefs.shadowsocks.setLegacySsProfilesJson(routing.ssProfilesJson)
                appPrefs.shadowsocks.setLegacySsActiveProfileId(routing.ssActiveProfileId)
            }
            val hasTailscaleSession = appPrefs.tailscale.getStateJsonSnapshot().isNotBlank()
            val canEnableTailscale = routing.tailscaleEnabled && hasTailscaleSession
            if (routing.tailscaleEnabled && !canEnableTailscale) {
                Timber.w("Backup requested Tailscale enabled but no local Tailscale session exists; keeping disabled")
            }
            appPrefs.tailscale.setEnabled(canEnableTailscale)
            if (routing.tailscaleControlUrl.isNotBlank()) {
                appPrefs.tailscale.setControlUrl(routing.tailscaleControlUrl)
            }
            appPrefs.tailscale.setExitNodeId(routing.tailscaleExitNodeId)
            appPrefs.tailscale.setAdvertiseExitNode(routing.tailscaleAdvertiseExitNode)
            appPrefs.tailscale.setAdblockEnabled(routing.tailscaleAdblockEnabled)
            appPrefs.tailscale.setAutoMagicDns(routing.tailscaleAutoMagicDns)
            appPrefs.tailscale.setPinnedPeerIds(routing.tailscalePinnedPeers.toSet())
        }

        if (BackupCategory.APPEARANCE_AND_APP in categories) {
            val app = config.appearance
            appPrefs.setThemeMode(app.themeMode)
            appPrefs.setAppLanguage(app.appLanguage)
            appPrefs.setAccentColor(app.accentColor)
            val resolvedLabelMode = app.bottomNavLabelMode
                ?: if (app.showBottomNavLabels) AppPreferences.NAV_LABEL_MODE_ALWAYS else AppPreferences.NAV_LABEL_MODE_HIDDEN
            appPrefs.setBottomNavLabelMode(resolvedLabelMode)
            appPrefs.setBottomNavSecondaryTab(app.bottomNavSecondaryTab)
            appPrefs.setBottomNavTabs(app.bottomNavTabs)
            appPrefs.setBottomNavStartTab(app.bottomNavStartTab.ifBlank { "home" })
            appPrefs.setNavRailPosition(app.navRailPosition)
            appPrefs.setFloatingCapsuleNav(app.floatingCapsuleNav)
            appPrefs.setLiquidGlassPreset(app.liquidGlassPreset)
            app.homeWidgets?.let { appPrefs.setHomeWidgets(it) }
            appPrefs.setHomeTipsEnabled(app.homeTipsEnabled)
            appPrefs.setHideFromRecents(app.hideFromRecents)
            appPrefs.setRecordDnsLogs(app.recordDnsLogs)
            appPrefs.setLogRetentionDays(app.logRetentionDays)
            app.updateChannel?.takeIf { it.isNotBlank() }?.let { appPrefs.setUpdateChannel(it) }
            appPrefs.setAutoReconnect(app.autoReconnect)
            appPrefs.setDailySummaryEnabled(app.dailySummaryEnabled)
            if (app.dailySummaryEnabled) {
                DailySummaryScheduler.scheduleDailySummary(context)
            } else {
                DailySummaryScheduler.cancelDailySummary(context)
            }
            appPrefs.setMilestoneNotificationsEnabled(app.milestoneNotificationsEnabled)
        }
    }

    private fun checkLocalCaInstalled(context: Context): Boolean {
        val caFile = File(context.filesDir, "ca.crt")
        if (!caFile.isFile) return false
        val pem = runCatching { caFile.readText(Charsets.UTF_8) }.getOrNull()
        return CaCertHelper.checkCertInTrustStore(pem)
    }
}
