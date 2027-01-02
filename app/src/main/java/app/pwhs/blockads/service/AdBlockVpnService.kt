package app.pwhs.blockads.service

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import app.pwhs.blockads.data.dao.ConfigDao
import app.pwhs.blockads.data.dao.DnsLogDao
import app.pwhs.blockads.data.dao.FirewallRuleDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.service.vpn.PrivateDnsMonitor
import app.pwhs.blockads.service.vpn.StartupConfig
import app.pwhs.blockads.service.vpn.TunnelResult
import app.pwhs.blockads.service.vpn.VpnConnectionSupervisor
import app.pwhs.blockads.service.vpn.VpnEngineCoordinator
import app.pwhs.blockads.service.vpn.VpnNotificationManager
import app.pwhs.blockads.service.vpn.VpnSessionController
import app.pwhs.blockads.service.vpn.VpnSessionEngine
import app.pwhs.blockads.service.vpn.VpnSessionHost
import app.pwhs.blockads.service.vpn.VpnStatusStore
import app.pwhs.blockads.service.vpn.VpnTunnelBuilder
import app.pwhs.blockads.utils.AppNameResolver
import app.pwhs.blockads.utils.BatteryMonitor
import app.pwhs.blockads.utils.VpnUtils
import app.pwhs.blockads.utils.startOfDayMillis
import app.pwhs.blockads.service.SystemUiSyncHelper
import app.pwhs.blockads.worker.VpnResumeWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.TimeUnit

class AdBlockVpnService : VpnService() {

