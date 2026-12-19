package app.pwhs.blockads.ui.updates

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.BuildConfig
import app.pwhs.blockads.data.dao.FilterListDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.geoip.GeoIpManager
import app.pwhs.blockads.data.remote.AiModelDownloadManager
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.update.AppUpdateController
import app.pwhs.blockads.update.UpdateChannel
import app.pwhs.blockads.update.UpdateState
import app.pwhs.blockads.utils.AnalyticsTracker
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class UpdatesViewModel(
    private val updateController: AppUpdateController,
    private val filterListRepository: FilterListRepository,
    private val filterListDao: FilterListDao,
    private val geoIpManager: GeoIpManager,
    private val aiModelDownloadManager: AiModelDownloadManager,
    private val appPrefs: AppPreferences,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        UpdatesUiState(
            appVersionName = BuildConfig.VERSION_NAME,
            supportsInAppUpdate = updateController.supportsInAppUpdate,
            supportsChannelSelection = updateController.supportsChannelSelection,
            appUpdateState = updateController.state.value,
        )
    )
    val uiState: StateFlow<UpdatesUiState> = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<UpdatesUiEffect>(extraBufferCapacity = 1)
    val effects: SharedFlow<UpdatesUiEffect> = _effects.asSharedFlow()

    init {
        AnalyticsTracker.trackFeature(
            AnalyticsTracker.TrackedFeature.UPDATES_HUB,
            AnalyticsTracker.FeatureAction.OPENED,
        )
        viewModelScope.launch {
            updateController.state.collect { state ->
                _uiState.update { it.copy(appUpdateState = state) }
            }
        }
        viewModelScope.launch {
            appPrefs.updateChannel.collect { stored ->
                val resolved = if (stored != null) {
                    UpdateChannel.fromId(stored)
                } else {
                    UpdateChannel.fromVersionName(BuildConfig.VERSION_NAME)
                }
                _uiState.update { it.copy(updateChannel = resolved) }
            }
        }
        viewModelScope.launch {
            loadLocalSnapshots()
            if (updateController.supportsInAppUpdate && updateController.state.value is UpdateState.Idle) {
                val stored = appPrefs.getUpdateChannelSnapshot()
                val channel = if (stored != null) {
                    UpdateChannel.fromId(stored)
                } else {
                    UpdateChannel.fromVersionName(BuildConfig.VERSION_NAME)
                }
                updateController.checkForUpdate(channel, manual = true)
            }
        }
    }

    fun onIntent(intent: UpdatesUiIntent) {
        when (intent) {
            is UpdatesUiIntent.CheckAllUpdates -> checkAllUpdates()
            is UpdatesUiIntent.StartAppUpdate -> viewModelScope.launch {
                _uiState.update { it.copy(showChangelogSheet = false) }
                AnalyticsTracker.trackUpdate(
                    AnalyticsTracker.UpdateComponent.APP,
                    AnalyticsTracker.UpdateOutcome.STARTED,
                    channel = _uiState.value.updateChannel.id,
                )
                updateController.startUpdate(intent.activity)
            }
            is UpdatesUiIntent.CompletePlayUpdate -> updateController.completeUpdate()
            is UpdatesUiIntent.CancelDownload -> {
                AnalyticsTracker.trackUpdate(
                    AnalyticsTracker.UpdateComponent.APP,
                    AnalyticsTracker.UpdateOutcome.CANCELLED,
                    channel = _uiState.value.updateChannel.id,
                )
                updateController.cancelDownload()
            }
            is UpdatesUiIntent.SkipAppUpdate -> viewModelScope.launch {
                AnalyticsTracker.trackUpdate(
                    AnalyticsTracker.UpdateComponent.APP,
                    AnalyticsTracker.UpdateOutcome.SKIPPED,
                    channel = _uiState.value.updateChannel.id,
                )
                updateController.dismissUpdate(skipVersion = true)
            }
            is UpdatesUiIntent.SelectChannel -> viewModelScope.launch {
                appPrefs.setUpdateChannel(intent.channel.id)
                _uiState.update { it.copy(updateChannel = intent.channel, showChannelDialog = false) }
                if (updateController.supportsInAppUpdate) {
                    updateController.checkForUpdate(intent.channel, manual = true)
                }
            }
            is UpdatesUiIntent.SetShowChangelog -> _uiState.update { it.copy(showChangelogSheet = intent.show) }
            is UpdatesUiIntent.SetShowChannelDialog -> _uiState.update { it.copy(showChannelDialog = intent.show) }
        }
    }

    private suspend fun loadLocalSnapshots() {
        val enabledFilters = runCatching { filterListDao.getEnabled() }.getOrDefault(emptyList())
        val latestFilterUpdate = enabledFilters.maxOfOrNull { it.lastUpdated } ?: 0L
        val geoInfo = geoIpManager.getDatabaseInfo()
        val aiInfo = aiModelDownloadManager.getModelInfo()

        _uiState.update {
            it.copy(
                filtersStatus = ComponentStatus(
                    status = ComponentUpdateStatus.IDLE,
                    enabledCount = enabledFilters.size,
                    lastUpdatedMs = latestFilterUpdate,
                ),
                geoIpStatus = ComponentStatus(
                    status = if (geoInfo.isAvailable) ComponentUpdateStatus.IDLE else ComponentUpdateStatus.NOT_INSTALLED,
                    lastUpdatedMs = geoInfo.lastModified,
                ),
                aiModelStatus = ComponentStatus(
                    status = if (aiInfo.isDownloaded) ComponentUpdateStatus.IDLE else ComponentUpdateStatus.NOT_INSTALLED,
                    detail = aiInfo.version,
                    lastUpdatedMs = aiInfo.lastUpdatedMs,
                ),
            )
        }
    }

    private fun checkAllUpdates() {
        if (_uiState.value.isCheckingAll) return
        val channel = _uiState.value.updateChannel
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isCheckingAll = true,
                    filtersStatus = it.filtersStatus.copy(status = ComponentUpdateStatus.CHECKING),
                    geoIpStatus = it.geoIpStatus.copy(status = ComponentUpdateStatus.CHECKING),
                    aiModelStatus = it.aiModelStatus.copy(status = ComponentUpdateStatus.CHECKING),
                )
            }

            coroutineScope {
                val appJob = async {
                    if (updateController.supportsInAppUpdate && _uiState.value.appUpdateState !is UpdateState.Downloading) {
                        updateController.checkForUpdate(channel, manual = true)
                    }
                }
                val filtersJob = async { checkFiltersUpdate() }
                val geoIpJob = async { checkGeoIpUpdate() }
                val aiJob = async { checkAiModelUpdate() }

                appJob.await()
                val filtersResult = filtersJob.await()
                val geoIpResult = geoIpJob.await()
                val aiResult = aiJob.await()

                _uiState.update {
                    it.copy(
                        isCheckingAll = false,
                        filtersStatus = filtersResult,
                        geoIpStatus = geoIpResult,
                        aiModelStatus = aiResult,
                    )
                }
            }
        }
    }

    private suspend fun checkFiltersUpdate(): ComponentStatus {
        val enabledBuiltInCount = runCatching {
            filterListDao.getEnabled().count { it.isBuiltIn }
        }.getOrDefault(0)
        val totalEnabled = runCatching { filterListDao.getEnabled().size }.getOrDefault(0)

        if (enabledBuiltInCount == 0) {
            return ComponentStatus(
                status = ComponentUpdateStatus.UP_TO_DATE,
                enabledCount = totalEnabled,
                lastUpdatedMs = System.currentTimeMillis(),
            )
        }

        val result = filterListRepository.forceUpdateAllEnabledFilters()
        return if (result.isSuccess) {
            ComponentStatus(
                status = ComponentUpdateStatus.UPDATED,
                enabledCount = totalEnabled,
                lastUpdatedMs = System.currentTimeMillis(),
            )
        } else {
            ComponentStatus(
                status = ComponentUpdateStatus.FAILED,
                detail = result.exceptionOrNull()?.message,
                enabledCount = totalEnabled,
            )
        }
    }

    private suspend fun checkGeoIpUpdate(): ComponentStatus {
        if (!geoIpManager.isDatabaseAvailable()) {
            return ComponentStatus(status = ComponentUpdateStatus.NOT_INSTALLED)
        }
        val customUrl = appPrefs.geoIpCustomUrl.first()
        val startNs = System.nanoTime()
        val result = geoIpManager.checkAndUpdate(customUrl = customUrl, force = false)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        val info = geoIpManager.getDatabaseInfo()
        return result.fold(
            onSuccess = { downloaded ->
                AnalyticsTracker.trackUpdate(
                    AnalyticsTracker.UpdateComponent.GEO_IP,
                    if (downloaded) AnalyticsTracker.UpdateOutcome.UPDATED else AnalyticsTracker.UpdateOutcome.UP_TO_DATE,
                    durationMs = elapsedMs,
                )
                ComponentStatus(
                    status = if (downloaded) ComponentUpdateStatus.UPDATED else ComponentUpdateStatus.UP_TO_DATE,
                    lastUpdatedMs = info.lastModified,
                )
            },
            onFailure = { err ->
                AnalyticsTracker.trackUpdate(
                    AnalyticsTracker.UpdateComponent.GEO_IP,
                    AnalyticsTracker.UpdateOutcome.FAILED,
                    durationMs = elapsedMs,
                )
                ComponentStatus(
                    status = ComponentUpdateStatus.FAILED,
                    detail = err.message,
                    lastUpdatedMs = info.lastModified,
                )
            }
        )
    }

    private suspend fun checkAiModelUpdate(): ComponentStatus {
        val installedBefore = aiModelDownloadManager.isModelDownloaded()
        val aiEnabled = appPrefs.aiDomainShieldEnabled.first()
        if (!installedBefore && !aiEnabled) {
            return ComponentStatus(status = ComponentUpdateStatus.NOT_INSTALLED)
        }
        val previousVersion = aiModelDownloadManager.getInstalledVersion()
        val startNs = System.nanoTime()
        val result = aiModelDownloadManager.downloadOrUpdate(force = false)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        val info = aiModelDownloadManager.getModelInfo()
        return result.fold(
            onSuccess = { newVersion ->
                val changed = !installedBefore || (previousVersion != null && previousVersion != newVersion)
                AnalyticsTracker.trackUpdate(
                    AnalyticsTracker.UpdateComponent.AI_MODEL,
                    if (changed) AnalyticsTracker.UpdateOutcome.UPDATED else AnalyticsTracker.UpdateOutcome.UP_TO_DATE,
                    durationMs = elapsedMs,
                )
                ComponentStatus(
                    status = if (changed) ComponentUpdateStatus.UPDATED else ComponentUpdateStatus.UP_TO_DATE,
                    detail = newVersion,
                    lastUpdatedMs = info.lastUpdatedMs,
                )
            },
            onFailure = { err ->
                AnalyticsTracker.trackUpdate(
                    AnalyticsTracker.UpdateComponent.AI_MODEL,
                    AnalyticsTracker.UpdateOutcome.FAILED,
                    durationMs = elapsedMs,
                )
                ComponentStatus(
                    status = ComponentUpdateStatus.FAILED,
                    detail = err.message,
                    lastUpdatedMs = info.lastUpdatedMs,
                )
            }
        )
    }
}
