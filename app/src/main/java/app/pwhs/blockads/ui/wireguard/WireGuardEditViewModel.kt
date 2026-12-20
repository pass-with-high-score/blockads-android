package app.pwhs.blockads.ui.wireguard

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.WireGuardConfig
import app.pwhs.blockads.data.entities.WireGuardInterface
import app.pwhs.blockads.data.entities.WireGuardPeer
import app.pwhs.blockads.data.entities.WireGuardProfile
import app.pwhs.blockads.service.ServiceController
import app.pwhs.blockads.service.vpn.VpnNotificationManager
import app.pwhs.blockads.utils.WireGuardConfigParser
import app.pwhs.blockads.utils.WireGuardValidators
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.UUID

/**
 * Editable state for one peer. List-typed fields are kept as comma-joined
 * strings while the user types; we only split + trim on validate/save.
 */
data class PeerFormState(
    val rowId: String = UUID.randomUUID().toString(),
    val publicKey: String = "",
    val presharedKey: String = "",
    val endpoint: String = "",
    val allowedIPs: String = "",
    val persistentKeepalive: String = "",
)

/**
 * Editable state for the whole profile. Mirrors [WireGuardConfig] +
 * [WireGuardProfile.name] but with all fields as user-typed strings so
 * the form can accept partial / invalid input without losing data.
 */
data class WireGuardEditState(
    val profileId: String = "",
    val name: String = "",
    val privateKey: String = "",
    val addresses: String = "",
    val listenPort: String = "",
    val dns: String = "",
    val peers: List<PeerFormState> = listOf(PeerFormState()),
    val baseInterface: WireGuardInterface? = null,
    val isNew: Boolean = false,
) {
    val isAmnezia: Boolean
        get() = baseInterface?.isAmnezia == true
}

/**
 * Per-field error messages. Keys are stable identifiers used by the
 * screen to attach `supportingText`. Peer errors are keyed by
 * "peer.<rowId>.<field>".
 */
data class WireGuardEditErrors(val map: Map<String, String> = emptyMap()) {
    val isValid: Boolean get() = map.isEmpty()
    operator fun get(key: String): String? = map[key]
}

