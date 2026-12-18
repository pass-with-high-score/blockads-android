package app.pwhs.blockads.ui.domainrules

import app.pwhs.blockads.data.model.SniProxyRule
import app.pwhs.blockads.ui.domainrules.data.RulePreset
import app.pwhs.blockads.ui.event.UiEvent
import app.pwhs.blockads.utils.ParsedFilterRule
import app.pwhs.shared.data.entities.CustomDnsRule
import app.pwhs.shared.data.entities.WhitelistDomain

data class DomainRulesUiState(
    val whitelistDomains: List<WhitelistDomain> = emptyList(),
    val blocklistDomains: List<CustomDnsRule> = emptyList(),
    val profileFilterRules: List<ParsedFilterRule> = emptyList(),
    val sniProxyRules: List<SniProxyRule> = emptyList(),
    val installedApps: List<InstalledAppOption> = emptyList(),
)

sealed interface DomainRulesUiIntent {
    data class AddWhitelistDomain(val domain: String) : DomainRulesUiIntent
    data class UpdateWhitelistDomain(val oldDomain: WhitelistDomain, val newDomain: String) : DomainRulesUiIntent
    data class ToggleWhitelistDomain(val domain: WhitelistDomain) : DomainRulesUiIntent
    data class RemoveWhitelistDomain(val domain: WhitelistDomain) : DomainRulesUiIntent
    data class AddBlocklistDomain(val domain: String) : DomainRulesUiIntent
    data class UpdateBlocklistDomain(val oldRule: CustomDnsRule, val newDomain: String) : DomainRulesUiIntent
    data class ToggleBlocklistDomain(val rule: CustomDnsRule) : DomainRulesUiIntent
    data class RemoveBlocklistDomain(val rule: CustomDnsRule) : DomainRulesUiIntent
    data class ImportDomains(val domains: List<String>, val isAllow: Boolean) : DomainRulesUiIntent
    data class AddProfileRule(
        val type: String,
        val param: String,
        val policy: String,
        val packageName: String,
    ) : DomainRulesUiIntent
    data class UpdateProfileRule(
        val oldRawLine: String,
        val oldDomain: String,
        val type: String,
        val param: String,
        val policy: String,
        val packageName: String,
    ) : DomainRulesUiIntent
    data class ToggleProfileRule(val rule: ParsedFilterRule) : DomainRulesUiIntent
    data class RemoveProfileRule(val rule: ParsedFilterRule) : DomainRulesUiIntent
    data class RestoreProfileRule(val rule: ParsedFilterRule) : DomainRulesUiIntent
    data class AddPresetRules(val presets: List<RulePreset>) : DomainRulesUiIntent
    data class BulkDeleteRules(val rules: List<ParsedFilterRule>) : DomainRulesUiIntent
    data class SwapRulePriority(val first: ParsedFilterRule, val second: ParsedFilterRule) : DomainRulesUiIntent
    data object LoadInstalledApps : DomainRulesUiIntent
    data class SaveSniProxyRule(val rule: SniProxyRule) : DomainRulesUiIntent
    data class ToggleSniProxyRule(val ruleId: String) : DomainRulesUiIntent
    data class DeleteSniProxyRule(val ruleId: String) : DomainRulesUiIntent
}

typealias DomainRulesUiEffect = UiEvent
