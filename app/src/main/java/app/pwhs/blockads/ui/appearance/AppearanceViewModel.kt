package app.pwhs.blockads.ui.appearance

import android.app.Activity
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.BuildConfig
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.ui.data.BottomBarScreen
import app.pwhs.blockads.utils.AppIconManager
import app.pwhs.blockads.utils.AppIconVariant
import app.pwhs.blockads.utils.LocaleHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AppearanceViewModel(
    private val appPrefs: AppPreferences,
    application: Application,
) : AndroidViewModel(application) {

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

    private val _selectedAppIcon = MutableStateFlow(AppIconManager.getActiveIcon(application))
    val selectedAppIcon: StateFlow<AppIconVariant> = _selectedAppIcon.asStateFlow()

    fun setAppIcon(variant: AppIconVariant) {
        if (_selectedAppIcon.value == variant) return
        AppIconManager.setActiveIcon(getApplication(), variant)
        _selectedAppIcon.value = variant
    }

    val showBottomNavLabels: StateFlow<Boolean> = appPrefs.showBottomNavLabels
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val bottomNavLabelMode: StateFlow<String> = appPrefs.bottomNavLabelMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppPreferences.NAV_LABEL_MODE_ALWAYS)

    val bottomNavSecondaryTab: StateFlow<String> = appPrefs.bottomNavSecondaryTab
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppPreferences.BOTTOM_NAV_TAB_AUTO)

    val isCustomBottomNavTabs: StateFlow<Boolean> = appPrefs.bottomNavTabs
        .map { !it.isNullOrBlank() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val bottomNavTabs: StateFlow<List<BottomBarScreen>> = combine(
        appPrefs.bottomNavTabs,
        appPrefs.bottomNavSecondaryTab,
    ) { customRaw, secondary ->
        BottomBarScreen.resolveBottomBarScreens(customRaw, secondary, BuildConfig.IS_STORE)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        BottomBarScreen.defaultTabs(AppPreferences.BOTTOM_NAV_TAB_AUTO, BuildConfig.IS_STORE),
    )

    val bottomNavStartTab: StateFlow<String> = appPrefs.bottomNavStartTab
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BottomBarScreen.Home.id)

    val navRailPosition: StateFlow<String> = appPrefs.navRailPosition
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppPreferences.NAV_POSITION_LEFT)

    val floatingCapsuleNav: StateFlow<Boolean> = appPrefs.floatingCapsuleNav
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val liquidGlassPreset: StateFlow<String> = appPrefs.liquidGlassPreset
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppPreferences.GLASS_PRESET_BALANCED)

    fun setBottomNavSecondaryTab(tab: String) {
        viewModelScope.launch { appPrefs.setBottomNavSecondaryTab(tab) }
    }

    fun setBottomNavLabelMode(mode: String) {
        viewModelScope.launch { appPrefs.setBottomNavLabelMode(mode) }
    }

    fun setBottomNavStartTab(tabId: String) {
        viewModelScope.launch { appPrefs.setBottomNavStartTab(tabId) }
    }

    fun addBottomNavTab(tab: BottomBarScreen) {
        viewModelScope.launch {
            val current = readCurrentTabs()
            if (tab in current || current.size >= BottomBarScreen.MAX_TABS) return@launch
            val next = current.toMutableList()
            val settingsIndex = next.indexOf(BottomBarScreen.Settings)
            if (settingsIndex >= 0 && settingsIndex == next.lastIndex) {
                next.add(settingsIndex, tab)
            } else {
                next.add(tab)
            }
            appPrefs.setBottomNavTabs(BottomBarScreen.serialize(next))
        }
    }

    fun removeBottomNavTab(tab: BottomBarScreen) {
        viewModelScope.launch {
            val current = readCurrentTabs()
            if (tab.isRequired || tab !in current || current.size <= BottomBarScreen.MIN_TABS) return@launch
            val next = current.filterNot { it == tab }
            appPrefs.setBottomNavTabs(BottomBarScreen.serialize(next))
            if (appPrefs.bottomNavStartTab.first() == tab.id) {
                appPrefs.setBottomNavStartTab(BottomBarScreen.Home.id)
            }
        }
    }

    fun moveBottomNavTab(fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            val current = readCurrentTabs()
            if (fromIndex == toIndex) return@launch
            if (fromIndex !in current.indices || toIndex !in current.indices) return@launch
            val next = current.toMutableList()
            val item = next.removeAt(fromIndex)
            next.add(toIndex, item)
            appPrefs.setBottomNavTabs(BottomBarScreen.serialize(next))
        }
    }

    fun resetBottomNavTabs() {
        viewModelScope.launch {
            val defaults = BottomBarScreen.defaultTabs(appPrefs.bottomNavSecondaryTab.first(), BuildConfig.IS_STORE)
            appPrefs.setBottomNavTabs(null)
            val startTab = BottomBarScreen.fromId(appPrefs.bottomNavStartTab.first())
            if (startTab == null || startTab !in defaults) {
                appPrefs.setBottomNavStartTab(BottomBarScreen.Home.id)
            }
        }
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

    fun setShowBottomNavLabels(show: Boolean) {
        viewModelScope.launch { appPrefs.setShowBottomNavLabels(show) }
    }

    fun setThemeMode(mode: String) {
        viewModelScope.launch { appPrefs.setThemeMode(mode) }
    }

    fun setAppLanguage(language: String) {
        viewModelScope.launch {
            appPrefs.setAppLanguage(language)
            LocaleHelper.setLocale(getApplication<Application>().applicationContext, language)
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
                (getApplication<Application>().applicationContext as? Activity)?.recreate()
            }
        }
    }

    fun setAccentColor(color: String) {
        viewModelScope.launch { appPrefs.setAccentColor(color) }
    }

    private suspend fun readCurrentTabs(): List<BottomBarScreen> =
        BottomBarScreen.resolveBottomBarScreens(
            appPrefs.bottomNavTabs.first(),
            appPrefs.bottomNavSecondaryTab.first(),
            BuildConfig.IS_STORE,
        )
}
