package app.pwhs.blockads.ui.component

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.intellij.lang.annotations.Language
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
) {
    if (sizePx.width < 1 || sizePx.height < 1) return
    if (freezeWhileDragging && strip.capturedVersion >= 0L && strip.capturedSize == sizePx) return
    if (strip.capturedVersion == backdrop.version && strip.capturedOrigin == originInWindow && strip.capturedSize == sizePx) return
    val dx = originInWindow.x - backdrop.sourceOffsetInWindow.x
    val dy = originInWindow.y - backdrop.sourceOffsetInWindow.y
    strip.layer.record(size = sizePx) {
        drawRect(fallbackColor)
        translate(left = -dx, top = -dy) { drawLayer(backdrop.layer) }
    }
    strip.capturedVersion = backdrop.version
    strip.capturedOrigin = originInWindow
    strip.capturedSize = sizePx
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
            val p = (pressProgress.coerceIn(0f, 1f) * 20f).roundToInt() / 20f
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

@Language("AGSL")
private const val LIQUID_GLASS_OPTICAL_AGSL = """
uniform shader content;
uniform float2 resolution;
uniform float cornerRadius;
uniform float density;
uniform float refractionHeightDp;
uniform float refractionAmountDp;
uniform float innerZoom;
uniform float dispersion;
uniform float vibrancy;
uniform float4 tintColor;
uniform float4 rimColor;
uniform float isDark;

half4 main(float2 fragCoord) {
    float2 safeRes = max(resolution, float2(1.0));
    float2 halfSize = 0.5 * safeRes;
    float radius = clamp(cornerRadius, 1.0, min(halfSize.x, halfSize.y));
    float2 p = fragCoord - halfSize;
    float2 q = abs(p) - (halfSize - float2(radius));
    float2 qMax = max(q, float2(0.0));
    float qLen = length(qMax);
    float sd = qLen + min(max(q.x, q.y), 0.0) - radius;
    if (sd > 1.5) return half4(0.0);

    float insideMask = clamp(0.5 - sd, 0.0, 1.0);
    float edgeDepth = max(-sd, 0.0);
    float2 outDir = (qLen > 1e-4) ? (qMax / qLen) : ((q.x > q.y) ? float2(1.0, 0.0) : float2(0.0, 1.0));
    float2 grad = float2(p.x >= 0.0 ? 1.0 : -1.0, p.y >= 0.0 ? 1.0 : -1.0) * outDir;

    float bevel = max(1.0, min(min(halfSize.x, halfSize.y) * 0.58, refractionHeightDp * density));
    float refAmt = -min(safeRes.y * 0.45, refractionAmountDp * density);
    float t = clamp(1.0 - edgeDepth / bevel, 0.0, 1.0);
    float rimCurve = 1.0 - sqrt(max(0.0, 1.0 - t * t));

    float2 maxCoord = max(safeRes - float2(0.5), float2(0.5));
    float2 baseCoord = halfSize + p / (1.0 + innerZoom);
    float d = rimCurve * refAmt;
    float2 refractedCoord = baseCoord + d * grad;

    float cornerFactor = (p.x * p.y) / max(1.0, halfSize.x * halfSize.y) + 0.25 * grad.x * grad.y;
    float2 dispOffset = d * grad * (dispersion * cornerFactor);
    half4 redSample = content.eval(clamp(refractedCoord + dispOffset, float2(0.5), maxCoord));
    half4 greenSample = content.eval(clamp(refractedCoord, float2(0.5), maxCoord));
    half4 blueSample = content.eval(clamp(refractedCoord - dispOffset, float2(0.5), maxCoord));
    float3 rgb = float3(redSample.r, greenSample.g, blueSample.b);

    float luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));
    rgb = clamp(mix(float3(luma), rgb, 1.0 + vibrancy), float3(0.0), float3(1.0));

    float dotTL = max(0.0, dot(grad, float2(-0.7071, -0.7071)));
    float specular = pow(dotTL, 2.2) * (isDark > 0.5 ? 0.14 : 0.18) * rimCurve;
    rgb = rgb * (1.0 - 0.04 * rimCurve) + float3(specular);

    rgb = mix(rgb, tintColor.rgb, clamp(tintColor.a, 0.0, 1.0));
    float rimBand = smoothstep(clamp(bevel * 0.35, 2.0, 9.0), 0.0, edgeDepth);
    float rimDir = mix(0.24, 1.0, clamp(0.5 - 0.5 * grad.y, 0.0, 1.0));
    rgb = mix(rgb, rimColor.rgb, clamp(rimColor.a * rimBand * 0.55 * rimDir, 0.0, 1.0));

    return half4(clamp(rgb, float3(0.0), float3(1.0)) * insideMask, insideMask);
}
"""

private class CachedOpticalEffect {
    var effect: androidx.compose.ui.graphics.RenderEffect? = null
    var width = Float.NaN
    var height = Float.NaN
    var radiusPx = Float.NaN
    var refractionHeightDp = Float.NaN
    var refractionAmountDp = Float.NaN
    var innerZoom = Float.NaN
    var tintArgb = 0
    var rimArgb = 0
    var blurDp = Float.NaN
    var blurEffect: androidx.compose.ui.graphics.RenderEffect? = null
    var lastBlurPx = Float.NaN

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun getOrBuildOptical(
        shader: RuntimeShader,
        width: Float,
        height: Float,
        radiusPx: Float,
        density: Float,
        style: LiquidGlassStyle,
    ): androidx.compose.ui.graphics.RenderEffect? {
        val tintArgb = style.tintColor.toArgb()
        val rimArgb = style.rimColor.toArgb()
        if (effect != null && this.width == width && this.height == height && this.radiusPx == radiusPx &&
            this.refractionHeightDp == style.refractionHeightDp && this.refractionAmountDp == style.refractionAmountDp &&
            this.innerZoom == style.innerZoom && this.tintArgb == tintArgb && this.rimArgb == rimArgb && this.blurDp == style.blurDp
        ) {
            return effect
        }
        val built = runCatching {
            val srgbTint = style.tintColor.convert(ColorSpaces.Srgb)
            val srgbRim = style.rimColor.convert(ColorSpaces.Srgb)
            shader.setFloatUniform("resolution", width, height)
            shader.setFloatUniform("cornerRadius", radiusPx)
            shader.setFloatUniform("density", density)
            shader.setFloatUniform("refractionHeightDp", style.refractionHeightDp)
            shader.setFloatUniform("refractionAmountDp", style.refractionAmountDp)
            shader.setFloatUniform("innerZoom", style.innerZoom)
            shader.setFloatUniform("dispersion", style.dispersion)
            shader.setFloatUniform("vibrancy", style.vibrancy)
            shader.setFloatUniform("tintColor", srgbTint.red, srgbTint.green, srgbTint.blue, srgbTint.alpha)
            shader.setFloatUniform("rimColor", srgbRim.red, srgbRim.green, srgbRim.blue, srgbRim.alpha)
            shader.setFloatUniform("isDark", if (style.isDark) 1f else 0f)
            val shaderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content")
            if (style.blurDp > 0.1f) {
                val blurPx = (style.blurDp * density).coerceAtLeast(0.5f)
                RenderEffect.createChainEffect(shaderEffect, RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)).asComposeRenderEffect()
            } else {
                shaderEffect.asComposeRenderEffect()
            }
        }.getOrNull()
        effect = built
        this.width = width; this.height = height; this.radiusPx = radiusPx
        this.refractionHeightDp = style.refractionHeightDp; this.refractionAmountDp = style.refractionAmountDp
        this.innerZoom = style.innerZoom; this.tintArgb = tintArgb; this.rimArgb = rimArgb; this.blurDp = style.blurDp
        return built
    }

    @RequiresApi(Build.VERSION_CODES.S)
    fun getOrBuildBlur(blurPx: Float): androidx.compose.ui.graphics.RenderEffect? {
        if (blurEffect != null && lastBlurPx == blurPx) return blurEffect
        blurEffect = runCatching { RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP).asComposeRenderEffect() }.getOrNull()
        lastBlurPx = blurPx
        return blurEffect
    }
}

