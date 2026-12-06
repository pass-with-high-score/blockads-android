package app.pwhs.blockads.ui.component

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.IntSize
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.roundToInt

enum class LiquidGlassPreset(val key: String) {
    CLEAR("clear"),
    BALANCED("balanced"),
    FROSTED("frosted");

    companion object {
        fun fromKey(key: String): LiquidGlassPreset =
            entries.firstOrNull { it.key == key } ?: BALANCED
    }
}

val LocalLiquidGlassPreset = compositionLocalOf { LiquidGlassPreset.BALANCED }

@Immutable
data class LiquidGlassStyle(
    val refractionHeightDp: Float,
    val refractionAmountDp: Float,
    val innerZoom: Float,
    val dispersion: Float,
    val vibrancy: Float,
    val blurDp: Float,
    val tintColor: Color,
    val rimColor: Color,
    val isDark: Boolean,
)

@Stable
class DockBackdropStrip(val layer: GraphicsLayer) {
    var capturedVersion: Long = -1L
        internal set
    var capturedOrigin: Offset = Offset.Zero
        internal set
    var capturedSize: IntSize = IntSize.Zero
        internal set
    var downscale: Float = 0.5f
        internal set
    var stripVersion: Long = 0L
        internal set
}

@Composable
fun rememberDockBackdropStrip(): DockBackdropStrip {
    val layer = rememberGraphicsLayer()
    return remember(layer) { DockBackdropStrip(layer) }
}

fun DrawScope.captureDockBackdropStripIfNeeded(
    strip: DockBackdropStrip,
    backdrop: LiquidGlassBackdropState,
    originInWindow: Offset,
    sizePx: IntSize,
    fallbackColor: Color,
    freezeWhileDragging: Boolean,
    downscale: Float = 0.5f,
) {
    if (sizePx.width < 1 || sizePx.height < 1) return
    if (freezeWhileDragging && strip.capturedVersion >= 0L && strip.capturedSize == sizePx) return
    if (strip.capturedVersion == backdrop.version && strip.capturedOrigin == originInWindow && strip.capturedSize == sizePx) return
    val scale = downscale.coerceIn(0.25f, 1f)
    val recW = (sizePx.width * scale).roundToInt().coerceAtLeast(1)
    val recH = (sizePx.height * scale).roundToInt().coerceAtLeast(1)
    val sx = recW.toFloat() / sizePx.width.toFloat()
    val sy = recH.toFloat() / sizePx.height.toFloat()
    val dx = originInWindow.x - backdrop.sourceOffsetInWindow.x
    val dy = originInWindow.y - backdrop.sourceOffsetInWindow.y
    strip.layer.record(size = IntSize(recW, recH)) {
        drawRect(fallbackColor)
        scale(scaleX = sx, scaleY = sy, pivot = Offset.Zero) {
            translate(left = -dx, top = -dy) { drawLayer(backdrop.layer) }
        }
    }
    strip.capturedVersion = backdrop.version
    strip.capturedOrigin = originInWindow
    strip.capturedSize = sizePx
    strip.downscale = scale
    strip.stripVersion++
}

@Composable
fun rememberDockGlassStyle(preset: LiquidGlassPreset = LocalLiquidGlassPreset.current): LiquidGlassStyle {
    val isDark = MaterialTheme.colorScheme.surface.luminance() <= 0.5f
    return remember(isDark, preset) {
        val tintAlpha = when (preset) {
            LiquidGlassPreset.CLEAR -> if (isDark) 0.16f else 0.10f
            LiquidGlassPreset.BALANCED -> if (isDark) 0.32f else 0.28f
            LiquidGlassPreset.FROSTED -> if (isDark) 0.38f else 0.34f
        }
        val baseTint = if (isDark) Color(0xFF10151E) else Color.White
        LiquidGlassStyle(
            refractionHeightDp = 15f,
            refractionAmountDp = when (preset) {
                LiquidGlassPreset.CLEAR -> 26f
                LiquidGlassPreset.BALANCED -> 22f
                LiquidGlassPreset.FROSTED -> 16f
            },
            innerZoom = 0.035f,
            dispersion = when (preset) {
                LiquidGlassPreset.CLEAR -> 0.16f
                LiquidGlassPreset.BALANCED -> 0.12f
                LiquidGlassPreset.FROSTED -> 0.08f
            },
            vibrancy = 0.20f,
            blurDp = if (preset == LiquidGlassPreset.FROSTED) 8f else 0f,
            tintColor = baseTint.copy(alpha = tintAlpha),
            rimColor = Color.White.copy(alpha = if (isDark) 0.42f else 0.78f),
            isDark = isDark,
        )
    }
}

