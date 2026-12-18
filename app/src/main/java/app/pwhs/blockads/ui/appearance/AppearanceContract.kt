package app.pwhs.blockads.ui.appearance

data class AppearanceUiState(
    val themeMode: String,
    val appLanguage: String,
    val accentColor: String,
    val showBottomNavLabels: Boolean,
    val bottomNavSecondaryTab: String,
    val navRailPosition: String,
    val floatingCapsuleNav: Boolean,
    val liquidGlassPreset: String,
    val reduceMotion: Boolean,
)

sealed interface AppearanceUiIntent {
    data class SetThemeMode(val mode: String) : AppearanceUiIntent
    data class SetAccentColor(val color: String) : AppearanceUiIntent
    data class SetAppLanguage(val language: String) : AppearanceUiIntent
    data class SetShowBottomNavLabels(val show: Boolean) : AppearanceUiIntent
    data class SetBottomNavSecondaryTab(val tab: String) : AppearanceUiIntent
    data class SetNavRailPosition(val position: String) : AppearanceUiIntent
    data class SetFloatingCapsuleNav(val enabled: Boolean) : AppearanceUiIntent
    data class SetLiquidGlassPreset(val preset: String) : AppearanceUiIntent
    data class SetReduceMotion(val enabled: Boolean) : AppearanceUiIntent
}

sealed interface AppearanceUiEffect {
    data class LanguageApplied(val language: String) : AppearanceUiEffect
}
