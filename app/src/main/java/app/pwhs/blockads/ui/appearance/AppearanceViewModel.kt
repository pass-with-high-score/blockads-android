package app.pwhs.blockads.ui.appearance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.data.repository.PlatformRepository
import app.pwhs.blockads.data.datastore.AppPreferences
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AppearanceViewModel(
    private val appPrefs: AppPreferences,
    private val platform: PlatformRepository,
) : ViewModel() {

    val themeMode: StateFlow<String> = appPrefs.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppPreferences.THEME_SYSTEM)

    val appLanguage: StateFlow<String> = appPrefs.appLanguage
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            AppPreferences.LANGUAGE_SYSTEM
        )

    val accentColor: StateFlow<String> = appPrefs.accentColor
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppPreferences.ACCENT_GREEN)

    val showBottomNavLabels: StateFlow<Boolean> = appPrefs.showBottomNavLabels
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val bottomNavSecondaryTab: StateFlow<String> = appPrefs.bottomNavSecondaryTab
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppPreferences.BOTTOM_NAV_TAB_AUTO)

    val navRailPosition: StateFlow<String> = appPrefs.navRailPosition
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppPreferences.NAV_POSITION_LEFT)

    val floatingCapsuleNav: StateFlow<Boolean> = appPrefs.floatingCapsuleNav
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val liquidGlassPreset: StateFlow<String> = appPrefs.liquidGlassPreset
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppPreferences.GLASS_PRESET_BALANCED)

    val reduceMotion: StateFlow<Boolean> = appPrefs.reduceMotion
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setBottomNavSecondaryTab(tab: String) {
        viewModelScope.launch { appPrefs.setBottomNavSecondaryTab(tab) }
    }

    fun setNavRailPosition(position: String) {
        viewModelScope.launch { appPrefs.setNavRailPosition(position) }
    }

    fun setFloatingCapsuleNav(enabled: Boolean) {
        viewModelScope.launch { appPrefs.setFloatingCapsuleNav(enabled) }
    }

    fun setLiquidGlassPreset(preset: String) {
        viewModelScope.launch { appPrefs.setLiquidGlassPreset(preset) }
    }

    fun setReduceMotion(enabled: Boolean) {
        viewModelScope.launch { appPrefs.setReduceMotion(enabled) }
    }

    fun setShowBottomNavLabels(show: Boolean) {
        viewModelScope.launch { appPrefs.setShowBottomNavLabels(show) }
    }

    fun setThemeMode(mode: String) {
        viewModelScope.launch { appPrefs.setThemeMode(mode) }
    }

    fun setAppLanguage(language: String) {
        viewModelScope.launch {
            appPrefs.setAppLanguage(language)
            platform.applyAppLanguage(language)
        }
    }

    fun setAccentColor(color: String) {
        viewModelScope.launch { appPrefs.setAccentColor(color) }
    }

    fun onIntent(intent: AppearanceUiIntent) {
        when (intent) {
            is AppearanceUiIntent.SetThemeMode -> setThemeMode(intent.mode)
            is AppearanceUiIntent.SetAccentColor -> setAccentColor(intent.color)
            is AppearanceUiIntent.SetAppLanguage -> setAppLanguage(intent.language)
            is AppearanceUiIntent.SetShowBottomNavLabels -> setShowBottomNavLabels(intent.show)
            is AppearanceUiIntent.SetBottomNavSecondaryTab -> setBottomNavSecondaryTab(intent.tab)
            is AppearanceUiIntent.SetNavRailPosition -> setNavRailPosition(intent.position)
            is AppearanceUiIntent.SetFloatingCapsuleNav -> setFloatingCapsuleNav(intent.enabled)
            is AppearanceUiIntent.SetLiquidGlassPreset -> setLiquidGlassPreset(intent.preset)
            is AppearanceUiIntent.SetReduceMotion -> setReduceMotion(intent.enabled)
        }
    }
}
