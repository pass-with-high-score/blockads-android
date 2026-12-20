package app.pwhs.blockads.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pwhs.blockads.BuildConfig
import app.pwhs.blockads.R
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.BackupCategory
import app.pwhs.blockads.ui.settings.component.BackupCategoryBottomSheet
import app.pwhs.blockads.ui.settings.component.BackupSheetMode
import app.pwhs.blockads.ui.about.AboutScreen
import app.pwhs.blockads.ui.appearance.AppearanceLanguageScreen
import app.pwhs.blockads.ui.appearance.AppearanceNavigationScreen
import app.pwhs.blockads.ui.appearance.AppearanceThemeScreen
import app.pwhs.blockads.ui.appmanagement.AppManagementScreen
import app.pwhs.blockads.ui.component.LocalFloatingBottomBarPadding
import app.pwhs.blockads.ui.component.rememberIsExpandedLayout
import app.pwhs.blockads.ui.dnsprovider.DnsProviderScreen
import app.pwhs.blockads.ui.httpsfiltering.HttpsFilteringScreen
import app.pwhs.blockads.ui.event.UiEventEffect
import app.pwhs.blockads.ui.logs.dialog.ConfirmClearLogDialog
import app.pwhs.blockads.ui.settings.component.AddWidgetsBottomSheet
import app.pwhs.blockads.ui.settings.component.AdvancedSection
import app.pwhs.blockads.ui.settings.component.SentryFeedbackBottomSheet
import app.pwhs.blockads.ui.settings.component.SettingsSearchBar
import app.pwhs.blockads.ui.settings.component.SettingsSearchResults
import app.pwhs.blockads.ui.settings.component.SettingsTopBarActions
import app.pwhs.blockads.ui.settings.component.SupportBottomSheet
import app.pwhs.blockads.ui.settings.component.rememberSettingsSearchItems
import app.pwhs.blockads.utils.FeedbackType
import app.pwhs.blockads.utils.LogcatExporter
import app.pwhs.blockads.ui.settings.component.ApplicationsSection
import app.pwhs.blockads.ui.settings.component.CommunitySection
import app.pwhs.blockads.ui.settings.component.ConfirmResetSettingsDialog
import app.pwhs.blockads.ui.settings.component.DataSection
import app.pwhs.blockads.ui.settings.component.DnsResponseTypeDialog
import app.pwhs.blockads.ui.settings.component.DnsResponseTypePane
import app.pwhs.blockads.ui.settings.component.FilterSetupSection
import app.pwhs.blockads.ui.settings.component.InformationSection
import app.pwhs.blockads.ui.settings.component.InterfaceSection
import app.pwhs.blockads.ui.settings.component.NotificationsSection
import app.pwhs.blockads.ui.settings.component.PrivacySection
import app.pwhs.blockads.ui.settings.component.ProtectionSection
import app.pwhs.blockads.ui.settings.component.SettingsDetailPaneContent
import app.pwhs.blockads.ui.settings.component.SettingsOptionItem
import app.pwhs.blockads.ui.settings.component.SettingsOptionPane
import app.pwhs.blockads.ui.settings.geoip.GeoIpScreen
import app.pwhs.blockads.ui.tailscale.TailscaleScreen
import app.pwhs.blockads.ui.trustednetworks.TrustedNetworksScreen
import app.pwhs.blockads.update.UpdateChannel
import org.koin.androidx.compose.koinViewModel
import timber.log.Timber

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = koinViewModel(),
    onNavigateToAbout: () -> Unit = { },
    onNavigateToTheme: () -> Unit = { },
    onNavigateToNavigation: () -> Unit = { },
    onNavigateToLanguage: () -> Unit = { },
    onNavigateToAppManagement: () -> Unit = { },
    onNavigateToTrustedNetworks: () -> Unit = { },
    onNavigateToWireGuardImport: () -> Unit = { },
    onNavigateToTailscale: () -> Unit = { },
    onNavigateToHttpsFiltering: () -> Unit = { },
    onNavigateToHttpsDebugLogs: () -> Unit = { },
    onNavigateToHttpsSettings: () -> Unit = { },
    onNavigateToCertWizard: () -> Unit = { },
    onNavigateToDNSProvider: () -> Unit = { },
    onNavigateToGeoIp: () -> Unit = { },
    onNavigateToAiShield: () -> Unit = { },
    onNavigateToFilterSetup: () -> Unit = { },
    onNavigateToFirewall: () -> Unit = { },
    onNavigateToDomainRules: () -> Unit = { },
    onNavigateToUpdates: () -> Unit = { },
    hasVpnInBottomBar: Boolean = false,
    hasFilterInBottomBar: Boolean = false,
    hasFirewallInBottomBar: Boolean = true,
    hasDomainRulesInBottomBar: Boolean = true,
    externalDetailPane: SettingsDetailPane? = null,
    onExternalDetailPaneConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val openDonate = {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, "https://github.com/sponsors/pass-with-high-score".toUri()),
            )
        }
        Unit
    }
    val autoReconnect by viewModel.autoReconnect.collectAsStateWithLifecycle()
    var showWidgetsSheet by remember { mutableStateOf(false) }
    var showSupportSheet by remember { mutableStateOf(false) }
    var feedbackInitialType by remember { mutableStateOf<FeedbackType?>(null) }
    val autoUpdateEnabled by viewModel.autoUpdateEnabled.collectAsStateWithLifecycle()
    val autoUpdateFrequency by viewModel.autoUpdateFrequency.collectAsStateWithLifecycle()
    val autoUpdateWifiOnly by viewModel.autoUpdateWifiOnly.collectAsStateWithLifecycle()
    val autoUpdateNotification by viewModel.autoUpdateNotification.collectAsStateWithLifecycle()
    val filterBuildMode by viewModel.filterBuildMode.collectAsStateWithLifecycle()
    val crashReportingEnabled by viewModel.crashReportingEnabled.collectAsStateWithLifecycle()
    val diagnosticLoggingEnabled by viewModel.diagnosticLoggingEnabled.collectAsStateWithLifecycle()
    val hideFromRecents by viewModel.hideFromRecents.collectAsStateWithLifecycle()
    val routingMode by viewModel.routingMode.collectAsStateWithLifecycle()
    val excludeLan by viewModel.excludeLan.collectAsStateWithLifecycle()
    val dnsResponseType by viewModel.dnsResponseType.collectAsStateWithLifecycle()
    val safeSearchEnabled by viewModel.safeSearchEnabled.collectAsStateWithLifecycle()
    val youtubeRestrictedMode by viewModel.youtubeRestrictedMode.collectAsStateWithLifecycle()
    val aiDomainShieldEnabled by viewModel.aiDomainShieldEnabled.collectAsStateWithLifecycle()
    val aiModelVersion by viewModel.aiModelVersion.collectAsStateWithLifecycle()
    val isDownloadingAiModel by viewModel.isDownloadingAiModel.collectAsStateWithLifecycle()
    val dailySummaryEnabled by viewModel.dailySummaryEnabled.collectAsStateWithLifecycle()
    val milestoneNotificationsEnabled by viewModel.milestoneNotificationsEnabled.collectAsStateWithLifecycle()
    val homeTipsEnabled by viewModel.homeTipsEnabled.collectAsStateWithLifecycle()
    val upstreamDNS by viewModel.upstreamDns.collectAsStateWithLifecycle()
    val logRetentionDays by viewModel.logRetentionDays.collectAsStateWithLifecycle()
    val updateChannel by viewModel.updateChannel.collectAsStateWithLifecycle()

    var showDnsResponseTypeDialog by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var showRetentionDialog by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var pendingExportCategories by remember { mutableStateOf(BackupCategory.entries.toSet()) }
    val pendingImportBackup by viewModel.pendingImportBackup.collectAsStateWithLifecycle()

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let { viewModel.exportSettings(it, pendingExportCategories) } }

    val folderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.exportSettings(treeUri, pendingExportCategories)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { viewModel.inspectBackupForImport(it) } }

    UiEventEffect(viewModel.events)

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isListDetail = rememberIsExpandedLayout(maxWidth)
        var activeDetailPane by rememberSaveable { mutableStateOf(SettingsDetailPane.DNS_PROVIDER) }

        LaunchedEffect(externalDetailPane) {
            if (externalDetailPane != null) {
                activeDetailPane = externalDetailPane
                onExternalDetailPaneConsumed()
            }
        }

        BackHandler(
            enabled = isListDetail && (
                activeDetailPane == SettingsDetailPane.HTTPS_SETTINGS ||
                activeDetailPane == SettingsDetailPane.HTTPS_DEBUG_LOGS ||
                activeDetailPane == SettingsDetailPane.HTTPS_SKIPPED_DOMAINS
            )
        ) {
            activeDetailPane = when (activeDetailPane) {
                SettingsDetailPane.HTTPS_SKIPPED_DOMAINS -> SettingsDetailPane.HTTPS_SETTINGS
                SettingsDetailPane.HTTPS_SETTINGS, SettingsDetailPane.HTTPS_DEBUG_LOGS -> SettingsDetailPane.HTTPS_FILTERING
                else -> SettingsDetailPane.HTTPS_FILTERING
            }
        }

        BackHandler(enabled = searchQuery.isNotEmpty()) {
            searchQuery = ""
        }

        val openImportBackup = {
            try {
                importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            } catch (e: ActivityNotFoundException) {
                Timber.w(e, "ActivityNotFoundException on OpenDocument for settings import")
            }
        }
        val searchItems = rememberSettingsSearchItems(
            autoReconnect = autoReconnect,
            safeSearchEnabled = safeSearchEnabled,
            youtubeRestrictedMode = youtubeRestrictedMode,
            aiDomainShieldEnabled = aiDomainShieldEnabled,
            dnsResponseType = dnsResponseType,
            upstreamDNS = upstreamDNS,
            routingMode = routingMode,
            excludeLan = excludeLan,
            autoUpdateEnabled = autoUpdateEnabled,
            autoUpdateWifiOnly = autoUpdateWifiOnly,
            filterBuildMode = filterBuildMode,
            logRetentionDays = logRetentionDays,
            dailySummaryEnabled = dailySummaryEnabled,
            milestoneNotificationsEnabled = milestoneNotificationsEnabled,
            homeTipsEnabled = homeTipsEnabled,
            crashReportingEnabled = crashReportingEnabled,
            hideFromRecents = hideFromRecents,
            diagnosticLoggingEnabled = diagnosticLoggingEnabled,
            onSetAutoReconnect = { viewModel.setAutoReconnect(it) },
            onSetSafeSearchEnabled = { viewModel.setSafeSearchEnabled(it) },
            onSetYoutubeRestrictedMode = { viewModel.setYoutubeRestrictedMode(it) },
            onNavigateToAiShield = {
                if (isListDetail) activeDetailPane = SettingsDetailPane.AI_SHIELD else onNavigateToAiShield()
            },
            onShowDnsResponseTypeDialog = {
                if (isListDetail) activeDetailPane = SettingsDetailPane.DNS_RESPONSE_TYPE else showDnsResponseTypeDialog = true
            },
            onNavigateToDNSProvider = {
                if (isListDetail) activeDetailPane = SettingsDetailPane.DNS_PROVIDER else onNavigateToDNSProvider()
            },
            onSetRoutingMode = { viewModel.setRoutingModeEnabled(it) },
            onNavigateToHttpsFiltering = {
                if (isListDetail) activeDetailPane = SettingsDetailPane.HTTPS_FILTERING else onNavigateToHttpsFiltering()
            },
            onNavigateToWireGuardImport = onNavigateToWireGuardImport,
            onNavigateToTailscale = {
                if (isListDetail) activeDetailPane = SettingsDetailPane.TAILSCALE else onNavigateToTailscale()
            },
            onNavigateToAppManagement = {
                if (isListDetail) activeDetailPane = SettingsDetailPane.APP_MANAGEMENT else onNavigateToAppManagement()
            },
            onNavigateToFirewall = onNavigateToFirewall,
            onNavigateToTrustedNetworks = {
                if (isListDetail) activeDetailPane = SettingsDetailPane.TRUSTED_NETWORKS else onNavigateToTrustedNetworks()
            },
            onSetExcludeLan = { viewModel.setExcludeLan(it) },
            onNavigateToFilterSetup = onNavigateToFilterSetup,
            onNavigateToDomainRules = onNavigateToDomainRules,
            onSetAutoUpdateEnabled = { viewModel.setAutoUpdateEnabled(it) },
            onSetAutoUpdateWifiOnly = { viewModel.setAutoUpdateWifiOnly(it) },
            onOpenFrequency = {
                if (isListDetail) activeDetailPane = SettingsDetailPane.UPDATE_FREQUENCY else searchQuery = ""
            },
            onOpenNotification = {
                if (isListDetail) activeDetailPane = SettingsDetailPane.UPDATE_NOTIFICATION else searchQuery = ""
            },
            onOpenBuildMode = {
                if (isListDetail) activeDetailPane = SettingsDetailPane.BUILD_MODE else searchQuery = ""
            },
            onNavigateToGeoIp = {
                if (isListDetail) activeDetailPane = SettingsDetailPane.GEO_IP else onNavigateToGeoIp()
            },
            onNavigateToTheme = {
                if (isListDetail) activeDetailPane = SettingsDetailPane.APPEARANCE_THEME else onNavigateToTheme()
            },
            onNavigateToNavigation = {
                if (isListDetail) activeDetailPane = SettingsDetailPane.APPEARANCE_NAVIGATION else onNavigateToNavigation()
            },
            onNavigateToLanguage = {
                if (isListDetail) activeDetailPane = SettingsDetailPane.APPEARANCE_LANGUAGE else onNavigateToLanguage()
            },
            onOpenWidgetsSheet = { showWidgetsSheet = true },
            onSetDailySummaryEnabled = { viewModel.setDailySummaryEnabled(it) },
            onSetMilestoneNotificationsEnabled = { viewModel.setMilestoneNotificationsEnabled(it) },
            onSetHomeTipsEnabled = { viewModel.setHomeTipsEnabled(it) },
            onSetHideFromRecents = { viewModel.setHideFromRecents(it) },
            onSetCrashReportingEnabled = { viewModel.setCrashReportingEnabled(it) },
            onSetDiagnosticLoggingEnabled = { viewModel.setDiagnosticLoggingEnabled(it) },
            onExportLogs = {
                LogcatExporter.exportAndShare(context, resources.getString(R.string.settings_export_logs_chooser_title))
            },
            onExportBackup = { showExportSheet = true },
            onImportBackup = openImportBackup,
            onOpenLogRetention = {
                if (isListDetail) activeDetailPane = SettingsDetailPane.LOG_RETENTION else showRetentionDialog = true
            },
            onClearLogs = { showClearConfirm = true },
            onResetSettings = { showResetConfirm = true },
            onOpenSupportSheet = { showSupportSheet = true },
            onNavigateToUpdates = onNavigateToUpdates,
            onNavigateToAbout = {
                if (isListDetail) activeDetailPane = SettingsDetailPane.ABOUT else onNavigateToAbout()
            },
            onOpenDonate = openDonate,
        )

            val settingsListContent: @Composable (Modifier) -> Unit = { listModifier ->
                Column(
                    modifier = listModifier
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    SettingsSearchBar(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        modifier = Modifier.padding(top = 4.dp),
                    )

                    if (searchQuery.isNotBlank()) {
                        SettingsSearchResults(
                            query = searchQuery,
                            items = searchItems,
                        )
                    } else {
                    ProtectionSection(
                        autoReconnect = autoReconnect,
                        safeSearchEnabled = safeSearchEnabled,
                        youtubeRestrictedMode = youtubeRestrictedMode,
                        aiDomainShieldEnabled = aiDomainShieldEnabled,
                        aiModelVersion = aiModelVersion,
                        isDownloadingAiModel = isDownloadingAiModel,
                        dnsResponseType = dnsResponseType,
                        upstreamDNS = upstreamDNS,
                        onSetAutoReconnect = { viewModel.setAutoReconnect(it) },
                        onSetSafeSearchEnabled = { viewModel.setSafeSearchEnabled(it) },
                        onSetYoutubeRestrictedMode = { viewModel.setYoutubeRestrictedMode(it) },
                        onNavigateToAiShield = {
                            if (isListDetail) activeDetailPane = SettingsDetailPane.AI_SHIELD
                            else onNavigateToAiShield()
                        },
                        onShowDnsResponseTypeDialog = {
                            if (isListDetail) activeDetailPane = SettingsDetailPane.DNS_RESPONSE_TYPE
                            else showDnsResponseTypeDialog = true
                        },
                        onNavigateToDNSProvider = {
                            if (isListDetail) activeDetailPane = SettingsDetailPane.DNS_PROVIDER
                            else onNavigateToDNSProvider()
                        }
                    )

                    AdvancedSection(
                        routingMode = routingMode,
                        onSetRoutingMode = { viewModel.setRoutingModeEnabled(it) },
                        onNavigateToHttpsFiltering = {
                            if (isListDetail) activeDetailPane = SettingsDetailPane.HTTPS_FILTERING
                            else onNavigateToHttpsFiltering()
                        },
                        onNavigateToWireGuardImport = onNavigateToWireGuardImport,
                        onNavigateToTailscale = {
                            if (isListDetail) activeDetailPane = SettingsDetailPane.TAILSCALE
                            else onNavigateToTailscale()
                        },
                        showVpnSetting = !hasVpnInBottomBar
                    )

                    ApplicationsSection(
                        onNavigateToAppManagement = {
                            if (isListDetail) activeDetailPane = SettingsDetailPane.APP_MANAGEMENT
                            else onNavigateToAppManagement()
                        },
                        onNavigateToTrustedNetworks = {
                            if (isListDetail) activeDetailPane = SettingsDetailPane.TRUSTED_NETWORKS
                            else onNavigateToTrustedNetworks()
                        },
                        showFirewallSetting = !hasFirewallInBottomBar,
                        onNavigateToFirewall = onNavigateToFirewall,
                        excludeLan = excludeLan,
                        onSetExcludeLan = { viewModel.setExcludeLan(it) }
                    )

                    FilterSetupSection(
                        modifier = Modifier.fillMaxWidth(),
                        autoUpdateNotification = autoUpdateNotification,
                        autoUpdateFrequency = autoUpdateFrequency,
                        autoUpdateWifiOnly = autoUpdateWifiOnly,
                        autoUpdateEnabled = autoUpdateEnabled,
                        filterBuildMode = filterBuildMode,
                        showFilterListSetting = !hasFilterInBottomBar,
                        showDomainRulesSetting = !hasDomainRulesInBottomBar,
                        onNavigateToFilterSetup = onNavigateToFilterSetup,
                        onNavigateToDomainRules = onNavigateToDomainRules,
                        onSetFilterBuildMode = { viewModel.setFilterBuildMode(it) },
                        onSetAutoUpdateWifiOnly = { viewModel.setAutoUpdateWifiOnly(it) },
                        onSetAutoUpdateFrequency = { viewModel.setAutoUpdateFrequency(it) },
                        onSetAutoUpdateNotification = { viewModel.setAutoUpdateNotification(it) },
                        onSetAutoUpdateEnable = { viewModel.setAutoUpdateEnabled(it) },
                        onNavigateToGeoIp = {
                            if (isListDetail) activeDetailPane = SettingsDetailPane.GEO_IP
                            else onNavigateToGeoIp()
                        },
                        onOpenFrequencyPane = if (isListDetail) {
                            { activeDetailPane = SettingsDetailPane.UPDATE_FREQUENCY }
                        } else null,
                        onOpenNotificationPane = if (isListDetail) {
                            { activeDetailPane = SettingsDetailPane.UPDATE_NOTIFICATION }
                        } else null,
                        onOpenBuildModePane = if (isListDetail) {
                            { activeDetailPane = SettingsDetailPane.BUILD_MODE }
                        } else null
                    )

                    InterfaceSection(
                        onNavigateToTheme = {
                            if (isListDetail) activeDetailPane = SettingsDetailPane.APPEARANCE_THEME
                            else onNavigateToTheme()
                        },
                        onNavigateToNavigation = {
                            if (isListDetail) activeDetailPane = SettingsDetailPane.APPEARANCE_NAVIGATION
                            else onNavigateToNavigation()
                        },
                        onNavigateToLanguage = {
                            if (isListDetail) activeDetailPane = SettingsDetailPane.APPEARANCE_LANGUAGE
                            else onNavigateToLanguage()
                        },
                        onOpenWidgetsSheet = { showWidgetsSheet = true }
                    )

                    NotificationsSection(
                        dailySummaryEnabled = dailySummaryEnabled,
                        milestoneNotificationsEnabled = milestoneNotificationsEnabled,
                        homeTipsEnabled = homeTipsEnabled,
                        onSetDailySummaryEnabled = { viewModel.setDailySummaryEnabled(it) },
                        onSetMilestoneNotificationsEnabled = { viewModel.setMilestoneNotificationsEnabled(it) },
                        onSetHomeTipsEnabled = { viewModel.setHomeTipsEnabled(it) }
                    )

                    PrivacySection(
                        crashReportingEnabled = crashReportingEnabled,
                        onSetCrashReportingEnabled = { viewModel.setCrashReportingEnabled(it) },
                        hideFromRecents = hideFromRecents,
                        onSetHideFromRecents = { viewModel.setHideFromRecents(it) },
                        diagnosticLoggingEnabled = diagnosticLoggingEnabled,
                        onSetDiagnosticLoggingEnabled = { viewModel.setDiagnosticLoggingEnabled(it) },
                    )

                    DataSection(
                        onExport = { showExportSheet = true },
                        onImport = {
                            try {
                                importLauncher.launch(
                                    arrayOf(
                                        "application/json",
                                        "text/plain",
                                        "application/octet-stream"
                                    )
                                )
                            } catch (e: ActivityNotFoundException) {
                                Timber.w(e, "ActivityNotFoundException on OpenDocument for settings import")
                            }
                        },
                        onClearLogs = { showClearConfirm = true },
                        onResetSettings = { showResetConfirm = true },
                        logRetentionDays = logRetentionDays,
                        onOpenLogRetentionDialog = {
                            if (isListDetail) activeDetailPane = SettingsDetailPane.LOG_RETENTION
                            else showRetentionDialog = true
                        }
                    )

                    InformationSection(
                        onNavigateToAbout = {
                            if (isListDetail) activeDetailPane = SettingsDetailPane.ABOUT
                            else onNavigateToAbout()
                        },
                        onNavigateToUpdates = onNavigateToUpdates,
                        onOpenSupportSheet = { showSupportSheet = true },
                        onOpenUpdateChannel = if (isListDetail) {
                            { activeDetailPane = SettingsDetailPane.UPDATE_CHANNEL }
                        } else null
                    )

                    CommunitySection()

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp, bottom = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "${stringResource(R.string.app_name)} v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            fontWeight = FontWeight.Medium
                        )
                    }
                    }

                    Spacer(modifier = Modifier.navigationBarsPadding())
                    Spacer(modifier = Modifier.height(LocalFloatingBottomBarPadding.current))
                }
            }

            if (isListDetail) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .consumeWindowInsets(WindowInsets.statusBars)
                ) {
                    Scaffold(
                        modifier = Modifier
                            .weight(0.45f)
                            .fillMaxHeight(),
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        topBar = {
                            TopAppBar(
                                title = {
                                    Text(
                                        stringResource(R.string.settings_title),
                                        fontWeight = FontWeight.Bold
                                    )
                                },
                                actions = {
                                    SettingsTopBarActions(
                                        onOpenSupport = { showSupportSheet = true },
                                        onDonateClick = openDonate,
                                    )
                                },
                                windowInsets = WindowInsets(0, 0, 0, 0),
                                colors = TopAppBarDefaults.topAppBarColors(
                                    containerColor = MaterialTheme.colorScheme.background
                                )
                            )
                        }
                    ) { listPadding ->
                        settingsListContent(
                            Modifier
                                .fillMaxSize()
                                .padding(listPadding)
                        )
                    }

                    VerticalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    )

                    Box(
                        modifier = Modifier
                            .weight(0.55f)
                            .fillMaxHeight()
                    ) {
                        SettingsDetailPaneContent(
                            activeDetailPane = activeDetailPane,
                            onChangeDetailPane = { activeDetailPane = it },
                            viewModel = viewModel,
                            dnsResponseType = dnsResponseType,
                            autoUpdateFrequency = autoUpdateFrequency,
                            autoUpdateNotification = autoUpdateNotification,
                            filterBuildMode = filterBuildMode,
                            logRetentionDays = logRetentionDays,
                            updateChannel = updateChannel,
                            onNavigateToCertWizard = onNavigateToCertWizard
                        )
                    }
                }
            } else {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    topBar = {
                        TopAppBar(
                            title = {
                                Text(
                                    stringResource(R.string.settings_title),
                                    fontWeight = FontWeight.Bold
                                )
                            },
                            actions = {
                                SettingsTopBarActions(
                                    onOpenSupport = { showSupportSheet = true },
                                    onDonateClick = openDonate,
                                )
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.background
                            )
                        )
                    }
                ) { innerPadding ->
                    settingsListContent(
                        Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    )
                }
            }

        // Dialogs
        if (showDnsResponseTypeDialog) {
            DnsResponseTypeDialog(
                dnsResponseType = dnsResponseType,
                onUpdateResponseType = { type ->
                    viewModel.setDnsResponseType(type)
                    showDnsResponseTypeDialog = false
                },
                onDismiss = { showDnsResponseTypeDialog = false }
            )
        }

        if (showClearConfirm) {
            ConfirmClearLogDialog(
                onClear = {
                    viewModel.clearLogs()
                    showClearConfirm = false
                },
                onDismiss = { showClearConfirm = false }
            )
        }

        if (showRetentionDialog) {
            app.pwhs.blockads.ui.logs.dialog.LogRetentionDialog(
                selectedDays = logRetentionDays,
                onSelectDays = { viewModel.setLogRetentionDays(it) },
                onDismiss = { showRetentionDialog = false }
            )
        }

        if (showResetConfirm) {
            ConfirmResetSettingsDialog(
                onReset = {
                    viewModel.resetSettings()
                    showResetConfirm = false
                },
                onDismiss = { showResetConfirm = false }
            )
        }

        if (showExportSheet) {
            BackupCategoryBottomSheet(
                mode = BackupSheetMode.EXPORT,
                onDismiss = { showExportSheet = false },
                onConfirm = { categories ->
                    pendingExportCategories = categories
                    showExportSheet = false
                    try {
                        exportLauncher.launch("blockads_settings.json")
                    } catch (e: ActivityNotFoundException) {
                        Timber.w(e, "CreateDocument unavailable, falling back to folder picker")
                        try {
                            folderLauncher.launch(null)
                        } catch (e2: ActivityNotFoundException) {
                            Timber.w(e2, "OpenDocumentTree unavailable, falling back to Downloads")
                            viewModel.exportSettings(null, categories)
                        }
                    }
                }
            )
        }

        pendingImportBackup?.let { inspection ->
            BackupCategoryBottomSheet(
                mode = BackupSheetMode.IMPORT,
                availableCategories = inspection.availableCategories,
                onDismiss = { viewModel.dismissPendingImport() },
                onConfirm = { categories ->
                    viewModel.dismissPendingImport()
                    viewModel.importSettings(inspection.uri, categories)
                }
            )
        }

        if (showWidgetsSheet) {
            AddWidgetsBottomSheet(onDismiss = { showWidgetsSheet = false })
        }

        if (showSupportSheet) {
            SupportBottomSheet(
                onOpenFeedback = { type -> feedbackInitialType = type },
                onDismiss = { showSupportSheet = false },
            )
        }

        feedbackInitialType?.let { type ->
            SentryFeedbackBottomSheet(
                initialType = type,
                onDismiss = { feedbackInitialType = null },
            )
        }
    }
}