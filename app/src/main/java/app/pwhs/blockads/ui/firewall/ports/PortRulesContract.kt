package app.pwhs.blockads.ui.firewall.ports

import app.pwhs.blockads.data.entities.PortAction
import app.pwhs.blockads.data.entities.PortDirection
import app.pwhs.blockads.data.entities.PortProtocol
import app.pwhs.blockads.data.entities.PortRule
import app.pwhs.blockads.service.portrules.FirewallPlatform
import app.pwhs.blockads.ui.common.AppInfoData

data class PortRulesUiState(
    val isEnabled: Boolean = false,
    val isStrict: Boolean = true,
    val isLoading: Boolean = true,
    val platform: FirewallPlatform = FirewallPlatform.ANDROID,
    val rules: List<PortRule> = emptyList(),
    val apps: List<AppInfoData> = emptyList()
) {
    val appRules: List<PortRule>
        get() = rules.filter { it.packageName.isNotEmpty() }

    val globalRules: List<PortRule>
        get() = rules.filter { it.packageName.isEmpty() }

    fun labelFor(rule: PortRule): String =
        if (rule.packageName.isEmpty()) "" else apps.firstOrNull { it.packageName == rule.packageName }?.label
            ?: rule.packageName
}

sealed interface PortRulesIntent {
    data class SetEnabled(val enabled: Boolean) : PortRulesIntent
    data class SetStrict(val strict: Boolean) : PortRulesIntent
    data class SetPlatform(val platform: FirewallPlatform) : PortRulesIntent
    data class AddRule(
        val packageName: String,
        val direction: PortDirection,
        val protocol: PortProtocol,
        val portStart: Int,
        val portEnd: Int,
        val action: PortAction
    ) : PortRulesIntent

    data class DeleteRule(val id: Long) : PortRulesIntent
    data object RestoreDefaults : PortRulesIntent
}

sealed interface PortRulesEffect {
    data class ShowMessage(val message: String) : PortRulesEffect
}
