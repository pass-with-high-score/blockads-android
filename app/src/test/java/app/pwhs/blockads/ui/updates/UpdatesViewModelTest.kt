package app.pwhs.blockads.ui.updates

import app.pwhs.blockads.data.dao.FilterListDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.FilterList
import app.pwhs.blockads.data.geoip.GeoIpDatabaseInfo
import app.pwhs.blockads.data.geoip.GeoIpManager
import app.pwhs.blockads.data.remote.AiModelDownloadManager
import app.pwhs.blockads.data.remote.AiModelInfo
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.ui.MainDispatcherRule
import app.pwhs.blockads.update.AppUpdateController
import app.pwhs.blockads.update.UpdateChannel
import app.pwhs.blockads.update.UpdateState
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UpdatesViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val updateStateFlow = MutableStateFlow<UpdateState>(UpdateState.Idle)
    private val updateController: AppUpdateController = mockk(relaxed = true) {
        every { state } returns updateStateFlow
        every { supportsInAppUpdate } returns true
        every { supportsChannelSelection } returns true
    }
    private val filterListRepository: FilterListRepository = mockk(relaxed = true) {
        coEvery { forceUpdateAllEnabledFilters(any()) } returns Result.success(100)
    }
    private val filterListDao: FilterListDao = mockk(relaxed = true) {
        coEvery { getEnabled() } returns listOf(
            FilterList(id = 1, name = "Base", url = "https://example.com", isBuiltIn = true, isEnabled = true, lastUpdated = 1000L),
        )
    }
    private val geoIpManager: GeoIpManager = mockk(relaxed = true) {
        every { isDatabaseAvailable() } returns true
        every { getDatabaseInfo() } returns GeoIpDatabaseInfo(true, 100, 1000L, 5000L)
        coEvery { checkAndUpdate(any(), any()) } returns Result.success(false)
    }
    private val aiModelDownloadManager: AiModelDownloadManager = mockk(relaxed = true) {
        every { isModelDownloaded() } returns true
        every { getInstalledVersion() } returns "v12"
        every { getModelInfo() } returns AiModelInfo(true, "v12", 5000L, 2000L)
        coEvery { downloadOrUpdate(any()) } returns Result.success("v12")
    }
    private val appPrefs: AppPreferences = mockk(relaxed = true) {
        every { updateChannel } returns flowOf("beta")
        coEvery { getUpdateChannelSnapshot() } returns "beta"
        every { geoIpCustomUrl } returns flowOf("")
        every { aiDomainShieldEnabled } returns flowOf(true)
    }

    @Test
    fun `auto checks app update on init when idle`() = runTest {
        updateStateFlow.value = UpdateState.Idle
        UpdatesViewModel(
            updateController,
            filterListRepository,
            filterListDao,
            geoIpManager,
            aiModelDownloadManager,
            appPrefs,
        )
        advanceUntilIdle()

        coVerify(exactly = 1) { updateController.checkForUpdate(UpdateChannel.BETA, manual = true) }
    }

    @Test
    fun `skips auto check on init when update is already known`() = runTest {
        updateStateFlow.value = UpdateState.Available(
            app.pwhs.blockads.update.UpdateInfo(
                versionName = "v99.0.0",
                tagName = "v99.0.0",
                changelog = "",
                downloadUrl = "",
                assetName = "app.apk",
                assetSizeBytes = 0L,
                publishedAtMillis = 0L,
            )
        )
        UpdatesViewModel(
            updateController,
            filterListRepository,
            filterListDao,
            geoIpManager,
            aiModelDownloadManager,
            appPrefs,
        )
        advanceUntilIdle()

        coVerify(exactly = 0) { updateController.checkForUpdate(any(), any()) }
    }

    @Test
    fun `check all updates runs all components and reports statuses`() = runTest {
        val vm = UpdatesViewModel(
            updateController,
            filterListRepository,
            filterListDao,
            geoIpManager,
            aiModelDownloadManager,
            appPrefs,
        )
        advanceUntilIdle()

        vm.onIntent(UpdatesUiIntent.CheckAllUpdates)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isCheckingAll)
        assertEquals(UpdateChannel.BETA, state.updateChannel)
        assertEquals(ComponentUpdateStatus.UPDATED, state.filtersStatus.status)
        assertEquals(ComponentUpdateStatus.UP_TO_DATE, state.geoIpStatus.status)
        assertEquals(ComponentUpdateStatus.UP_TO_DATE, state.aiModelStatus.status)
        coVerify { updateController.checkForUpdate(UpdateChannel.BETA, manual = true) }
    }

    @Test
    fun `cancel download delegates to controller`() = runTest {
        val vm = UpdatesViewModel(
            updateController,
            filterListRepository,
            filterListDao,
            geoIpManager,
            aiModelDownloadManager,
            appPrefs,
        )
        advanceUntilIdle()

        vm.onIntent(UpdatesUiIntent.CancelDownload)
        verify(exactly = 1) { updateController.cancelDownload() }
    }
}
