package app.pwhs.blockadstv.ui.screens.firewall

import app.pwhs.blockadstv.data.entities.PortAction
import app.pwhs.blockadstv.data.entities.PortProtocol
import app.pwhs.blockadstv.data.entities.PortRule

data class PortRulesUiState(
    val isEnabled: Boolean = false,
    val isStrict: Boolean = true,
    val rules: List<PortRule> = emptyList(),
)

sealed interface PortRulesIntent {
    data class SetEnabled(val enabled: Boolean) : PortRulesIntent
    data class SetStrict(val strict: Boolean) : PortRulesIntent

    data class AddRule(
        val packageName: String,
        val protocol: PortProtocol,
        val portStart: Int,
        val portEnd: Int,
        val action: PortAction,
    ) : PortRulesIntent

    data class DeleteRule(val id: Long) : PortRulesIntent
    data object RestoreDefaults : PortRulesIntent
    data object ClearAll : PortRulesIntent
}
