package app.pwhs.blockads.ui.home

import app.pwhs.blockads.ui.event.UiEvent
import app.pwhs.blockads.ui.home.data.HomeWidgetId
import app.pwhs.blockads.ui.home.data.RecentLogFilter
import app.pwhs.shared.data.entities.ShadowsocksProfile

data class HomeUiState(
    val isLoading: Boolean = true,
    val filterLoadFailed: Boolean = false,
    val blockedCount: Int = 0,
    val totalCount: Int = 0,
    val domainCount: Int = 0,
    val isEditingHome: Boolean = false,
    val protectionUptimeMs: Long = 0L,
    val recentFilter: RecentLogFilter? = null,
)

sealed interface HomeUiIntent {
    data class SetRecentFilter(val filter: RecentLogFilter) : HomeUiIntent
    data class DismissMilestoneDialog(val milestone: Long) : HomeUiIntent
    data object ToggleEditHome : HomeUiIntent
    data class SetEditingHome(val editing: Boolean) : HomeUiIntent
    data class MoveHomeWidget(val fromIndex: Int, val toIndex: Int) : HomeUiIntent
    data class RemoveHomeWidget(val widget: HomeWidgetId) : HomeUiIntent
    data class AddHomeWidget(val widget: HomeWidgetId) : HomeUiIntent
    data object ResetHomeWidgets : HomeUiIntent
    data object PreloadFilter : HomeUiIntent
    data object RetryLoadFilter : HomeUiIntent
    data class AddToWhitelist(val domain: String) : HomeUiIntent
    data class RemoveFromWhitelist(val domain: String) : HomeUiIntent
    data class AddWildcardWhitelist(val domain: String) : HomeUiIntent
    data class AddToCustomBlockRules(val domain: String) : HomeUiIntent
    data class SetRoutingMode(val mode: String) : HomeUiIntent
    data class SaveShadowsocksUri(val uri: String) : HomeUiIntent
    data object DismissVpnRevokedWarning : HomeUiIntent
}

typealias HomeUiEffect = UiEvent
