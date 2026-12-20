package app.pwhs.blockads.service

import android.content.Context
import app.pwhs.blockads.data.dao.ConfigDao
import app.pwhs.blockads.data.dao.CustomDnsRuleDao
import app.pwhs.blockads.data.dao.FirewallRuleDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.RuleType
import app.pwhs.blockads.data.geoip.GeoIpManager
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.service.tailscale.TailscaleSessionCoordinator
import app.pwhs.blockads.service.vpn.UpstreamDnsResolver
import app.pwhs.blockads.utils.AiDomainClassifier
import app.pwhs.blockads.utils.LocaleHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import timber.log.Timber

data class RootProxyRuntimeConfig(
    val httpsFiltering: Boolean,
    val filterHttp3: Boolean,
    val blockDohBypass: Boolean,
    val blockWebRtc: Boolean = false,
    val proxyOutboundActive: Boolean = false,
    val tailscaleEnabled: Boolean = false,
    val browserPackages: Set<String>,
    val browserUids: List<Int>,
)

class RootProxyConfigHelper(
    private val context: Context,
    private val appPrefs: AppPreferences,
    private val filterRepo: FilterListRepository,
    private val dnsResolver: UpstreamDnsResolver,
    private val configDao: ConfigDao? = null,
    private val customDnsRuleDao: CustomDnsRuleDao? = null,
    private val firewallRuleDao: FirewallRuleDao? = null,
    private val geoIpManager: GeoIpManager? = null,
) {
    val tailscaleCoordinator = TailscaleSessionCoordinator(context, appPrefs)

    suspend fun configureEngine(goTunnelAdapter: GoTunnelAdapter): RootProxyRuntimeConfig {
        dnsResolver.resolveAndConfigureDns(goTunnelAdapter)

        val safeSearch = appPrefs.safeSearchEnabled.first()
        val youtubeSafe = appPrefs.youtubeRestrictedMode.first()
        val responseType = appPrefs.dnsResponseType.first()
        goTunnelAdapter.configureSafeSearch(safeSearch, youtubeSafe)
        goTunnelAdapter.setBlockResponseType(responseType)

        val splitDnsZones = appPrefs.splitDnsZones.first()
        goTunnelAdapter.setSplitDNSZones(splitDnsZones)

        val preferredIpType = appPrefs.preferredIPType.first()
        goTunnelAdapter.setPreferredIPType(preferredIpType)

        val blockDohBypass = appPrefs.getBlockDohBypassSnapshot()
        goTunnelAdapter.setBlockDohBypass(blockDohBypass)

        val blockWebRtc = appPrefs.getBlockWebRtcLeakSnapshot()
        goTunnelAdapter.setBlockWebRtc(blockWebRtc)

        filterRepo.aiDomainShieldEnabled = runCatching {
            appPrefs.getAiDomainShieldEnabledSnapshot()
        }.getOrDefault(false)
        filterRepo.aiDomainShieldThreshold = runCatching {
            appPrefs.getAiDomainShieldThresholdSnapshot()
        }.getOrDefault(AiDomainClassifier.DEFAULT_THRESHOLD)

        val appLang = appPrefs.appLanguage.first()
        LocaleHelper.syncLocalAssetLanguage(context, appLang)

        val proxyOutboundActive = configureRootOutboundProxy(goTunnelAdapter)

        val tailscaleEnabled = tailscaleCoordinator.configureIfEnabled(
            goTunnelAdapter = goTunnelAdapter,
            startSessionImmediately = true,
        )

        val httpsFiltering = appPrefs.httpsFilteringEnabled.first()
        val filterHttp3 = httpsFiltering && appPrefs.getFilterHttp3Snapshot()
        val browserPackages = if (httpsFiltering) {
            (appPrefs.getSelectedBrowsersOrNullSnapshot() ?: TunnelRuleLoader.loadPresetBrowsers(context)).toSet()
        } else {
            emptySet()
        }
        val browserUids = browserPackages.mapNotNull { pkg ->
            runCatching { context.packageManager.getApplicationInfo(pkg, 0).uid }.getOrNull()
        }.distinct()

        Timber.d(
            "Configured Root Proxy engine: preferredIp=$preferredIpType, blockDoh=$blockDohBypass, " +
                "blockWebRtc=$blockWebRtc, proxyOutbound=$proxyOutboundActive, tailscale=$tailscaleEnabled, " +
                "https=$httpsFiltering, filterHttp3=$filterHttp3, browsers=${browserPackages.size}"
        )

        return RootProxyRuntimeConfig(
            httpsFiltering = httpsFiltering,
            filterHttp3 = filterHttp3,
            blockDohBypass = blockDohBypass,
            blockWebRtc = blockWebRtc,
            proxyOutboundActive = proxyOutboundActive,
            tailscaleEnabled = tailscaleEnabled,
            browserPackages = browserPackages,
            browserUids = browserUids,
        )
    }

    private suspend fun configureRootOutboundProxy(goTunnelAdapter: GoTunnelAdapter): Boolean {
        val enabled = runCatching { appPrefs.getRootOutboundProxyEnabledSnapshot() }.getOrDefault(false)
        val activeType = runCatching { appPrefs.getActiveProxyTypeSnapshot() }.getOrDefault("")
        if (!enabled || activeType == AppPreferences.PROXY_TYPE_WIREGUARD) {
            runCatching { goTunnelAdapter.engine.setProxyNodeConfig("", "") }
            return false
        }
        val activeProxy = runCatching { appPrefs.getActiveProxyProfileSnapshot() }.getOrNull()
        if (activeProxy != null) {
            val proto = activeProxy.protocol.value
            val json = activeProxy.resolveServer().toEngineJson()
            return runCatching {
                goTunnelAdapter.engine.setProxyNodeConfig(proto, json)
                true
            }.onFailure {
                Timber.e(it, "Failed to configure Root outbound proxy node ($proto)")
            }.getOrDefault(false)
        }
        val ssProfile = runCatching { appPrefs.getSsProfileSnapshot() }.getOrNull()
        if (ssProfile != null) {
            return runCatching {
                goTunnelAdapter.engine.setShadowsocksConfig(ssProfile.toJson())
                true
            }.onFailure {
                Timber.e(it, "Failed to configure Root outbound Shadowsocks")
            }.getOrDefault(false)
        }
        return false
    }

    fun buildInitialTunnelSpec(
        goTunnelAdapter: GoTunnelAdapter,
        whitelistUids: List<Int>,
        proxyOutboundActive: Boolean,
    ): TunnelRuleSpec {
        val tsActive = goTunnelAdapter.isTailscaleActive()
        val routes = if (tsActive) parseTailscaleRoutes(goTunnelAdapter.getTailscaleRoutesJson()) else null
        val exitNodeOn = routes?.exitNodeActive == true
        return TunnelRuleSpec(
            uid = context.applicationInfo.uid,
            whitelistUids = whitelistUids,
            ipv4Cidrs = routes?.ipv4.orEmpty(),
            ipv6Cidrs = routes?.ipv6.orEmpty(),
            routeAllPublicTcp = proxyOutboundActive || exitNodeOn,
            routeAllPublicUdp = exitNodeOn,
            enableUdpTproxy = false,
        )
    }

    fun startLiveWatchers(
        scope: CoroutineScope,
        goTunnelAdapter: GoTunnelAdapter,
        whitelistUidsProvider: () -> List<Int> = { emptyList() },
        proxyOutboundActiveProvider: () -> Boolean = { false },
        canUseRootServiceTproxy: Boolean = false,
    ): List<Job> = buildList {
        add(scope.launch {
            filterRepo.domainCountFlow.drop(1).collectLatest { count ->
                Timber.d("Filter count changed to $count in Root Proxy. Updating Go Tries & Cosmetics.")
                goTunnelAdapter.updateTries()
                goTunnelAdapter.updateCosmeticRules()
            }
        })
        add(scope.launch {
            appPrefs.appLanguage.drop(1).collectLatest { lang ->
                LocaleHelper.syncLocalAssetLanguage(context, lang)
            }
        })
        add(scope.launch {
            appPrefs.blockDohBypass.drop(1).collectLatest { enabled ->
                goTunnelAdapter.setBlockDohBypass(enabled)
            }
        })
        add(scope.launch {
            appPrefs.preferredIPType.drop(1).collectLatest { ipType ->
                goTunnelAdapter.setPreferredIPType(ipType)
            }
        })
        add(scope.launch {
            appPrefs.splitDnsZones.drop(1).collectLatest { zones ->
                goTunnelAdapter.setSplitDNSZones(zones)
            }
        })
        add(scope.launch {
            appPrefs.blockWebRtcLeak.drop(1).collectLatest { enabled ->
                goTunnelAdapter.setBlockWebRtc(enabled)
                IptablesTunnelRules.syncStunRules(
                    uid = context.applicationInfo.uid,
                    whitelistUids = whitelistUidsProvider(),
                    blockWebRtc = enabled,
                )
            }
        })
        add(scope.launch {
            combine(
                appPrefs.useSystemDnsOnTrustedEnabled,
                appPrefs.trustedSsids,
                TrustedNetworkManager.wifiInfoFlow,
            ) { enabled, ssids, wifiInfo -> Triple(enabled, ssids, wifiInfo) }
                .distinctUntilChanged()
                .drop(1)
                .collectLatest {
                    dnsResolver.resolveAndConfigureDns(goTunnelAdapter)
                }
        })

        if (configDao != null && customDnsRuleDao != null && firewallRuleDao != null) {
            add(scope.launch {
                combine(
                    configDao.getActiveFlow(),
                    customDnsRuleDao.getAllFlow(),
                    appPrefs.firewallEnabled,
                    firewallRuleDao.getAll(),
                ) { activeConfig, customRules, firewallEnabled, firewallRules ->
                    Triple(activeConfig, customRules, firewallEnabled to firewallRules)
                }.collectLatest { (activeConfig, customRules, firewallPair) ->
                    val (fwEnabled, fwRules) = firewallPair
                    val lanFirewallLines = LanFirewallRuleBuilder.buildRulesetLines(
                        context = context,
                        firewallEnabled = fwEnabled,
                        rules = fwRules,
                    )
                    val userRuleLines = customRules
                        .filter {
                            it.isEnabled &&
                                it.ruleType != RuleType.COMMENT &&
                                it.packageName.isBlank() &&
                                it.rule.contains(',')
                        }
                        .map { it.rule.trim() }
                    val localLines = lanFirewallLines + userRuleLines
                    val merged = buildString {
                        if (localLines.isNotEmpty()) {
                            appendLine("[filter_local]")
                            localLines.forEach { appendLine(it) }
                            appendLine()
                        }
                        val base = activeConfig?.content.orEmpty()
                        if (base.isNotBlank()) {
                            append(base)
                        }
                    }
                    goTunnelAdapter.setRulesetConfig(merged)
                }
            })
        }

        if (geoIpManager != null) {
            add(scope.launch {
                geoIpManager.updateEvents.collectLatest {
                    Timber.i("GeoIP database updated on disk, reloading Go engine (Root Proxy)")
                    goTunnelAdapter.reloadGeoIp()
                }
            })
        }

        if (canUseRootServiceTproxy) {
            tailscaleCoordinator.startMonitor(goTunnelAdapter)
        }
        add(scope.launch(Dispatchers.IO) {
            var lastSpec: TunnelRuleSpec? = null
            var udpRelayRunning = false
            while (isActive) {
                val tsActive = goTunnelAdapter.isTailscaleActive()
                val proxyOn = proxyOutboundActiveProvider()
                val routes = if (tsActive) parseTailscaleRoutes(goTunnelAdapter.getTailscaleRoutesJson()) else null
                val exitNodeOn = routes?.exitNodeActive == true
                val wlUids = whitelistUidsProvider()
                val wantUdpTproxy = tsActive && (
                    routes?.ipv4?.isNotEmpty() == true ||
                        routes?.ipv6?.isNotEmpty() == true ||
                        exitNodeOn
                    )
                val spec = TunnelRuleSpec(
                    uid = context.applicationInfo.uid,
                    whitelistUids = wlUids,
                    ipv4Cidrs = routes?.ipv4.orEmpty(),
                    ipv6Cidrs = routes?.ipv6.orEmpty(),
                    routeAllPublicTcp = proxyOn || exitNodeOn,
                    routeAllPublicUdp = exitNodeOn,
                    enableUdpTproxy = canUseRootServiceTproxy && wantUdpTproxy,
                )
                if (spec != lastSpec) {
                    if (spec.enableUdpTproxy && !udpRelayRunning) {
                        udpRelayRunning = RootTproxyClient.startUdpTunnel(
                            context = context,
                            whitelistUidsCsv = wlUids.joinToString(","),
                        )
                    } else if (!spec.enableUdpTproxy && udpRelayRunning) {
                        RootTproxyClient.stopUdpTunnel()
                        udpRelayRunning = false
                    }
                    val effectiveSpec = spec.copy(enableUdpTproxy = udpRelayRunning && spec.enableUdpTproxy)
                    IptablesTunnelRules.syncTunnelRules(effectiveSpec)
                    lastSpec = spec
                }
                delay(2000L)
            }
        })
    }

    internal data class ParsedTailscaleRoutes(
        val ipv4: List<String>,
        val ipv6: List<String>,
        val exitNodeActive: Boolean,
    )

    internal fun parseTailscaleRoutes(rawJson: String): ParsedTailscaleRoutes? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val obj = JSONObject(rawJson)
            val v4Arr = obj.optJSONArray("ipv4")
            val v6Arr = obj.optJSONArray("ipv6")
            val v4 = buildList {
                if (v4Arr != null) {
                    for (i in 0 until v4Arr.length()) {
                        v4Arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            val v6 = buildList {
                if (v6Arr != null) {
                    for (i in 0 until v6Arr.length()) {
                        v6Arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            ParsedTailscaleRoutes(
                ipv4 = v4,
                ipv6 = v6,
                exitNodeActive = obj.optBoolean("exitNodeActive", false),
            )
        }.getOrNull()
    }
}
