package app.pwhs.blockads.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
data class GlassChromeColors(
    val tintTop: Color,
    val tintBottom: Color,
    val rim: Color,
    val sheen: Color,
)

/**
 * Keeps chrome translucency in step with the user's liquid-glass preset so docked
 * navigation shares the look of the floating capsule.
 */
@Composable
fun rememberGlassChromeColors(): GlassChromeColors {
    val preset = LocalLiquidGlassPreset.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() <= 0.5f
    val primary = MaterialTheme.colorScheme.primary
    return remember(preset, isDark, primary) {
        val tintAlpha = when (preset) {
            LiquidGlassPreset.CLEAR -> if (isDark) 0.10f else 0.08f
            LiquidGlassPreset.BALANCED -> if (isDark) 0.26f else 0.20f
            LiquidGlassPreset.FROSTED -> if (isDark) 0.36f else 0.30f
        }
        val base = if (isDark) Color(0xFF0E131B) else Color.White
        GlassChromeColors(
            tintTop = base.copy(alpha = tintAlpha),
            tintBottom = base.copy(alpha = (tintAlpha * 1.3f).coerceAtMost(0.85f)),
            rim = Color.White.copy(alpha = if (isDark) 0.16f else 0.55f),
            sheen = primary.copy(alpha = if (isDark) 0.22f else 0.14f),
        )
    }
}

/**
 * Translucent tint plus a lit rim, drawn as one chrome layer over whatever sits behind it.
 */
@Composable
fun Modifier.glassChrome(
    shape: Shape,
    borderWidth: Dp = 1.dp,
    colors: GlassChromeColors = rememberGlassChromeColors(),
): Modifier = this
    .background(
        brush = Brush.verticalGradient(listOf(colors.tintTop, colors.tintBottom)),
        shape = shape,
    )
    .border(
        width = borderWidth,
        brush = Brush.verticalGradient(listOf(colors.sheen, colors.rim)),
        shape = shape,
    )
