package app.pwhs.blockads.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import androidx.work.OneTimeWorkRequestBuilder
import app.pwhs.blockads.MainActivity
import app.pwhs.blockads.R
import app.pwhs.blockads.service.vpn.UpstreamDnsResolver
import kotlinx.coroutines.flow.asStateFlow
import app.pwhs.blockads.data.datastore.AppPreferences
import kotlinx.coroutines.flow.first
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.data.dao.DnsLogDao
import app.pwhs.blockads.data.dao.FirewallRuleDao
import app.pwhs.blockads.utils.AppNameResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import app.pwhs.blockads.utils.startOfDayMillis
import app.pwhs.blockads.worker.RootProxyResumeWorker
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.java.KoinJavaComponent.getKoin
import timber.log.Timber

/**
 * Foreground service for Root/Proxy mode.
 * Uses iptables to redirect all DNS traffic (port 53) to the local Go engine
 * at 127.0.0.1:15353, instead of using VpnService.
 *
 * Lifecycle:
 * - onCreate: Initialize Go engine + Koin dependencies
 * - onStartCommand(ACTION_START): Apply iptables rules + start watchdog
 * - onStartCommand(ACTION_STOP): Teardown iptables + stop engine
 * - onDestroy / onTaskRemoved: Teardown iptables (failsafe)
 */
class RootProxyService : Service() {

