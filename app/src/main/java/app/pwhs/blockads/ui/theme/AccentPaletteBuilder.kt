package app.pwhs.blockads.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

data class AccentTokens(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val inversePrimary: Color,
)

/**
 * Pure Compose color math that generates accessible Material 3 tonal accent tokens
 * for every preset and arbitrary custom hex seed across Light, Dark, and OLED themes.
 */
object AccentPaletteBuilder {

    private val LightDarkInk = Color(0xFF071A0E)
    private val LightInverseBg = Color(0xFF1E293B)
    private val DarkenTarget = Color(0xFF0A0A0A)

    fun relativeLuminance(color: Color): Double {
        fun channel(c: Float): Double {
            val v = c.toDouble()
            return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }

    fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    fun pickHighestContrast(
        bg: Color,
        darkCandidate: Color = LightDarkInk,
        lightCandidate: Color = Color.White,
    ): Color {
        val darkC = contrastRatio(darkCandidate, bg)
        val lightC = contrastRatio(lightCandidate, bg)
        return when {
            lightC >= darkC && lightC >= 4.5 -> lightCandidate
            darkC >= 4.5 -> darkCandidate
            else -> if (contrastRatio(Color.Black, bg) >= lightC) Color.Black else lightCandidate
        }
    }

    fun adjustToward(
        seed: Color,
        target: Color,
        against: Color,
        minContrast: Double,
    ): Color {
        if (contrastRatio(seed, against) >= minContrast) return seed
        var best = seed
        for (step in 1..20) {
            val candidate = lerp(seed, target, step / 20f)
            best = candidate
            if (contrastRatio(candidate, against) >= minContrast) return candidate
        }
        return best
    }

    fun buildAccentTokens(
        seed: Color,
        darkTheme: Boolean,
        surface: Color,
        background: Color = surface,
    ): AccentTokens = if (darkTheme) {
        val primary = adjustToward(seed, Color.White, against = surface, minContrast = 4.5)
        val onPrimary = pickHighestContrast(primary, darkCandidate = LightDarkInk, lightCandidate = Color.White)
        val primaryContainer = lerp(surface, seed, 0.24f)
        val onPrimaryContainer = adjustToward(seed, Color.White, against = primaryContainer, minContrast = 7.0)
        val inversePrimary = adjustToward(seed, DarkenTarget, against = Color.White, minContrast = 4.5)
        AccentTokens(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            inversePrimary = inversePrimary,
        )
    } else {
        val primary = adjustToward(seed, DarkenTarget, against = background, minContrast = 4.5)
        val onPrimary = pickHighestContrast(primary, darkCandidate = LightDarkInk, lightCandidate = Color.White)
        val primaryContainer = lerp(Color.White, seed, 0.16f)
        val onPrimaryContainer = adjustToward(seed, DarkenTarget, against = primaryContainer, minContrast = 7.0)
        val inversePrimary = adjustToward(seed, Color.White, against = LightInverseBg, minContrast = 4.5)
        AccentTokens(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            inversePrimary = inversePrimary,
        )
    }

    fun parseHexColorOrNull(raw: String): Color? {
        val clean = raw.trim().removePrefix("#")
        return when (clean.length) {
            6 -> clean.toLongOrNull(16)?.let { Color(0xFF000000L or it) }
            8 -> clean.toLongOrNull(16)?.let { Color(it) }
            else -> null
        }
    }
}
