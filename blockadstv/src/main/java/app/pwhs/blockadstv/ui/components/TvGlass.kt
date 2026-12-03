package app.pwhs.blockadstv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme

/**
 * Translucent glass chrome for TV surfaces. Ten-foot panels sit on a large, dark backdrop,
 * so the tint stays subtle and the rim carries most of the effect at viewing distance.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun Modifier.tvGlassChrome(
    shape: Shape,
    borderWidth: Dp = 1.dp,
    tintAlpha: Float = 0.34f,
): Modifier {
    val isDark = MaterialTheme.colorScheme.surface.luminance() <= 0.5f
    val primary = MaterialTheme.colorScheme.primary
    val base = remember(isDark) { if (isDark) Color(0xFF0E131B) else Color.White }
    val rim = remember(isDark) { Color.White.copy(alpha = if (isDark) 0.14f else 0.50f) }
    val sheen = remember(isDark, primary) {
        primary.copy(alpha = if (isDark) 0.24f else 0.16f)
    }

    return this
        .background(
            brush = Brush.verticalGradient(
                listOf(base.copy(alpha = tintAlpha), base.copy(alpha = tintAlpha * 0.7f))
            ),
            shape = shape,
        )
        .border(
            width = borderWidth,
            brush = Brush.verticalGradient(listOf(sheen, rim)),
            shape = shape,
        )
}
