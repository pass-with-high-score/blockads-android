package app.pwhs.blockads.data.datastore.prefs

import app.pwhs.blockads.ui.home.data.HomeWidgetId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppearancePreferencesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val prefs by lazy { AppearancePreferences(tempFolder.newPreferencesDataStore()) }

    @Test
    fun `defaults follow the system with green accent and labels shown`() = runTest {
        assertEquals(AppearancePreferences.THEME_SYSTEM, prefs.themeMode.first())
        assertEquals(AppearancePreferences.LANGUAGE_SYSTEM, prefs.appLanguage.first())
        assertEquals(AppearancePreferences.ACCENT_GREEN, prefs.accentColor.first())
        assertTrue(prefs.showBottomNavLabels.first())
    }

    @Test
    fun `round trips`() = runTest {
        prefs.setThemeMode(AppearancePreferences.THEME_DARK)
        prefs.setAppLanguage(AppearancePreferences.LANGUAGE_PT_BR)
        prefs.setAccentColor(AppearancePreferences.ACCENT_DYNAMIC)
        prefs.setShowBottomNavLabels(false)

        assertEquals(AppearancePreferences.THEME_DARK, prefs.themeMode.first())
        assertEquals("pt-BR", prefs.appLanguage.first())
        assertEquals(AppearancePreferences.ACCENT_DYNAMIC, prefs.accentColor.first())
        assertFalse(prefs.showBottomNavLabels.first())

        prefs.setThemeMode(AppearancePreferences.THEME_OLED)
        assertEquals(AppearancePreferences.THEME_OLED, prefs.themeMode.first())
    }

    @Test
    fun `unknown values are stored verbatim for the UI to interpret`() = runTest {
        prefs.setThemeMode("sepia")
        assertEquals("sepia", prefs.themeMode.first())
    }

    @Test
    fun `home widgets default to null, round trip serialized lists, and clear on reset`() = runTest {
        assertNull(prefs.homeWidgets.first())
        assertEquals(HomeWidgetId.DEFAULT_ORDER, HomeWidgetId.fromSerialized(prefs.homeWidgets.first()))

        val customOrder = listOf(HomeWidgetId.BLOCK_RATE, HomeWidgetId.QUERY_STATS, HomeWidgetId.ACTIVITY_CHART)
        val serialized = HomeWidgetId.serialize(customOrder)
        prefs.setHomeWidgets(serialized)

        assertEquals(serialized, prefs.homeWidgets.first())
        assertEquals(customOrder, HomeWidgetId.fromSerialized(prefs.homeWidgets.first()))

        prefs.setHomeWidgets("")
        assertEquals("", prefs.homeWidgets.first())
        assertEquals(emptyList<HomeWidgetId>(), HomeWidgetId.fromSerialized(prefs.homeWidgets.first()))
        assertEquals(HomeWidgetId.DEFAULT_ORDER, HomeWidgetId.fromSerialized("invalid_id,garbage"))

        prefs.reset()
        assertNull(prefs.homeWidgets.first())
    }

    @Test
    fun `bottom nav customization preferences round trip, sync label flag, and reset`() = runTest {
        assertNull(prefs.bottomNavTabs.first())
        assertEquals(AppearancePreferences.NAV_LABEL_MODE_ALWAYS, prefs.bottomNavLabelMode.first())
        assertEquals("home", prefs.bottomNavStartTab.first())

        prefs.setBottomNavTabs("home,logs,dns,settings")
        prefs.setBottomNavLabelMode(AppearancePreferences.NAV_LABEL_MODE_SELECTED)
        prefs.setBottomNavStartTab("logs")

        assertEquals("home,logs,dns,settings", prefs.bottomNavTabs.first())
        assertEquals(AppearancePreferences.NAV_LABEL_MODE_SELECTED, prefs.bottomNavLabelMode.first())
        assertTrue(prefs.showBottomNavLabels.first())
        assertEquals("logs", prefs.bottomNavStartTab.first())

        prefs.setBottomNavLabelMode(AppearancePreferences.NAV_LABEL_MODE_HIDDEN)
        assertFalse(prefs.showBottomNavLabels.first())

        prefs.setShowBottomNavLabels(true)
        assertEquals(AppearancePreferences.NAV_LABEL_MODE_ALWAYS, prefs.bottomNavLabelMode.first())

        prefs.setBottomNavTabs("")
        assertNull(prefs.bottomNavTabs.first())

        prefs.reset()
        assertNull(prefs.bottomNavTabs.first())
        assertEquals(AppearancePreferences.NAV_LABEL_MODE_ALWAYS, prefs.bottomNavLabelMode.first())
        assertEquals("home", prefs.bottomNavStartTab.first())
    }
}
