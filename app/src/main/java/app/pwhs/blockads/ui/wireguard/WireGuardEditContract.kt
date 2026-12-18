package app.pwhs.blockads.ui.wireguard

import app.pwhs.blockads.data.entities.WireGuardConfig
import app.pwhs.blockads.data.entities.WireGuardInterface
import app.pwhs.blockads.data.entities.WireGuardPeer
import app.pwhs.blockads.data.entities.WireGuardProfile

typealias WireGuardEditUiState = WireGuardEditState

sealed interface WireGuardEditUiIntent {
    data class Load(val profileId: String) : WireGuardEditUiIntent
    data class SetName(val value: String) : WireGuardEditUiIntent
    data class SetPrivateKey(val value: String) : WireGuardEditUiIntent
    data class SetAddresses(val value: String) : WireGuardEditUiIntent
    data class SetListenPort(val value: String) : WireGuardEditUiIntent
    data class SetDns(val value: String) : WireGuardEditUiIntent
    data class UpdatePeer(val rowId: String, val transform: (PeerFormState) -> PeerFormState) : WireGuardEditUiIntent
    data object AddPeer : WireGuardEditUiIntent
    data class RemovePeer(val rowId: String) : WireGuardEditUiIntent
    data object Save : WireGuardEditUiIntent
}

typealias WireGuardEditUiEffect = WireGuardEditViewModel.EditEvent
