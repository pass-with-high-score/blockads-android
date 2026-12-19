package app.pwhs.blockads.data.datastore.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class AppearancePreferences(private val dataStore: DataStore<Preferences>) {

    companion object {
        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        val KEY_APP_LANGUAGE = stringPreferencesKey("app_language")
        val KEY_ACCENT_COLOR = stringPreferencesKey("accent_color")
        val KEY_SHOW_BOTTOM_NAV_LABELS = booleanPreferencesKey("show_bottom_nav_labels")
        val KEY_BOTTOM_NAV_SECONDARY_TAB = stringPreferencesKey("bottom_nav_secondary_tab")
        val KEY_BOTTOM_NAV_TABS = stringPreferencesKey("bottom_nav_tabs")
        val KEY_BOTTOM_NAV_LABEL_MODE = stringPreferencesKey("bottom_nav_label_mode")
        val KEY_BOTTOM_NAV_START_TAB = stringPreferencesKey("bottom_nav_start_tab")
        val KEY_NAV_RAIL_POSITION = stringPreferencesKey("nav_rail_position")
        val KEY_FLOATING_CAPSULE_NAV = booleanPreferencesKey("floating_capsule_nav")
        val KEY_LIQUID_GLASS_PRESET = stringPreferencesKey("liquid_glass_preset")
        val KEY_HOME_WIDGETS = stringPreferencesKey("home_widgets")
        val KEY_SHOW_LOG_FAVICONS = booleanPreferencesKey("show_log_favicons")

        const val GLASS_PRESET_CLEAR = "clear"
        const val GLASS_PRESET_BALANCED = "balanced"
        const val GLASS_PRESET_FROSTED = "frosted"

        const val BOTTOM_NAV_TAB_AUTO = "auto"
        const val BOTTOM_NAV_TAB_FILTER = "filter"
        const val BOTTOM_NAV_TAB_VPN = "vpn"

        const val NAV_LABEL_MODE_ALWAYS = "always"
        const val NAV_LABEL_MODE_SELECTED = "selected"
        const val NAV_LABEL_MODE_HIDDEN = "hidden"

        const val NAV_POSITION_LEFT = "left"
        const val NAV_POSITION_RIGHT = "right"
        const val NAV_POSITION_BOTTOM = "bottom"

        const val THEME_SYSTEM = "system"
        const val THEME_DARK = "dark"
        const val THEME_LIGHT = "light"
        const val THEME_OLED = "oled"

        const val ACCENT_GREEN = "green"
        const val ACCENT_BLUE = "blue"
        const val ACCENT_PURPLE = "purple"
        const val ACCENT_ORANGE = "orange"
        const val ACCENT_PINK = "pink"
        const val ACCENT_TEAL = "teal"
        const val ACCENT_GREY = "grey"
        const val ACCENT_DYNAMIC = "dynamic"

        const val LANGUAGE_SYSTEM = "system"
        const val LANGUAGE_EN = "en"
        const val LANGUAGE_VI = "vi"
        const val LANGUAGE_JA = "ja"
        const val LANGUAGE_KO = "ko"
        const val LANGUAGE_ZH = "zh"
        const val LANGUAGE_ZH_TW = "zh-TW"
        const val LANGUAGE_TH = "th"
        const val LANGUAGE_ES = "es"
        const val LANGUAGE_RU = "ru"
        const val LANGUAGE_IT = "it"
        const val LANGUAGE_AR = "ar"
        const val LANGUAGE_TR = "tr"
        const val LANGUAGE_HU = "hu"
        const val LANGUAGE_PL = "pl"
        const val LANGUAGE_IN = "in"
        const val LANGUAGE_PT_BR = "pt-BR"
        const val LANGUAGE_UK = "uk"
        const val LANGUAGE_DE = "de"
        const val LANGUAGE_CS = "cs"
        const val LANGUAGE_IW = "iw"
        const val LANGUAGE_FR = "fr"
        const val LANGUAGE_KK = "kk"

        fun reset(prefs: MutablePreferences) {
            prefs.remove(KEY_THEME_MODE)
            prefs.remove(KEY_APP_LANGUAGE)
            prefs.remove(KEY_ACCENT_COLOR)
            prefs.remove(KEY_SHOW_BOTTOM_NAV_LABELS)
            prefs.remove(KEY_BOTTOM_NAV_SECONDARY_TAB)
            prefs.remove(KEY_BOTTOM_NAV_TABS)
            prefs.remove(KEY_BOTTOM_NAV_LABEL_MODE)
            prefs.remove(KEY_BOTTOM_NAV_START_TAB)
            prefs.remove(KEY_NAV_RAIL_POSITION)
            prefs.remove(KEY_FLOATING_CAPSULE_NAV)
            prefs.remove(KEY_LIQUID_GLASS_PRESET)
            prefs.remove(KEY_HOME_WIDGETS)
            prefs.remove(KEY_SHOW_LOG_FAVICONS)
        }
    }

    val themeMode: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_THEME_MODE] ?: THEME_SYSTEM
    }

    val appLanguage: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_APP_LANGUAGE] ?: LANGUAGE_SYSTEM
    }

    val accentColor: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_ACCENT_COLOR] ?: ACCENT_GREEN
    }

    val showBottomNavLabels: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_SHOW_BOTTOM_NAV_LABELS] ?: true
    }

    val bottomNavSecondaryTab: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_BOTTOM_NAV_SECONDARY_TAB] ?: BOTTOM_NAV_TAB_AUTO
    }

    val bottomNavTabs: Flow<String?> = dataStore.data.map { prefs ->
        prefs[KEY_BOTTOM_NAV_TABS]
    }

    val bottomNavLabelMode: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_BOTTOM_NAV_LABEL_MODE]
            ?: if (prefs[KEY_SHOW_BOTTOM_NAV_LABELS] == false) NAV_LABEL_MODE_HIDDEN else NAV_LABEL_MODE_ALWAYS
    }

    val bottomNavStartTab: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_BOTTOM_NAV_START_TAB] ?: "home"
    }

    val navRailPosition: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_NAV_RAIL_POSITION] ?: NAV_POSITION_LEFT
    }

    val floatingCapsuleNav: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_FLOATING_CAPSULE_NAV] ?: false
    }

    val liquidGlassPreset: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_LIQUID_GLASS_PRESET] ?: GLASS_PRESET_BALANCED
    }

    val homeWidgets: Flow<String?> = dataStore.data.map { prefs ->
        prefs[KEY_HOME_WIDGETS]
    }

    val showLogFavicons: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_SHOW_LOG_FAVICONS] ?: false
    }

    suspend fun setThemeMode(mode: String) {
        dataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode
        }
    }

    suspend fun setAppLanguage(language: String) {
        dataStore.edit { prefs ->
            prefs[KEY_APP_LANGUAGE] = language
        }
    }

    suspend fun setAccentColor(color: String) {
        dataStore.edit { prefs ->
            prefs[KEY_ACCENT_COLOR] = color
        }
    }

    suspend fun setShowBottomNavLabels(show: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_SHOW_BOTTOM_NAV_LABELS] = show
            prefs[KEY_BOTTOM_NAV_LABEL_MODE] = if (show) NAV_LABEL_MODE_ALWAYS else NAV_LABEL_MODE_HIDDEN
        }
    }

    suspend fun setBottomNavSecondaryTab(tab: String) {
        dataStore.edit { prefs ->
            prefs[KEY_BOTTOM_NAV_SECONDARY_TAB] = tab
        }
    }

    suspend fun setBottomNavTabs(serialized: String?) {
        dataStore.edit { prefs ->
            if (serialized.isNullOrBlank()) {
                prefs.remove(KEY_BOTTOM_NAV_TABS)
            } else {
                prefs[KEY_BOTTOM_NAV_TABS] = serialized
            }
        }
    }

    suspend fun setBottomNavLabelMode(mode: String) {
        dataStore.edit { prefs ->
            prefs[KEY_BOTTOM_NAV_LABEL_MODE] = mode
            prefs[KEY_SHOW_BOTTOM_NAV_LABELS] = mode != NAV_LABEL_MODE_HIDDEN
        }
    }

    suspend fun setBottomNavStartTab(tabId: String) {
        dataStore.edit { prefs ->
            prefs[KEY_BOTTOM_NAV_START_TAB] = tabId
        }
    }

    suspend fun setNavRailPosition(position: String) {
        dataStore.edit { prefs ->
            prefs[KEY_NAV_RAIL_POSITION] = position
        }
    }

    suspend fun setFloatingCapsuleNav(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_FLOATING_CAPSULE_NAV] = enabled
        }
    }

    suspend fun setLiquidGlassPreset(preset: String) {
        dataStore.edit { prefs ->
            prefs[KEY_LIQUID_GLASS_PRESET] = preset
        }
    }

    suspend fun setHomeWidgets(serialized: String) {
        dataStore.edit { prefs ->
            prefs[KEY_HOME_WIDGETS] = serialized
        }
    }

    suspend fun setShowLogFavicons(show: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_SHOW_LOG_FAVICONS] = show
        }
    }

    suspend fun reset() {
        dataStore.edit { reset(it) }
    }
}
