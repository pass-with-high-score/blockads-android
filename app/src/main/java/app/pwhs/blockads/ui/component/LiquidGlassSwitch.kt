package app.pwhs.blockads.ui.component

import android.animation.ValueAnimator
import android.content.res.Configuration
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.ui.theme.BlockadsTheme
import org.intellij.lang.annotations.Language
import kotlin.math.abs
import kotlin.math.roundToInt

@Language("AGSL")
private const val SWITCH_OPTICS_AGSL = """
uniform shader content;
uniform float2 resolution;
uniform float density;
uniform float progress;

half4 main(float2 fragCoord) {
    float2 safeRes = max(resolution, float2(1.0));
    float2 halfSize = 0.5 * safeRes;
    float radius = min(halfSize.x, halfSize.y);
    float2 p = fragCoord - halfSize;
    float2 q = abs(p) - (halfSize - float2(radius));
    float2 qMax = max(q, float2(0.0));
    float qLen = length(qMax);
    float sd = qLen + min(max(q.x, q.y), 0.0) - radius;
    if (sd > 1.5) return half4(0.0);

    float insideMask = clamp(0.5 - sd, 0.0, 1.0);
    float edge = max(-sd, 0.0);
    float2 outDir = (qLen > 1e-4) ? (qMax / qLen) : ((q.x > q.y) ? float2(1.0, 0.0) : float2(0.0, 1.0));
    float2 grad = float2(p.x >= 0.0 ? 1.0 : -1.0, p.y >= 0.0 ? 1.0 : -1.0) * outDir;

    float bevel = max(1.0, min(radius * 0.60, 6.0 * density * progress));
    float refAmt = -min(safeRes.y * 0.45, 11.0 * density) * progress;
    float t = clamp(1.0 - edge / bevel, 0.0, 1.0);
    float curve = 1.0 - sqrt(max(0.0, 1.0 - t * t));
    float d = curve * refAmt;
    float2 maxC = max(safeRes - float2(0.5), float2(0.5));
    float2 refracted = fragCoord + d * grad;
    float2 disp = d * grad * (0.28 * progress * ((p.x * p.y) / max(1.0, halfSize.x * halfSize.y) + 0.25 * grad.x * grad.y));

    half r = content.eval(clamp(refracted + disp, float2(0.5), maxC)).r;
    half g = content.eval(clamp(refracted, float2(0.5), maxC)).g;
    half b = content.eval(clamp(refracted - disp, float2(0.5), maxC)).b;
    float3 rgb = float3(r, g, b);
    float spec = pow(max(0.0, dot(grad, float2(-0.7071, -0.7071))), 2.2) * 0.16 * progress * curve;
    rgb = clamp(rgb * (1.0 - 0.04 * curve * progress) + float3(spec), float3(0.0), float3(1.0));
    return half4(rgb * insideMask, insideMask);
}
"""

@Stable
private class LiquidSwitchMotion(initialChecked: Boolean) {
    var fraction by mutableFloatStateOf(if (initialChecked) 1f else 0f)
        private set
    var press by mutableFloatStateOf(0f)
        private set
    var scaleX by mutableFloatStateOf(1f)
        private set
    var scaleY by mutableFloatStateOf(1f)
        private set
    var activeSignal by mutableIntStateOf(0)
        private set

    private val fractionSpring = Spring1D(if (initialChecked) 1f else 0f, stiffness = 900f, dampingRatio = 0.88f)
    private val stretchSpring = Spring1D(0f, stiffness = 200f, dampingRatio = 0.72f)
    private val pressSpring = Spring1D(0f, stiffness = 420f, dampingRatio = 0.84f)
    private val swellXSpring = Spring1D(1f, stiffness = 240f, dampingRatio = 0.66f)
    private val swellYSpring = Spring1D(1f, stiffness = 250f, dampingRatio = 0.72f)

    private var restingChecked = initialChecked
    private var pointerActive = false
    private var releaseAfterSnap = false
    private var loopRunning = false
    var reduceMotion = false