private class SurfaceRecordCache {
    var stripVersion = -1L
    var width = -1
    var height = -1
    var styleKey = 0
    var contentOffset = Offset.Unspecified
    var fgOffset = Offset.Unspecified
    var refractFg = false
    var hasFg = false
}

private val DarkOuterRimColors = listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.20f))
private val LightOuterRimColors = listOf(Color.White.copy(alpha = 0.65f), Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.52f))
private val DarkInnerRimColors = listOf(Color.White.copy(alpha = 0.36f), Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.24f))
private val LightInnerRimColors = listOf(Color.White.copy(alpha = 0.88f), Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.62f))

@Composable
fun Modifier.liquidGlassSurface(
    backdrop: LiquidGlassBackdropState?,
    styleProvider: () -> LiquidGlassStyle,
    surfaceOffsetInWindow: () -> Offset,
    cornerRadius: Dp? = null,
    touchPosProvider: () -> Offset = { Offset.Unspecified },
    touchGlowProvider: () -> Float = { 0f },
    overlayColorProvider: (() -> Color)? = null,
    lensForegroundLayer: GraphicsLayer? = null,
    lensForegroundOffsetProvider: (() -> Offset)? = null,
    refractForegroundProvider: (() -> Boolean)? = null,
    lensBackdropTintColor: Color = Color.Transparent,
    backdropStrip: DockBackdropStrip? = null,
    localOffsetInStripProvider: (() -> Offset)? = null,
    recordOnlyOnStripChange: Boolean = false,
    fallbackBackdropColor: Color = MaterialTheme.colorScheme.background,
    fallbackSurfaceColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
): Modifier {
    val inspectionMode = LocalInspectionMode.current
    val surfaceLayer = rememberGraphicsLayer()
    val effectCache = remember { CachedOpticalEffect() }
    val recordCache = remember { SurfaceRecordCache() }
    val shader = remember(inspectionMode) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !inspectionMode) {
            runCatching { RuntimeShader(LIQUID_GLASS_OPTICAL_AGSL) }.getOrNull()
        } else null
    }
    val clipPath = remember { Path() }

    return this.drawBehind {
        if (size.width < 1f || size.height < 1f) return@drawBehind
        // Subscribe draw phase to refreshSignal so post-glide backdrop refresh updates once without recomposition.
        backdrop?.refreshSignal
        val style = styleProvider()
        val radiusPx = (cornerRadius?.toPx() ?: (size.minDimension * 0.5f)).coerceIn(1f, size.minDimension * 0.5f)
        val radius = CornerRadius(radiusPx, radiusPx)
        val opticalShader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) shader else null

        val fgLayer = lensForegroundLayer?.takeIf { it.size.width > 0 && it.size.height > 0 }
        val fgOffset = if (fgLayer != null) lensForegroundOffsetProvider?.invoke() ?: Offset.Zero else Offset.Zero
        val refractLayer = if (fgLayer != null && (refractForegroundProvider?.invoke() ?: false)) fgLayer else null
        val refractFg = refractLayer != null
        val strip = backdropStrip?.takeIf { it.capturedSize.width > 0 && it.capturedSize.height > 0 }
        val activeBackdrop = backdrop?.takeIf { it.layer.size.width > 0 && it.layer.size.height > 0 }
        val canSample = !inspectionMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && (strip != null || activeBackdrop != null)

        if (canSample) {
            val targetW = size.width.roundToInt().coerceAtLeast(1)
            val targetH = size.height.roundToInt().coerceAtLeast(1)
            val styleKey = style.tintColor.toArgb() * 31 + style.blurDp.toBits() * 17 + style.refractionAmountDp.toBits()
            val activeStripVer = strip?.stripVersion ?: activeBackdrop?.version ?: 0L
            val contentOffset = when {
                strip != null -> localOffsetInStripProvider?.invoke() ?: Offset.Zero
                activeBackdrop != null -> surfaceOffsetInWindow() - activeBackdrop.sourceOffsetInWindow
                else -> Offset.Zero
            }

            val needsRecord = !recordOnlyOnStripChange ||
                recordCache.width != targetW || recordCache.height != targetH ||
                recordCache.stripVersion != activeStripVer ||
                recordCache.contentOffset != contentOffset ||
                recordCache.refractFg != refractFg ||
                (refractFg && recordCache.fgOffset != fgOffset)

            if (needsRecord) {
                surfaceLayer.record(size = IntSize(targetW, targetH)) {
                    drawRect(fallbackBackdropColor)
                    if (strip != null) {
                        translate(left = -contentOffset.x, top = -contentOffset.y) { drawLayer(strip.layer) }
                    } else if (activeBackdrop != null) {
                        translate(left = -contentOffset.x, top = -contentOffset.y) { drawLayer(activeBackdrop.layer) }
                    }
                    if (lensBackdropTintColor.alpha > 0.001f) drawRect(lensBackdropTintColor)
                    if (refractLayer != null) {
                        translate(left = -fgOffset.x, top = -fgOffset.y) { drawLayer(refractLayer) }
                    }
                }
                recordCache.width = targetW
                recordCache.height = targetH
                recordCache.stripVersion = activeStripVer
                recordCache.contentOffset = contentOffset
                recordCache.refractFg = refractFg
                recordCache.fgOffset = fgOffset
            }

            if (needsRecord || recordCache.styleKey != styleKey) {
                surfaceLayer.renderEffect = if (opticalShader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    effectCache.getOrBuildOptical(opticalShader, size.width, size.height, radiusPx, density, style)
                } else {
                    effectCache.getOrBuildBlur((style.blurDp.coerceAtLeast(4f) * density).coerceAtLeast(1f))
                }
                recordCache.styleKey = styleKey
            }

            if (opticalShader != null && (fgLayer == null || refractFg)) {
                // AGSL outputs insideMask premultiplied alpha so clipPath stencil buffer is unnecessary.
                drawLayer(surfaceLayer)
            } else {
                clipPath.reset()
                clipPath.addRoundRect(RoundRect(0f, 0f, size.width, size.height, radius))
                clipPath(clipPath) {
                    drawLayer(surfaceLayer)
                    if (opticalShader == null) {
                        drawRoundRect(color = style.tintColor, cornerRadius = radius)
                    }
                    if (fgLayer != null && !refractFg) {
                        translate(left = -fgOffset.x, top = -fgOffset.y) { drawLayer(fgLayer) }
                    }
                }
            }
        } else {
            drawRoundRect(color = fallbackSurfaceColor, cornerRadius = radius)
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(style.rimColor.copy(alpha = style.rimColor.alpha * 0.26f), Color.Transparent)),
                cornerRadius = radius,
            )
            drawRoundRect(color = style.tintColor, cornerRadius = radius)
            if (fgLayer != null) {
                clipPath.reset()
                clipPath.addRoundRect(RoundRect(0f, 0f, size.width, size.height, radius))
                clipPath(clipPath) { translate(left = -fgOffset.x, top = -fgOffset.y) { drawLayer(fgLayer) } }
            }
        }

        val glow = touchGlowProvider().coerceIn(0f, 1f)
        val rawTouch = touchPosProvider()
        if (glow > 0.01f && rawTouch.isSpecified) {
            drawRoundRect(
                brush = Brush.radialGradient(
                    colors = listOf(style.rimColor.copy(alpha = 0.22f * glow), Color.Transparent),
                    center = rawTouch,
                    radius = (size.minDimension * 0.72f).coerceAtLeast(24f),
                ),
                cornerRadius = radius,
            )
        }
        overlayColorProvider?.invoke()?.takeIf { it.alpha > 0.001f }?.let { drawRoundRect(color = it, cornerRadius = radius) }
        drawGlassRimStrokes(radiusPx, style.isDark)
    }
}