    companion object {
        private const val NOTIFICATION_ID = 10
        private const val CHANNEL_ID = "blockads_root_proxy_channel"

        const val ACTION_START = "app.pwhs.blockads.ROOT_START"
        const val ACTION_STOP = "app.pwhs.blockads.ROOT_STOP"
        const val ACTION_RESTART = "app.pwhs.blockads.ROOT_RESTART"
        const val ACTION_PAUSE_1H = "app.pwhs.blockads.ROOT_PAUSE_1H"
        const val EXTRA_STARTED_FROM_BOOT = "extra_started_from_boot"

        private val _state = kotlinx.coroutines.flow.MutableStateFlow(VpnState.STOPPED)
        val state: kotlinx.coroutines.flow.StateFlow<VpnState> = _state.asStateFlow()

        val isRunning: Boolean get() = _state.value == VpnState.RUNNING

        @Volatile
        var startTimestamp: Long = 0L
            private set

        @Volatile
        var activeTunnelAdapter: GoTunnelAdapter? = null
            internal set

        @Volatile
        var isLiveWhitelistActive: Boolean = false
            internal set

        @Volatile
        var isIpv4TproxyActiveSnapshot: Boolean = false
            internal set

        @Volatile
        var isIpv6TproxyActiveSnapshot: Boolean = false
            internal set

        @Volatile
        var activeHttpsBrowserPackages: Set<String> = emptySet()
            internal set

        fun canHotReloadWhitelistFor(packageName: String): Boolean {
            if (!isLiveWhitelistActive) return false
            val s = _state.value
            if (s != VpnState.RUNNING && s != VpnState.STARTING) return false
            // Browsers under HTTPS MITM also have per-UID iptables rules in BLOCKADS_HTTP,
            // so those still benefit from an iptables restart when toggled.
            return packageName !in activeHttpsBrowserPackages
        }

        fun start(context: Context) {
            val intent = Intent(context, RootProxyService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, RootProxyService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        /**
         * Request a Root Proxy restart to apply new settings/filter changes.
         * Only restarts if the service is currently running.
         */
        fun requestRestart(context: Context) {
            val s = _state.value
            if (s == VpnState.RUNNING || s == VpnState.RESTARTING) {
                val intent = Intent(context, RootProxyService::class.java).apply {
                    action = ACTION_RESTART
                }
                context.startService(intent)
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var watchdogJob: Job? = null
    private var notificationUpdateJob: Job? = null
    private var retryManager = VpnRetryManager(maxRetries = 10, maxDelayMs = 60000L)

    @Volatile
    private var todayBlockedCount: Int = 0
    private lateinit var appPrefs: AppPreferences
    private lateinit var filterRepo: FilterListRepository
    private lateinit var dnsLogDao: DnsLogDao
    private lateinit var firewallRuleDao: FirewallRuleDao
    private lateinit var appNameResolver: AppNameResolver
    private lateinit var foregroundDelegateResolver: RootForegroundDelegateResolver
    private lateinit var goTunnelAdapter: GoTunnelAdapter
    private lateinit var upstreamDnsResolver: UpstreamDnsResolver
    private lateinit var configHelper: RootProxyConfigHelper
    private var liveWatcherJobs: List<Job> = emptyList()
    @Volatile
    private var firewallManager: FirewallManager? = null

    // Preserve the displayed uptime across internal restarts (#163) —
    // settings/filter changes restart the proxy but shouldn't reset uptime.
    @Volatile
    private var preserveUptimeOnRestart = false

    @Volatile
    private var iptablesTornDown = true

    // UIDs of whitelisted apps, excluded from the iptables DNS redirect.
    // Kept as a field so the watchdog re-applies the same rules (#150).
    @Volatile
    private var whitelistedUids: List<Int> = emptyList()

    @Volatile
    private var isHttpsFilteringActive: Boolean = false

    @Volatile
    private var isFilterHttp3Active: Boolean = false

    @Volatile
    private var isBlockWebRtcActive: Boolean = false

    @Volatile
    private var isProxyOutboundActive: Boolean = false

    @Volatile
    private var activeBrowserUids: List<Int> = emptyList()

    @Volatile
    private var isIpv4TproxyActive: Boolean = false

    @Volatile
    private var isIpv6TproxyActive: Boolean = false

    @Volatile
    private var sessionUidToken: String = ""

    @Volatile
    private var isRecordDnsLogsEnabled = true

    private val firewallSyncMutex = Mutex()
    private val whitelistMutex = Mutex()
    private val tproxyRecoveryMutex = Mutex()
    private val networkCallbackLock = Any()
    private val networkSyncLock = Any()
    private val missingBlockedPackages = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var lastSyncedBlockedUids: Set<Int>? = null
    private var lastSyncedLanBlockedUids: Set<Int>? = null

    @Volatile
    private var isNetworkCallbackRegistered = false
    private var networkSyncJob: Job? = null
    private var networkSyncPending = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            serviceScope.launch(Dispatchers.IO) {
                runCatching { goTunnelAdapter.engine.resetDNSConnections() }
                if (_state.value == VpnState.RUNNING) {
                    runCatching { upstreamDnsResolver.handleLinkPropertiesChanged(goTunnelAdapter, null) }
                }
            }
            scheduleNetworkFirewallSync()
        }

        override fun onLost(network: Network) {
            serviceScope.launch(Dispatchers.IO) {
                runCatching { goTunnelAdapter.engine.resetDNSConnections() }
                if (_state.value == VpnState.RUNNING) {
                    runCatching { upstreamDnsResolver.handleLinkPropertiesChanged(goTunnelAdapter, null) }
                }
            }
            scheduleNetworkFirewallSync()
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            if (_state.value != VpnState.RUNNING) return
            serviceScope.launch(Dispatchers.IO) {
                runCatching { upstreamDnsResolver.handleLinkPropertiesChanged(goTunnelAdapter, linkProperties) }
            }
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            scheduleNetworkFirewallSync()
        }
    }

    override fun onCreate() {
        super.onCreate()
        val koin = getKoin()
        appPrefs = koin.get()
        filterRepo = koin.get()
        dnsLogDao = koin.get()
        firewallRuleDao = koin.get()

        serviceScope.launch {
            appPrefs.recordDnsLogs.collect { enabled ->
                isRecordDnsLogsEnabled = enabled
            }
        }

        appNameResolver = AppNameResolver(this)
        foregroundDelegateResolver = RootForegroundDelegateResolver(this)
        upstreamDnsResolver = UpstreamDnsResolver(this, appPrefs)
        configHelper = RootProxyConfigHelper(
            context = this,
            appPrefs = appPrefs,
            filterRepo = filterRepo,
            dnsResolver = upstreamDnsResolver,
            configDao = koin.getOrNull(),
            customDnsRuleDao = koin.getOrNull(),
            firewallRuleDao = firewallRuleDao,
            geoIpManager = koin.getOrNull(),
        )
        goTunnelAdapter = GoTunnelAdapter(
            context = this,
            filterRepo = filterRepo,
            dnsLogDao = dnsLogDao,
            scope = serviceScope,
            appNameResolver = appNameResolver,
            firewallManagerProvider = { firewallManager },
            recordLogProvider = { isRecordDnsLogsEnabled },
        )
        activeTunnelAdapter = goTunnelAdapter
        runCatching {
            goTunnelAdapter.engine.setForegroundDelegateChecker(foregroundDelegateResolver)
        }
        serviceScope.launch {
            appPrefs.whitelistedApps.collect { pkgs ->
                whitelistMutex.withLock {
                    foregroundDelegateResolver.updateWhitelistedPackages(pkgs)
                    val resolved = pkgs.mapNotNull { pkg ->
                        runCatching { packageManager.getApplicationInfo(pkg, 0).uid }.getOrNull()
                    }.distinct()
                    whitelistedUids = resolved
                    runCatching {
                        goTunnelAdapter.engine.setWhitelistedUIDs(resolved.joinToString(","))
                    }
                    if (isLiveWhitelistActive && _state.value == VpnState.RUNNING) {
                        runCatching {
                            IptablesManager.syncDotWhitelistRules(this@RootProxyService, resolved)
                        }
                    }
                    Timber.d("Live-updated Root Proxy whitelisted UIDs (${resolved.size}): $resolved")
                }
            }
        }
        Timber.d("RootProxyService created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val startedFromBoot = intent?.getBooleanExtra(EXTRA_STARTED_FROM_BOOT, false) ?: false

        when (intent?.action) {
            ACTION_STOP -> {
                stopProxy()
                return START_NOT_STICKY
            }
            ACTION_PAUSE_1H -> {
                pauseProxy()
                return START_NOT_STICKY
            }
            ACTION_RESTART -> {
                restartProxy()
                return START_STICKY
            }
            else -> {
                startProxy(startedFromBoot)
                return START_STICKY
            }
        }
    }

    private fun startProxy(startedFromBoot: Boolean = false) {
        if (_state.value == VpnState.RUNNING || _state.value == VpnState.STARTING) {
            Timber.d("RootProxyService already running/starting")
            return
        }
        
        _state.value = VpnState.STARTING
        iptablesTornDown = false

        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())

        retryManager = RootProxyStartup.retryManagerFor(startedFromBoot)

        serviceScope.launch {
            try {
                // 1. Load filters (same as VPN mode)
                filterRepo.loadWhitelist()
                filterRepo.loadCustomRules()
                filterRepo.aiDomainShieldEnabled = runCatching {
                    appPrefs.getAiDomainShieldEnabledSnapshot()
                }.getOrDefault(false)
                filterRepo.aiDomainShieldThreshold = runCatching {
                    appPrefs.getAiDomainShieldThresholdSnapshot()
                }.getOrDefault(app.pwhs.blockads.utils.AiDomainClassifier.DEFAULT_THRESHOLD)
                filterRepo.seedDefaultsIfNeeded()
                filterRepo.fetchAndSyncRemoteFilterLists()
                val result = filterRepo.loadAllEnabledFilters()
                Timber.d("Filters loaded for Root Proxy mode: ${result.getOrDefault(0)} domains")

                // 2. Setup engine parameters (DNS, Trusted Wi-Fi, Preferred IP, DoH Bypass, HTTPS Browsers)
                val runtimeConfig = configHelper.configureEngine(goTunnelAdapter)

                // Load firewall rules if enabled
                val firewallEnabled = appPrefs.firewallEnabled.first()
                if (firewallEnabled) {
                    firewallManager = FirewallManager.create(this@RootProxyService, firewallRuleDao, appPrefs)
                    Timber.d("Firewall enabled for Root Proxy, rules loaded")
                } else {
                    firewallManager = null
                }

                // Resolve whitelisted apps to UIDs so iptables skips their
                // DNS — Root-mode equivalent of VPN mode's
                // addDisallowedApplication. Without this the whitelist had
                // no effect at all in Root Proxy mode (#150).
                whitelistMutex.withLock {
                    val snapshotPkgs = appPrefs.getWhitelistedAppsSnapshot()
                    foregroundDelegateResolver.updateWhitelistedPackages(snapshotPkgs)
                    whitelistedUids = snapshotPkgs.mapNotNull { pkg ->
                        try {
                            packageManager.getApplicationInfo(pkg, 0).uid
                        } catch (e: Exception) {
                            Timber.w("Whitelisted app not found, skipping: $pkg")
                            null
                        }
                    }.distinct()
                }

                // 3. Retry loop for Standalone mode and IPTables setup
                // This is crucial on boot where Magisk `su` might take a few seconds to become available
                val httpsFiltering = runtimeConfig.httpsFiltering
                val browserPackages = runtimeConfig.browserPackages
                val browserUids = runtimeConfig.browserUids
                isHttpsFilteringActive = httpsFiltering
                isFilterHttp3Active = runtimeConfig.filterHttp3
                isBlockWebRtcActive = runtimeConfig.blockWebRtc
                isProxyOutboundActive = runtimeConfig.proxyOutboundActive
                activeBrowserUids = browserUids
                activeHttpsBrowserPackages = browserPackages
                isIpv4TproxyActive = false
                isIpv6TproxyActive = false
                isLiveWhitelistActive = false

                var initialBlockedUids = emptyList<Int>()
                var initialLanBlockedUids = emptyList<Int>()
                val proxyStarted = RootProxyStartup.establish(
                    retryManager = { retryManager },
                    ensureRootShell = IptablesManager::ensureRootShell,
                    startEngine = {
                        val dnsOk = goTunnelAdapter.startStandalone(port = 15353)
                        if (dnsOk) {
                            goTunnelAdapter.startTransparentProxy(IptablesTunnelRules.LOCAL_TUNNEL_TCP_PORT)
                            goTunnelAdapter.startStandaloneUDPProxy(IptablesTunnelRules.LOCAL_TUNNEL_UDP_LOOPBACK_PORT)
                        }
                        if (dnsOk && httpsFiltering) {
                            val certDir = filesDir.absolutePath
                            goTunnelAdapter.engine.startStackMitm(certDir)
                            goTunnelAdapter.engine.setMitmAllowedUIDs(browserUids.joinToString(","))
                            goTunnelAdapter.engine.setFilterHttp3(runtimeConfig.filterHttp3)
                            TunnelRuleLoader.loadExtraPassthrough(this@RootProxyService, goTunnelAdapter.engine)
                            goTunnelAdapter.startTransparentMitm(port = 15354)
                        }
                        if (dnsOk && IptablesManager.shell === app.pwhs.blockads.utils.LibsuRootShell) {
                            // Sync latest whitelist packages & UIDs into the Go engine before opening listeners.
                            whitelistMutex.withLock {
                                val latestWlPkgs = appPrefs.getWhitelistedAppsSnapshot()
                                foregroundDelegateResolver.updateWhitelistedPackages(latestWlPkgs)
                                val latestWlUids = latestWlPkgs.mapNotNull { pkg ->
                                    runCatching { packageManager.getApplicationInfo(pkg, 0).uid }.getOrNull()
                                }.distinct()
                                whitelistedUids = latestWlUids
                                runCatching {
                                    goTunnelAdapter.engine.setForegroundDelegateChecker(foregroundDelegateResolver)
                                    goTunnelAdapter.engine.setWhitelistedUIDs(latestWlUids.joinToString(","))
                                }
                            }

                            val token = generateSessionUidToken()
                            sessionUidToken = token
                            runCatching {
                                goTunnelAdapter.engine.setStandaloneUIDToken(token)
                            }

                            val uidListenerOk = runCatching {
                                goTunnelAdapter.engine.startStandaloneWithUID(IptablesManager.LOCAL_DNS_UID_PORT.toLong())
                                true
                            }.getOrElse { e ->
                                Timber.w(e, "Failed to start UID-tagged standalone DNS listener")
                                false
                            }

                            if (uidListenerOk) {
                                val uidAddr = "127.0.0.1:${IptablesManager.LOCAL_DNS_UID_PORT}"
                                RootTproxyClient.onDisconnected = { scheduleTproxyRecovery() }
                                val dualOk = RootTproxyClient.start(
                                    context = this@RootProxyService,
                                    listenPort = IptablesManager.LOCAL_DNS6_TPROXY_PORT,
                                    forwardAddr = uidAddr,
                                    enableIpv4 = true,
                                    tagUid = true,
                                    uidToken = token,
                                )
                                if (dualOk) {
                                    isIpv4TproxyActive = true
                                    isIpv6TproxyActive = true
                                } else if (!IptablesManager.isIpv6NatSupported()) {
                                    isIpv6TproxyActive = RootTproxyClient.start(
                                        context = this@RootProxyService,
                                        listenPort = IptablesManager.LOCAL_DNS6_TPROXY_PORT,
                                        forwardAddr = uidAddr,
                                        enableIpv4 = false,
                                        tagUid = true,
                                        uidToken = token,
                                    )
                                }
                                if (!isIpv4TproxyActive && !isIpv6TproxyActive) {
                                    RootTproxyClient.onDisconnected = null
                                }
                            }
                        }
                        dnsOk
                    },
                    setupRules = {
                        val blockedUids = resolveBlockedUidsFromManager()
                        val lanBlockedUids = resolveLanBlockedUidsFromManager()
                        initialBlockedUids = blockedUids
                        initialLanBlockedUids = lanBlockedUids
                        val ok = IptablesManager.setupRules(
                            this@RootProxyService,
                            whitelistUids = whitelistedUids,
                            blockedUids = blockedUids,
                            lanBlockedUids = lanBlockedUids,
                            httpsFiltering = httpsFiltering,
                            browserUids = browserUids,
                            ipv6TproxyActive = isIpv6TproxyActive,
                            ipv4TproxyActive = isIpv4TproxyActive,
                            blockQuic = runtimeConfig.filterHttp3,
                            blockWebRtc = runtimeConfig.blockWebRtc,
                        )
                        if (ok && (runtimeConfig.proxyOutboundActive || runtimeConfig.tailscaleEnabled)) {
                            val initialSpec = configHelper.buildInitialTunnelSpec(
                                goTunnelAdapter = goTunnelAdapter,
                                whitelistUids = whitelistedUids,
                                proxyOutboundActive = runtimeConfig.proxyOutboundActive,
                            )
                            IptablesTunnelRules.syncTunnelRules(initialSpec)
                        }
                        isIpv4TproxyActive = isIpv4TproxyActive && IptablesManager.lastIpv4TproxyActive
                        isIpv6TproxyActive = isIpv6TproxyActive && IptablesManager.lastIpv6TproxyActive
                        isLiveWhitelistActive = isIpv4TproxyActive
                        if (!isIpv4TproxyActive && !isIpv6TproxyActive && RootTproxyClient.isConnected) {
                            RootTproxyClient.onDisconnected = null
                            RootTproxyClient.stop(this@RootProxyService)
                        }
                        ok
                    },
                    stopEngine = {
                        configHelper.tailscaleCoordinator.stopMonitor()
                        IptablesTunnelRules.clearActiveSpec()
                        RootTproxyClient.onDisconnected = null
                        RootTproxyClient.stop(this@RootProxyService)
                        sessionUidToken = ""
                        isIpv4TproxyActive = false
                        isIpv6TproxyActive = false
                        isLiveWhitelistActive = false
                        isBlockWebRtcActive = false
                        isProxyOutboundActive = false
                        goTunnelAdapter.stop()
                    },
                )

                if (!proxyStarted) {
                    Timber.e("Failed to start Root Proxy after ${retryManager.getMaxRetries()} attempts")
                    stopProxy()
                    showStartFailedNotification()
                    return@launch
                }

                if (isIpv4TproxyActive && IptablesManager.shell === app.pwhs.blockads.utils.LibsuRootShell) {
                    when (val outcome = RootTproxyClient.probeIpv4Tproxy()) {
                        TproxyProbeOutcome.PASSED -> {
                            Timber.d("IPv4 TPROXY data-plane self-test PASSED")
                        }
                        TproxyProbeOutcome.SKIPPED_OFFLINE -> {
                            Timber.d("IPv4 TPROXY data-plane self-test skipped (no active IPv4 route)")
                        }
                        TproxyProbeOutcome.FAILED -> {
                            Timber.w("IPv4 TPROXY data-plane self-test FAILED — falling back to iptables NAT REDIRECT")
                            IptablesManager.fallbackIpv4TproxyToNatRedirect(
                                this@RootProxyService,
                                whitelistUids = whitelistedUids,
                            )
                            isIpv4TproxyActive = false
                            isLiveWhitelistActive = false
                            if (!isIpv6TproxyActive && RootTproxyClient.isConnected) {
                                RootTproxyClient.onDisconnected = null
                                RootTproxyClient.stop(this@RootProxyService)
                            }
                        }
                    }
                }
                isIpv4TproxyActiveSnapshot = isIpv4TproxyActive
                isIpv6TproxyActiveSnapshot = isIpv6TproxyActive

                retryManager.reset()
                lastSyncedBlockedUids = initialBlockedUids.toSet()
                lastSyncedLanBlockedUids = initialLanBlockedUids.toSet()

                // Start the background /proc/net/udp snapshotter. The
                // engine's AppResolver reads from this snapshot instead
                // of doing an inline shell call per DNS query — needed
                // because iptables REDIRECT breaks getConnectionOwnerUid
                // and short-lived DNS sockets close before any on-demand
                // /proc/net read could see them.
                appNameResolver.startSnapshotter(serviceScope)

                _state.value = VpnState.RUNNING
                SystemUiSyncHelper.syncAll(this@RootProxyService)
                registerNetworkCallback()
                liveWatcherJobs.forEach { it.cancel() }
                liveWatcherJobs = configHelper.startLiveWatchers(
                    scope = serviceScope,
                    goTunnelAdapter = goTunnelAdapter,
                    whitelistUidsProvider = { whitelistedUids },
                    proxyOutboundActiveProvider = { isProxyOutboundActive },
                    canUseRootServiceTproxy = IptablesManager.shell === app.pwhs.blockads.utils.LibsuRootShell,
                )
                appPrefs.setVpnEnabled(true)
                if (!preserveUptimeOnRestart || startTimestamp == 0L) {
                    startTimestamp = System.currentTimeMillis()
                }
                preserveUptimeOnRestart = false
                Timber.d("Root Proxy mode active — DNS traffic redirected to :15353")

                updateNotification()
                startNotificationUpdates()

                // 4. Start watchdog
                startWatchdog()
            } catch (e: Exception) {
                Timber.e(e, "Failed to start Root Proxy mode")
                unregisterNetworkCallback()
                lastSyncedBlockedUids = null
                IptablesManager.teardownRules()
                stopSelf()
            }
        }
    }

    private fun stopProxy(showPausedNotification: Boolean = false) {
        if (_state.value == VpnState.STOPPING) return
        Timber.d("Stopping Root Proxy mode")
        _state.value = VpnState.STOPPING
        watchdogJob?.cancel()
        cancelNetworkFirewallSync()
        unregisterNetworkCallback()
        liveWatcherJobs.forEach { it.cancel() }
        liveWatcherJobs = emptyList()
        stopNotificationUpdates()
        appNameResolver.stopSnapshotter()
        lastSyncedBlockedUids = null
        missingBlockedPackages.clear()
        activeTunnelAdapter = null

        serviceScope.launch(Dispatchers.IO) {
            // Teardown iptables rules off the main thread to avoid UI jank
            configHelper.tailscaleCoordinator.stopMonitor()
            IptablesTunnelRules.clearActiveSpec()
            if (!iptablesTornDown) {
                IptablesManager.teardownRules()
                iptablesTornDown = true
            }
            RootTproxyClient.onDisconnected = null
            RootTproxyClient.stop(this@RootProxyService)
            sessionUidToken = ""
            foregroundDelegateResolver.clearCache()
            isIpv4TproxyActive = false
            isIpv6TproxyActive = false
            isIpv4TproxyActiveSnapshot = false
            isIpv6TproxyActiveSnapshot = false
            isLiveWhitelistActive = false
            isFilterHttp3Active = false
            isBlockWebRtcActive = false
            isProxyOutboundActive = false
            activeHttpsBrowserPackages = emptySet()
            goTunnelAdapter.stop()
            appPrefs.setVpnEnabled(false)
            startTimestamp = 0L
            _state.value = VpnState.STOPPED
            SystemUiSyncHelper.syncAll(this@RootProxyService)

            withContext(Dispatchers.Main) {
                if (showPausedNotification) {
                    stopForeground(STOP_FOREGROUND_DETACH)
                    showPausedNotification()
                } else {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                }
                stopSelf()
            }
        }
    }

    private fun pauseProxy() {
        Timber.d("Pausing Root Proxy for 1 hour")

        // Schedule resume after 1 hour
        val resumeWork = OneTimeWorkRequestBuilder<RootProxyResumeWorker>()
            .setInitialDelay(1, java.util.concurrent.TimeUnit.HOURS)
            .build()
        androidx.work.WorkManager.getInstance(this).enqueueUniqueWork(
            RootProxyResumeWorker.WORK_NAME,
            androidx.work.ExistingWorkPolicy.REPLACE,
            resumeWork
        )

        // Stop proxy and show paused notification
        stopProxy(showPausedNotification = true)
    }

    /**
     * Restart the Root Proxy service to apply new settings/filter changes
     * without requiring the user to manually stop and start.
     */
    private fun restartProxy() {
        if (_state.value == VpnState.RESTARTING) return
        val s = _state.value
        if (s != VpnState.RUNNING && s != VpnState.STARTING) return

        _state.value = VpnState.RESTARTING
        Timber.d("Restarting Root Proxy to apply new settings")

        watchdogJob?.cancel()
        cancelNetworkFirewallSync()
        unregisterNetworkCallback()
        liveWatcherJobs.forEach { it.cancel() }
        liveWatcherJobs = emptyList()
        stopNotificationUpdates()
        appNameResolver.stopSnapshotter()
        lastSyncedBlockedUids = null
        missingBlockedPackages.clear()

        serviceScope.launch(Dispatchers.IO) {
            // Stop IPv6 TPROXY relay & Go engine
            configHelper.tailscaleCoordinator.stopMonitor()
            IptablesTunnelRules.clearActiveSpec()
            RootTproxyClient.onDisconnected = null
            RootTproxyClient.stop(this@RootProxyService)
            sessionUidToken = ""
            foregroundDelegateResolver.clearCache()
            isIpv4TproxyActive = false
            isIpv6TproxyActive = false
            isIpv4TproxyActiveSnapshot = false
            isIpv6TproxyActiveSnapshot = false
            isLiveWhitelistActive = false
            isFilterHttp3Active = false
            isBlockWebRtcActive = false
            isProxyOutboundActive = false
            activeHttpsBrowserPackages = emptySet()
            goTunnelAdapter.stop()

            // Teardown iptables
            IptablesManager.teardownRules()

            // Brief delay to let resources clean up
            delay(1000L)

            // Restart
            preserveUptimeOnRestart = true
            _state.value = VpnState.STOPPED
            SystemUiSyncHelper.syncAll(this@RootProxyService)
            startProxy()
        }
    }

    /**
     * Watchdog monitors Go engine health every 10 seconds.
     * If the engine is dead, teardown iptables to prevent internet loss.
     */
    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = serviceScope.launch {
            while (isActive && _state.value == VpnState.RUNNING) {
                delay(10_000)
                if (!isActive || _state.value != VpnState.RUNNING) break
                // TODO: Check Go engine health
                // if (!goEngine.isRunning()) {
                //     Timber.w("Go engine died — tearing down iptables")
                //     IptablesManager.teardownRules()
                //     isRunning = false
                //     stopSelf()
                //     break
                // }

                // Check if privileged TPROXY root service died while TPROXY rules are active.
                if ((isIpv4TproxyActive || isIpv6TproxyActive) && !RootTproxyClient.isConnected) {
                    Timber.w("RootTproxyDnsService disconnected — recovering TPROXY relay or falling back to NAT")
                    recoverFromTproxyDisconnect()
                    continue
                }

                // Check if iptables rules are still active and keep per-app firewall in sync
                val rulesActive = IptablesManager.isActive() &&
                    (!isIpv6TproxyActive || IptablesManager.isIpv6TproxyActive())
                if (!rulesActive) {
                    Timber.w("iptables rules disappeared — re-applying")
                    firewallSyncMutex.withLock {
                        currentCoroutineContext().ensureActive()
                        if (_state.value == VpnState.RUNNING) {
                            val blockedUids = resolveBlockedUids(reloadRules = true)
                            val lanBlockedUids = resolveLanBlockedUidsFromManager()
                            currentCoroutineContext().ensureActive()
                            if (_state.value != VpnState.RUNNING) return@withLock
                            val ok = IptablesManager.setupRules(
                                this@RootProxyService,
                                whitelistUids = whitelistedUids,
                                blockedUids = blockedUids,
                                lanBlockedUids = lanBlockedUids,
                                httpsFiltering = isHttpsFilteringActive,
                                browserUids = activeBrowserUids,
                                ipv6TproxyActive = isIpv6TproxyActive,
                                ipv4TproxyActive = isIpv4TproxyActive,
                                blockQuic = isFilterHttp3Active,
                                blockWebRtc = isBlockWebRtcActive,
                            )
                            isIpv4TproxyActive = isIpv4TproxyActive && IptablesManager.lastIpv4TproxyActive
                            isIpv6TproxyActive = isIpv6TproxyActive && IptablesManager.lastIpv6TproxyActive
                            isLiveWhitelistActive = isIpv4TproxyActive
                            if (_state.value != VpnState.RUNNING) {
                                IptablesManager.teardownRules()
                                iptablesTornDown = true
                                lastSyncedBlockedUids = null
                                lastSyncedLanBlockedUids = null
                            } else {
                                if (ok) iptablesTornDown = false
                                lastSyncedBlockedUids = if (ok) blockedUids.toSet() else null
                                lastSyncedLanBlockedUids = if (ok) lanBlockedUids.toSet() else null
                                if (ok) registerNetworkCallback()
                            }
                        }
                    }
                } else {
                    syncFirewallIfNeeded(reloadRules = true)
                }
            }
        }
    }

    private fun generateSessionUidToken(): String {
        val bytes = ByteArray(8)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { String.format(Locale.US, "%02x", it) }
    }

    private fun scheduleTproxyRecovery() {
        if (_state.value != VpnState.RUNNING) return
        serviceScope.launch(Dispatchers.IO) {
            recoverFromTproxyDisconnect()
        }
    }

    private suspend fun recoverFromTproxyDisconnect() {
        tproxyRecoveryMutex.withLock {
            if (_state.value != VpnState.RUNNING) return
            if (!isIpv4TproxyActive && !isIpv6TproxyActive) return
            if (RootTproxyClient.isConnected) return

            val uidAddr = "127.0.0.1:${IptablesManager.LOCAL_DNS_UID_PORT}"
            val token = sessionUidToken.ifEmpty {
                generateSessionUidToken().also {
                    sessionUidToken = it
                    runCatching { goTunnelAdapter.engine.setStandaloneUIDToken(it) }
                }
            }
            val restarted = RootTproxyClient.start(
                context = this@RootProxyService,
                listenPort = IptablesManager.LOCAL_DNS6_TPROXY_PORT,
                forwardAddr = uidAddr,
                enableIpv4 = isIpv4TproxyActive,
                tagUid = true,
                uidToken = token,
            )
            if (restarted) {
                Timber.i("Recovered RootTproxyDnsService relay connection")
                return
            }

            Timber.e("Failed to recover RootTproxyDnsService — falling back to iptables NAT REDIRECT")
            RootTproxyClient.onDisconnected = null
            isIpv4TproxyActive = false
            isIpv6TproxyActive = false
            isIpv4TproxyActiveSnapshot = false
            isIpv6TproxyActiveSnapshot = false
            isLiveWhitelistActive = false
            firewallSyncMutex.withLock {
                if (_state.value != VpnState.RUNNING) return@withLock
                val blockedUids = resolveBlockedUids(reloadRules = false)
                val lanBlockedUids = resolveLanBlockedUidsFromManager()
                val ok = IptablesManager.setupRules(
                    this@RootProxyService,
                    whitelistUids = whitelistedUids,
                    blockedUids = blockedUids,
                    lanBlockedUids = lanBlockedUids,
                    httpsFiltering = isHttpsFilteringActive,
                    browserUids = activeBrowserUids,
                    ipv6TproxyActive = false,
                    ipv4TproxyActive = false,
                    blockQuic = isFilterHttp3Active,
                    blockWebRtc = isBlockWebRtcActive,
                )
                if (ok) {
                    iptablesTornDown = false
                    lastSyncedBlockedUids = blockedUids.toSet()
                    lastSyncedLanBlockedUids = lanBlockedUids.toSet()
                }
            }
        }
    }

    private fun resolveBlockedUidsFromManager(): List<Int> =
        resolveUidsForPackages(firewallManager?.getBlockedPackages().orEmpty())

    private fun resolveLanBlockedUidsFromManager(): List<Int> =
        resolveUidsForPackages(firewallManager?.getLanBlockedPackages().orEmpty())

    private fun resolveUidsForPackages(packages: Set<String>): List<Int> {
        if (packages.isEmpty()) return emptyList()

        val ownUid = applicationInfo.uid
        val whitelisted = whitelistedUids.toSet()
        return packages.mapNotNull { pkg ->
            try {
                packageManager.getApplicationInfo(pkg, 0).uid.also {
                    missingBlockedPackages.remove(pkg)
                }
            } catch (_: PackageManager.NameNotFoundException) {
                if (missingBlockedPackages.add(pkg)) {
                    Timber.w("Blocked app not found, skipping: $pkg")
                }
                null
            } catch (e: Exception) {
                Timber.w(e, "Failed to resolve UID for blocked app: $pkg")
                null
            }
        }
            .filter { uid ->
                uid > 0 &&
                    uid != ownUid &&
                    uid != 1000 &&
                    uid != 1073 &&
                    uid !in whitelisted
            }
            .distinct()
            .sorted()
    }

    private suspend fun resolveBlockedUids(reloadRules: Boolean): List<Int> {
        val firewallEnabled = try {
            appPrefs.firewallEnabled.first()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Failed to read firewallEnabled preference")
            false
        }
        if (!firewallEnabled) {
            firewallManager = null
            return emptyList()
        }

        val existing = firewallManager
        if (existing == null) {
            firewallManager = FirewallManager.create(this@RootProxyService, firewallRuleDao, appPrefs)
        } else if (reloadRules) {
            existing.loadRules()
        }
        return resolveBlockedUidsFromManager()
    }

    private suspend fun syncFirewallIfNeeded(reloadRules: Boolean) {
        firewallSyncMutex.withLock {
            currentCoroutineContext().ensureActive()
            if (_state.value != VpnState.RUNNING) return

            val targetUids = resolveBlockedUids(reloadRules = reloadRules)
            val targetLanUids = resolveLanBlockedUidsFromManager()
            currentCoroutineContext().ensureActive()
            if (_state.value != VpnState.RUNNING) return
            val targetSet = targetUids.toSet()
            val targetLanSet = targetLanUids.toSet()
            val previousSet = lastSyncedBlockedUids
            val previousLanSet = lastSyncedLanBlockedUids

            val hasRules = targetSet.isNotEmpty() || targetLanSet.isNotEmpty()
            val needsSync = when {
                previousSet == null || previousLanSet == null -> true
                targetSet != previousSet || targetLanSet != previousLanSet -> true
                hasRules && !IptablesManager.isFirewallActive() -> true
                else -> false
            }

            if (!needsSync) return

            currentCoroutineContext().ensureActive()
            val synced = IptablesManager.syncFirewallRules(this@RootProxyService, targetUids, targetLanUids)
            if (_state.value != VpnState.RUNNING) {
                IptablesManager.teardownRules()
                lastSyncedBlockedUids = null
                lastSyncedLanBlockedUids = null
                return
            }
            lastSyncedBlockedUids = if (synced) targetSet else null
            lastSyncedLanBlockedUids = if (synced) targetLanSet else null
        }
    }

    private fun scheduleNetworkFirewallSync() {
        if (_state.value != VpnState.RUNNING) return
        synchronized(networkSyncLock) {
            if (_state.value != VpnState.RUNNING) return
            if (networkSyncJob?.isActive == true) {
                networkSyncPending = true
                return
            }
            networkSyncPending = false
            networkSyncJob = serviceScope.launch {
                val self = currentCoroutineContext()[Job]
                try {
                    while (isActive && _state.value == VpnState.RUNNING) {
                        syncFirewallIfNeeded(reloadRules = false)
                        val runAgain = synchronized(networkSyncLock) {
                            if (networkSyncPending && _state.value == VpnState.RUNNING) {
                                networkSyncPending = false
                                true
                            } else {
                                if (networkSyncJob === self) {
                                    networkSyncJob = null
                                    networkSyncPending = false
                                }
                                false
                            }
                        }
                        if (!runAgain) break
                    }
                } finally {
                    synchronized(networkSyncLock) {
                        if (networkSyncJob === self) {
                            networkSyncJob = null
                            networkSyncPending = false
                        }
                    }
                }
            }
        }
    }

    private fun cancelNetworkFirewallSync() {
        synchronized(networkSyncLock) {
            networkSyncPending = false
            networkSyncJob?.cancel()
            networkSyncJob = null
        }
    }

    private fun registerNetworkCallback() {
        synchronized(networkCallbackLock) {
            if (isNetworkCallbackRegistered) return
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            try {
                cm.registerDefaultNetworkCallback(networkCallback)
                isNetworkCallbackRegistered = true
                Timber.d("Registered default network callback for Root Proxy firewall")
            } catch (e: Exception) {
                Timber.w(e, "Failed to register network callback in RootProxyService")
            }
        }
    }

    private fun unregisterNetworkCallback() {
        synchronized(networkCallbackLock) {
            if (!isNetworkCallbackRegistered) return
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            try {
                cm?.unregisterNetworkCallback(networkCallback)
                Timber.d("Unregistered default network callback")
            } catch (e: Exception) {
                Timber.w(e, "Failed to unregister network callback in RootProxyService")
            } finally {
                isNetworkCallbackRegistered = false
            }
        }
    }

    override fun onDestroy() {
        Timber.d("RootProxyService onDestroy — teardown iptables if needed")
        _state.value = VpnState.STOPPED
        startTimestamp = 0L
        watchdogJob?.cancel()
        cancelNetworkFirewallSync()
        unregisterNetworkCallback()
        liveWatcherJobs.forEach { it.cancel() }
        liveWatcherJobs = emptyList()
        stopNotificationUpdates()
        lastSyncedBlockedUids = null
        missingBlockedPackages.clear()
        if (::appNameResolver.isInitialized) appNameResolver.stopSnapshotter()
        if (::foregroundDelegateResolver.isInitialized) foregroundDelegateResolver.clearCache()
        if (::configHelper.isInitialized) configHelper.tailscaleCoordinator.stopMonitor()
        IptablesTunnelRules.clearActiveSpec()
        RootTproxyClient.onDisconnected = null
        RootTproxyClient.stop(this)
        sessionUidToken = ""
        isIpv4TproxyActive = false
        isIpv6TproxyActive = false
        isLiveWhitelistActive = false
        isFilterHttp3Active = false
        isBlockWebRtcActive = false
        isProxyOutboundActive = false
        activeHttpsBrowserPackages = emptySet()
        val adapterToStop = if (::goTunnelAdapter.isInitialized) goTunnelAdapter else null
        val shouldTeardown = !iptablesTornDown
        iptablesTornDown = true
        if (shouldTeardown || adapterToStop != null) {
            CoroutineScope(Dispatchers.IO).launch {
                if (shouldTeardown) {
                    IptablesManager.teardownRules()
                }
                adapterToStop?.stop()
            }
        }
        activeTunnelAdapter = null
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep iptables active while the foreground service continues running.
        Timber.d("RootProxyService onTaskRemoved — keeping foreground proxy running (state=${_state.value})")
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ── Notification ───────────────────────────────────────────────

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Root Proxy Mode",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows when Root Proxy ad blocker is active"
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        
        val stopIntent = Intent(this, RootProxyService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = Intent(this, RootProxyService::class.java).apply {
            action = ACTION_PAUSE_1H
        }
        val pausePendingIntent = PendingIntent.getService(
            this, 2, pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val text = if (isRunning) {
            getString(R.string.vpn_notification_blocked_today, todayBlockedCount)
        } else {
            getString(R.string.root_proxy_notification_text)
        }

        builder
            .setContentTitle(getString(R.string.vpn_notification_title))
            .setContentText(text)
            .setSmallIcon(
                if (isRunning) R.drawable.ic_notif_shield_active
                else R.drawable.ic_notif_shield_connecting
            )
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)

        if (isRunning && startTimestamp > 0L) {
            builder
                .setWhen(startTimestamp)
                .setShowWhen(true)
                .setUsesChronometer(true)
        }

        return builder
            .addAction(
                Notification.Action.Builder(
                    null, getString(R.string.vpn_notification_action_pause), pausePendingIntent
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    null, getString(R.string.vpn_notification_action_stop), stopPendingIntent
                ).build()
            )
            .setOngoing(true)
            .build()
    }
    
    private fun showPausedNotification() {
        createNotificationChannel()

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val startIntent = Intent(this, RootProxyService::class.java).apply {
            action = ACTION_START
        }
        val startPendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                this, 3, startIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                this, 3, startIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notification = builder
            .setContentTitle(getString(R.string.vpn_paused_title))
            .setContentText(getString(R.string.vpn_paused_text))
            .setSmallIcon(R.drawable.ic_notif_shield_paused)
            .setOngoing(false)
            .setContentIntent(pendingIntent)
            .addAction(
                Notification.Action.Builder(
                    null, getString(R.string.vpn_stopped_action_enable), startPendingIntent
                ).build()
            )
            .build()

        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.notify(NOTIFICATION_ID, notification)
    }
    
    private fun showStartFailedNotification() {
        createNotificationChannel()

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val retryIntent = Intent(this, RootProxyService::class.java).apply {
            action = ACTION_START
        }
        val retryPendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                this, 4, retryIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                this, 4, retryIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notification = builder
            .setContentTitle(getString(R.string.root_proxy_start_failed_title))
            .setContentText(getString(R.string.root_proxy_start_failed_text))
            .setStyle(Notification.BigTextStyle().bigText(getString(R.string.root_proxy_start_failed_text)))
            .setSmallIcon(R.drawable.ic_notif_shield_error)
            .setOngoing(false)
            .setContentIntent(pendingIntent)
            .addAction(
                Notification.Action.Builder(
                    null, getString(R.string.vpn_stopped_action_enable), retryPendingIntent
                ).build()
            )
            .build()

        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    private fun startNotificationUpdates() {
        notificationUpdateJob?.cancel()

        notificationUpdateJob = serviceScope.launch {
            val powerManager = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            try {
                dnsLogDao.getBlockedCountSince(startOfDayMillis())
                    .distinctUntilChanged()
                    .conflate()
                    .collect { count ->
                        if (!isRunning) return@collect
                        todayBlockedCount = count
                        if (powerManager.isInteractive) {
                            updateNotification()
                            delay(1_500L)
                        }
                    }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    Timber.e(e, "Error updating notification in RootProxyService")
                }
            }
        }
    }

    private fun stopNotificationUpdates() {
        notificationUpdateJob?.cancel()
        notificationUpdateJob = null
    }

    private fun updateNotification() {
        val notification = buildNotification()
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    private fun formatUptime(millis: Long): String {
        val totalSeconds = millis / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.getDefault(), "%d:%02d", minutes, seconds)
        }
    }
}
