package app.pwhs.blockads.ui.theme

import app.pwhs.blockads.data.datastore.AppPreferences
import org.junit.Assert.assertTrue
import org.junit.Test

class AccentPaletteBuilderTest {

    private val modes = listOf(
        AppPreferences.THEME_LIGHT to false,
        AppPreferences.THEME_DARK to true,
        AppPreferences.THEME_OLED to true,
    )

    private val accents = listOf(
        AppPreferences.ACCENT_GREEN,
        AppPreferences.ACCENT_BLUE,
        AppPreferences.ACCENT_PURPLE,
        AppPreferences.ACCENT_ORANGE,
        AppPreferences.ACCENT_PINK,
        AppPreferences.ACCENT_TEAL,
        AppPreferences.ACCENT_GREY,
        "custom_#FACC15",
        "custom_#1E3A8A",
        "custom_#FFFFFF",
        "custom_#000000",
    )

    @Test
    fun `all themes and accents meet WCAG contrast targets`() {
        for ((mode, dark) in modes) {
            for (accent in accents) {
                val scheme = resolveColorScheme(themeMode = mode, accentColor = accent, darkTheme = dark)
                val label = "$mode/$accent"

                val onPrimaryContrast = AccentPaletteBuilder.contrastRatio(scheme.onPrimary, scheme.primary)
                assertTrue(
                    "$label onPrimary/primary contrast too low: $onPrimaryContrast",
                    onPrimaryContrast >= 4.5,
                )

                val containerContrast = AccentPaletteBuilder.contrastRatio(
                    scheme.onPrimaryContainer,
                    scheme.primaryContainer,
                )
                assertTrue(
                    "$label onPrimaryContainer/primaryContainer contrast too low: $containerContrast",
                    containerContrast >= 7.0,
                )

                val primaryOnBgContrast = AccentPaletteBuilder.contrastRatio(scheme.primary, scheme.background)
                assertTrue(
                    "$label primary/background contrast too low: $primaryOnBgContrast",
                    primaryOnBgContrast >= 4.5,
                )

                val secondaryContainerContrast = AccentPaletteBuilder.contrastRatio(
                    scheme.onSecondaryContainer,
                    scheme.secondaryContainer,
                )
                assertTrue(
                    "$label onSecondaryContainer/secondaryContainer contrast too low: $secondaryContainerContrast",
                    secondaryContainerContrast >= 4.5,
                )

                val errorContainerContrast = AccentPaletteBuilder.contrastRatio(
                    scheme.onErrorContainer,
                    scheme.errorContainer,
                )
                assertTrue(
                    "$label onErrorContainer/errorContainer contrast too low: $errorContainerContrast",
                    errorContainerContrast >= 4.5,
                )
            }
        }
    }

    @Test
    fun `parseHexColorOrNull handles 6 and 8 digit hex strings and rejects invalid input`() {
        assertTrue(AccentPaletteBuilder.parseHexColorOrNull("#FF5722") != null)
        assertTrue(AccentPaletteBuilder.parseHexColorOrNull("#80FF5722") != null)
        assertTrue(AccentPaletteBuilder.parseHexColorOrNull("invalid") == null)
        assertTrue(AccentPaletteBuilder.parseHexColorOrNull("#123") == null)
    }
}