private fun DrawScope.drawGlassRimStrokes(radiusPx: Float, isDark: Boolean) {
    val outerStrokePx = 0.65.dp.toPx()
    val innerStrokePx = 0.55.dp.toPx()
    val outerColors = if (isDark) DarkOuterRimColors else LightOuterRimColors
    val innerColors = if (isDark) DarkInnerRimColors else LightInnerRimColors
    drawRoundRect(
        brush = Brush.linearGradient(colors = outerColors, start = Offset.Zero, end = Offset(size.width, size.height)),
        topLeft = Offset(outerStrokePx * 0.5f, outerStrokePx * 0.5f),
        size = size.copy(width = (size.width - outerStrokePx).coerceAtLeast(1f), height = (size.height - outerStrokePx).coerceAtLeast(1f)),
        cornerRadius = CornerRadius((radiusPx - outerStrokePx * 0.5f).coerceAtLeast(1f)),
        style = Stroke(width = outerStrokePx),
    )
    val inset = outerStrokePx + innerStrokePx * 0.5f
    drawRoundRect(
        brush = Brush.linearGradient(colors = innerColors, start = Offset.Zero, end = Offset(size.width, size.height)),
        topLeft = Offset(inset, inset),
        size = size.copy(width = (size.width - inset * 2f).coerceAtLeast(1f), height = (size.height - inset * 2f).coerceAtLeast(1f)),
        cornerRadius = CornerRadius((radiusPx - inset).coerceAtLeast(1f)),
        style = Stroke(width = innerStrokePx),
    )
}
