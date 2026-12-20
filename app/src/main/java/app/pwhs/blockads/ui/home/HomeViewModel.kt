package app.pwhs.blockads.ui.home

import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.data.dao.CustomDnsRuleDao
import app.pwhs.blockads.data.dao.DnsLogDao
import app.pwhs.blockads.data.dao.FilterListDao
import app.pwhs.blockads.data.dao.WhitelistDomainDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.AppStat
import app.pwhs.blockads.data.entities.BlockReasonStat
import app.pwhs.blockads.data.entities.CountryStat
import app.pwhs.blockads.data.entities.DailyStat
import app.pwhs.blockads.data.entities.DnsLogEntry
import app.pwhs.blockads.data.entities.DnsProtocol
import app.pwhs.blockads.data.entities.DnsProviders
import app.pwhs.blockads.data.entities.FilterList
import app.pwhs.blockads.data.entities.HourlyStat
import app.pwhs.blockads.data.entities.ProxyProfile
import app.pwhs.blockads.data.entities.ShadowsocksProfile
import app.pwhs.blockads.data.entities.TopBlockedDomain
import app.pwhs.blockads.data.entities.WireGuardProfile
import app.pwhs.blockads.data.network.NetworkSpeed
import app.pwhs.blockads.data.network.NetworkSpeedMonitor
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.service.AdBlockVpnService
import app.pwhs.blockads.service.IptablesManager
import app.pwhs.blockads.service.NotificationHelper
import app.pwhs.blockads.service.RootProxyService
import app.pwhs.blockads.service.VpnState
import app.pwhs.blockads.ui.event.UiEvent
import app.pwhs.blockads.ui.home.component.ActiveFeatureBadge
import app.pwhs.blockads.ui.statistics.BlockReasonAggregator
import app.pwhs.blockads.ui.home.data.ActiveDnsInfo
import app.pwhs.blockads.ui.home.data.HomeWidgetId
import app.pwhs.blockads.ui.home.data.ProxyTunnelInfo
import app.pwhs.blockads.ui.home.data.RecentLogFilter
import app.pwhs.blockads.ui.home.data.SecurityShieldInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicInteger

