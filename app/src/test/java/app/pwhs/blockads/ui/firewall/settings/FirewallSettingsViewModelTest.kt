package app.pwhs.blockads.ui.firewall.settings

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.service.FirewallPromptManager
import app.pwhs.blockads.service.PendingFirewallPrompt
import app.pwhs.blockads.service.ServiceController
import app.pwhs.blockads.ui.MainDispatcherRule
import app.pwhs.blockads.ui.keepHot
import io.mockk.Runs
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FirewallSettingsViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val firewallEnabled = MutableStateFlow(false)
    private val promptEnabled = MutableStateFlow(false)
    private val blockNewApps = MutableStateFlow(false)
    private val pendingPrompts = MutableStateFlow<List<PendingFirewallPrompt>>(emptyList())

    private val appPrefs: AppPreferences = mockk(relaxed = true) {
        every { firewallEnabled } returns this@FirewallSettingsViewModelTest.firewallEnabled
        every { firewallPromptEnabled } returns this@FirewallSettingsViewModelTest.promptEnabled
        every { firewallBlockNewApps } returns this@FirewallSettingsViewModelTest.blockNewApps
    }
    private val promptManager: FirewallPromptManager = mockk(relaxed = true) {
        every { pendingPrompts } returns this@FirewallSettingsViewModelTest.pendingPrompts
    }

    @Before
    fun setUp() {
        mockkObject(ServiceController)
        every { ServiceController.requestRestart(any()) } just Runs
    }

    @After
    fun tearDown() = unmockkAll()

    private fun createVm() = FirewallSettingsViewModel(appPrefs, promptManager, app)

    @Test
    fun `state mirrors preferences and pending prompts`() = runTest {
        val vm = createVm()
        keepHot(vm.uiState)

        firewallEnabled.value = true
        promptEnabled.value = true
        blockNewApps.value = true
        pendingPrompts.value = listOf(PendingFirewallPrompt("com.app", "App", 1L))

        assertTrue(vm.uiState.value.isFirewallEnabled)
        assertTrue(vm.uiState.value.isPromptEnabled)
        assertTrue(vm.uiState.value.isBlockNewAppsEnabled)
        assertEquals(1, vm.uiState.value.pendingPromptCount)
    }

    @Test
    fun `enabling block new apps enables firewall and restarts`() {
        createVm().sendIntent(FirewallSettingsUiIntent.SetBlockNewAppsEnabled(true))
        coVerify { appPrefs.setFirewallBlockNewApps(true) }
        coVerify { appPrefs.setFirewallEnabled(true) }
        verify { ServiceController.requestRestart(any()) }
    }

    @Test
    fun `disabling block new apps does not disable firewall`() {
        createVm().sendIntent(FirewallSettingsUiIntent.SetBlockNewAppsEnabled(false))
        coVerify { appPrefs.setFirewallBlockNewApps(false) }
        coVerify(exactly = 0) { appPrefs.setFirewallEnabled(any()) }
        verify { ServiceController.requestRestart(any()) }
    }

    @Test
    fun `disabling prompt clears pending prompts`() {
        createVm().sendIntent(FirewallSettingsUiIntent.SetPromptEnabled(false))
        coVerify { appPrefs.setFirewallPromptEnabled(false) }
        verify { promptManager.clearAll() }
        verify { ServiceController.requestRestart(any()) }
    }

    @Test
    fun `reopen prompts clears snoozed list`() {
        createVm().sendIntent(FirewallSettingsUiIntent.ReopenPrompts)
        verify { promptManager.clearSnoozed() }
    }
}
