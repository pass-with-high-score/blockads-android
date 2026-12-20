package app.pwhs.blockads.ui

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import app.pwhs.blockads.BuildConfig
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.ui.about.AboutScreen
import app.pwhs.blockads.ui.appearance.AppearanceLanguageScreen
import app.pwhs.blockads.ui.appearance.AppearanceNavigationScreen
import app.pwhs.blockads.ui.appearance.AppearanceThemeScreen
import app.pwhs.blockads.ui.appmanagement.AppManagementScreen
import app.pwhs.blockads.ui.data.AboutKey
import app.pwhs.blockads.ui.data.AppManagementKey
import app.pwhs.blockads.ui.data.AppearanceLanguageKey
import app.pwhs.blockads.ui.data.AppearanceNavigationKey
import app.pwhs.blockads.ui.data.AppearanceThemeKey
import app.pwhs.blockads.ui.browser.BrowserActivity
import app.pwhs.blockads.ui.browser.BrowserScreen
import app.pwhs.blockads.ui.browser.elementrules.ElementRulesScreen
import app.pwhs.blockads.ui.data.BottomBarScreen
import app.pwhs.blockads.ui.data.BrowserKey
import app.pwhs.blockads.ui.data.DeepLinkNavigator
import app.pwhs.blockads.ui.data.DeepLinkTarget
import app.pwhs.blockads.ui.data.ElementRulesKey
import app.pwhs.blockads.ui.data.DnsProviderKey
import app.pwhs.blockads.ui.data.DomainRulesKey
import app.pwhs.blockads.ui.data.FilterDetailKey
import app.pwhs.blockads.ui.data.FilterOverlapKey
import app.pwhs.blockads.ui.data.FilterKey
import app.pwhs.blockads.ui.data.FireWallKey
import app.pwhs.blockads.ui.data.FirewallSettingsKey
import app.pwhs.blockads.ui.data.HomeKey
import app.pwhs.blockads.ui.data.HttpsDebugLogsKey
import app.pwhs.blockads.ui.data.HttpsFilteringKey
import app.pwhs.blockads.ui.data.HttpsSettingsKey
import app.pwhs.blockads.ui.data.HttpsSkippedDomainsKey
import app.pwhs.blockads.ui.data.CertInstallationWizardKey
import app.pwhs.blockads.ui.data.AiShieldKey
import app.pwhs.blockads.ui.data.GeoIpKey
import app.pwhs.blockads.ui.settings.aishield.AiShieldScreen
import app.pwhs.blockads.ui.httpsfiltering.wizard.CertInstallationWizardScreen
import app.pwhs.blockads.ui.settings.geoip.GeoIpScreen
import app.pwhs.blockads.ui.data.LogsKey
import app.pwhs.blockads.ui.data.SettingsKey
import app.pwhs.blockads.ui.data.StatisticsKey
import app.pwhs.blockads.ui.data.TrustedNetworksKey
import app.pwhs.blockads.ui.data.WireGuardEditKey
import app.pwhs.blockads.ui.data.ProxyVpnKey
import app.pwhs.blockads.ui.data.ProtonVpnKey
import app.pwhs.blockads.ui.data.ProxyEditKey
import app.pwhs.blockads.ui.data.VpnSettingsKey
import app.pwhs.blockads.ui.data.WireGuardImportKey
import app.pwhs.blockads.ui.data.TailscaleKey
import app.pwhs.blockads.ui.data.UpdatesKey
import app.pwhs.blockads.ui.tailscale.TailscaleScreen
import app.pwhs.blockads.ui.updates.UpdatesScreen
import app.pwhs.blockads.ui.proxyvpn.edit.ProxyEditScreen
import app.pwhs.blockads.ui.dnsprovider.DnsProviderScreen
import app.pwhs.blockads.ui.domainrules.DomainRulesScreen
import app.pwhs.blockads.ui.filter.FilterSetupScreen
import app.pwhs.blockads.ui.filter.detail.FilterDetailScreen
import app.pwhs.blockads.ui.filter.overlap.FilterOverlapScreen
import app.pwhs.blockads.ui.firewall.FirewallScreen
import app.pwhs.blockads.ui.firewall.settings.FirewallSettingsScreen
import app.pwhs.blockads.ui.component.BlockAdsNavigationBar
import app.pwhs.blockads.ui.component.BlockAdsNavigationRail
import app.pwhs.blockads.ui.component.LiquidGlassPreset
import app.pwhs.blockads.ui.component.LocalFloatingBottomBarPadding
import app.pwhs.blockads.ui.component.LocalLiquidGlassBackdrop
import app.pwhs.blockads.ui.component.LocalLiquidGlassPreset
import app.pwhs.blockads.ui.component.LocalTabReselectTrigger
import app.pwhs.blockads.ui.component.PostCrashReportSheet
import app.pwhs.blockads.ui.component.PostCrashSubmission
import app.pwhs.blockads.utils.DiagnosticAttachmentBuilder
import app.pwhs.blockads.ui.component.liquidGlassBackdropSource
import app.pwhs.blockads.ui.component.rememberIsExpandedLayout
import app.pwhs.blockads.ui.component.rememberLiquidGlassBackdropState
import app.pwhs.blockads.ui.home.HomeScreen
import app.pwhs.blockads.ui.home.component.FeatureBadgeKind
import app.pwhs.blockads.ui.home.component.HomeFeatureTipType
import app.pwhs.blockads.ui.httpsfiltering.HttpsDebugLogsScreen
import app.pwhs.blockads.ui.httpsfiltering.HttpsFilteringScreen
import app.pwhs.blockads.ui.httpsfiltering.HttpsFilteringSettingsScreen
import app.pwhs.blockads.ui.httpsfiltering.HttpsSkippedDomainsScreen
import app.pwhs.blockads.ui.logs.LogsScreen
import app.pwhs.blockads.ui.settings.SettingsDetailPane
import app.pwhs.blockads.ui.settings.SettingsScreen
import app.pwhs.blockads.ui.statistics.StatisticsScreen
import app.pwhs.blockads.ui.wireguard.WireGuardEditScreen
import app.pwhs.blockads.ui.proxyvpn.ProxyVpnScreen
import app.pwhs.blockads.ui.update.AppUpdateDialog
import app.pwhs.blockads.ui.update.findActivity
import app.pwhs.blockads.ui.vpnsettings.VpnSettingsScreen
import app.pwhs.blockads.update.AppUpdateController
import app.pwhs.blockads.update.UpdateChannel
import app.pwhs.blockads.update.UpdateState
import app.pwhs.blockads.utils.AnalyticsTracker
import app.pwhs.blockads.utils.CrashReportingManager
import app.pwhs.blockads.utils.LocalCrashCapture
import app.pwhs.blockads.utils.PendingCrashReport
import app.pwhs.blockads.ui.data.resolveTrackedScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

