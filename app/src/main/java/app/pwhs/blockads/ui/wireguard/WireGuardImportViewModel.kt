package app.pwhs.blockads.ui.wireguard

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.data.repository.PlatformRepository
import app.pwhs.blockads.R
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.WireGuardProfile
import app.pwhs.blockads.utils.WgConfigIssue
import app.pwhs.blockads.utils.WireGuardConfigParser
import app.pwhs.blockads.utils.configIssue
import app.pwhs.blockads.utils.describe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Manages the list of WireGuard profiles and which one is active. The
 * VPN service reads the active profile via [AppPreferences.getWgConfigJsonSnapshot]
 * on each (re)start, so changes here only take effect after [ServiceController.requestRestart].
 */
class WireGuardImportViewModel(
    private val platform: PlatformRepository,
) : ViewModel(), KoinComponent {

    private val appPrefs: AppPreferences by inject()

    private val _profiles = MutableStateFlow<List<WireGuardProfile>>(emptyList())
    val profiles: StateFlow<List<WireGuardProfile>> = _profiles.asStateFlow()

    private val _activeProfileId = MutableStateFlow<String?>(null)
    val activeProfileId: StateFlow<String?> = _activeProfileId.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /** Whether WireGuard routing mode is currently active in preferences. */
    private val _isWgActive = MutableStateFlow(false)
    val isWgActive: StateFlow<Boolean> = _isWgActive.asStateFlow()

    /** Split-DNS zones for routing internal domains via WireGuard DNS. */
    private val _splitDnsZones = MutableStateFlow("")
    val splitDnsZones: StateFlow<String> = _splitDnsZones.asStateFlow()

    /** Exclude LAN/private IPs from WireGuard tunnel. */
    private val _excludeLan = MutableStateFlow(false)
    val excludeLan: StateFlow<Boolean> = _excludeLan.asStateFlow()

    /** Let apps that bind a socket to a specific network skip the tunnel. */
    private val _allowAppBypass = MutableStateFlow(false)
    val allowAppBypass: StateFlow<Boolean> = _allowAppBypass.asStateFlow()

    /** One-shot UI events. */
    private val _events = MutableSharedFlow<WireGuardUiEvent>()
    val events: SharedFlow<WireGuardUiEvent> = _events.asSharedFlow()

    init {
        // Stream profiles + active id so the list reacts to imports/deletes.
        combine(appPrefs.wgProfiles, appPrefs.wgActiveProfileId) { list, active ->
            list to active
        }.onEach { (list, active) ->
            _profiles.value = list
            _activeProfileId.value = active ?: list.firstOrNull { it.configIssue == null }?.id
        }.launchIn(viewModelScope)

        viewModelScope.launch {
            _isWgActive.value =
                appPrefs.getRoutingModeSnapshot() == AppPreferences.ROUTING_MODE_WIREGUARD
            _splitDnsZones.value = appPrefs.splitDnsZones.first()
            _excludeLan.value = appPrefs.excludeLan.first()
            _allowAppBypass.value = appPrefs.allowAppBypass.first()
        }
    }

    /**
     * Read a .conf file via SAF URI, parse it, and save it as a new profile.
     * If no profile is currently active, the new one becomes active.
     */
    fun importFromUri(uri: Uri, fallbackName: String? = null) {
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null
            try {
                val rawText = withContext(Dispatchers.IO) {
                    platform.openInputStream(uri)
                        ?.use { it.bufferedReader(Charsets.UTF_8).readText() }
                        ?: throw Exception("Cannot open input stream")
                }

                if (rawText.isBlank()) {
                    _error.value = "File is empty"
                    return@launch
                }

                val parsed = WireGuardConfigParser.parse(rawText)
                val displayName = fallbackName?.takeIf { it.isNotBlank() }
                    ?: deriveNameFromUri(uri)
                    ?: defaultUniqueName()
                val profile = WireGuardProfile(
                    id = WireGuardProfile.newId(),
                    name = displayName,
                    config = parsed,
                )
                val makeActive = appPrefs.getActiveWgProfileSnapshot() == null && profile.configIssue == null
                appPrefs.addOrUpdateWgProfile(profile, makeActive = makeActive)
                _events.emit(WireGuardUiEvent.ProfileImported(displayName))
                if (makeActive && _isWgActive.value) {
                    platform.requestRestart()
                }
            } catch (e: IllegalArgumentException) {
                _error.value = e.message ?: "Invalid WireGuard configuration"
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to import configuration"
            } finally {
                _isLoading.value = false
            }
        }
    }

    /** Switch which profile the VPN uses. Restarts the tunnel if WG is on. */
    fun setActiveProfile(id: String) {
        viewModelScope.launch {
            val profile = _profiles.value.firstOrNull { it.id == id } ?: return@launch
            profile.configIssue?.let { issue ->
                _error.value = fixFirstMessage(profile, issue)
                return@launch
            }
            appPrefs.setActiveWgProfile(id)
            _events.emit(WireGuardUiEvent.ProfileActivated(profile.name))
            if (_isWgActive.value) {
                platform.requestRestart()
            }
        }
    }

    fun renameProfile(id: String, newName: String) {
        val name = newName.trim()
        if (name.isEmpty()) return
        viewModelScope.launch {
            appPrefs.renameWgProfile(id, name)
            _events.emit(WireGuardUiEvent.ProfileRenamed)
        }
    }

    fun deleteProfile(id: String) {
        viewModelScope.launch {
            val target = _profiles.value.firstOrNull { it.id == id } ?: return@launch
            val wasActive = _activeProfileId.value == id
            appPrefs.removeWgProfile(id)
            _events.emit(WireGuardUiEvent.ProfileDeleted(target.name))
            if (wasActive) platform.cancelWireGuardConfigIssueNotification()

            // If the active profile was deleted and WG was on, either:
            //  - restart with the next usable profile, or
            //  - turn WG off (none left) rather than restart into a refusal.
            if (wasActive && _isWgActive.value) {
                if (appPrefs.getActiveWgProfileSnapshot() == null) {
                    appPrefs.setRoutingMode(AppPreferences.ROUTING_MODE_DIRECT)
                    _isWgActive.value = false
                    _events.emit(WireGuardUiEvent.WireGuardToggled(false))
                }
                platform.requestRestart()
            }
        }
    }

    /**
     * Toggle WireGuard routing mode. Requires at least one profile to enable.
     */
    fun toggleWireGuard() {
        viewModelScope.launch {
            val newActive = !_isWgActive.value
            if (newActive) {
                val active = appPrefs.getActiveWgProfileSnapshot()
                if (active == null) {
                    _error.value = "Import a config first"
                    return@launch
                }
                active.configIssue?.let { issue ->
                    _error.value = fixFirstMessage(active, issue)
                    return@launch
                }
                // HTTPS filtering and WireGuard routing are mutually
                // exclusive: TcpIpStack terminates flows and dials the
                // destination directly, bypassing the WG tunnel. Turn
                // HTTPS filtering off so WG actually carries traffic.
                if (appPrefs.getHttpsFilteringEnabledSnapshot()) {
                    appPrefs.setHttpsFilteringEnabled(false)
                    _events.emit(WireGuardUiEvent.HttpsFilteringDisabledForWg)
                }
                appPrefs.setRoutingMode(AppPreferences.ROUTING_MODE_WIREGUARD)
            } else {
                appPrefs.setRoutingMode(AppPreferences.ROUTING_MODE_DIRECT)
            }
            _isWgActive.value = newActive
            platform.requestRestart()
            _events.emit(WireGuardUiEvent.WireGuardToggled(newActive))
        }
    }

    fun setExcludeLan(enabled: Boolean) {
        _excludeLan.value = enabled
        viewModelScope.launch { appPrefs.setExcludeLan(enabled) }
    }

    fun setAllowAppBypass(enabled: Boolean) {
        _allowAppBypass.value = enabled
        viewModelScope.launch {
            appPrefs.setAllowAppBypass(enabled)
            platform.requestRestart()
        }
    }

    fun setSplitDnsZones(zones: String) {
        _splitDnsZones.value = zones
        viewModelScope.launch { appPrefs.setSplitDnsZones(zones) }
    }

    fun clearError() {
        _error.value = null
    }

    private fun fixFirstMessage(profile: WireGuardProfile, issue: WgConfigIssue): String {
        return platform.getString(R.string.wireguard_issue_fix_first, profile.name, platform.describeWgIssue(issue))
    }

    private fun deriveNameFromUri(uri: Uri): String? =
        platform.displayNameFromUri(uri)?.removeSuffix(".conf")?.takeIf { it.isNotBlank() }

    private fun defaultUniqueName(): String {
        val existing = _profiles.value.map { it.name }.toSet()
        var n = 1
        while ("Tunnel $n" in existing) n++
        return "Tunnel $n"
    }

    fun onIntent(intent: WireGuardImportUiIntent) {
        when (intent) {
            is WireGuardImportUiIntent.ImportFromUri -> importFromUri(intent.uri, intent.fallbackName)
            is WireGuardImportUiIntent.SetActiveProfile -> setActiveProfile(intent.id)
            is WireGuardImportUiIntent.RenameProfile -> renameProfile(intent.id, intent.newName)
            is WireGuardImportUiIntent.DeleteProfile -> deleteProfile(intent.id)
            WireGuardImportUiIntent.ToggleWireGuard -> toggleWireGuard()
            is WireGuardImportUiIntent.SetExcludeLan -> setExcludeLan(intent.enabled)
            is WireGuardImportUiIntent.SetAllowAppBypass -> setAllowAppBypass(intent.enabled)
            is WireGuardImportUiIntent.SetSplitDnsZones -> setSplitDnsZones(intent.zones)
            WireGuardImportUiIntent.ClearError -> clearError()
        }
    }

}
