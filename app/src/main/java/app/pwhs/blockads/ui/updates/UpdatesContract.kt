package app.pwhs.blockads.ui.updates

import android.app.Activity
import app.pwhs.blockads.BuildConfig
import app.pwhs.blockads.update.UpdateChannel
import app.pwhs.blockads.update.UpdateState

enum class ComponentUpdateStatus {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    UPDATED,
    NOT_INSTALLED,
    FAILED,
}

data class ComponentStatus(
    val status: ComponentUpdateStatus = ComponentUpdateStatus.IDLE,
    val detail: String? = null,
    val enabledCount: Int = 0,
    val lastUpdatedMs: Long = 0L,
)

data class UpdatesUiState(
    val appVersionName: String = BuildConfig.VERSION_NAME,
    val supportsInAppUpdate: Boolean = false,
    val supportsChannelSelection: Boolean = false,
    val updateChannel: UpdateChannel = UpdateChannel.fromVersionName(BuildConfig.VERSION_NAME),
    val appUpdateState: UpdateState = UpdateState.Idle,
    val filtersStatus: ComponentStatus = ComponentStatus(),
    val geoIpStatus: ComponentStatus = ComponentStatus(),
    val aiModelStatus: ComponentStatus = ComponentStatus(),
    val isCheckingAll: Boolean = false,
    val showChangelogSheet: Boolean = false,
    val showChannelDialog: Boolean = false,
)

sealed interface UpdatesUiIntent {
    data object CheckAllUpdates : UpdatesUiIntent
    data class StartAppUpdate(val activity: Activity) : UpdatesUiIntent
    data object CompletePlayUpdate : UpdatesUiIntent
    data object CancelDownload : UpdatesUiIntent
    data object SkipAppUpdate : UpdatesUiIntent
    data class SelectChannel(val channel: UpdateChannel) : UpdatesUiIntent
    data class SetShowChangelog(val show: Boolean) : UpdatesUiIntent
    data class SetShowChannelDialog(val show: Boolean) : UpdatesUiIntent
}

sealed interface UpdatesUiEffect {
    data class ShowMessage(val message: String) : UpdatesUiEffect
}
