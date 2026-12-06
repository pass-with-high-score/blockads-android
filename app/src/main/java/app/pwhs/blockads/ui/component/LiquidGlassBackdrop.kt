package app.pwhs.blockads.ui.component

import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalInspectionMode
import kotlin.math.roundToInt

@Stable
class LiquidGlassBackdropState(val layer: GraphicsLayer) {
    var sourceOffsetInWindow by mutableStateOf(Offset.Zero)
        internal set
    var version: Long = 0L
        internal set
    var freezeCapture: Boolean = false
    internal var lastRecordUptimeMs: Long = 0L
    internal var refreshSignal by mutableIntStateOf(0)

    fun requestRefresh() {
        lastRecordUptimeMs = 0L
        refreshSignal++
    }
}

val LocalLiquidGlassBackdrop = compositionLocalOf<LiquidGlassBackdropState?> { null }

@Composable
fun rememberLiquidGlassBackdropState(): LiquidGlassBackdropState {
    val layer = rememberGraphicsLayer()
    return remember(layer) { LiquidGlassBackdropState(layer) }
}

/**
 * Records the sibling content behind floating glass overlays into [state] on API 31+
 * so downstream lenses can refract live pixels without recursive draw loops.
 */
@Composable
fun Modifier.liquidGlassBackdropSource(
    state: LiquidGlassBackdropState?,
    enabled: Boolean,
): Modifier {
    if (!enabled || state == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S || LocalInspectionMode.current) {
        return this
    }
    return this
        .onGloballyPositioned { coords ->
            val pos = coords.positionInWindow()
            if (state.sourceOffsetInWindow != pos) {
                state.sourceOffsetInWindow = pos
            }
        }
        .drawWithContent {
            // Read refreshSignal only inside draw phase so refreshes never trigger recomposition.
            state.refreshSignal
            val targetW = size.width.roundToInt()
            val targetH = size.height.roundToInt()
            if (targetW >= 1 && targetH >= 1) {
                val now = SystemClock.uptimeMillis()
                val sameSize = state.layer.size.width == targetW && state.layer.size.height == targetH
                val hasRecorded = state.version > 0L && sameSize
                // 48ms cooldown (~20Hz) prevents full-screen FBO stalls during 120Hz scrolling.
                val shouldRecord = !hasRecorded || (!state.freezeCapture && (now - state.lastRecordUptimeMs) >= 48L)
                if (shouldRecord) {
                    state.layer.record {
                        this@drawWithContent.drawContent()
                    }
                    state.version++
                    state.lastRecordUptimeMs = now
                    drawLayer(state.layer)
                } else {
                    drawContent()
                }
            } else {
                drawContent()
            }
        }
}
