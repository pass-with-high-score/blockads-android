package app.pwhs.blockadstv.ui.screens.home

import app.pwhs.blockadstv.service.VpnState
import app.pwhs.shared.data.entities.TopBlockedDomain

data class TvHomeUiState(
    val vpnState: VpnState = VpnState.STOPPED,
    val routingMode: String = "",
    val vpnEnabled: Boolean = false,
    val vpnConnecting: Boolean = false,
    val blockedCount: Int = 0,
    val totalCount: Int = 0,
    val securityThreats: Int = 0,
    val filterRuleCount: Int = 0,
    val topBlockedDomains: List<TopBlockedDomain> = emptyList(),
    val protectionUptimeMs: Long = 0L,
)

sealed interface TvHomeUiIntent {
    data object Refresh : TvHomeUiIntent
}

sealed interface TvHomeUiEffect