    private fun wake() {
        if (!loopRunning && !reduceMotion) activeSignal++
    }

    private fun setPressed(pressed: Boolean) {
        pressSpring.target = if (pressed) 1f else 0f
        swellXSpring.target = if (pressed) 1.36f else 1f
        swellYSpring.target = if (pressed) 1.26f else 1f
    }

    fun syncChecked(checked: Boolean) {
        restingChecked = checked
        if (pointerActive) return
        val target = if (checked) 1f else 0f
        if (reduceMotion) {
            fractionSpring.snapTo(target)
            pressSpring.snapTo(0f)
            swellXSpring.snapTo(1f)
            swellYSpring.snapTo(1f)
            stretchSpring.snapTo(0f)
            fraction = target
            press = 0f
            scaleX = 1f
            scaleY = 1f
            return
        }
        if (abs(fractionSpring.target - target) > 0.001f || abs(fractionSpring.value - target) > 0.001f) {
            fractionSpring.target = target
            releaseAfterSnap = true
            setPressed(true)
            wake()
        }
    }

    fun onDown() {
        pointerActive = true
        releaseAfterSnap = false
        if (reduceMotion) return
        setPressed(true)
        wake()
    }

    fun onDrag(newFraction: Float) {
        if (reduceMotion) {
            fractionSpring.snapTo(newFraction)
            fraction = newFraction
            return
        }
        fractionSpring.target = newFraction.coerceIn(0f, 1f)
        wake()
    }

    fun onEnd(commitChecked: Boolean) {
        pointerActive = false
        releaseAfterSnap = false
        restingChecked = commitChecked
        val target = if (commitChecked) 1f else 0f
        if (reduceMotion) {
            syncChecked(commitChecked)
            return
        }
        fractionSpring.target = target
        setPressed(false)
        wake()
    }

    suspend fun runLoop() {
        if (loopRunning) return
        loopRunning = true
        var prevNanos = 0L
        try {
            while (true) {
                val keep = withFrameNanos { now ->
                    val dt = if (prevNanos == 0L) 1f / 60f else ((now - prevNanos) / 1_000_000_000f).coerceIn(0f, 0.032f)
                    prevNanos = now
                    if (releaseAfterSnap && pressSpring.value >= 0.7f && abs(fractionSpring.target - fractionSpring.value) < 0.05f) {
                        releaseAfterSnap = false
                        setPressed(false)
                    }
                    val f = fractionSpring.step(dt)
                    stretchSpring.target = (abs(fractionSpring.velocity) / 10f).coerceIn(0f, 1f)
                    val s = stretchSpring.step(dt)
                    val p = pressSpring.step(dt)
                    val sx = swellXSpring.step(dt)
                    val sy = swellYSpring.step(dt)
                    fraction = fractionSpring.value.coerceIn(0f, 1f)
                    press = pressSpring.value.coerceIn(0f, 1f)
                    val stretch = stretchSpring.value.coerceIn(0f, 1f)
                    scaleX = swellXSpring.value * (1f + 0.18f * stretch)
                    scaleY = swellYSpring.value * (1f - 0.12f * stretch)
                    f || s || p || sx || sy || pointerActive || releaseAfterSnap
                }
                if (!keep) break
            }
        } finally {
            loopRunning = false
        }
    }
}

private object SwitchShaderHolder {
    @Volatile
    private var cached: RuntimeShader? = null

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun get(): RuntimeShader? {
        cached?.let { return it }
        return runCatching { RuntimeShader(SWITCH_OPTICS_AGSL) }.getOrNull()?.also { cached = it }
    }
}

