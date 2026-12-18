package app.pwhs.blockads.ui.filter.detail

import app.pwhs.blockads.ui.event.UiEvent
import app.pwhs.shared.data.entities.FilterList

data class FilterDetailUiState(
    val filter: FilterList? = null,
    val blockedCount: Int = 0,
    val testDomainQuery: String = "",
    val testDomainResult: Boolean? = null,
    val isTestingDomain: Boolean = false,
    val isUpdating: Boolean = false,
    val showEditDialog: Boolean = false,
    val editName: String = "",
    val editUrl: String = "",
    val editError: String = "",
    val isSavingEdit: Boolean = false,
    val ruleBreakdown: FilterRuleBreakdown = FilterRuleBreakdown(),
)

sealed interface FilterDetailUiIntent {
    data class SetTestDomainQuery(val query: String) : FilterDetailUiIntent
    data object TestDomain : FilterDetailUiIntent
    data object ToggleFilter : FilterDetailUiIntent
    data object UpdateFilter : FilterDetailUiIntent
    data object SwitchBuildMode : FilterDetailUiIntent
    data object DeleteFilter : FilterDetailUiIntent
    data object OpenEditDialog : FilterDetailUiIntent
    data object CloseEditDialog : FilterDetailUiIntent
    data class SetEditName(val name: String) : FilterDetailUiIntent
    data class SetEditUrl(val url: String) : FilterDetailUiIntent
    data object SaveEdit : FilterDetailUiIntent
}

typealias FilterDetailUiEffect = UiEvent