class WireGuardEditViewModel(
    application: Application,
) : AndroidViewModel(application), KoinComponent {

    private val appPrefs: AppPreferences by inject()

    private val _state = MutableStateFlow(WireGuardEditState())
    val state: StateFlow<WireGuardEditState> = _state.asStateFlow()

    private val _errors = MutableStateFlow(WireGuardEditErrors())
    val errors: StateFlow<WireGuardEditErrors> = _errors.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _events = MutableSharedFlow<EditEvent>()
    val events: SharedFlow<EditEvent> = _events.asSharedFlow()

    sealed class EditEvent {
        data class Saved(val name: String) : EditEvent()
        data class Failed(val message: String) : EditEvent()
    }

    /** Load a profile into the form, or initialize a blank one when [profileId] is null/blank. */
    fun load(profileId: String?) {
        if (profileId.isNullOrBlank()) {
            _state.value = WireGuardEditState(
                profileId = WireGuardProfile.newId(),
                peers = listOf(PeerFormState(allowedIPs = "0.0.0.0/0, ::/0")),
                isNew = true,
            )
            _errors.value = WireGuardEditErrors()
            _isLoading.value = false
            return
        }
        viewModelScope.launch {
            _isLoading.value = true
            val profile = appPrefs.getWgProfilesSnapshot().firstOrNull { it.id == profileId }
            if (profile == null) {
                _events.emit(EditEvent.Failed("Profile not found"))
                _isLoading.value = false
                return@launch
            }
            _state.value = profile.toFormState()
            // Surface problems an imported config arrived with, before the user tries to save.
            _errors.value = WireGuardEditErrors(validate(_state.value))
            _isLoading.value = false
        }
    }

    fun setName(value: String) {
        _state.update { it.copy(name = value) }
        clearError(FIELD_NAME)
    }

    fun setPrivateKey(value: String) {
        _state.update { it.copy(privateKey = value) }
        clearError(FIELD_PRIVATE_KEY)
    }

    fun setAddresses(value: String) {
        _state.update { it.copy(addresses = value) }
        clearError(FIELD_ADDRESSES)
    }

    fun setListenPort(value: String) {
        _state.update { it.copy(listenPort = value) }
        clearError(FIELD_LISTEN_PORT)
    }

    fun setDns(value: String) {
        _state.update { it.copy(dns = value) }
        clearError(FIELD_DNS)
    }

    fun updatePeer(rowId: String, transform: (PeerFormState) -> PeerFormState) {
        _state.update { s ->
            s.copy(peers = s.peers.map { if (it.rowId == rowId) transform(it) else it })
        }
        clearPeerErrors(rowId)
    }

    fun addPeer() = _state.update { it.copy(peers = it.peers + PeerFormState()) }

    fun removePeer(rowId: String) {
        _state.update { s ->
            if (s.peers.size <= 1) s
            else s.copy(peers = s.peers.filterNot { it.rowId == rowId })
        }
        clearPeerErrors(rowId)
    }

    fun applyFromConf(rawConf: String): Boolean {
        val trimmed = rawConf.trim()
        if (trimmed.isEmpty()) return false
        return try {
            val parsed = WireGuardConfigParser.parse(trimmed)
            val current = _state.value
            val derivedName = current.name.ifBlank {
                val baseName = if (parsed.isAmnezia) "AmneziaWG" else "WireGuard"
                val endpointHost = parsed.peers.firstOrNull()?.endpoint
                    ?.substringBeforeLast(":")
                    ?.trim()
                    ?.removeSurrounding("[", "]")
                    ?.takeIf { it.isNotEmpty() }
                if (endpointHost != null) "$baseName ($endpointHost)" else baseName
            }
            val filled = WireGuardProfile(
                id = current.profileId.ifBlank { WireGuardProfile.newId() },
                name = derivedName,
                config = parsed,
            ).toFormState().copy(isNew = current.isNew)
            _state.value = filled
            _errors.value = WireGuardEditErrors(validate(filled))
            true
        } catch (_: Exception) {
            false
        }
    }

    fun exportConf(): String = WireGuardConfigParser.format(_state.value.toProfile().config)

    private fun clearError(key: String) {
        val current = _errors.value.map
        if (key in current) {
            _errors.value = WireGuardEditErrors(current - key)
        }
    }

    private fun clearPeerErrors(rowId: String) {
        val prefix = "peer.$rowId."
        val current = _errors.value.map
        if (current.keys.any { it.startsWith(prefix) }) {
            _errors.value = WireGuardEditErrors(current.filterKeys { !it.startsWith(prefix) })
        }
    }

    /**
     * Validate every field and persist if valid. Restarts the VPN if the
     * edited profile is the active one and WireGuard routing is on.
     */
    fun save() {
        viewModelScope.launch {
            val s = _state.value
            val errors = validate(s)
            _errors.value = WireGuardEditErrors(errors)
            if (errors.isNotEmpty()) {
                _events.emit(EditEvent.Failed("Fix the highlighted fields"))
                return@launch
            }

            val updated = s.toProfile()
            val active = appPrefs.getActiveWgProfileSnapshot()
            appPrefs.addOrUpdateWgProfile(updated, makeActive = s.isNew && active == null)
            _events.emit(EditEvent.Saved(updated.name))
            if (active?.id == updated.id) VpnNotificationManager.cancelWireGuardConfigIssue(getApplication())

            // Restart VPN only if this profile is the active one and WG is on.
            val isWgOn =
                appPrefs.getRoutingModeSnapshot() == AppPreferences.ROUTING_MODE_WIREGUARD
            if (isWgOn && active?.id == updated.id) {
                ServiceController.requestRestart(getApplication())
            }
        }
    }

    private fun validate(s: WireGuardEditState): Map<String, String> {
        val errs = mutableMapOf<String, String>()
        if (s.name.isBlank()) errs[FIELD_NAME] = "Name is required"
        WireGuardValidators.key(s.privateKey, "Private key")?.let { errs[FIELD_PRIVATE_KEY] = it }

        val addresses = s.addresses.splitTrim()
        if (addresses.isEmpty()) {
            errs[FIELD_ADDRESSES] = "At least one address is required"
        } else {
            addresses.firstNotNullOfOrNull { WireGuardValidators.address(it) }
                ?.let { errs[FIELD_ADDRESSES] = it }
        }

        WireGuardValidators.port(s.listenPort)?.let { errs[FIELD_LISTEN_PORT] = it }

        s.dns.splitTrim().firstNotNullOfOrNull { WireGuardValidators.ip(it) }
            ?.let { errs[FIELD_DNS] = it }

        if (s.peers.isEmpty()) {
            errs[FIELD_PEERS] = "At least one peer is required"
        }
        for (peer in s.peers) {
            WireGuardValidators.key(peer.publicKey, "Public key")
                ?.let { errs["peer.${peer.rowId}.publicKey"] = it }
            WireGuardValidators.key(peer.presharedKey, "Preshared key", optional = true)
                ?.let { errs["peer.${peer.rowId}.presharedKey"] = it }
            WireGuardValidators.endpoint(peer.endpoint, optional = true)
                ?.let { errs["peer.${peer.rowId}.endpoint"] = it }
            peer.allowedIPs.splitTrim().firstNotNullOfOrNull { WireGuardValidators.allowedIp(it) }
                ?.let { errs["peer.${peer.rowId}.allowedIPs"] = it }
            WireGuardValidators.keepalive(peer.persistentKeepalive)
                ?.let { errs["peer.${peer.rowId}.persistentKeepalive"] = it }
        }
        // A peer may legitimately claim nothing, but if none do the tunnel carries no traffic.
        if (s.peers.all { it.allowedIPs.splitTrim().isEmpty() }) {
            for (peer in s.peers) {
                errs["peer.${peer.rowId}.allowedIPs"] = "At least one peer needs Allowed IPs, or nothing is tunneled"
            }
        }
        return errs
    }

    private fun WireGuardEditState.toProfile(): WireGuardProfile = WireGuardProfile(
        id = profileId,
        name = name.trim(),
        config = WireGuardConfig(
            interfaceConfig = (baseInterface ?: WireGuardInterface(
                privateKey = "",
                address = emptyList(),
            )).copy(
                privateKey = privateKey.trim(),
                address = addresses.splitTrim().map(WireGuardValidators::normalizeAddress),
                listenPort = listenPort.trim().toIntOrNull(),
                dns = dns.splitTrim(),
            ),
            peers = peers.map { p ->
                WireGuardPeer(
                    publicKey = p.publicKey.trim(),
                    presharedKey = p.presharedKey.trim().takeIf { it.isNotEmpty() },
                    endpoint = p.endpoint.trim().takeIf { it.isNotEmpty() },
                    allowedIPs = p.allowedIPs.splitTrim(),
                    persistentKeepalive = p.persistentKeepalive.trim().toIntOrNull(),
                )
            },
        ),
    )

    private fun WireGuardProfile.toFormState() = WireGuardEditState(
        profileId = id,
        name = name,
        privateKey = config.interfaceConfig.privateKey,
        addresses = config.interfaceConfig.address.joinToString(", "),
        listenPort = config.interfaceConfig.listenPort?.toString().orEmpty(),
        dns = config.interfaceConfig.dns.joinToString(", "),
        baseInterface = config.interfaceConfig,
        peers = config.peers.map { p ->
            PeerFormState(
                publicKey = p.publicKey,
                presharedKey = p.presharedKey.orEmpty(),
                endpoint = p.endpoint.orEmpty(),
                allowedIPs = p.allowedIPs.joinToString(", "),
                persistentKeepalive = p.persistentKeepalive?.toString().orEmpty(),
            )
        }.ifEmpty { listOf(PeerFormState()) },
    )

    private fun String.splitTrim(): List<String> =
        split(",").map { it.trim() }.filter { it.isNotEmpty() }

    private inline fun MutableStateFlow<WireGuardEditState>.update(
        transform: (WireGuardEditState) -> WireGuardEditState,
    ) {
        value = transform(value)
    }

    companion object {
        const val FIELD_NAME = "name"
        const val FIELD_PRIVATE_KEY = "privateKey"
        const val FIELD_ADDRESSES = "addresses"
        const val FIELD_LISTEN_PORT = "listenPort"
        const val FIELD_DNS = "dns"
        const val FIELD_PEERS = "peers"
    }
}
