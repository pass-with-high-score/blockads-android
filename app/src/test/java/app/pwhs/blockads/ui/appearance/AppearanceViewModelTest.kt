package app.pwhs.blockads.ui.appearance

import android.app.Application
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.ui.MainDispatcherRule
import app.pwhs.blockads.ui.data.BottomBarScreen
import app.pwhs.blockads.ui.keepHot
import app.pwhs.blockads.utils.LocaleHelper
import io.mockk.Runs
import io.mockk.coVerify
import io.mockk.coVerifyOrder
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
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class AppearanceViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val theme = MutableStateFlow(AppPreferences.THEME_SYSTEM)
    private val language = MutableStateFlow(AppPreferences.LANGUAGE_SYSTEM)
    private val accent = MutableStateFlow(AppPreferences.ACCENT_GREEN)
    private val labels = MutableStateFlow(true)
    private val labelMode = MutableStateFlow(AppPreferences.NAV_LABEL_MODE_ALWAYS)
    private val secondaryTab = MutableStateFlow(AppPreferences.BOTTOM_NAV_TAB_AUTO)
    private val customTabs = MutableStateFlow<String?>(null)
    private val startTab = MutableStateFlow(BottomBarScreen.Home.id)
    private val appPrefs: AppPreferences = mockk(relaxed = true) {
        every { themeMode } returns theme
        every { appLanguage } returns language
        every { accentColor } returns accent
        every { showBottomNavLabels } returns labels
        every { bottomNavLabelMode } returns labelMode
        every { bottomNavSecondaryTab } returns secondaryTab
        every { bottomNavTabs } returns customTabs
        every { bottomNavStartTab } returns startTab
    }
    private val vm by lazy { AppearanceViewModel(appPrefs, mockk<Application>(relaxed = true)) }

    @Before
    fun setUp() {
        mockkObject(LocaleHelper)
        every { LocaleHelper.setLocale(any(), any()) } just Runs
    }

    @After
    fun tearDown() = unmockkAll()

    @Test
    fun `state mirrors appearance preferences`() = runTest {
        keepHot(vm.themeMode, vm.appLanguage, vm.accentColor, vm.showBottomNavLabels)
        theme.value = AppPreferences.THEME_DARK
        language.value = AppPreferences.LANGUAGE_VI
        accent.value = AppPreferences.ACCENT_TEAL
        labels.value = false
        assertEquals(AppPreferences.THEME_DARK, vm.themeMode.value)
        assertEquals(AppPreferences.LANGUAGE_VI, vm.appLanguage.value)
        assertEquals(AppPreferences.ACCENT_TEAL, vm.accentColor.value)
        assertFalse(vm.showBottomNavLabels.value)
    }

    @Test
    fun `theme, accent and label choices persist`() {
        vm.setThemeMode(AppPreferences.THEME_LIGHT)
        vm.setAccentColor(AppPreferences.ACCENT_DYNAMIC)
        vm.setShowBottomNavLabels(false)
        coVerify {
            appPrefs.setThemeMode(AppPreferences.THEME_LIGHT)
            appPrefs.setAccentColor(AppPreferences.ACCENT_DYNAMIC)
            appPrefs.setShowBottomNavLabels(false)
        }
    }

    @Test
    fun `a language change is saved before the locale is applied`() {
        vm.setAppLanguage(AppPreferences.LANGUAGE_JA)
        coVerifyOrder {
            appPrefs.setAppLanguage(AppPreferences.LANGUAGE_JA)
            LocaleHelper.setLocale(any(), AppPreferences.LANGUAGE_JA)
        }
        verify(exactly = 1) { LocaleHelper.setLocale(any(), any()) }
    }

    @Test
    fun `bottom nav tab add, remove, move, and reset read live prefs without active collectors`() = runTest {
        customTabs.value = "home,logs,dns,settings"
        startTab.value = "logs"

        vm.addBottomNavTab(BottomBarScreen.AiShield)
        coVerify { appPrefs.setBottomNavTabs("home,logs,dns,ai_shield,settings") }

        vm.moveBottomNavTab(1, 2)
        coVerify { appPrefs.setBottomNavTabs("home,dns,logs,settings") }

        vm.removeBottomNavTab(BottomBarScreen.Home)
        coVerify(exactly = 0) { appPrefs.setBottomNavTabs("logs,dns,settings") }

        vm.removeBottomNavTab(BottomBarScreen.Logs)
        coVerify {
            appPrefs.setBottomNavTabs("home,dns,settings")
            appPrefs.setBottomNavStartTab("home")
        }

        vm.setBottomNavLabelMode(AppPreferences.NAV_LABEL_MODE_SELECTED)
        coVerify { appPrefs.setBottomNavLabelMode(AppPreferences.NAV_LABEL_MODE_SELECTED) }

        vm.resetBottomNavTabs()
        coVerify {
            appPrefs.setBottomNavTabs(null)
            appPrefs.setBottomNavStartTab("home")
        }
    }

    @Test
    fun `removing then adding a tab persists sequential updates without collectors`() = runTest {
        io.mockk.coEvery { appPrefs.setBottomNavTabs(any()) } answers {
            customTabs.value = firstArg()
        }
        customTabs.value = "home,filter,domain_rules,firewall,settings"

        vm.removeBottomNavTab(BottomBarScreen.DomainRule)
        assertEquals("home,filter,firewall,settings", customTabs.value)

        vm.addBottomNavTab(BottomBarScreen.Logs)
        assertEquals("home,filter,firewall,logs,settings", customTabs.value)
    }
}