@Composable
fun rememberDropletGlassStyleProvider(preset: LiquidGlassPreset = LocalLiquidGlassPreset.current): (Float) -> LiquidGlassStyle {
    val isDark = MaterialTheme.colorScheme.surface.luminance() <= 0.5f
    val primary = MaterialTheme.colorScheme.primary
    val baseRimColor = remember(isDark) { Color.White.copy(alpha = if (isDark) 0.55f else 0.88f) }
    val maxRefract = when (preset) {
        LiquidGlassPreset.CLEAR -> 28f
        LiquidGlassPreset.BALANCED -> 24f
        LiquidGlassPreset.FROSTED -> 20f
    }
    val maxDispersion = when (preset) {
        LiquidGlassPreset.CLEAR -> 0.32f
        LiquidGlassPreset.BALANCED -> 0.28f
        LiquidGlassPreset.FROSTED -> 0.20f
    }
    return remember(isDark, primary, baseRimColor, maxRefract, maxDispersion) {
        { pressProgress ->
            val p = (pressProgress.coerceIn(0f, 1f) * 10f).roundToInt() / 10f
            LiquidGlassStyle(
                refractionHeightDp = 9f + 4f * p,
                refractionAmountDp = maxRefract * p,
                innerZoom = 0.12f * p,
                dispersion = maxDispersion * p,
                vibrancy = 0.26f * p,
                blurDp = 0f,
                tintColor = primary.copy(alpha = if (isDark) (0.14f - 0.04f * p) else (0.12f - 0.04f * p)),
                rimColor = baseRimColor.copy(alpha = baseRimColor.alpha * p),
                isDark = isDark,
            )
        }
    }
}

private const val DEFAULT_RIM_ANGLE_RAD = (PI * 0.25).toFloat()
private const val GRAVITY_ANGLE_STEP_RAD = (3.0 * PI / 180.0).toFloat()
private const val GRAVITY_MAG_SQ_THRESHOLD = 1.0f // ~6° tilt at 9.81 m/s²

/**
 * Tracks device gravity direction quantized to 3° steps for specular rim lighting.
 * Read the returned [State.value] inside draw phase only so sensor ticks never trigger recomposition.
 */
@Composable
fun rememberGravityRimAngle(enabled: Boolean = true): State<Float> {
    val angle = remember { mutableFloatStateOf(DEFAULT_RIM_ANGLE_RAD) }
    val inspectionMode = LocalInspectionMode.current
    val context = LocalContext.current

    DisposableEffect(context, enabled, inspectionMode) {
        if (!enabled || inspectionMode) return@DisposableEffect onDispose {}
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            ?: return@DisposableEffect onDispose {}
        val sensor = sm.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: return@DisposableEffect onDispose {}

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val gx = event.values[0]
                val gy = event.values[1]
                val target = if (gx * gx + gy * gy > GRAVITY_MAG_SQ_THRESHOLD) {
                    val raw = atan2(gy, -gx)
                    (raw / GRAVITY_ANGLE_STEP_RAD).roundToInt() * GRAVITY_ANGLE_STEP_RAD
                } else {
                    DEFAULT_RIM_ANGLE_RAD
                }
                if (angle.floatValue != target) {
                    angle.floatValue = target
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm.unregisterListener(listener) }
    }
    return angle
}