private class SwitchEffectCache {
    var lastW = Float.NaN
    var lastH = Float.NaN
    var lastStep = -1
    var cachedEffect: androidx.compose.ui.graphics.RenderEffect? = null

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun getOrBuild(shader: RuntimeShader, w: Float, h: Float, density: Float, press: Float): androidx.compose.ui.graphics.RenderEffect {
        val step = (press.coerceIn(0f, 1f) * 10f).roundToInt()
        val current = cachedEffect
        if (current != null && lastW == w && lastH == h && lastStep == step) return current
        shader.setFloatUniform("resolution", w, h)
        shader.setFloatUniform("density", density)
        shader.setFloatUniform("progress", step / 10f)
        val built = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
        lastW = w; lastH = h; lastStep = step; cachedEffect = built
        return built
    }
}

private class LazySwitchOptics {
    var thumbLayer: GraphicsLayer? = null
    val thumbClip = Path()
    val effectCache = SwitchEffectCache()
}

@Composable
fun LiquidGlassSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    checkedTrackColor: Color = MaterialTheme.colorScheme.primary,
    uncheckedTrackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
) {
    val inspectionMode = LocalInspectionMode.current
    val view = LocalView.current
    val localDensity = LocalDensity.current
    val graphicsContext = LocalGraphicsContext.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val isDark = MaterialTheme.colorScheme.surface.luminance() <= 0.5f
    val motion = remember { LiquidSwitchMotion(checked) }
    val optics = remember { LazySwitchOptics() }

    DisposableEffect(graphicsContext) {
        onDispose {
            optics.thumbLayer?.let { graphicsContext.releaseGraphicsLayer(it) }
            optics.thumbLayer = null
        }
    }

    motion.reduceMotion = remember(inspectionMode) {
        if (inspectionMode) false else Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled()
    }
    LaunchedEffect(checked) { motion.syncChecked(checked) }
    if (motion.activeSignal > 0) {
        LaunchedEffect(motion, motion.activeSignal) { motion.runLoop() }
    }

    val travelPx = with(localDensity) { 20.dp.toPx() }
    val touchMod = if (onCheckedChange != null && enabled) {
        Modifier.pointerInput(checked, enabled, isRtl, travelPx) {
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                val startFrac = if (checked) 1f else 0f
                var dragFrac = startFrac
                var dragging = false
                var cancelled = false
                var lastHalf = checked
                motion.onDown()
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull()
                    if (ch == null || !ch.pressed) {
                        if (!cancelled) ch?.consume()
                        val commit = when {
                            cancelled -> checked
                            dragging -> dragFrac >= 0.5f
                            else -> !checked
                        }
                        motion.onEnd(commit)
                        if (!cancelled && commit != checked) {
                            view.post { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                            onCheckedChange(commit)
                        }
                        break
                    }
                    val dx = ch.position.x - down.position.x
                    val dy = ch.position.y - down.position.y
                    if (!dragging) {
                        if (abs(dy) > slop && abs(dy) > abs(dx)) {
                            cancelled = true
                            motion.onEnd(checked)
                            break
                        }
                        if (abs(dx) > slop * 0.5f) dragging = true
                    }
                    if (dragging) {
                        ch.consume()
                        val signedDx = if (isRtl) -dx else dx
                        dragFrac = (startFrac + signedDx / travelPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                        motion.onDrag(dragFrac)
                        val overHalf = dragFrac >= 0.5f
                        if (overHalf != lastHalf) {
                            lastHalf = overHalf
                            view.post { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                        }
                    }
                }
            }
        }
    } else Modifier

    val semanticsMod = if (onCheckedChange != null) {
        Modifier.semantics {
            role = Role.Switch
            toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
            stateDescription = if (checked) "On" else "Off"
        }
    } else Modifier

    Box(
        modifier = modifier
            .size(width = 52.dp, height = 30.dp)
            .then(semanticsMod)
            .then(touchMod)
            .drawBehind {
                val trackCorner = CornerRadius(size.height * 0.5f, size.height * 0.5f)
                val trackColor = lerp(uncheckedTrackColor, checkedTrackColor, motion.fraction).let {
                    if (enabled) it else it.copy(alpha = 0.45f)
                }
                val thumbBaseW = 26.dp.toPx()
                val thumbBaseH = 22.dp.toPx()
                val padX = 3.dp.toPx()
                val visualFrac = if (isRtl) 1f - motion.fraction else motion.fraction
                val cx = padX + thumbBaseW * 0.5f + (size.width - padX * 2f - thumbBaseW) * visualFrac
                val cy = size.height * 0.5f
                val w = (thumbBaseW * motion.scaleX).coerceAtLeast(4f)
                val h = (thumbBaseH * motion.scaleY).coerceAtLeast(4f)
                val left = cx - w * 0.5f
                val top = cy - h * 0.5f
                val thumbRadius = CornerRadius(h * 0.5f, h * 0.5f)

                drawRoundRect(color = trackColor, cornerRadius = trackCorner)
                if (motion.press > 0.01f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !inspectionMode) {
                    val shader = SwitchShaderHolder.get()
                    if (shader != null) {
                        val thumbLayer = optics.thumbLayer ?: graphicsContext.createGraphicsLayer().also { optics.thumbLayer = it }
                        val trackSize = size
                        thumbLayer.record(size = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1))) {
                            drawRect(if (isDark) Color(0xFF10151E) else Color(0xFFF3F4F6))
                            translate(left = -left, top = -top) {
                                drawRoundRect(color = trackColor, size = trackSize, cornerRadius = trackCorner)
                            }
                        }
                        thumbLayer.renderEffect = optics.effectCache.getOrBuild(shader, w, h, density, motion.press)
                        optics.thumbClip.reset()
                        optics.thumbClip.addRoundRect(RoundRect(left, top, left + w, top + h, thumbRadius))
                        clipPath(optics.thumbClip) { drawLayer(thumbLayer) }
                    }
                }

                if (motion.press <= 0.01f) {
                    drawRoundRect(
                        color = Color.Black.copy(alpha = if (isDark) 0.30f else 0.14f),
                        topLeft = Offset(left, top + 1.dp.toPx()),
                        size = androidx.compose.ui.geometry.Size(w, h),
                        cornerRadius = thumbRadius,
                    )
                }
                val whiteAlpha = (if (enabled) 1f else 0.65f) * (1f - 0.80f * motion.press)
                drawRoundRect(
                    color = Color.White.copy(alpha = whiteAlpha),
                    topLeft = Offset(left, top),
                    size = androidx.compose.ui.geometry.Size(w, h),
                    cornerRadius = thumbRadius,
                )
                if (motion.press > 0.01f) {
                    drawThumbRim(left, top, w, h, h * 0.5f, motion.press)
                }
            },
    )
}

