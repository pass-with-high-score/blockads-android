package app.pwhs.blockads.ui.settings.aishield

import android.net.Uri
import app.pwhs.blockads.utils.AiDomainVerdict
import app.pwhs.blockads.utils.AiModelConfig

data class AiShieldUiState(
    val isEnabled: Boolean = false,
    val threshold: Float = AiModelConfig.DEFAULT_THRESHOLD,
    val isModelDownloaded: Boolean = false,
    val modelVersion: String? = null,
    val fileSizeBytes: Long = 0L,
    val lastUpdatedMs: Long = 0L,
    val isLoading: Boolean = false,
    val testDomainInput: String = "",
    val testVerdict: AiDomainVerdict? = null
)

sealed interface AiShieldUiIntent {
    data class ToggleEnabled(val enabled: Boolean) : AiShieldUiIntent
    data class SetThreshold(val threshold: Float) : AiShieldUiIntent
    data object DownloadOrUpdate : AiShieldUiIntent
    data class ImportLocalFile(val uri: Uri) : AiShieldUiIntent
    data object DeleteModel : AiShieldUiIntent
    data class UpdateTestDomain(val domain: String) : AiShieldUiIntent
    data object RunDomainTest : AiShieldUiIntent
}

sealed interface AiShieldUiEffect {
    data class ShowSnackbar(val message: String) : AiShieldUiEffect
}