class HomeViewModel(
    context: Context,
    private val appPrefs: AppPreferences,
    dnsLogDao: DnsLogDao,
    private val filterRepo: FilterListRepository,
    filterListDao: FilterListDao,
    whitelistDomainDao: WhitelistDomainDao,
    customDnsRuleDao: CustomDnsRuleDao,
) : ViewModel() {

    private fun <T> Flow<T>.homeState(initial: T): StateFlow<T> =
        stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), initial)

    val whitelistedDomains: StateFlow<Set<String>> = whitelistDomainDao.getAll()
        .map { list -> list.filter { it.isEnabled }.map { it.domain.lowercase() }.toSet() }
        .homeState(emptySet())

    private val _events = MutableSharedFlow<UiEvent>()
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    private val routingDelegate = HomeRoutingDelegate(
        context = context,
        scope = viewModelScope,
        appPrefs = appPrefs,
        filterRepo = filterRepo,
        whitelistDomainDao = whitelistDomainDao,
        customDnsRuleDao = customDnsRuleDao,
        events = _events,
    )

    private val _isEditingHome = MutableStateFlow(false)
    val isEditingHome: StateFlow<Boolean> = _isEditingHome.asStateFlow()

    // Keep drag swaps instantaneous in-memory while DataStore persists asynchronously.
    private val _optimisticHomeWidgets = MutableStateFlow<List<HomeWidgetId>?>(null)
    private val activeWidgetWrites = AtomicInteger(0)
    private var lastPersistedWidgets: List<HomeWidgetId>? = null

    val activeHomeWidgets: StateFlow<List<HomeWidgetId>> = combine(
        appPrefs.homeWidgets
            .map { HomeWidgetId.fromSerialized(it) }
            .onEach { persisted ->
                lastPersistedWidgets = persisted
                if (activeWidgetWrites.get() == 0 && persisted == _optimisticHomeWidgets.value) {
                    _optimisticHomeWidgets.value = null
                }
            }
            .onStart { emit(HomeWidgetId.DEFAULT_ORDER) },
        _optimisticHomeWidgets,
    ) { persisted, optimistic ->
        optimistic ?: persisted
    }.homeState(HomeWidgetId.DEFAULT_ORDER)

    val routingMode: StateFlow<String> = appPrefs.routingMode.homeState("local")
    val rootOutboundProxyEnabled: StateFlow<Boolean> = appPrefs.rootOutboundProxyEnabled.homeState(false)

    val isRootAvailable: StateFlow<Boolean> = flow {
        emit(IptablesManager.isRootAvailable())
    }.homeState(false)

    val activeWgProfile: StateFlow<WireGuardProfile?> = appPrefs.wgProfiles
        .combine(appPrefs.wgActiveProfileId) { profiles, activeId ->
            profiles.firstOrNull { it.id == activeId }
        }.homeState(null)

    val activeSsProfile: StateFlow<ShadowsocksProfile?> = appPrefs.ssProfile.homeState(null)
    val activeProxyProfile: StateFlow<ProxyProfile?> = appPrefs.activeProxyProfile.homeState(null)
    val activeProxyType: StateFlow<String> = appPrefs.activeProxyType.homeState(AppPreferences.PROXY_TYPE_WIREGUARD)

    // Trusted networks (#197): true when BlockAds was auto-paused on a
    // trusted Wi-Fi, so Home can show a distinct state instead of "Unprotected".
    val pausedByTrusted: StateFlow<Boolean> = appPrefs.pausedByTrusted.homeState(false)
    val pausedTrustedSsid: StateFlow<String> = appPrefs.pausedTrustedSsid.homeState("")
    val vpnRevokedByAnotherApp: StateFlow<Boolean> = appPrefs.vpnRevokedByAnotherApp.homeState(false)
    val stabilityTipDismissed: StateFlow<Boolean> = appPrefs.stabilityTipDismissed.homeState(false)
    val stabilityTipDismissedAt: StateFlow<Long> = appPrefs.stabilityTipDismissedAt.homeState(0L)
    val stabilityTipLastBatteryIgnored: StateFlow<Boolean> = appPrefs.stabilityTipLastBatteryIgnored.homeState(false)
    val stabilityTipLastAlwaysOn: StateFlow<Boolean> = appPrefs.stabilityTipLastAlwaysOn.homeState(false)

    fun dismissVpnRevokedWarning() {
        viewModelScope.launch { appPrefs.setVpnRevokedByAnotherApp(false) }
    }

    fun dismissStabilityTip(batteryIgnored: Boolean = false, alwaysOn: Boolean = false) {
        markTipDismissedThisSession()
        viewModelScope.launch { appPrefs.recordStabilityTipDismissed(batteryIgnored, alwaysOn) }
    }

    fun updateStabilityTipHardwareState(batteryIgnored: Boolean, alwaysOn: Boolean) {
        viewModelScope.launch { appPrefs.updateStabilityTipHardwareState(batteryIgnored, alwaysOn) }
    }

    val dismissedFeatureTips: StateFlow<Set<String>> = appPrefs.dismissedFeatureTips.homeState(emptySet())
    val homeTipFirstSeenAt: StateFlow<Long> = appPrefs.homeTipFirstSeenAt.homeState(0L)
    val homeTipLastDismissedAt: StateFlow<Long> = appPrefs.homeTipLastDismissedAt.homeState(0L)
    val homeTipsEnabled: StateFlow<Boolean> = appPrefs.homeTipsEnabled.homeState(true)

    fun recordHomeTipFirstSeenIfUnset() {
        viewModelScope.launch { appPrefs.recordHomeTipFirstSeenIfUnset() }
    }

    private val _hasInteractedWithTipThisSession = MutableStateFlow(false)
    val hasInteractedWithTipThisSession: StateFlow<Boolean> = _hasInteractedWithTipThisSession.asStateFlow()

    fun markTipDismissedThisSession() {
        _hasInteractedWithTipThisSession.value = true
    }

    fun dismissFeatureTip(tipId: String) {
        markTipDismissedThisSession()
        viewModelScope.launch { appPrefs.dismissFeatureTip(tipId) }
    }

    // ── Reactive VPN state (derived from the single source of truth) ──
    val vpnEnabled: StateFlow<Boolean> = combine(
        AdBlockVpnService.state,
        RootProxyService.state
    ) { state1, state2 ->
        state1 == VpnState.RUNNING || state1 == VpnState.STOPPING ||
            state2 == VpnState.RUNNING || state2 == VpnState.STOPPING
    }.homeState(AdBlockVpnService.isRunning || AdBlockVpnService.isStopping || RootProxyService.isRunning)

    val vpnConnecting: StateFlow<Boolean> = combine(
        AdBlockVpnService.state,
        RootProxyService.state
    ) { state1, state2 ->
        state1 == VpnState.STARTING || state1 == VpnState.RESTARTING ||
            state2 == VpnState.STARTING || state2 == VpnState.RESTARTING
    }.homeState(AdBlockVpnService.isConnecting)

    val vpnStopping: StateFlow<Boolean> = combine(
        AdBlockVpnService.state,
        RootProxyService.state
    ) { state1, state2 ->
        state1 == VpnState.STOPPING || state2 == VpnState.STOPPING
    }.homeState(false)

    val vpnPhase: StateFlow<String> = AdBlockVpnService.status.phase

    val activeFeatureBadges: StateFlow<List<ActiveFeatureBadge>> = combine(
        combine(
            appPrefs.dnsProtocol,
            appPrefs.httpsFilteringEnabled,
            appPrefs.firewallEnabled,
            appPrefs.tailscale.enabled,
            appPrefs.aiDomainShieldEnabled
        ) { protocol, httpsEnabled, firewallEnabled, tailscaleEnabled, aiShieldEnabled ->
            listOf(protocol, httpsEnabled, firewallEnabled, tailscaleEnabled, aiShieldEnabled)
        },
        appPrefs.routingMode,
        appPrefs.activeProxyType,
        filterRepo.domainCountFlow
    ) { core, mode, proxyType, rulesCount ->
        val httpsEnabled = core[1] as Boolean
        val effectiveHttps = httpsEnabled &&
            !app.pwhs.blockads.domain.RoutingCapabilities.isHttpsFilteringBlockedByWireGuard(mode, proxyType)
        buildActiveFeatureBadges(
            protocol = core[0] as DnsProtocol,
            httpsEnabled = effectiveHttps,
            firewallEnabled = core[2] as Boolean,
            tailscaleEnabled = core[3] as Boolean,
            mode = mode,
            rulesCount = rulesCount,
            aiShieldEnabled = core[4] as Boolean,
        )
    }.homeState(emptyList())

    val blockedCount: StateFlow<Int> = dnsLogDao.getBlockedCount().homeState(0)
    val totalCount: StateFlow<Int> = dnsLogDao.getTotalCount().homeState(0)

    private val _recentFilter = MutableStateFlow(RecentLogFilter.BLOCKED)
    val recentFilter: StateFlow<RecentLogFilter> = _recentFilter.asStateFlow()

    val recentLogs: StateFlow<List<DnsLogEntry>> = combine(
        _recentFilter,
        dnsLogDao.getRecentBlocked(5),
        dnsLogDao.getRecentLogs(5)
    ) { filter, blocked, all ->
        if (filter == RecentLogFilter.BLOCKED) blocked else all
    }.homeState(emptyList())

    val recentBlocked: StateFlow<List<DnsLogEntry>> = recentLogs

    fun setRecentFilter(filter: RecentLogFilter) {
        _recentFilter.value = filter
    }

    val networkSpeed: StateFlow<NetworkSpeed> = NetworkSpeedMonitor.observeNetworkSpeed().homeState(NetworkSpeed())
    val hourlyStats: StateFlow<List<HourlyStat>> = dnsLogDao.getHourlyStats().homeState(emptyList())
    val dailyStats: StateFlow<List<DailyStat>> = dnsLogDao.getDailyStats().homeState(emptyList())
    val topBlockedDomains: StateFlow<List<TopBlockedDomain>> = dnsLogDao.getTopBlockedDomains().homeState(emptyList())

    val milestoneReached: StateFlow<Long?> = combine(
        blockedCount,
        appPrefs.lastSeenMilestoneDialog,
        appPrefs.milestoneNotificationsEnabled
    ) { blocked, lastSeen, enabled ->
        NotificationHelper.unseenMilestone(blocked.toLong(), lastSeen, enabled)
    }.homeState(null)

    fun dismissMilestoneDialog(milestone: Long) {
        viewModelScope.launch { appPrefs.setLastSeenMilestoneDialog(milestone) }
    }

    private val allFiltersFlow = filterListDao.getAll()

    val securityFilterIds: StateFlow<Set<String>> = allFiltersFlow
        .map { list -> list.filter { it.category == FilterList.CATEGORY_SECURITY }.map { it.id.toString() }.toSet() }
        .homeState(emptySet())

    val activeDnsInfo: StateFlow<ActiveDnsInfo> = combine(
        appPrefs.dnsProviderId,
        appPrefs.upstreamDns,
        appPrefs.dnsProtocol,
        appPrefs.dohUrl,
    ) { providerId, upstream, protocol, doh ->
        val isCustom = providerId == AppPreferences.CUSTOM_DNS_PROVIDER_ID ||
            (providerId == null && DnsProviders.getByIp(upstream) == null)
        val activeProvider = if (isCustom) null else DnsProviders.getById(providerId ?: "") ?: DnsProviders.getByIp(upstream)
        val customBrand = if (isCustom) app.pwhs.blockads.utils.DnsBrandResolver.resolve(doh, upstream) else null
        val endpoint = when (protocol) {
            DnsProtocol.DOH, DnsProtocol.ODOH -> doh
            DnsProtocol.DOH3 -> if (doh.startsWith("h3://", ignoreCase = true)) doh else "h3://${doh.removePrefix("https://")}"
            DnsProtocol.DOT -> "tls://$upstream"
            DnsProtocol.DOQ -> if (doh.startsWith("quic://", ignoreCase = true)) doh else "quic://${doh.removePrefix("https://")}"
            DnsProtocol.PLAIN -> upstream
        }
        ActiveDnsInfo(
            providerName = activeProvider?.name ?: customBrand?.name.orEmpty(),
            protocol = protocol,
            endpoint = endpoint,
            isEncrypted = protocol != DnsProtocol.PLAIN,
            isCustom = isCustom,
            iconRes = activeProvider?.iconRes ?: customBrand?.iconRes,
        )
    }.homeState(ActiveDnsInfo())

    val topApps: StateFlow<List<AppStat>> = dnsLogDao.getTopApps(4).homeState(emptyList())

    // Warn when protection is on in VPN mode but Android Private DNS (Strict
    // DoT) is active — it bypasses BlockAds' DNS interception, so filtering
    // silently doesn't apply. Root Proxy mode disables Private DNS itself, so
    // the warning is VPN-mode only (#145).
    val privateDnsWarning: StateFlow<Boolean> = combine(
        vpnEnabled,
        routingMode,
        AdBlockVpnService.privateDnsStrict
    ) { enabled, mode, strict ->
        enabled && mode != AppPreferences.ROUTING_MODE_ROOT && strict
    }.homeState(false)

    val securityShieldInfo: StateFlow<SecurityShieldInfo> = combine(
        appPrefs.httpsFilteringEnabled,
        appPrefs.firewallEnabled,
        privateDnsWarning,
        routingMode,
        activeProxyType,
    ) { httpsEnabled, firewallEnabled, dnsWarning, mode, proxyType ->
        val effectiveHttps = httpsEnabled &&
            !app.pwhs.blockads.domain.RoutingCapabilities.isHttpsFilteringBlockedByWireGuard(mode, proxyType)
        SecurityShieldInfo(
            httpsFilteringEnabled = effectiveHttps,
            firewallEnabled = firewallEnabled,
            privateDnsWarning = dnsWarning,
        )
    }.homeState(SecurityShieldInfo())

    val quickModesState: StateFlow<app.pwhs.blockads.ui.home.component.QuickModesState> = combine(
        appPrefs.httpsFilteringEnabled,
        combine(routingMode, activeProxyType) { m, t ->
            app.pwhs.blockads.domain.RoutingCapabilities.isHttpsFilteringBlockedByWireGuard(m, t)
        },
        appPrefs.tailscale.enabled,
        appPrefs.firewallEnabled,
        appPrefs.aiDomainShieldEnabled,
    ) { httpsEnabled, pausedByWg, tailscaleOn, firewallOn, aiShieldOn ->
        app.pwhs.blockads.ui.home.component.QuickModesState(
            httpsEnabled = httpsEnabled,
            httpsPausedByWireGuard = pausedByWg,
            tailscaleEnabled = tailscaleOn,
            firewallEnabled = firewallOn,
            aiShieldEnabled = aiShieldOn,
        )
    }.homeState(app.pwhs.blockads.ui.home.component.QuickModesState())

    val proxyTunnelInfo: StateFlow<ProxyTunnelInfo> = combine(
        combine(routingMode, activeProxyType, activeWgProfile, activeSsProfile, activeProxyProfile) { mode, proxyType, wg, ss, node ->
            listOf(mode, proxyType, wg, ss, node)
        },
        appPrefs.tailscale.enabled,
        vpnEnabled,
        rootOutboundProxyEnabled,
    ) { core, tailscaleOn, connected, rootProxyOn ->
        val mode = core[0] as String
        val proxyType = core[1] as String
        val wg = core[2] as WireGuardProfile?
        val ss = core[3] as ShadowsocksProfile?
        val node = core[4] as ProxyProfile?

        val (profileName, endpoint, protocolLabel) = when {
            mode == AppPreferences.ROUTING_MODE_ROOT && rootProxyOn && node != null -> {
                Triple(
                    node.name.ifBlank { node.server },
                    "${node.server}:${node.port}",
                    "${node.protocol.displayName} · Root",
                )
            }
            mode == AppPreferences.ROUTING_MODE_ROOT && rootProxyOn && ss != null -> {
                Triple(
                    ss.displayName,
                    "${ss.server}:${ss.port}",
                    "Shadowsocks · Root",
                )
            }
            mode == AppPreferences.ROUTING_MODE_ROOT -> Triple(null, null, "iptables")
            mode == AppPreferences.ROUTING_MODE_WIREGUARD ||
                (mode == AppPreferences.ROUTING_MODE_PROXY_VPN && proxyType == AppPreferences.PROXY_TYPE_WIREGUARD) -> {
                Triple(
                    wg?.name,
                    wg?.config?.peers?.firstOrNull()?.endpoint,
                    if (wg?.isAmnezia == true) "AmneziaWG" else "WireGuard",
                )
            }
            mode == AppPreferences.ROUTING_MODE_SHADOWSOCKS ||
                (mode == AppPreferences.ROUTING_MODE_PROXY_VPN && proxyType == AppPreferences.PROXY_TYPE_SHADOWSOCKS) -> {
                Triple(
                    ss?.displayName,
                    ss?.let { "${it.server}:${it.port}" },
                    "Shadowsocks",
                )
            }
            mode == AppPreferences.ROUTING_MODE_PROXY_VPN && proxyType == AppPreferences.PROXY_TYPE_NODE -> {
                Triple(
                    node?.name?.ifBlank { node.server },
                    node?.let { "${it.server}:${it.port}" },
                    node?.protocol?.displayName,
                )
            }
            else -> Triple(null, null, "VPN")
        }

        ProxyTunnelInfo(
            routingMode = mode,
            activeProxyType = proxyType,
            profileName = profileName,
            endpoint = endpoint,
            protocolLabel = protocolLabel,
            tailscaleEnabled = tailscaleOn,
            isConnected = connected,
        )
    }.homeState(ProxyTunnelInfo())

    val blockReasons24h: StateFlow<List<BlockReasonStat>> = combine(
        dnsLogDao.getBlockReasonStatsSince(System.currentTimeMillis() - 86_400_000L),
        allFiltersFlow,
    ) { rawStats, filterLists ->
        BlockReasonAggregator.aggregate(rawStats, filterLists).take(4)
    }.homeState(emptyList())

    val topCountries24h: StateFlow<List<CountryStat>> = dnsLogDao
        .getCountryStatsSince(System.currentTimeMillis() - 86_400_000L)
        .map { it.take(4) }
        .homeState(emptyList())

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _filterLoadFailed = MutableStateFlow(false)
    val filterLoadFailed: StateFlow<Boolean> = _filterLoadFailed.asStateFlow()

    private val _protectionUptimeMs = MutableStateFlow(0L)
    val protectionUptimeMs: StateFlow<Long> = _protectionUptimeMs.asStateFlow()

    val domainCount: StateFlow<Int> = filterRepo.domainCountFlow.homeState(filterRepo.domainCount)

    init {
        // Uptime ticker — only ticks while VPN or Root Proxy is RUNNING
        viewModelScope.launch {
            while (isActive) {
                var uptime = 0L
                if (AdBlockVpnService.isRunning && AdBlockVpnService.startTimestamp > 0) {
                    uptime = System.currentTimeMillis() - AdBlockVpnService.startTimestamp
                } else if (RootProxyService.isRunning && RootProxyService.startTimestamp > 0) {
                    uptime = System.currentTimeMillis() - RootProxyService.startTimestamp
                }
                _protectionUptimeMs.value = uptime
                delay(1000)
            }
        }
    }

    fun toggleEditHome() {
        _isEditingHome.value = !_isEditingHome.value
    }

    fun setEditingHome(editing: Boolean) {
        _isEditingHome.value = editing
    }

    fun moveHomeWidget(fromIndex: Int, toIndex: Int) {
        val current = (_optimisticHomeWidgets.value ?: activeHomeWidgets.value).toMutableList()
        if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) return
        val moved = current.removeAt(fromIndex)
        current.add(toIndex, moved)
        persistHomeWidgets(current)
    }

    fun removeHomeWidget(widget: HomeWidgetId) {
        val current = _optimisticHomeWidgets.value ?: activeHomeWidgets.value
        if (current.size <= 1 || widget !in current) return
        persistHomeWidgets(current - widget)
    }

    fun addHomeWidget(widget: HomeWidgetId) {
        val current = _optimisticHomeWidgets.value ?: activeHomeWidgets.value
        if (widget in current) return
        persistHomeWidgets(current + widget)
    }

    fun resetHomeWidgets() {
        persistHomeWidgets(HomeWidgetId.DEFAULT_ORDER)
    }

    private fun persistHomeWidgets(updated: List<HomeWidgetId>) {
        _optimisticHomeWidgets.value = updated
        activeWidgetWrites.incrementAndGet()
        viewModelScope.launch {
            try {
                appPrefs.setHomeWidgets(HomeWidgetId.serialize(updated))
            } finally {
                if (activeWidgetWrites.decrementAndGet() == 0 && lastPersistedWidgets == _optimisticHomeWidgets.value) {
                    _optimisticHomeWidgets.value = null
                }
            }
        }
    }

    fun stopVpn(context: Context) {
        if (RootProxyService.isRunning) RootProxyService.stop(context)
        if (AdBlockVpnService.isRunning) {
            val intent = Intent(context, AdBlockVpnService::class.java).apply {
                action = AdBlockVpnService.ACTION_STOP
            }
            context.startService(intent)
        }
    }

    fun pauseVpn(context: Context) {
        if (RootProxyService.isRunning) {
            val intent = Intent(context, RootProxyService::class.java).apply {
                action = RootProxyService.ACTION_PAUSE_1H
            }
            context.startService(intent)
        } else if (AdBlockVpnService.isRunning) {
            val intent = Intent(context, AdBlockVpnService::class.java).apply {
                action = AdBlockVpnService.ACTION_PAUSE_1H
            }
            context.startService(intent)
        }
    }

    fun preloadFilter() {
        if (_isLoading.value || filterRepo.domainCount > 0) return
        loadFilters()
    }

    fun retryLoadFilter() = loadFilters()

    private fun loadFilters() {
        viewModelScope.launch {
            _isLoading.value = true
            _filterLoadFailed.value = false
            try {
                filterRepo.seedDefaultsIfNeeded()
                filterRepo.loadAllEnabledFilters()
                _filterLoadFailed.value = false
            } catch (e: Exception) {
                Timber.e(e)
                _filterLoadFailed.value = true
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun addToWhitelist(domain: String) = routingDelegate.addToWhitelist(domain)
    fun removeFromWhitelist(domain: String) = routingDelegate.removeFromWhitelist(domain)
    fun addWildcardWhitelist(domain: String) = routingDelegate.addWildcardWhitelist(domain)
    fun addToCustomBlockRules(domain: String) = routingDelegate.addToCustomBlockRules(domain)
    fun setRoutingMode(mode: String) = routingDelegate.setRoutingMode(mode)
    fun setCaptureMode(isRoot: Boolean) = routingDelegate.setCaptureMode(isRoot)
    fun toggleProxyTunnel(enabled: Boolean) = routingDelegate.toggleProxyTunnel(enabled)

    fun toggleQuickHttps(onNeedsSetup: () -> Unit) = routingDelegate.toggleQuickHttps(onNeedsSetup)
    fun toggleQuickTailscale(onNeedsLogin: () -> Unit) = routingDelegate.toggleQuickTailscale(onNeedsLogin)
    fun toggleQuickFirewall() = routingDelegate.toggleQuickFirewall()
    fun toggleQuickAiShield() = routingDelegate.toggleQuickAiShield()
    fun saveShadowsocksUri(uri: String): Result<ShadowsocksProfile> = routingDelegate.saveShadowsocksUri(uri)
}