    companion object {
        const val ACTION_START = "app.pwhs.blockads.START_VPN"
        const val ACTION_STOP = "app.pwhs.blockads.STOP_VPN"
        const val ACTION_PAUSE_1H = "app.pwhs.blockads.PAUSE_VPN_1H"
        const val ACTION_RESTART = "app.pwhs.blockads.RESTART_VPN"
        const val EXTRA_STARTED_FROM_BOOT = "extra_started_from_boot"

        internal val status = VpnStatusStore()
        val state: StateFlow<VpnState> = status.state.asStateFlow()

        val isRunning: Boolean get() = status.state.value == VpnState.RUNNING
        val isConnecting: Boolean get() = status.state.value == VpnState.STARTING
        val isRestarting: Boolean get() = status.state.value == VpnState.RESTARTING
        val isStopping: Boolean get() = status.state.value == VpnState.STOPPING

        var startTimestamp: Long
            get() = status.startTimestamp
            set(value) { status.startTimestamp = value }
        var lastStoppedTimestamp: Long
            get() = status.lastStoppedTimestamp
            set(value) { status.lastStoppedTimestamp = value }

        val privateDnsStrict: StateFlow<Boolean> = status.privateDnsStrict.asStateFlow()

        @Volatile
        var socketProtector: ((java.net.Socket) -> Boolean)? = null

        @Volatile
        var tunnelSocketProtector: tunnel.SocketProtector? = null

        fun updatePrivateDnsState(linkProperties: android.net.LinkProperties?) {
            status.privateDnsStrict.value = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                linkProperties?.privateDnsServerName != null
        }

        fun requestRestart(context: Context) {
            val s = status.state.value
            if (s == VpnState.RUNNING || s == VpnState.STARTING) {
                context.startService(Intent(context, AdBlockVpnService::class.java).apply { action = ACTION_RESTART })
            }
        }

        fun start(context: Context) {
            context.startService(Intent(context, AdBlockVpnService::class.java).apply { action = ACTION_START })
        }

        fun stop(context: Context) {
            context.startService(Intent(context, AdBlockVpnService::class.java).apply { action = ACTION_STOP })
        }

        var activeTunnelAdapter: GoTunnelAdapter? = null
            internal set
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var ipv6ReconcileJob: kotlinx.coroutines.Job? = null
    private lateinit var filterRepo: FilterListRepository
    private lateinit var appPrefs: AppPreferences
    private lateinit var dnsLogDao: DnsLogDao
    private lateinit var goTunnelAdapter: GoTunnelAdapter
    private lateinit var batteryMonitor: BatteryMonitor
    private lateinit var notificationHelper: NotificationHelper
    private lateinit var vpnNotificationManager: VpnNotificationManager
    private lateinit var tunnelBuilder: VpnTunnelBuilder
    private lateinit var connectionSupervisor: VpnConnectionSupervisor
    private lateinit var engineCoordinator: VpnEngineCoordinator
    private lateinit var firewallRuleDao: FirewallRuleDao
    private lateinit var configDao: ConfigDao
    private lateinit var customDnsRuleDao: app.pwhs.blockads.data.dao.CustomDnsRuleDao
    private lateinit var appNameResolver: AppNameResolver
    private lateinit var session: VpnSessionController
    private lateinit var privateDnsMonitor: PrivateDnsMonitor
    private lateinit var geoIpManager: app.pwhs.blockads.data.geoip.GeoIpManager

    val connectingPhase: String get() = if (::session.isInitialized) session.connectingPhase else ""

    @Volatile private var isRecordDnsLogsEnabled = true

    override fun onCreate() {
        super.onCreate()
        socketProtector = { socket ->
            try {
                protect(socket)
            } catch (_: Exception) {
                false
            }
        }
        tunnelSocketProtector = tunnel.SocketProtector { fd ->
            try {
                protect(fd.toInt())
            } catch (_: Exception) {
                false
            }
        }
        val koin = org.koin.java.KoinJavaComponent.getKoin()
        filterRepo = koin.get()
        appPrefs = koin.get()
        dnsLogDao = koin.get()
        firewallRuleDao = koin.get()
        configDao = koin.get()
        customDnsRuleDao = koin.get()
        geoIpManager = koin.get()

        appNameResolver = AppNameResolver(this)
        batteryMonitor = BatteryMonitor(this)
        notificationHelper = NotificationHelper(this, appPrefs)
        vpnNotificationManager = VpnNotificationManager(applicationContext)
        tunnelBuilder = VpnTunnelBuilder(
            vpnService = this,
            appPrefs = appPrefs,
            hasLanFirewallRulesProvider = {
                ::session.isInitialized && session.firewallManager?.getLanBlockedPackages()?.isNotEmpty() == true
            }
        )
        engineCoordinator = VpnEngineCoordinator(this, appPrefs, filterRepo, firewallRuleDao)

        goTunnelAdapter = GoTunnelAdapter(
            context = this,
            filterRepo = filterRepo,
            dnsLogDao = dnsLogDao,
            scope = serviceScope,
            appNameResolver = appNameResolver,
            firewallManagerProvider = { session.firewallManager },
            recordLogProvider = { isRecordDnsLogsEnabled },
        )
        activeTunnelAdapter = goTunnelAdapter

        connectionSupervisor = VpnConnectionSupervisor(
            context = this,
            scope = serviceScope,
            appPrefs = appPrefs,
            batteryMonitor = batteryMonitor,
            isRunningProvider = { isRunning },
            isIdleProvider = { !isRunning && !isConnecting && !isRestarting && !isStopping },
            socketProtector = { socket -> protect(socket) },
            isEngineRunning = { goTunnelAdapter.isEngineRunning() },
            onTearDownForRestart = { session.tearDownForRestart() },
            onStartVpn = { session.startFromSupervisor() },
            onPhaseChanged = { phase ->
                session.connectingPhase = phase
                status.phase.value = phase
            },
            onRefreshStats = {
                session.todayBlockedCount = dnsLogDao.getBlockedCountSinceSync(startOfDayMillis())
            },
            onUpdateNotification = { updateNotification() },
            blockedCountFlowProvider = { dnsLogDao.getBlockedCountSince(startOfDayMillis()) },
            onBlockedCountUpdated = { count -> session.todayBlockedCount = count },
            onLinkPropertiesChanged = { linkProperties ->
                if (::privateDnsMonitor.isInitialized) {
                    privateDnsMonitor.refresh(linkProperties)
                } else {
                    updatePrivateDnsState(linkProperties)
                }
                serviceScope.launch {
                    engineCoordinator.handleLinkPropertiesChanged(goTunnelAdapter, linkProperties)
                }
                scheduleIpv6RouteReconcile()
                scheduleLanRouteReconcile()
            },
            onPhysicalNetworkLostChanged = { lost -> session.onPhysicalNetworkLostChanged(lost) },
            onNetworkActiveChanged = { _ ->
                try {
                    // Always set underlying networks to null so Android OS dynamically uses the
                    // system default network (Wi-Fi, Cellular, etc.). Passing an explicit single-network
                    // array locks the VPN to that transport, causing Samsung OneUI and Android SystemUI
                    // to hide the Wi-Fi icon when turning on Wi-Fi while on mobile data.
                    setUnderlyingNetworks(null)
                    Timber.d("Reset underlying network to system default (null)")
                    if (isRunning && ::goTunnelAdapter.isInitialized) {
                        serviceScope.launch {
                            engineCoordinator.reloadDns(goTunnelAdapter)
                        }
                    }
                } catch (e: Exception) {
                    Timber.w(e, "Failed to set underlying network")
                }
            },
            onRequestRestart = { requestRestart(this@AdBlockVpnService) }
        )
        session = VpnSessionController(
            scope = serviceScope,
            status = status,
            host = sessionHost,
            engine = sessionEngine,
            network = connectionSupervisor,
            appPrefs = appPrefs,
            dnsLogDao = dnsLogDao,
            nextMilestoneThreshold = notificationHelper::nextMilestoneThreshold,
            establishTunnel = tunnelBuilder::establish,
        )
        privateDnsMonitor = PrivateDnsMonitor(
            context = this,
            status = status,
            isVpnRunning = { isRunning },
            onPrivateDnsCleared = { session.restart() },
        )
        privateDnsMonitor.start()
        connectionSupervisor.initializeNetworkMonitor()

        serviceScope.launch {
            appPrefs.recordDnsLogs.collect { enabled ->
                isRecordDnsLogsEnabled = enabled
                if (::goTunnelAdapter.isInitialized) goTunnelAdapter.setConnLogEnabled(enabled)
            }
        }
        serviceScope.launch {
            appPrefs.blockDohBypass.collect { enabled ->
                if (::goTunnelAdapter.isInitialized) goTunnelAdapter.setBlockDohBypass(enabled)
            }
        }
        serviceScope.launch {
            appPrefs.blockWebRtcLeak.collect { enabled ->
                if (::goTunnelAdapter.isInitialized) goTunnelAdapter.setBlockWebRtc(enabled)
            }
        }
        serviceScope.launch {
            appPrefs.preferredIPType.collect { ipType ->
                if (::goTunnelAdapter.isInitialized) goTunnelAdapter.setPreferredIPType(ipType)
            }
        }
        serviceScope.launch {
            kotlinx.coroutines.flow.combine(
                appPrefs.useSystemDnsOnTrustedEnabled,
                appPrefs.trustedSsids,
                TrustedNetworkManager.wifiInfoFlow
            ) { enabled, ssids, wifiInfo -> Triple(enabled, ssids, wifiInfo) }
                .distinctUntilChanged()
                .collect {
                    if (isRunning && ::goTunnelAdapter.isInitialized) {
                        engineCoordinator.reloadDns(goTunnelAdapter)
                    }
                }
        }
        serviceScope.launch {
            kotlinx.coroutines.flow.combine(
                configDao.getActiveFlow(),
                customDnsRuleDao.getAllFlow(),
                appPrefs.firewallEnabled,
                firewallRuleDao.getAll()
            ) { activeConfig, customRules, firewallEnabled, firewallRules ->
                Triple(activeConfig, customRules, firewallEnabled to firewallRules)
            }.collect { (activeConfig, customRules, firewallPair) ->
                if (::goTunnelAdapter.isInitialized) {
                    val (fwEnabled, fwRules) = firewallPair
                    val lanFirewallLines = LanFirewallRuleBuilder.buildRulesetLines(
                        context = this@AdBlockVpnService,
                        firewallEnabled = fwEnabled,
                        rules = fwRules
                    )
                    val userRuleLines = customRules
                        .filter {
                            it.isEnabled &&
                                it.ruleType != app.pwhs.blockads.data.entities.RuleType.COMMENT &&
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
                    val count = goTunnelAdapter.setRulesetConfig(merged)
                    Timber.d(
                        "Active ruleset config updated in Go engine: %s + %d LAN firewall + %d user rules (%d total)",
                        activeConfig?.name,
                        lanFirewallLines.size,
                        userRuleLines.size,
                        count
                    )
                }
            }
        }
        serviceScope.launch {
            geoIpManager.updateEvents.collect {
                if (::goTunnelAdapter.isInitialized) {
                    Timber.i("GeoIP database updated on disk, reloading Go engine")
                    goTunnelAdapter.reloadGeoIp()
                }
            }
        }
    }

    private var isPaused = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val startedFromBoot = intent?.getBooleanExtra(EXTRA_STARTED_FROM_BOOT, false) ?: false
        Timber.i(
            "VPN onStartCommand: action=${intent?.action ?: "null (system restart)"}, flags=$flags, startId=$startId, fromBoot=$startedFromBoot"
        )
        return when (intent?.action) {
            ACTION_STOP -> { isPaused = false; session.stop(); START_NOT_STICKY }
            ACTION_PAUSE_1H -> { pauseVpn(); START_NOT_STICKY }
            ACTION_RESTART -> { isPaused = false; session.restart(); START_STICKY }
            else -> { isPaused = false; session.start(startedFromBoot); START_STICKY }
        }
    }

    private fun pauseVpn() {
        Timber.d("Pausing VPN for 1 hour")
        isPaused = true
        WorkManager.getInstance(this).enqueueUniqueWork(
            VpnResumeWorker.WORK_NAME,
            androidx.work.ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<VpnResumeWorker>().setInitialDelay(1, TimeUnit.HOURS).build()
        )
        session.stop(
            showStoppedNotification = false,
            onStopped = { vpnNotificationManager.showPausedNotification() }
        )
    }

    override fun onRevoke() {
        if (!session.onRevoke()) return
        super.onRevoke()
    }

    override fun onDestroy() {
        Timber.w("VPN service onDestroy called (state=${status.state.value})")
        if (::privateDnsMonitor.isInitialized) {
            privateDnsMonitor.stop()
        }
        if (::engineCoordinator.isInitialized) {
            engineCoordinator.stopTailscaleMonitor()
        }
        activeTunnelAdapter = null
        socketProtector = null
        tunnelSocketProtector = null
        session.onDestroy()
        super.onDestroy()
    }

    private fun buildCurrentNotification(): Notification {
        return vpnNotificationManager.buildForegroundNotification(
            state = status.state.value,
            isConnecting = isConnecting,
            isReconnecting = session.isReconnecting,
            isStopping = isStopping,
            isRunning = isRunning,
            connectingPhase = session.connectingPhase,
            retryCount = session.retryManager.getRetryCount(),
            maxRetries = session.retryManager.getMaxRetries(),
            vpnStartTime = session.vpnStartTime,
            todayBlockedCount = session.todayBlockedCount,
            isPhysicalNetworkLost = session.isPhysicalNetworkLost
        )
    }

    private fun updateNotification() {
        if (status.state.value == VpnState.STOPPED) return
        val notification = buildCurrentNotification()
        vpnNotificationManager.updateNotification(notification)
        SystemUiSyncHelper.syncAll(this)
    }

    private val sessionHost = object : VpnSessionHost {
        override fun getString(resId: Int): String = this@AdBlockVpnService.getString(resId)

        override fun enterForeground() {
            vpnNotificationManager.createChannels()
            startForeground(VpnNotificationManager.NOTIFICATION_ID, buildCurrentNotification())
        }

        override fun updateNotification() = this@AdBlockVpnService.updateNotification()
        override fun showRevokedNotification() = vpnNotificationManager.showRevokedNotification()
        override fun showStartFailure(result: TunnelResult) = vpnNotificationManager.showStartFailure(result)
        override fun cancelWireGuardConfigIssue() = VpnNotificationManager.cancelWireGuardConfigIssue(this@AdBlockVpnService)
        override fun showStoppedNotification() = vpnNotificationManager.showStoppedNotification()

        override fun stopForeground(removeNotification: Boolean) =
            this@AdBlockVpnService.stopForeground(if (removeNotification) STOP_FOREGROUND_REMOVE else STOP_FOREGROUND_DETACH)

        override fun stopSelf() = this@AdBlockVpnService.stopSelf()

        override fun refreshPrivateDnsState() {
            if (::privateDnsMonitor.isInitialized) {
                privateDnsMonitor.refresh()
            } else {
                runCatching {
                    val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                    updatePrivateDnsState(cm.activeNetwork?.let { cm.getLinkProperties(it) })
                }
            }
        }

        override fun broadcastWidgetUpdate() = SystemUiSyncHelper.syncAll(this@AdBlockVpnService)
        override fun logBatteryStatus() = batteryMonitor.logBatteryStatus()

        override fun scheduleStopFinalization(onFinalized: () -> Unit) =
            VpnUtils.scheduleStopFinalization(applicationContext, onFinalized)

        override fun onFullyStopped() = SystemUiSyncHelper.syncAll(applicationContext)
    }

    private val sessionEngine = object : VpnSessionEngine {
        override suspend fun prepareStartupConfig(): StartupConfig = engineCoordinator.prepareStartupConfig()

        override suspend fun configure(config: StartupConfig) =
            engineCoordinator.configureEngine(goTunnelAdapter, config)

        override fun startFilterUpdateWatcher(scope: CoroutineScope) =
            engineCoordinator.startFilterUpdateWatcher(scope, goTunnelAdapter)

        override suspend fun startTunnel(
            vpnInterface: ParcelFileDescriptor,
            resolvedWgConfigJson: String,
            httpsFilteringEnabled: Boolean,
        ) = engineCoordinator.startTunnel(
            goTunnelAdapter = goTunnelAdapter,
            vpnInterface = vpnInterface,
            resolvedWgConfigJson = resolvedWgConfigJson,
            httpsFilteringEnabled = httpsFilteringEnabled,
            certDir = filesDir.absolutePath,
            socketProtector = { fd ->
                try {
                    protect(fd)
                } catch (e: Exception) {
                    Timber.e(e, "Failed to protect socket $fd")
                    false
                }
            }
        )

        override fun stop() = goTunnelAdapter.stop()
    }

    private fun scheduleIpv6RouteReconcile() {
        if (!isRunning || !::tunnelBuilder.isInitialized) return
        val currentTunIpv6 = tunnelBuilder.lastDirectAllowIpv6 ?: return
        ipv6ReconcileJob?.cancel()
        ipv6ReconcileJob = serviceScope.launch {
            // Wait for DHCP/SLAAC to settle on the new network before rebuilding TUN.
            kotlinx.coroutines.delay(1500L)
            if (!isRunning) return@launch
            if (appPrefs.preferredIPType.first() != AppPreferences.PREFERRED_IP_AUTO) return@launch
            val nowHasIpv6 = app.pwhs.blockads.utils.NetworkInfoHelper.hasRoutableIpv6(this@AdBlockVpnService)
            if (tunnelBuilder.lastDirectAllowIpv6 == currentTunIpv6 && currentTunIpv6 != nowHasIpv6) {
                Timber.d("Physical network IPv6 changed ($currentTunIpv6 -> $nowHasIpv6); restarting VPN to reconcile TUN routes")
                session.restart()
            }
        }
    }

    private var lanReconcileJob: kotlinx.coroutines.Job? = null

    private fun scheduleLanRouteReconcile() {
        if (!isRunning || !::tunnelBuilder.isInitialized) return
        lanReconcileJob?.cancel()
        lanReconcileJob = serviceScope.launch {
            // Wait for DHCP to publish the new physical subnet before comparing tunnel routes.
            kotlinx.coroutines.delay(1500L)
            if (isRunning && tunnelBuilder.hasDirectLanSubnetsChanged()) {
                Timber.d("Physical LAN subnet changed; restarting VPN to reconcile Tailscale LAN bypass")
                session.restart()
            }
        }
    }

    fun protectSocket(fd: Int): Boolean {
        return protect(fd)
    }
}
