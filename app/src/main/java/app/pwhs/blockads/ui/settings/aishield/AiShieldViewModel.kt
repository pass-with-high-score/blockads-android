package app.pwhs.blockads.ui.settings.aishield

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.R
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.remote.AiModelDownloadManager
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.utils.AiDomainClassifier
import app.pwhs.blockads.utils.AnalyticsTracker
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class AiShieldViewModel(
    private val appPrefs: AppPreferences,
    private val filterRepo: FilterListRepository,
    private val downloadManager: AiModelDownloadManager,
    application: Application
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(AiShieldUiState())
    val uiState: StateFlow<AiShieldUiState> = _uiState.asStateFlow()

    private val _effect = MutableSharedFlow<AiShieldUiEffect>(extraBufferCapacity = 2)
    val effect: SharedFlow<AiShieldUiEffect> = _effect.asSharedFlow()

    init {
        refreshModelInfo()
        viewModelScope.launch {
            combine(
                appPrefs.aiDomainShieldEnabled,
                appPrefs.aiDomainShieldThreshold
            ) { enabled, threshold -> enabled to threshold }
                .collect { (enabled, threshold) ->
                    _uiState.update { it.copy(isEnabled = enabled, threshold = threshold) }
                }
        }
    }

    fun onIntent(intent: AiShieldUiIntent) {
        when (intent) {
            is AiShieldUiIntent.ToggleEnabled -> toggleEnabled(intent.enabled)
            is AiShieldUiIntent.SetThreshold -> setThreshold(intent.threshold)
            AiShieldUiIntent.DownloadOrUpdate -> downloadOrUpdate(enableAfter = false)
            is AiShieldUiIntent.ImportLocalFile -> importLocalFile(intent.uri)
            AiShieldUiIntent.DeleteModel -> deleteModel()
            is AiShieldUiIntent.UpdateTestDomain -> _uiState.update {
                it.copy(testDomainInput = intent.domain)
            }
            AiShieldUiIntent.RunDomainTest -> runDomainTest()
        }
    }

    private fun refreshModelInfo() {
        val info = downloadManager.getModelInfo()
        _uiState.update {
            it.copy(
                isModelDownloaded = info.isDownloaded,
                modelVersion = info.version,
                fileSizeBytes = info.fileSizeBytes,
                lastUpdatedMs = info.lastUpdatedMs
            )
        }
    }

    private fun toggleEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (!enabled) {
                appPrefs.setAiDomainShieldEnabled(false)
                filterRepo.aiDomainShieldEnabled = false
                AnalyticsTracker.trackFeatureToggle(AnalyticsTracker.TrackedFeature.AI_SHIELD, false)
                return@launch
            }
            if (!downloadManager.isModelDownloaded()) {
                downloadOrUpdate(enableAfter = true)
                return@launch
            }
            appPrefs.setAiDomainShieldEnabled(true)
            filterRepo.aiDomainShieldEnabled = true
            filterRepo.reloadAiClassifier()
            AnalyticsTracker.trackFeatureToggle(AnalyticsTracker.TrackedFeature.AI_SHIELD, true)
        }
    }

    private fun setThreshold(threshold: Float) {
        viewModelScope.launch {
            appPrefs.setAiDomainShieldThreshold(threshold)
            filterRepo.aiDomainShieldThreshold = threshold
            if (_uiState.value.testVerdict != null) {
                runDomainTest()
            }
        }
    }

    private fun downloadOrUpdate(enableAfter: Boolean) {
        if (_uiState.value.isLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val result = downloadManager.downloadOrUpdate(force = true)
            _uiState.update { it.copy(isLoading = false) }
            refreshModelInfo()
            result.onSuccess { version ->
                filterRepo.reloadAiClassifier()
                if (enableAfter) {
                    appPrefs.setAiDomainShieldEnabled(true)
                    filterRepo.aiDomainShieldEnabled = true
                    AnalyticsTracker.trackFeatureToggle(AnalyticsTracker.TrackedFeature.AI_SHIELD, true)
                }
                _effect.tryEmit(
                    AiShieldUiEffect.ShowSnackbar(
                        getApplication<Application>().getString(R.string.ai_shield_update_success, version)
                    )
                )
            }.onFailure {
                _effect.tryEmit(
                    AiShieldUiEffect.ShowSnackbar(
                        getApplication<Application>().getString(R.string.settings_ai_download_failed)
                    )
                )
            }
        }
    }

    private fun importLocalFile(uri: Uri) {
        if (_uiState.value.isLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val result = downloadManager.importLocalModel(uri)
            _uiState.update { it.copy(isLoading = false) }
            refreshModelInfo()
            result.onSuccess {
                filterRepo.reloadAiClassifier()
                _effect.tryEmit(
                    AiShieldUiEffect.ShowSnackbar(
                        getApplication<Application>().getString(R.string.ai_shield_import_success)
                    )
                )
            }.onFailure {
                _effect.tryEmit(
                    AiShieldUiEffect.ShowSnackbar(
                        getApplication<Application>().getString(R.string.ai_shield_import_failed)
                    )
                )
            }
        }
    }

    private fun deleteModel() {
        viewModelScope.launch {
            appPrefs.setAiDomainShieldEnabled(false)
            filterRepo.aiDomainShieldEnabled = false
            downloadManager.deleteModel()
            filterRepo.reloadAiClassifier()
            refreshModelInfo()
            _uiState.update { it.copy(testVerdict = null) }
            _effect.tryEmit(
                AiShieldUiEffect.ShowSnackbar(
                    getApplication<Application>().getString(R.string.ai_shield_deleted)
                )
            )
        }
    }

    private fun runDomainTest() {
        val domain = _uiState.value.testDomainInput.trim()
        if (domain.isBlank()) return
        val classifier = AiDomainClassifier.getOrLoad(getApplication())
        if (classifier == null) {
            _effect.tryEmit(
                AiShieldUiEffect.ShowSnackbar(
                    getApplication<Application>().getString(R.string.ai_shield_not_downloaded)
                )
            )
            return
        }
        val verdict = classifier.classify(domain)
        val threshold = _uiState.value.threshold
        _uiState.update {
            it.copy(testVerdict = verdict.copy(isAd = verdict.score >= threshold))
        }
    }
}
