package app.pwhs.blockads.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import app.pwhs.blockads.data.datastore.AppPreferences

private val DarkColorScheme = darkColorScheme(
    primary = NeonGreen,
    onPrimary = DarkOnPrimaryInk,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = DarkOnPrimaryContainer,
    secondary = AccentBlue,
    onSecondary = DarkOnPrimaryInk,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = DarkOnSecondaryContainer,
    tertiary = DangerRed,
    background = DarkBackground,
    onBackground = TextPrimary,
    surface = DarkSurface,
    onSurface = TextPrimary,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = Color(0xFF0D1117),
    surfaceContainerLow = Color(0xFF13171D),
    surfaceContainer = Color(0xFF161B22),
    surfaceContainerHigh = Color(0xFF21262D),
    surfaceContainerHighest = Color(0xFF30363D),
    inverseSurface = Color(0xFF21262D),
    inverseOnSurface = TextPrimary,
    inversePrimary = NeonGreenDim,
    outline = TextTertiary,
    outlineVariant = DarkOutlineVariant,
    error = DangerRed,
    onError = Color(0xFF3B090C),
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer,
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF1B7F37),
    onPrimary = Color.White,
    primaryContainer = LightPrimaryContainer,
    onPrimaryContainer = LightOnPrimaryContainer,
    secondary = AccentBlueDim,
    onSecondary = Color.White,
    secondaryContainer = LightSecondaryContainer,
    onSecondaryContainer = LightOnSecondaryContainer,
    tertiary = DangerRedDim,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF6F8FA),
    surfaceContainer = Color(0xFFEFF2F5),
    surfaceContainerHigh = Color(0xFFE6EAEF),
    surfaceContainerHighest = Color(0xFFDDE3EA),
    inverseSurface = Color(0xFF1E293B),
    inverseOnSurface = Color.White,
    inversePrimary = NeonGreen,
    outline = LightTextSecondary,
    outlineVariant = LightOutlineVariant,
    error = DangerRedDim,
    onError = Color.White,
    errorContainer = LightErrorContainer,
    onErrorContainer = LightOnErrorContainer,
)

private val OledColorScheme = darkColorScheme(
    primary = NeonGreen,
    onPrimary = DarkOnPrimaryInk,
    primaryContainer = Color(0xFF0E2918),
    onPrimaryContainer = DarkOnPrimaryContainer,
    secondary = AccentBlue,
    onSecondary = DarkOnPrimaryInk,
    secondaryContainer = Color(0xFF10203A),
    onSecondaryContainer = DarkOnSecondaryContainer,
    tertiary = DangerRed,
    background = Color.Black,
    onBackground = TextPrimary,
    surface = Color(0xFF0E0E10),
    onSurface = TextPrimary,
    surfaceVariant = Color(0xFF1A1A1E),
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0B0B0D),
    surfaceContainer = Color(0xFF121215),
    surfaceContainerHigh = Color(0xFF1A1A1F),
    surfaceContainerHighest = Color(0xFF25252B),
    inverseSurface = Color(0xFF1A1A1F),
    inverseOnSurface = TextPrimary,
    inversePrimary = NeonGreenDim,
    outline = Color(0xFF44444C),
    outlineVariant = Color(0xFF34343C),
    error = DangerRed,
    onError = Color(0xFF3B090C),
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer,
)

private fun getAccentSeed(accentColor: String): Color = when {
    accentColor == AppPreferences.ACCENT_BLUE -> AccentBluePreset
    accentColor == AppPreferences.ACCENT_PURPLE -> AccentPurple
    accentColor == AppPreferences.ACCENT_ORANGE -> AccentOrange
    accentColor == AppPreferences.ACCENT_PINK -> AccentPink
    accentColor == AppPreferences.ACCENT_TEAL -> AccentTeal
    accentColor == AppPreferences.ACCENT_GREY -> AccentGrey
    accentColor.startsWith("custom_#") ->
        AccentPaletteBuilder.parseHexColorOrNull(accentColor.removePrefix("custom_")) ?: AccentGreen
    else -> AccentGreen
}

internal fun resolveColorScheme(
    themeMode: String,
    accentColor: String,
    darkTheme: Boolean,
): ColorScheme {
    val isOled = themeMode == AppPreferences.THEME_OLED
    val baseScheme = when {
        isOled -> OledColorScheme
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
    if (accentColor == AppPreferences.ACCENT_GREEN || accentColor == AppPreferences.ACCENT_DYNAMIC) {
        return baseScheme
    }
    val tokens = AccentPaletteBuilder.buildAccentTokens(
        seed = getAccentSeed(accentColor),
        darkTheme = darkTheme,
        surface = baseScheme.surface,
        background = baseScheme.background,
    )
    return baseScheme.copy(
        primary = tokens.primary,
        onPrimary = tokens.onPrimary,
        primaryContainer = tokens.primaryContainer,
        onPrimaryContainer = tokens.onPrimaryContainer,
        inversePrimary = tokens.inversePrimary,
    )
}

@Composable
fun BlockadsTheme(
    themeMode: String = "system",
    accentColor: String = AppPreferences.ACCENT_GREEN,
    content: @Composable () -> Unit
) {
    val isOled = themeMode == AppPreferences.THEME_OLED
    val darkTheme = when (themeMode) {
        AppPreferences.THEME_OLED, AppPreferences.THEME_DARK -> true
        AppPreferences.THEME_LIGHT -> false
        else -> isSystemInDarkTheme()
    }

    val colorScheme = if (accentColor == AppPreferences.ACCENT_DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val context = LocalContext.current
        val dynamic = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        if (isOled) {
            dynamic.copy(
                background = Color.Black,
                surface = Color(0xFF0E0E10),
                surfaceVariant = Color(0xFF1A1A1E),
                surfaceContainerLowest = Color.Black,
                surfaceContainerLow = Color(0xFF0B0B0D),
                surfaceContainer = Color(0xFF121215),
                surfaceContainerHigh = Color(0xFF1A1A1F),
                surfaceContainerHighest = Color(0xFF25252B),
                inverseSurface = Color(0xFF1A1A1F),
                inverseOnSurface = TextPrimary,
                outline = Color(0xFF44444C),
                outlineVariant = Color(0xFF34343C),
            )
        } else {
            dynamic
        }
    } else {
        resolveColorScheme(themeMode = themeMode, accentColor = accentColor, darkTheme = darkTheme)
    }

    ThemeCrossFade(themeKey = "$themeMode:$accentColor") {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}