private fun DrawScope.drawThumbRim(left: Float, top: Float, w: Float, h: Float, radius: Float, press: Float) {
    val stroke = 0.75.dp.toPx()
    val inset = stroke * 0.5f
    drawRoundRect(
        brush = Brush.linearGradient(
            listOf(Color.White.copy(alpha = 0.88f * press), Color.White.copy(alpha = 0.20f * press), Color.White.copy(alpha = 0.60f * press)),
            start = Offset(left, top),
            end = Offset(left + w, top + h),
        ),
        topLeft = Offset(left + inset, top + inset),
        size = androidx.compose.ui.geometry.Size((w - stroke).coerceAtLeast(1f), (h - stroke).coerceAtLeast(1f)),
        cornerRadius = CornerRadius((radius - inset).coerceAtLeast(1f)),
        style = Stroke(width = stroke),
    )
}

@Preview(name = "Liquid Glass Switch - Light", showBackground = true)
@Preview(name = "Liquid Glass Switch - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun LiquidGlassSwitchPreview() {
    val isDark = androidx.compose.foundation.isSystemInDarkTheme()
    BlockadsTheme(themeMode = if (isDark) AppPreferences.THEME_DARK else AppPreferences.THEME_LIGHT) {
        Row(
            modifier = Modifier.background(MaterialTheme.colorScheme.surface).padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            LiquidGlassSwitch(checked = false, onCheckedChange = {})
            LiquidGlassSwitch(checked = true, onCheckedChange = {})
        }
    }
}