@SuppressLint("UnusedMaterial3ScaffoldPaddingParameter")
@Composable
fun HomeApp(
    onRequestVpnPermission: () -> Unit = {},
    onShowVpnConflictDialog: () -> Unit = {}
) {
    val context = LocalContext.current
    val appPrefs: AppPreferences = koinInject()
    val updateController: AppUpdateController = koinInject()
    val updateState by updateController.state.collectAsStateWithLifecycle()
    val showUpdateDialog by updateController.dialogVisible.collectAsStateWithLifecycle()
    val updateScope = androidx.compose.runtime.rememberCoroutineScope()
    var pendingCrashReport by remember { mutableStateOf<PendingCrashReport?>(null) }

    LaunchedEffect(Unit) {
        pendingCrashReport = withContext(Dispatchers.IO) {
            LocalCrashCapture.readPending(context)
        }
    }

    LaunchedEffect(Unit) {
        if (updateController.supportsInAppUpdate) {
            val savedChannel = appPrefs.getUpdateChannelSnapshot()
            val channel = if (savedChannel != null) {
                UpdateChannel.fromId(savedChannel)
            } else {
                UpdateChannel.fromVersionName(BuildConfig.VERSION_NAME)
            }
            updateController.checkForUpdate(channel = channel, manual = false)
        }
    }
    val bottomNavLabelMode by appPrefs.bottomNavLabelMode.collectAsStateWithLifecycle(
        initialValue = AppPreferences.NAV_LABEL_MODE_ALWAYS,
    )
    val bottomNavTabsRaw by appPrefs.bottomNavTabs.collectAsStateWithLifecycle(
        initialValue = null,
    )
    val firewallEnabled by appPrefs.firewallEnabled.collectAsStateWithLifecycle(
        initialValue = false,
    )
    val secondaryTab by appPrefs.bottomNavSecondaryTab.collectAsStateWithLifecycle(
        initialValue = AppPreferences.BOTTOM_NAV_TAB_AUTO,
    )
    val navRailPosition by appPrefs.navRailPosition.collectAsStateWithLifecycle(
        initialValue = AppPreferences.NAV_POSITION_LEFT,
    )
    val floatingCapsuleNav by appPrefs.floatingCapsuleNav.collectAsStateWithLifecycle(
        initialValue = false,
    )
    val liquidGlassPreset by appPrefs.liquidGlassPreset.collectAsStateWithLifecycle(
        initialValue = AppPreferences.GLASS_PRESET_BALANCED,
    )
    val homeStack = rememberNavBackStack(HomeKey)
    val filterStack = rememberNavBackStack(FilterKey)
    val wireguardStack = rememberNavBackStack(ProxyVpnKey)
    val firewallStack = rememberNavBackStack(FireWallKey)
    val domainRuleStack = rememberNavBackStack(DomainRulesKey)
    val logsStack = rememberNavBackStack(LogsKey())
    val statisticsStack = rememberNavBackStack(StatisticsKey)
    val dnsStack = rememberNavBackStack(DnsProviderKey)
    val aiShieldStack = rememberNavBackStack(AiShieldKey)
    val appManagementStack = rememberNavBackStack(AppManagementKey)
    val httpsFilteringStack = rememberNavBackStack(HttpsFilteringKey)
    val tailscaleStack = rememberNavBackStack(TailscaleKey)
    val geoIpStack = rememberNavBackStack(GeoIpKey)
    val trustedNetworksStack = rememberNavBackStack(TrustedNetworksKey)
    val settingsStack = rememberNavBackStack(SettingsKey)
    var currentTab by rememberSaveable { mutableStateOf(BottomBarScreen.Home) }
    var hasAppliedStartTab by rememberSaveable { mutableStateOf(false) }
    var tabReselectTrigger by remember { mutableIntStateOf(0) }

    fun backStackFor(tab: BottomBarScreen) = when (tab) {
        BottomBarScreen.Home -> homeStack
        BottomBarScreen.FilterSetup -> filterStack
        BottomBarScreen.Proxy -> wireguardStack
        BottomBarScreen.Firewall -> firewallStack
        BottomBarScreen.DomainRule -> domainRuleStack
        BottomBarScreen.Logs -> logsStack
        BottomBarScreen.Statistics -> statisticsStack
        BottomBarScreen.Dns -> dnsStack
        BottomBarScreen.AiShield -> aiShieldStack
        BottomBarScreen.AppManagement -> appManagementStack
        BottomBarScreen.HttpsFiltering -> httpsFilteringStack
        BottomBarScreen.Tailscale -> tailscaleStack
        BottomBarScreen.GeoIp -> geoIpStack
        BottomBarScreen.TrustedNetworks -> trustedNetworksStack
        BottomBarScreen.Settings -> settingsStack
    }

    val currentBackStack = backStackFor(currentTab)
    val activeNavKey = currentBackStack.lastOrNull()
    LaunchedEffect(currentTab, activeNavKey) {
        AnalyticsTracker.trackScreenView(resolveTrackedScreen(activeNavKey, currentTab))
    }

    val bottomBarScreens = remember(bottomNavTabsRaw, secondaryTab) {
        BottomBarScreen.resolveBottomBarScreens(bottomNavTabsRaw, secondaryTab, BuildConfig.IS_STORE)
    }
    var showBottomBar by rememberSaveable { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        if (!hasAppliedStartTab) {
            hasAppliedStartTab = true
            val tabsRaw = appPrefs.bottomNavTabs.first()
            val secTab = appPrefs.bottomNavSecondaryTab.first()
            val startTabId = appPrefs.bottomNavStartTab.first()
            val resolvedTabs = BottomBarScreen.resolveBottomBarScreens(tabsRaw, secTab, BuildConfig.IS_STORE)
            val resolvedStart = BottomBarScreen.resolveStartTab(startTabId, resolvedTabs)
            currentTab = resolvedStart
            showBottomBar = backStackFor(resolvedStart).size <= 1
        }
    }

    LaunchedEffect(bottomBarScreens) {
        if (currentTab !in bottomBarScreens) {
            currentTab = BottomBarScreen.Home
            showBottomBar = backStackFor(BottomBarScreen.Home).size <= 1
        }
    }

    val pendingDeepLink by DeepLinkNavigator.pendingTarget.collectAsStateWithLifecycle()
    LaunchedEffect(pendingDeepLink, bottomBarScreens) {
        val target = pendingDeepLink ?: return@LaunchedEffect
        when (target) {
            DeepLinkTarget.Logs -> {
                if (BottomBarScreen.Logs in bottomBarScreens) {
                    currentTab = BottomBarScreen.Logs
                    showBottomBar = logsStack.size <= 1
                } else {
                    currentTab = BottomBarScreen.Home
                    if (homeStack.lastOrNull() !is LogsKey) {
                        homeStack.add(LogsKey())
                    }
                    showBottomBar = false
                }
            }
            DeepLinkTarget.ProxyVpn -> {
                if (BottomBarScreen.Proxy in bottomBarScreens) {
                    currentTab = BottomBarScreen.Proxy
                    showBottomBar = wireguardStack.size <= 1
                } else {
                    currentTab = BottomBarScreen.Home
                    if (homeStack.lastOrNull() !is ProxyVpnKey) {
                        homeStack.add(ProxyVpnKey)
                    }
                    showBottomBar = false
                }
            }
            is DeepLinkTarget.Browser -> {
                currentTab = BottomBarScreen.Home
                while (homeStack.size > 1 && homeStack.lastOrNull() is BrowserKey) {
                    homeStack.removeLastOrNull()
                }
                val destKey = if (target.url.isNotBlank()) BrowserKey(target.url) else BrowserKey()
                homeStack.add(destKey)
                showBottomBar = false
            }
        }
        DeepLinkNavigator.consume()
    }

    fun handleSelectTab(tab: BottomBarScreen) {
        if (tab == currentTab) {
            val stack = backStackFor(tab)
            if (stack.size > 1) {
                while (stack.size > 1) {
                    stack.removeLastOrNull()
                }
                showBottomBar = true
            } else {
                tabReselectTrigger++
            }
        } else {
            currentTab = tab
            showBottomBar = backStackFor(tab).size <= 1
        }
    }
    fun safePop(stack: MutableList<*>) {
        if (stack.size > 1) {
            stack.removeLastOrNull()
        }
        showBottomBar = stack.size <= 1
    }

    var pendingSettingsPane by remember { mutableStateOf<SettingsDetailPane?>(null) }
    var pendingFilterId by remember { mutableStateOf<Long?>(null) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWideScreen = rememberIsExpandedLayout(maxWidth)
        val useNavRail = isWideScreen && navRailPosition != AppPreferences.NAV_POSITION_BOTTOM

        // When unfolding from a single-pane detail screen into two-pane mode,
        // collapse the backstack to the list root and open that item in the detail pane.
        val settingsTopKey = settingsStack.lastOrNull()
        LaunchedEffect(isWideScreen, settingsTopKey) {
            if (isWideScreen && settingsStack.size > 1) {
                val mappedPane = when (settingsTopKey) {
                    is AboutKey -> SettingsDetailPane.ABOUT
                    is AppearanceThemeKey -> SettingsDetailPane.APPEARANCE_THEME
                    is AppearanceNavigationKey -> SettingsDetailPane.APPEARANCE_NAVIGATION
                    is AppearanceLanguageKey -> SettingsDetailPane.APPEARANCE_LANGUAGE
                    is AppManagementKey -> SettingsDetailPane.APP_MANAGEMENT
                    is TrustedNetworksKey -> SettingsDetailPane.TRUSTED_NETWORKS
                    is TailscaleKey -> SettingsDetailPane.TAILSCALE
                    is HttpsFilteringKey -> SettingsDetailPane.HTTPS_FILTERING
                    is HttpsDebugLogsKey -> SettingsDetailPane.HTTPS_DEBUG_LOGS
                    is HttpsSettingsKey -> SettingsDetailPane.HTTPS_SETTINGS
                    is HttpsSkippedDomainsKey -> SettingsDetailPane.HTTPS_SKIPPED_DOMAINS
                    is DnsProviderKey -> SettingsDetailPane.DNS_PROVIDER
                    is GeoIpKey -> SettingsDetailPane.GEO_IP
                    is AiShieldKey -> SettingsDetailPane.AI_SHIELD
                    else -> null
                }
                if (mappedPane != null) {
                    pendingSettingsPane = mappedPane
                    while (settingsStack.size > 1) {
                        settingsStack.removeLastOrNull()
                    }
                    if (currentTab == BottomBarScreen.Settings) {
                        showBottomBar = true
                    }
                }
            }
        }

        val filterTopKey = filterStack.lastOrNull()
        LaunchedEffect(isWideScreen, filterTopKey) {
            if (isWideScreen && filterStack.size > 1 && filterTopKey is FilterDetailKey) {
                pendingFilterId = filterTopKey.filterId
                while (filterStack.size > 1) {
                    filterStack.removeLastOrNull()
                }
                if (currentTab == BottomBarScreen.FilterSetup) {
                    showBottomBar = true
                }
            }
        }

        // When on a non-Home tab root, back should switch to Home tab instead of exiting
        BackHandler(enabled = currentTab != BottomBarScreen.Home && currentBackStack.size <= 1) {
            currentTab = BottomBarScreen.Home
            showBottomBar = true
        }

        val renderNavDisplay: @Composable (Modifier) -> Unit = { navModifier ->
            NavDisplay(
                backStack = currentBackStack,
                onBack = {
                    safePop(currentBackStack)
                },
                modifier = navModifier,
            entryProvider = entryProvider {
                entry<HomeKey> {
                    HomeScreen(
                        onShowVpnConflictDialog = onShowVpnConflictDialog,
                        onRequestVpnPermission = onRequestVpnPermission,
                        onNavigateToLogScreen = { filterStatus ->
                            showBottomBar = false
                            homeStack.add(LogsKey(filterStatus))
                        },
                        onNavigateToLogsWithQuery = { domain ->
                            showBottomBar = false
                            homeStack.add(LogsKey(searchQuery = domain))
                        },
                        onNavigateToStatisticsScreen = {
                            showBottomBar = false
                            homeStack.add(StatisticsKey)
                        },
                        onNavigateToBrowser = { url ->
                            context.startActivity(BrowserActivity.createIntent(context, url))
                        },
                        onNavigateToUpdates = {
                            showBottomBar = false
                            homeStack.add(UpdatesKey)
                        },
                        onNavigateToDomainRules = {
                            showBottomBar = false
                            homeStack.add(DomainRulesKey)
                        },
                        onNavigateToProxyVpn = {
                            showBottomBar = false
                            homeStack.add(ProxyVpnKey)
                        },
                        onNavigateToFeature = { featureType ->
                            showBottomBar = false
                            when (featureType) {
                                HomeFeatureTipType.APP_MANAGEMENT -> homeStack.add(AppManagementKey)
                                HomeFeatureTipType.TRUSTED_NETWORKS -> homeStack.add(TrustedNetworksKey)
                                HomeFeatureTipType.HTTPS_FILTERING -> homeStack.add(HttpsFilteringKey)
                                HomeFeatureTipType.WIREGUARD -> homeStack.add(WireGuardImportKey)
                            }
                        },
                        onFeatureBadgeClick = { kind ->
                            when (kind) {
                                FeatureBadgeKind.DNS_PROTOCOL -> {
                                    showBottomBar = false
                                    homeStack.add(DnsProviderKey)
                                }
                                FeatureBadgeKind.HTTPS_FILTER -> {
                                    if (BottomBarScreen.HttpsFiltering in bottomBarScreens) {
                                        showBottomBar = true
                                        currentTab = BottomBarScreen.HttpsFiltering
                                    } else {
                                        showBottomBar = false
                                        homeStack.add(HttpsFilteringKey)
                                    }
                                }
                                FeatureBadgeKind.TAILSCALE -> {
                                    if (BottomBarScreen.Tailscale in bottomBarScreens) {
                                        showBottomBar = true
                                        currentTab = BottomBarScreen.Tailscale
                                    } else {
                                        showBottomBar = false
                                        homeStack.add(TailscaleKey)
                                    }
                                }
                                FeatureBadgeKind.FIREWALL -> {
                                    if (BottomBarScreen.Firewall in bottomBarScreens) {
                                        showBottomBar = true
                                        currentTab = BottomBarScreen.Firewall
                                    } else {
                                        showBottomBar = false
                                        homeStack.add(FireWallKey)
                                    }
                                }
                                FeatureBadgeKind.FILTER_RULES -> {
                                    if (BottomBarScreen.FilterSetup in bottomBarScreens) {
                                        showBottomBar = true
                                        currentTab = BottomBarScreen.FilterSetup
                                    } else {
                                        showBottomBar = false
                                        homeStack.add(FilterKey)
                                    }
                                }
                                FeatureBadgeKind.AI_SHIELD -> {
                                    showBottomBar = false
                                    homeStack.add(AiShieldKey)
                                }
                                FeatureBadgeKind.TUNNEL_MODE -> Unit
                            }
                        }
                    )
                }
                entry<FilterKey> {
                    FilterSetupScreen(
                        canNavigateBack = currentBackStack.size > 1,
                        onNavigateBack = {
                            safePop(currentBackStack)
                        },
                        onNavigateToFilterDetail = { filterId ->
                            showBottomBar = false
                            currentBackStack.add(FilterDetailKey(filterId))
                        },
                        onNavigateToOverlap = {
                            showBottomBar = false
                            currentBackStack.add(FilterOverlapKey)
                        },
                        externalFilterId = pendingFilterId,
                        onExternalFilterIdConsumed = { pendingFilterId = null }
                    )
                }
                entry<FireWallKey> {
                    FirewallScreen(
                        canNavigateBack = currentBackStack.size > 1,
                        onNavigateBack = {
                            safePop(currentBackStack)
                        },
                        onNavigateToSettings = {
                            showBottomBar = false
                            currentBackStack.add(FirewallSettingsKey)
                        }
                    )
                }
                entry<FirewallSettingsKey> {
                    FirewallSettingsScreen(
                        onNavigateBack = {
                            safePop(currentBackStack)
                        }
                    )
                }
                entry<DomainRulesKey> {
                    DomainRulesScreen(
                        canNavigateBack = currentBackStack.size > 1,
                        onNavigateBack = {
                            safePop(currentBackStack)
                        }
                    )
                }
                entry<SettingsKey> {
                    SettingsScreen(
                        onNavigateToAbout = {
                            showBottomBar = false
                            settingsStack.add(AboutKey)
                        },
                        onNavigateToTheme = {
                            showBottomBar = false
                            settingsStack.add(AppearanceThemeKey)
                        },
                        onNavigateToNavigation = {
                            showBottomBar = false
                            settingsStack.add(AppearanceNavigationKey)
                        },
                        onNavigateToLanguage = {
                            showBottomBar = false
                            settingsStack.add(AppearanceLanguageKey)
                        },
                        onNavigateToAppManagement = {
                            showBottomBar = false
                            settingsStack.add(AppManagementKey)
                        },
                        onNavigateToTrustedNetworks = {
                            showBottomBar = false
                            settingsStack.add(TrustedNetworksKey)
                        },
                        onNavigateToWireGuardImport = {
                            showBottomBar = false
                            settingsStack.add(WireGuardImportKey)
                        },
                        onNavigateToFilterSetup = {
                            showBottomBar = false
                            settingsStack.add(FilterKey)
                        },
                        onNavigateToFirewall = {
                            showBottomBar = false
                            settingsStack.add(FireWallKey)
                        },
                        onNavigateToDomainRules = {
                            showBottomBar = false
                            settingsStack.add(DomainRulesKey)
                        },
                        onNavigateToUpdates = {
                            showBottomBar = false
                            settingsStack.add(UpdatesKey)
                        },
                        hasVpnInBottomBar = bottomBarScreens.contains(BottomBarScreen.Proxy),
                        hasFilterInBottomBar = bottomBarScreens.contains(BottomBarScreen.FilterSetup),
                        hasFirewallInBottomBar = bottomBarScreens.contains(BottomBarScreen.Firewall),
                        hasDomainRulesInBottomBar = bottomBarScreens.contains(BottomBarScreen.DomainRule),
                        onNavigateToHttpsFiltering = {
                            showBottomBar = false
                            settingsStack.add(HttpsFilteringKey)
                        },
                        onNavigateToCertWizard = {
                            showBottomBar = false
                            settingsStack.add(CertInstallationWizardKey)
                        },
                        onNavigateToHttpsDebugLogs = {
                            showBottomBar = false
                            settingsStack.add(HttpsDebugLogsKey)
                        },
                        onNavigateToHttpsSettings = {
                            showBottomBar = false
                            settingsStack.add(HttpsSettingsKey)
                        },
                        onNavigateToDNSProvider = {
                            showBottomBar = false
                            settingsStack.add(DnsProviderKey)
                        },
                        onNavigateToGeoIp = {
                            showBottomBar = false
                            settingsStack.add(GeoIpKey)
                        },
                        onNavigateToAiShield = {
                            showBottomBar = false
                            settingsStack.add(AiShieldKey)
                        },
                        onNavigateToTailscale = {
                            showBottomBar = false
                            settingsStack.add(TailscaleKey)
                        },
                        externalDetailPane = pendingSettingsPane,
                        onExternalDetailPaneConsumed = { pendingSettingsPane = null }
                    )
                }
                entry<StatisticsKey> {
                    StatisticsScreen(
                        canNavigateBack = currentBackStack.size > 1,
                        onNavigateBack = {
                            safePop(currentBackStack)
                        },
                        onNavigateToFilterDetail = { filterId ->
                            showBottomBar = false
                            currentBackStack.add(FilterDetailKey(filterId))
                        }
                    )
                }
                entry<LogsKey> {
                    LogsScreen(
                        initialFilterStatus = it.filterStatus,
                        initialSearchQuery = it.searchQuery,
                        canNavigateBack = currentBackStack.size > 1,
                        onNavigateBack = {
                            safePop(currentBackStack)
                        }
                    )
                }
                entry<FilterDetailKey> {
                    FilterDetailScreen(
                        filterId = it.filterId,
                        onNavigateBack = {
                            safePop(currentBackStack)
                        }
                    )
                }
                entry<FilterOverlapKey> {
                    FilterOverlapScreen(
                        onNavigateBack = {
                            safePop(currentBackStack)
                        }
                    )
                }
                entry<AboutKey> {
                    AboutScreen(
                        onNavigateBack = {
                            safePop(settingsStack)
                        }
                    )
                }
                entry<AppearanceThemeKey> {
                    AppearanceThemeScreen(
                        onNavigateBack = {
                            safePop(settingsStack)
                        }
                    )
                }
                entry<AppearanceNavigationKey> {
                    AppearanceNavigationScreen(
                        onNavigateBack = {
                            safePop(settingsStack)
                        }
                    )
                }
                entry<AppearanceLanguageKey> {
                    AppearanceLanguageScreen(
                        onNavigateBack = {
                            safePop(settingsStack)
                        }
                    )
                }
                entry<AppManagementKey> {
                    AppManagementScreen(
                        canNavigateBack = currentBackStack.size > 1,
                        onNavigateBack = {
                            safePop(currentBackStack)
                        }
                    )
                }
                entry<DnsProviderKey> {
                    DnsProviderScreen(
                        showBackButton = currentBackStack.size > 1,
                        onNavigateBack = {
                            safePop(currentBackStack)
                        }
                    )
                }
                entry<TrustedNetworksKey> {
                    app.pwhs.blockads.ui.trustednetworks.TrustedNetworksScreen(
                        canNavigateBack = currentBackStack.size > 1,
                        onNavigateBack = {
                            safePop(currentBackStack)
                        }
                    )
                }
                entry<ProxyVpnKey> {
                    ProxyVpnScreen(
                        canNavigateBack = currentBackStack.size > 1,
                        onNavigateBack = {
                            safePop(currentBackStack)
                        },
                        onEditProfile = { profileId ->
                            currentBackStack.add(WireGuardEditKey(profileId))
                        },
                        onEditProxyProfile = { profileId ->
                            currentBackStack.add(ProxyEditKey(profileId))
                        },
                        onAddCustomProxy = {
                            currentBackStack.add(ProxyEditKey(null))
                        },
                        onAddCustomWireGuard = {
                            currentBackStack.add(WireGuardEditKey(null))
                        },
                        onOpenProtonVpn = {
                            currentBackStack.add(ProtonVpnKey)
                        },
                        onNavigateToVpnSettings = {
                            currentBackStack.add(VpnSettingsKey)
                        },
                    )
                }
                entry<ProtonVpnKey> {
                    app.pwhs.blockads.protonvpn.ui.ProtonVpnScreen(
                        onNavigateBack = {
                            safePop(currentBackStack)
                        },
                        onWireGuardConfigReady = { profileName, configText, activateImmediately, closeScreen ->
                            updateScope.launch {
                                runCatching {
                                    val wgConfig = app.pwhs.blockads.utils.WireGuardConfigParser.parse(configText)
                                    val profile = app.pwhs.blockads.data.entities.WireGuardProfile(
                                        id = app.pwhs.blockads.data.entities.WireGuardProfile.newId(),
                                        name = profileName,
                                        config = wgConfig,
                                    )
                                    appPrefs.wireguard.addOrUpdateWgProfile(profile, makeActive = activateImmediately)
                                    if (activateImmediately) {
                                        appPrefs.setActiveProxyType(AppPreferences.PROXY_TYPE_WIREGUARD)
                                    }
                                }
                                if (closeScreen) {
                                    safePop(currentBackStack)
                                }
                            }
                        },
                        onSyncProfiles = { snapshot ->
                            val existing = appPrefs.wireguard.getWgProfilesSnapshot()
                            var updatedCount = 0
                            val serverTagRegex = Regex("""[A-Z]{2}(?:-[A-Z]+)?#\d+""", RegexOption.IGNORE_CASE)
                            for (profile in existing) {
                                val isProton = profile.name.contains("Proton", ignoreCase = true) ||
                                    profile.config.interfaceConfig.address.any { it.startsWith("10.2.0.") }
                                if (!isProton) continue

                                val matchedTag = serverTagRegex.find(profile.name)?.value?.uppercase()
                                val targetServer = matchedTag?.let { snapshot.serversByName[it] }
                                    ?: snapshot.fastestFreeServer
                                val oldPeer = profile.config.peers.firstOrNull()
                                val updatedInterface = profile.config.interfaceConfig.copy(
                                    privateKey = snapshot.privateKeyBase64.ifBlank { profile.config.interfaceConfig.privateKey }
                                )
                                val updatedPeers = if (oldPeer != null && targetServer != null) {
                                    listOf(
                                        oldPeer.copy(
                                            publicKey = targetServer.peerPublicKey,
                                            endpoint = targetServer.endpoint,
                                        )
                                    ) + profile.config.peers.drop(1)
                                } else {
                                    profile.config.peers
                                }
                                val updatedConfig = profile.config.copy(
                                    interfaceConfig = updatedInterface,
                                    peers = updatedPeers,
                                )
                                if (updatedConfig != profile.config) {
                                    appPrefs.wireguard.addOrUpdateWgProfile(
                                        profile.copy(config = updatedConfig),
                                        makeActive = false,
                                    )
                                    updatedCount++
                                }
                            }
                            updatedCount
                        },
                        flagContent = { countryCode, size ->
                            app.pwhs.blockads.ui.component.CountryFlag(
                                countryCode = countryCode,
                                size = size,
                            )
                        },
                        socketProtector = { socket ->
                            app.pwhs.blockads.service.AdBlockVpnService.socketProtector?.invoke(socket)
                        },
                        onTestWireGuardPing = { configText ->
                            val parsed = app.pwhs.blockads.utils.WireGuardConfigParser.parse(configText)
                            val tempProfile = app.pwhs.blockads.data.entities.WireGuardProfile(
                                id = "proton-ping-temp",
                                name = "Proton Test",
                                config = parsed,
                            )
                            when (val res = app.pwhs.blockads.utils.WireGuardPingTester.pingProfile(tempProfile)) {
                                is app.pwhs.blockads.utils.NodePingResult.Success ->
                                    app.pwhs.blockads.protonvpn.data.ProtonPingResult.Success(res.latencyMs)
                                app.pwhs.blockads.utils.NodePingResult.Timeout ->
                                    app.pwhs.blockads.protonvpn.data.ProtonPingResult.Timeout
                                is app.pwhs.blockads.utils.NodePingResult.Error ->
                                    app.pwhs.blockads.protonvpn.data.ProtonPingResult.Error(res.message)
                                app.pwhs.blockads.utils.NodePingResult.Testing ->
                                    app.pwhs.blockads.protonvpn.data.ProtonPingResult.Measuring
                            }
                        },
                    )
                }
                entry<WireGuardImportKey> {
                    ProxyVpnScreen(
                        onNavigateBack = {
                            safePop(currentBackStack)
                        },
                        onEditProfile = { profileId ->
                            currentBackStack.add(WireGuardEditKey(profileId))
                        },
                        onEditProxyProfile = { profileId ->
                            currentBackStack.add(ProxyEditKey(profileId))
                        },
                        onAddCustomProxy = {
                            currentBackStack.add(ProxyEditKey(null))
                        },
                        onAddCustomWireGuard = {
                            currentBackStack.add(WireGuardEditKey(null))
                        },
                        onOpenProtonVpn = {
                            currentBackStack.add(ProtonVpnKey)
                        },
                        onNavigateToVpnSettings = {
                            currentBackStack.add(VpnSettingsKey)
                        },
                    )
                }
                entry<VpnSettingsKey> {
                    VpnSettingsScreen(
                        onNavigateBack = {
                            safePop(currentBackStack)
                        }
                    )
                }
                entry<WireGuardEditKey> { key ->
                    WireGuardEditScreen(
                        profileId = key.profileId,
                        onNavigateBack = {
                            safePop(currentBackStack)
                        },
                    )
                }
                entry<ProxyEditKey> { key ->
                    ProxyEditScreen(
                        profileId = key.profileId,
                        onNavigateBack = {
                            safePop(currentBackStack)
                        },
                    )
                }
                entry<HttpsFilteringKey> {
                    HttpsFilteringScreen(
                        showBackButton = currentBackStack.size > 1,
                        onNavigateBack = {
                            safePop(currentBackStack)
                        },
                        onNavigateToWizard = {
                            showBottomBar = false
                            currentBackStack.add(CertInstallationWizardKey)
                        },
                        onNavigateToDebugLogs = {
                            showBottomBar = false
                            currentBackStack.add(HttpsDebugLogsKey)
                        },
                        onNavigateToSettings = {
                            showBottomBar = false
                            currentBackStack.add(HttpsSettingsKey)
                        }
                    )
                }
                entry<HttpsDebugLogsKey> {
                    HttpsDebugLogsScreen(
                        onNavigateBack = {
                            safePop(currentBackStack)
                        }
                    )
                }
                entry<HttpsSettingsKey> {
                    HttpsFilteringSettingsScreen(
                        onNavigateBack = {
                            safePop(currentBackStack)
                        },
                        onNavigateToSkippedDomains = {
                            currentBackStack.add(HttpsSkippedDomainsKey)
                        }
                    )
                }
                entry<HttpsSkippedDomainsKey> {
                    HttpsSkippedDomainsScreen(
                        onNavigateBack = {
                            safePop(currentBackStack)
                        }
                    )
                }
                entry<CertInstallationWizardKey> {
                    CertInstallationWizardScreen(
                        onNavigateBack = {
                            safePop(currentBackStack)
                        }
                    )
                }
                entry<TailscaleKey> {
                    TailscaleScreen(
                        showBackButton = currentBackStack.size > 1,
                        onNavigateBack = {
                            safePop(currentBackStack)
                        }
                    )
                }
                entry<BrowserKey> { key ->
                    BrowserScreen(
                        initialUrl = key.initialUrl,
                        onCloseBrowser = {
                            safePop(currentBackStack)
                        },
                        onNavigateToElementRules = {
                            currentBackStack.add(ElementRulesKey)
                        }
                    )
                }
                entry<ElementRulesKey> {
                    ElementRulesScreen(
                        onNavigateBack = {
                            safePop(currentBackStack)
                        }
                    )
                }
                entry<GeoIpKey> {
                    GeoIpScreen(
                        canNavigateBack = currentBackStack.size > 1,
                        onNavigateBack = {
                            safePop(currentBackStack)
                        }
                    )
                }
                entry<AiShieldKey> {
                    AiShieldScreen(
                        canNavigateBack = currentBackStack.size > 1,
                        onNavigateBack = {
                            safePop(currentBackStack)
                        }
                    )
                }
                entry<UpdatesKey> {
                    UpdatesScreen(
                        onNavigateBack = {
                            safePop(currentBackStack)
                        }
                    )
                }
            }
            )
        }

        val isRightRail = navRailPosition == AppPreferences.NAV_POSITION_RIGHT
        val showFloatingBottomOverlay = !useNavRail && floatingCapsuleNav && showBottomBar
        val showDockedBottomBar = !useNavRail && !floatingCapsuleNav && showBottomBar
        val floatingBottomPadding = if (showFloatingBottomOverlay) {
            if (bottomNavLabelMode == AppPreferences.NAV_LABEL_MODE_HIDDEN) 80.dp else 88.dp
        } else 0.dp
        val liquidGlassBackdrop = rememberLiquidGlassBackdropState()

        CompositionLocalProvider(
            LocalFloatingBottomBarPadding provides floatingBottomPadding,
            LocalLiquidGlassBackdrop provides if (showFloatingBottomOverlay) liquidGlassBackdrop else null,
            LocalLiquidGlassPreset provides LiquidGlassPreset.fromKey(liquidGlassPreset),
            LocalTabReselectTrigger provides tabReselectTrigger,
        ) {
            Scaffold(
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    if (showDockedBottomBar) {
                        BlockAdsNavigationBar(
                            screens = bottomBarScreens,
                            currentTab = currentTab,
                            firewallEnabled = firewallEnabled,
                            labelMode = bottomNavLabelMode,
                            floatingCapsule = false,
                            onSelectTab = ::handleSelectTab
                        )
                    }
                }
            ) { innerPadding ->
                Box(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .liquidGlassBackdropSource(
                                state = liquidGlassBackdrop,
                                enabled = showFloatingBottomOverlay,
                            )
                            .background(MaterialTheme.colorScheme.background)
                            .padding(bottom = innerPadding.calculateBottomPadding())
                            .consumeWindowInsets(PaddingValues(bottom = innerPadding.calculateBottomPadding()))
                    ) {
                        if (useNavRail && !isRightRail && showBottomBar) {
                            BlockAdsNavigationRail(
                                screens = bottomBarScreens,
                                currentTab = currentTab,
                                firewallEnabled = firewallEnabled,
                                labelMode = bottomNavLabelMode,
                                floatingCapsule = floatingCapsuleNav,
                                onSelectTab = ::handleSelectTab
                            )
                            if (!floatingCapsuleNav) {
                                VerticalDivider(
                                    modifier = Modifier.statusBarsPadding(),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                )
                            }
                        }
                        renderNavDisplay(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                        if (useNavRail && isRightRail && showBottomBar) {
                            if (!floatingCapsuleNav) {
                                VerticalDivider(
                                    modifier = Modifier.statusBarsPadding(),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                )
                            }
                            BlockAdsNavigationRail(
                                screens = bottomBarScreens,
                                currentTab = currentTab,
                                firewallEnabled = firewallEnabled,
                                labelMode = bottomNavLabelMode,
                                floatingCapsule = floatingCapsuleNav,
                                onSelectTab = ::handleSelectTab
                            )
                        }
                    }

                    if (showFloatingBottomOverlay) {
                        Box(modifier = Modifier.align(Alignment.BottomCenter)) {
                            BlockAdsNavigationBar(
                                screens = bottomBarScreens,
                                currentTab = currentTab,
                                firewallEnabled = firewallEnabled,
                                labelMode = bottomNavLabelMode,
                                floatingCapsule = true,
                                onSelectTab = ::handleSelectTab
                            )
                        }
                    }
                }
            }
        }
    }

    // Only force a global modal dialog for mandatory immediate updates; regular updates live in UpdatesScreen.
    val isMandatoryImmediate = updateState is UpdateState.Available &&
        (updateState as UpdateState.Available).info.isImmediate
    if (updateController.supportsInAppUpdate && showUpdateDialog && isMandatoryImmediate) {
        AppUpdateDialog(
            state = updateState,
            onStartUpdate = {
                val activity = context.findActivity() ?: return@AppUpdateDialog
                updateScope.launch { updateController.startUpdate(activity) }
            },
            onCompleteUpdate = { updateController.completeUpdate() },
            onDismiss = { skip ->
                updateScope.launch { updateController.dismissUpdate(skip) }
            },
        )
    }

    pendingCrashReport?.let { report ->
        val submitCrash: (PostCrashSubmission, Boolean) -> Unit = { submission, keepEnabled ->
            pendingCrashReport = null
            updateScope.launch(Dispatchers.IO) {
                if (keepEnabled) {
                    appPrefs.setCrashReportingEnabled(true)
                }
                val routingMode = runCatching { appPrefs.getRoutingModeSnapshot() }.getOrNull()
                val extraAttachments = buildList {
                    if (submission.includeLogs) {
                        DiagnosticAttachmentBuilder.buildScrubbedLogAttachment(context.applicationContext)?.let(::add)
                    }
                    if (submission.includeConfig) {
                        DiagnosticAttachmentBuilder.buildSafeConfigAttachment(appPrefs)?.let(::add)
                    }
                }
                CrashReportingManager.sendOneTimeCrashReport(
                    context = context.applicationContext,
                    report = report,
                    keepEnabled = keepEnabled,
                    userNote = submission.userNote,
                    routingMode = routingMode,
                    extraAttachments = extraAttachments,
                )
                LocalCrashCapture.clearPending(context)
            }
        }
        PostCrashReportSheet(
            report = report,
            onSendOnce = { submission -> submitCrash(submission, false) },
            onSendAlways = { submission -> submitCrash(submission, true) },
            onDismiss = {
                pendingCrashReport = null
                LocalCrashCapture.clearPending(context)
            },
        )
    }
}