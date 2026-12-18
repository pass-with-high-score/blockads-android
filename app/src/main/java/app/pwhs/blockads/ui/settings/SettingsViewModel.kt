package app.pwhs.blockads.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.data.repository.PlatformRepository
import app.pwhs.blockads.R
import app.pwhs.shared.data.dao.CustomDnsRuleDao
import app.pwhs.shared.data.dao.DnsLogDao
import app.pwhs.shared.data.dao.FilterListDao
import app.pwhs.shared.data.dao.FirewallRuleDao
import app.pwhs.shared.data.dao.WhitelistDomainDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.shared.data.entities.CustomDnsRule
import app.pwhs.shared.data.entities.FilterList
import app.pwhs.blockads.data.entities.FilterListBackup
import app.pwhs.shared.data.entities.FirewallRule
import app.pwhs.blockads.data.entities.FirewallRuleBackup
import app.pwhs.shared.data.entities.RuleType
import app.pwhs.blockads.data.entities.SettingsBackup
import app.pwhs.shared.data.entities.WhitelistDomain
import app.pwhs.blockads.data.logging.DnsLogRetention
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.ui.event.UiEvent
import app.pwhs.blockads.ui.event.toast
import app.pwhs.blockads.utils.CustomRuleParser
import app.pwhs.blockads.service.IptablesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val appPrefs: AppPreferences,
    private val filterRepo: FilterListRepository,
    private val dnsLogDao: DnsLogDao,
    private val whitelistDomainDao: WhitelistDomainDao,
    private val filterListDao: FilterListDao,
    private val customDnsRuleDao: CustomDnsRuleDao,
    private val firewallRuleDao: FirewallRuleDao,
    private val backupManager: app.pwhs.blockads.utils.SettingsBackupManager? = null,
    private val platform: PlatformRepository,
) : ViewModel() {

    val autoReconnect: StateFlow<Boolean> = appPrefs.autoReconnect
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val filterLists: StateFlow<List<FilterList>> = filterListDao.getAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val crashReportingEnabled: StateFlow<Boolean> = appPrefs.crashReportingEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val diagnosticLoggingEnabled: StateFlow<Boolean> = appPrefs.diagnosticLoggingEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val hideFromRecents: StateFlow<Boolean> = appPrefs.hideFromRecents
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val autoUpdateEnabled: StateFlow<Boolean> = appPrefs.autoUpdateEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val autoUpdateFrequency: StateFlow<String> = appPrefs.autoUpdateFrequency
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            AppPreferences.UPDATE_FREQUENCY_24H
        )

    val autoUpdateWifiOnly: StateFlow<Boolean> = appPrefs.autoUpdateWifiOnly
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val autoUpdateNotification: StateFlow<String> = appPrefs.autoUpdateNotification
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            AppPreferences.NOTIFICATION_NORMAL
        )

    val filterBuildMode: StateFlow<String> = appPrefs.filterBuildMode
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            AppPreferences.BUILD_MODE_ONLINE
        )

    val dnsResponseType: StateFlow<String> = appPrefs.dnsResponseType
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            AppPreferences.DNS_RESPONSE_CUSTOM_IP
        )

    val safeSearchEnabled: StateFlow<Boolean> = appPrefs.safeSearchEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val liteMode: StateFlow<Boolean> = appPrefs.liteMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)


    val youtubeRestrictedMode: StateFlow<Boolean> = appPrefs.youtubeRestrictedMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val dailySummaryEnabled: StateFlow<Boolean> = appPrefs.dailySummaryEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val milestoneNotificationsEnabled: StateFlow<Boolean> = appPrefs.milestoneNotificationsEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val homeTipsEnabled: StateFlow<Boolean> = appPrefs.homeTipsEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val logRetentionDays: StateFlow<Int> = appPrefs.logRetentionDays
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val updateChannel: StateFlow<app.pwhs.blockads.update.UpdateChannel> = appPrefs.updateChannel
        .map { stored ->
            if (stored != null) {
                app.pwhs.blockads.update.UpdateChannel.fromId(stored)
            } else {
                app.pwhs.blockads.update.UpdateChannel.fromVersionName(app.pwhs.blockads.BuildConfig.VERSION_NAME)
            }
        }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            app.pwhs.blockads.update.UpdateChannel.fromVersionName(app.pwhs.blockads.BuildConfig.VERSION_NAME)
        )

    val upstreamDns: StateFlow<String> = kotlinx.coroutines.flow.combine(
        appPrefs.dnsProviderId,
        appPrefs.upstreamDns
    ) { id, upstream ->
        if (id == AppPreferences.CUSTOM_DNS_PROVIDER_ID) {
            upstream
        } else {
            app.pwhs.blockads.data.entities.DnsProviders.getById(id ?: "")?.name ?: upstream
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppPreferences.DEFAULT_UPSTREAM_DNS)


    val routingMode: StateFlow<String> = appPrefs.routingMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppPreferences.ROUTING_MODE_DIRECT)

    val excludeLan: StateFlow<Boolean> = appPrefs.excludeLan
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val automationEnabled: StateFlow<Boolean> = appPrefs.automationEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val automationToken: StateFlow<String> = appPrefs.automationToken
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    private val _pendingEncryptedImportUri = MutableStateFlow<Uri?>(null)
    val pendingEncryptedImportUri: StateFlow<Uri?> = _pendingEncryptedImportUri.asStateFlow()

    private val _importPassphraseError = MutableStateFlow(false)
    val importPassphraseError: StateFlow<Boolean> = _importPassphraseError.asStateFlow()

    private val backupCoordinator by lazy {
        SettingsBackupCoordinator(
            platform = platform,
            appPrefs = appPrefs,
            filterRepo = filterRepo,
            whitelistDomainDao = whitelistDomainDao,
            filterListDao = filterListDao,
            customDnsRuleDao = customDnsRuleDao,
            firewallRuleDao = firewallRuleDao,
            providedBackupManager = backupManager
        )
    }

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            filterRepo.seedDefaultsIfNeeded()
        }
    }

    fun setAutoReconnect(enabled: Boolean) {
        viewModelScope.launch { appPrefs.setAutoReconnect(enabled) }
    }

    fun setCrashReportingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.setCrashReportingEnabled(enabled)
            platform.setCrashReportingEnabled(enabled)
        }
    }

    fun setDiagnosticLoggingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.setDiagnosticLoggingEnabled(enabled)
            platform.setDiagnosticLoggingEnabled(enabled)
        }
    }

    fun setHideFromRecents(enabled: Boolean) {
        viewModelScope.launch { appPrefs.setHideFromRecents(enabled) }
    }


    fun setExcludeLan(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.setExcludeLan(enabled)
            requestVpnRestart()
        }
    }

    fun setRoutingModeEnabled(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (enabled) {
                if (IptablesManager.isRootAvailable()) {
                    applyRoutingMode(AppPreferences.ROUTING_MODE_ROOT)
                } else {
                    _events.toast(R.string.root_not_available)
                }
            } else {
                applyRoutingMode(AppPreferences.ROUTING_MODE_DIRECT)
            }
        }
    }

    private suspend fun applyRoutingMode(mode: String) {
        val oldMode = appPrefs.routingMode.first()
        if (oldMode == mode) return

        appPrefs.setRoutingMode(mode)

        val isRoot = mode == AppPreferences.ROUTING_MODE_ROOT

        if (platform.isVpnRunning() || platform.isRootProxyRunning()) {
            if (isRoot) {
                platform.stopVpnService()
                delay(800)
                platform.startRootProxy()
            } else {
                platform.stopRootProxy()
                delay(800)
                platform.startVpnService()
            }
        }
    }

    private suspend fun scheduleUpdates() {
        platform.scheduleUpdates(appPrefs)
    }

    fun setAutoUpdateEnabled(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.setAutoUpdateEnabled(enabled)
            scheduleUpdates()
        }
    }

    fun setAutoUpdateFrequency(frequency: String) {
        viewModelScope.launch {
            appPrefs.setAutoUpdateFrequency(frequency)
            scheduleUpdates()
        }
    }

    fun setAutoUpdateWifiOnly(wifiOnly: Boolean) {
        viewModelScope.launch {
            appPrefs.setAutoUpdateWifiOnly(wifiOnly)
            scheduleUpdates()
        }
    }

    fun setAutoUpdateNotification(notificationType: String) {
        viewModelScope.launch {
            appPrefs.setAutoUpdateNotification(notificationType)
        }
    }

    fun setFilterBuildMode(mode: String) {
        viewModelScope.launch {
            appPrefs.setFilterBuildMode(mode)
        }
    }

    fun setDnsResponseType(responseType: String) {
        viewModelScope.launch {
            appPrefs.setDnsResponseType(responseType)
            requestVpnRestart()
        }
    }

    fun setSafeSearchEnabled(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.setSafeSearchEnabled(enabled)
            requestVpnRestart()
        }
    }

    fun setLiteMode(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.setLiteMode(enabled)
            requestVpnRestart()
        }
    }


    fun setYoutubeRestrictedMode(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.setYoutubeRestrictedMode(enabled)
            requestVpnRestart()
        }
    }

    fun setDailySummaryEnabled(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.setDailySummaryEnabled(enabled)
            if (enabled) platform.scheduleDailySummary() else platform.cancelDailySummary()
        }
    }

    fun setMilestoneNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.setMilestoneNotificationsEnabled(enabled)
        }
    }

    fun setHomeTipsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.setHomeTipsEnabled(enabled)
        }
    }

    fun clearLogs() {
        viewModelScope.launch {
            dnsLogDao.clearAll()
            _events.toast(R.string.filter_log_cleared)
        }
    }

    fun setLogRetentionDays(days: Int) {
        viewModelScope.launch {
            appPrefs.setLogRetentionDays(days)
            platform.syncLogCleanupSchedule(days)
            DnsLogRetention.prune(dnsLogDao, days, source = "SettingsViewModel")
        }
    }

    fun setUpdateChannel(channel: app.pwhs.blockads.update.UpdateChannel) {
        viewModelScope.launch {
            appPrefs.setUpdateChannel(channel.id)
        }
    }

    fun resetSettings() {
        viewModelScope.launch {
            val wasRoot = platform.isRootProxyRunning()

            appPrefs.resetSettings()

            if (wasRoot) {
                platform.stopRootProxy()
                delay(800)
                if (appPrefs.vpnEnabled.first()) {
                    platform.startVpnService()
                }
            } else {
                requestVpnRestart()
            }

            scheduleUpdates()
            platform.scheduleDailySummary()
            platform.setCrashReportingEnabled(false)

            _events.toast(R.string.settings_reset_success)
        }
    }

    fun setAutomationEnabled(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.setAutomationEnabled(enabled)
        }
    }

    fun regenerateAutomationToken() {
        viewModelScope.launch {
            appPrefs.regenerateAutomationToken()
        }
    }

    // ── Export Settings ──────────────────────────────────────────────
    fun exportSettings(uri: Uri? = null, passphrase: String? = null) {
        viewModelScope.launch {
            backupCoordinator.export(uri, passphrase, _events)
        }
    }

    // ── Import Settings ──────────────────────────────────────────────
    fun importSettings(uri: Uri, passphrase: String? = null) {
        viewModelScope.launch {
            _importPassphraseError.value = false
            backupCoordinator.import(
                uri = uri,
                passphrase = passphrase,
                events = _events,
                onRequirePassphrase = { wrong ->
                    _pendingEncryptedImportUri.value = uri
                    _importPassphraseError.value = wrong
                },
                onSuccess = {
                    _pendingEncryptedImportUri.value = null
                    _importPassphraseError.value = false
                    requestVpnRestart()
                }
            )
        }
    }

    fun submitEncryptedImportPassphrase(passphrase: String) {
        val uri = _pendingEncryptedImportUri.value ?: return
        importSettings(uri, passphrase)
    }

    fun dismissEncryptedImportDialog() {
        _pendingEncryptedImportUri.value = null
        _importPassphraseError.value = false
    }

    private fun requestVpnRestart() {
        platform.requestRestart()
    }

    fun onIntent(intent: SettingsUiIntent) {
        when (intent) {
            is SettingsUiIntent.SetAutoReconnect -> setAutoReconnect(intent.enabled)
            is SettingsUiIntent.SetCrashReportingEnabled -> setCrashReportingEnabled(intent.enabled)
            is SettingsUiIntent.SetDiagnosticLoggingEnabled -> setDiagnosticLoggingEnabled(intent.enabled)
            is SettingsUiIntent.SetHideFromRecents -> setHideFromRecents(intent.enabled)
            is SettingsUiIntent.SetExcludeLan -> setExcludeLan(intent.enabled)
            is SettingsUiIntent.SetRoutingModeEnabled -> setRoutingModeEnabled(intent.enabled)
            is SettingsUiIntent.SetAutoUpdateEnabled -> setAutoUpdateEnabled(intent.enabled)
            is SettingsUiIntent.SetAutoUpdateFrequency -> setAutoUpdateFrequency(intent.frequency)
            is SettingsUiIntent.SetAutoUpdateWifiOnly -> setAutoUpdateWifiOnly(intent.wifiOnly)
            is SettingsUiIntent.SetAutoUpdateNotification -> setAutoUpdateNotification(intent.notificationType)
            is SettingsUiIntent.SetFilterBuildMode -> setFilterBuildMode(intent.mode)
            is SettingsUiIntent.SetDnsResponseType -> setDnsResponseType(intent.responseType)
            is SettingsUiIntent.SetSafeSearchEnabled -> setSafeSearchEnabled(intent.enabled)
            is SettingsUiIntent.SetLiteMode -> setLiteMode(intent.enabled)
            is SettingsUiIntent.SetYoutubeRestrictedMode -> setYoutubeRestrictedMode(intent.enabled)
            is SettingsUiIntent.SetDailySummaryEnabled -> setDailySummaryEnabled(intent.enabled)
            is SettingsUiIntent.SetMilestoneNotificationsEnabled -> setMilestoneNotificationsEnabled(intent.enabled)
            is SettingsUiIntent.SetHomeTipsEnabled -> setHomeTipsEnabled(intent.enabled)
            SettingsUiIntent.ClearLogs -> clearLogs()
            is SettingsUiIntent.SetLogRetentionDays -> setLogRetentionDays(intent.days)
            is SettingsUiIntent.SetUpdateChannel -> setUpdateChannel(intent.channel)
            SettingsUiIntent.ResetSettings -> resetSettings()
            is SettingsUiIntent.SetAutomationEnabled -> setAutomationEnabled(intent.enabled)
            SettingsUiIntent.RegenerateAutomationToken -> regenerateAutomationToken()
            is SettingsUiIntent.SubmitEncryptedImportPassphrase -> submitEncryptedImportPassphrase(intent.passphrase)
            SettingsUiIntent.DismissEncryptedImportDialog -> dismissEncryptedImportDialog()
        }
    }

}
