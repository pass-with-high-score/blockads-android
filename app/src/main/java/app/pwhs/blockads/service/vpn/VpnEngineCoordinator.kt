package app.pwhs.blockads.service.vpn

import android.content.Context
import android.net.LinkProperties
import android.os.ParcelFileDescriptor
import app.pwhs.blockads.data.dao.FirewallRuleDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.DnsProtocol
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.service.FirewallManager
import app.pwhs.blockads.service.GoTunnelAdapter
import app.pwhs.blockads.service.tailscale.TailscalePeerNotifier
import app.pwhs.blockads.service.tailscale.TailscaleTaildropManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber

data class StartupConfig(
    val upstreamDns: String,
    val fallbackDns: String,
    val dnsResponseType: String,
    val dnsProtocol: DnsProtocol,
    val dohUrl: String,
    val whitelistedApps: Set<String>,
    val safeSearchEnabled: Boolean,
    val youtubeRestrictedMode: Boolean,
    val firewallEnabled: Boolean,
    val dnsProviderId: String?,
    val firewallManager: FirewallManager?,
    val odohRelayUrl: String = ""
)

class VpnEngineCoordinator(
    private val context: Context,
    private val appPrefs: AppPreferences,
    private val filterRepo: FilterListRepository,
    private val firewallRuleDao: FirewallRuleDao
) {
    private val dnsResolver = UpstreamDnsResolver(context, appPrefs)
    private val tailscalePeerNotifier by lazy { TailscalePeerNotifier(context) }
    private val taildropManager by lazy {
        TailscaleTaildropManager(
            context = context,
            tailscalePreferences = appPrefs.tailscale,
            scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        )
    }
    private var tailscaleMonitorJob: Job? = null
    private var filterWatcherJob: Job? = null
    private var langWatcherJob: Job? = null

    fun startTailscaleBackgroundMonitor(goTunnelAdapter: GoTunnelAdapter) {
        tailscaleMonitorJob?.cancel()
        tailscaleMonitorJob = CoroutineScope(Dispatchers.IO).launch {
            while (isActive) {
                delay(10_000)
                if (appPrefs.tailscale.isEnabledSnapshot()) {
                    val status = goTunnelAdapter.getTailscaleStatus()
                    tailscalePeerNotifier.checkAndNotifyJson(status)
                }
            }
        }
    }

    fun stopTailscaleMonitor() {
        tailscaleMonitorJob?.cancel()
        tailscaleMonitorJob = null
    }

    suspend fun prepareStartupConfig(): StartupConfig {
        filterRepo.loadWhitelist()
        filterRepo.loadCustomRules()
        filterRepo.seedDefaultsIfNeeded()
        filterRepo.fetchAndSyncRemoteFilterLists()
        val filterResult = filterRepo.loadAllEnabledFilters()
        Timber.d("Filters loaded: ${filterResult.getOrDefault(0)} domains")

        return coroutineScope {
            val d1 = async { appPrefs.upstreamDns.first() }
            val d2 = async { appPrefs.fallbackDns.first() }
            val d3 = async { appPrefs.dnsResponseType.first() }
            val d4 = async { appPrefs.dnsProtocol.first() }
            val d5 = async { appPrefs.dohUrl.first() }
            val d6 = async { appPrefs.getWhitelistedAppsSnapshot() }
            val d7 = async { appPrefs.safeSearchEnabled.first() }
            val d8 = async { appPrefs.youtubeRestrictedMode.first() }
            val d9 = async { appPrefs.firewallEnabled.first() }
            val d10 = async { appPrefs.dnsProviderId.first() }
            val d11 = async { appPrefs.odohRelayUrl.first() }

            val firewallEnabled = d9.await()
            val fwManager = if (firewallEnabled) {
                FirewallManager.create(context, firewallRuleDao, appPrefs).also {
                    Timber.d("Firewall enabled, rules loaded")
                }
            } else {
                null
            }

            StartupConfig(
                upstreamDns = d1.await(),
                fallbackDns = d2.await(),
                dnsResponseType = d3.await(),
                dnsProtocol = d4.await(),
                dohUrl = d5.await(),
                whitelistedApps = d6.await(),
                safeSearchEnabled = d7.await(),
                youtubeRestrictedMode = d8.await(),
                firewallEnabled = firewallEnabled,
                dnsProviderId = d10.await(),
                firewallManager = fwManager,
                odohRelayUrl = d11.await()
            )
        }
    }

    suspend fun configureEngine(goTunnelAdapter: GoTunnelAdapter, config: StartupConfig) {
        dnsResolver.resolveAndConfigureDns(
            goTunnelAdapter = goTunnelAdapter,
            upstreamDns = config.upstreamDns,
            fallbackDns = config.fallbackDns,
            dnsProtocol = config.dnsProtocol.name,
            dohUrl = config.dohUrl,
            odohRelayUrl = config.odohRelayUrl,
            dnsProviderId = config.dnsProviderId,
        )
        goTunnelAdapter.setBlockResponseType(config.dnsResponseType)
        goTunnelAdapter.configureSafeSearch(config.safeSearchEnabled, config.youtubeRestrictedMode)

        val splitDnsZones = appPrefs.splitDnsZones.first()
        goTunnelAdapter.setSplitDNSZones(splitDnsZones)

        val useWgDns = appPrefs.getUseWireGuardDnsSnapshot()
        goTunnelAdapter.setUseWireGuardDns(useWgDns)

        val preferredIPType = appPrefs.preferredIPType.first()
        goTunnelAdapter.setPreferredIPType(preferredIPType)

        val appLang = appPrefs.appLanguage.first()
        app.pwhs.blockads.utils.LocaleHelper.syncLocalAssetLanguage(context, appLang)
    }

    suspend fun isTrustedNetworkWithSystemDns(): Boolean =
        dnsResolver.isTrustedNetworkWithSystemDns()

    suspend fun reloadDns(goTunnelAdapter: GoTunnelAdapter) =
        dnsResolver.resolveAndConfigureDns(goTunnelAdapter)

    suspend fun startTunnel(
        goTunnelAdapter: GoTunnelAdapter,
        vpnInterface: ParcelFileDescriptor,
        resolvedWgConfigJson: String,
        httpsFilteringEnabled: Boolean,
        certDir: String,
        socketProtector: (Int) -> Boolean
    ) {
        val routingMode = appPrefs.getRoutingModeSnapshot()
        val isWg = when (routingMode) {
            AppPreferences.ROUTING_MODE_WIREGUARD -> true
            AppPreferences.ROUTING_MODE_PROXY_VPN -> appPrefs.getActiveProxyTypeSnapshot() == AppPreferences.PROXY_TYPE_WIREGUARD
            else -> false
        }
        val isSs = when (routingMode) {
            AppPreferences.ROUTING_MODE_SHADOWSOCKS -> true
            AppPreferences.ROUTING_MODE_PROXY_VPN -> {
                val t = appPrefs.getActiveProxyTypeSnapshot()
                t == AppPreferences.PROXY_TYPE_SHADOWSOCKS || t == AppPreferences.PROXY_TYPE_NODE
            }
            else -> false
        }

        val wgConfigJson = if (isWg) {
            resolvedWgConfigJson.ifEmpty { appPrefs.getWgConfigJsonSnapshot() ?: "" }
        } else {
            ""
        }
        val activeProxy = if (isSs) appPrefs.getActiveProxyProfileSnapshot() else null
        val proxyProtocol = activeProxy?.protocol?.value ?: ""
        val proxyConfigJson = activeProxy?.resolveServer()?.toEngineJson() ?: ""
        val ssConfigJson = if (isSs && activeProxy == null) {
            appPrefs.getSsProfileSnapshot()?.toJson() ?: ""
        } else {
            ""
        }

        val selectedBrowsers = appPrefs.getSelectedBrowsersOrNullSnapshot()
        val filterHttp3 = httpsFilteringEnabled && appPrefs.getFilterHttp3Snapshot()
        val blockDohBypass = appPrefs.getBlockDohBypassSnapshot()
        val blockWebRtc = appPrefs.getBlockWebRtcLeakSnapshot()
        filterRepo.aiDomainShieldEnabled = runCatching {
            appPrefs.getAiDomainShieldEnabledSnapshot()
        }.getOrDefault(false)
        filterRepo.aiDomainShieldThreshold = runCatching {
            appPrefs.getAiDomainShieldThresholdSnapshot()
        }.getOrDefault(app.pwhs.blockads.utils.AiDomainClassifier.DEFAULT_THRESHOLD)
        val sniProxyRules = app.pwhs.blockads.data.model.SniProxyRuleCodec.fromJsonList(
            appPrefs.getSniProxyRulesJsonSnapshot()
        )
        goTunnelAdapter.setSniProxyRules(
            app.pwhs.blockads.data.model.SniProxyRuleCodec.toEngineJson(
                sniProxyRules,
                context.packageManager
            )
        )

        if (appPrefs.tailscale.isEnabledSnapshot()) {
            val tdCache = java.io.File(context.cacheDir, "taildrop").apply { mkdirs() }
            goTunnelAdapter.setTailscaleTaildropDir(tdCache.absolutePath)
            goTunnelAdapter.setTailscaleTaildropReceiver(taildropManager)

            val tsState = appPrefs.tailscale.getStateJsonSnapshot()
            val tsControlUrl = appPrefs.tailscale.getControlUrlSnapshot()
            val tsAuthKey = appPrefs.tailscale.getAuthKeySnapshot()
            val updatedState = goTunnelAdapter.configureTailscale(tsState, tsControlUrl, tsAuthKey)
            if (updatedState.isNotEmpty() && updatedState != "{}") {
                appPrefs.tailscale.setStateJson(updatedState)
            }
            val exitNodeId = appPrefs.tailscale.getExitNodeIdSnapshot()
            if (exitNodeId != 0L) {
                goTunnelAdapter.setTailscaleExitNode(exitNodeId)
            }
            val advertiseExit = appPrefs.tailscale.getAdvertiseExitNodeSnapshot()
            if (advertiseExit) {
                goTunnelAdapter.setTailscaleAdvertiseExitNode(true)
            }
            val tsAdblock = appPrefs.tailscale.getAdblockEnabledSnapshot()
            goTunnelAdapter.setTailscaleAdBlockEnabled(tsAdblock)
            Timber.d("Tailscale configured (exitNodeId=$exitNodeId, advertiseExit=$advertiseExit, adblock=$tsAdblock)")
        }

        goTunnelAdapter.start(
            vpnInterface = vpnInterface,
            wgConfigJson = wgConfigJson,
            ssConfigJson = ssConfigJson,
            proxyProtocol = proxyProtocol,
            proxyConfigJson = proxyConfigJson,
            httpsFilteringEnabled = httpsFilteringEnabled,
            selectedBrowsers = selectedBrowsers,
            certDir = certDir,
            filterHttp3 = filterHttp3,
            blockDohBypass = blockDohBypass,
            blockWebRtc = blockWebRtc,
            socketProtector = socketProtector
        )

        if (appPrefs.tailscale.isEnabledSnapshot()) {
            startTailscaleBackgroundMonitor(goTunnelAdapter)
        }
    }

    suspend fun handleLinkPropertiesChanged(
        goTunnelAdapter: GoTunnelAdapter,
        linkProperties: LinkProperties?
    ) = dnsResolver.handleLinkPropertiesChanged(goTunnelAdapter, linkProperties)

    fun startFilterUpdateWatcher(scope: CoroutineScope, goTunnelAdapter: GoTunnelAdapter) {
        filterWatcherJob?.cancel()
        filterWatcherJob = scope.launch {
            filterRepo.domainCountFlow.drop(1).collectLatest { count ->
                Timber.d("Filter count changed to $count. Dynamically updating Native Go Tries & Cosmetic rules.")
                goTunnelAdapter.updateTries()
                goTunnelAdapter.updateCosmeticRules()
            }
        }
        langWatcherJob?.cancel()
        langWatcherJob = scope.launch {
            appPrefs.appLanguage.collectLatest { lang ->
                app.pwhs.blockads.utils.LocaleHelper.syncLocalAssetLanguage(context, lang)
            }
        }
    }

    internal fun resolveSystemDnsPair(dnsList: List<String>, configuredFallback: String): Pair<String, String> =
        dnsResolver.resolveSystemDnsPair(dnsList, configuredFallback)

    internal fun getSystemDnsServers(context: Context): List<String> =
        dnsResolver.getSystemDnsServers(context)
}
