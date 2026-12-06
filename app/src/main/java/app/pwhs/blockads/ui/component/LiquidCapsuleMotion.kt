package app.pwhs.blockads.ui.component

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

internal fun Modifier.capsuleScrubGesture(
    motion: LiquidCapsuleMotionState,
    tabCount: Int,
    innerPaddingPx: Float,
    stepPx: Float,
    containerSpanPx: Float,
    maxDockShiftPx: Float,
    horizontal: Boolean,
    onPointerActiveChanged: (Boolean) -> Unit,
    onHapticTick: () -> Unit,
    onSelectIndex: (Int) -> Unit,
): Modifier = pointerInput(motion, tabCount, innerPaddingPx, stepPx, containerSpanPx, horizontal) {
    val cancelThreshold = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val downAxis = if (horizontal) down.position.x else down.position.y
        val initialContinuous = resolveContinuousTabIndex(downAxis, innerPaddingPx, stepPx, tabCount)
        onPointerActiveChanged(true)
        motion.onPointerDown(down.position, initialContinuous, tabCount)

        var dragging = false
        var cancelled = false
        var lastHapticTab = initialContinuous.roundToInt().coerceIn(0, (tabCount - 1).coerceAtLeast(0))

        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
            if (change == null || !change.pressed) {
                onPointerActiveChanged(false)
                if (!cancelled && tabCount > 0) {
                    val axis = change?.let { if (horizontal) it.position.x else it.position.y } ?: downAxis
                    val target = resolveContinuousTabIndex(axis, innerPaddingPx, stepPx, tabCount)
                        .roundToInt().coerceIn(0, tabCount - 1)
                    motion.onPointerRelease(target)
                    onSelectIndex(target)
                } else {
                    motion.onPointerCancel()
                }
                break
            }

            val dx = change.position.x - down.position.x
            val dy = change.position.y - down.position.y
            val primaryDelta = if (horizontal) dx else dy
            val crossDelta = if (horizontal) dy else dx

            if (!dragging) {
                if (abs(crossDelta) > cancelThreshold && abs(crossDelta) > abs(primaryDelta)) {
                    cancelled = true
                    onPointerActiveChanged(false)
                    motion.onPointerCancel()
                    break
                }
                if (abs(primaryDelta) >= 2f && abs(primaryDelta) >= abs(crossDelta)) {
                    dragging = true
                }
            }

            if (dragging) {
                change.consume()
                val axisPos = if (horizontal) change.position.x else change.position.y
                val continuous = resolveContinuousTabIndex(axisPos, innerPaddingPx, stepPx, tabCount)
                val rubberBand = computeRubberBandDockOffset(primaryDelta * 0.28f, containerSpanPx, maxDockShiftPx)
                motion.onPointerDrag(change.position, continuous, rubberBand, tabCount)
                val hovered = continuous.roundToInt().coerceIn(0, (tabCount - 1).coerceAtLeast(0))
                if (hovered != lastHapticTab) {
                    lastHapticTab = hovered
                    onHapticTick()
                }
            }
        }
    }
}

internal data class LiquidDeformation(val scaleX: Float, val scaleY: Float)

internal fun resolveContinuousTabIndex(
    positionPx: Float,
    innerPaddingPx: Float,
    stepPx: Float,
    tabCount: Int,
): Float {
    if (tabCount <= 1 || stepPx <= 0f) return 0f
    return (((positionPx - innerPaddingPx) / stepPx) - 0.5f).coerceIn(0f, (tabCount - 1).toFloat())
}

internal fun computeLiquidDeformation(
    velocity: Float,
    pressProgress: Float,
    horizontal: Boolean,
): LiquidDeformation {
    val velFactor = (abs(velocity) / 9f).coerceIn(0f, 1f)
    val press = pressProgress.coerceIn(0f, 1f)
    val stretch = (1f + 0.22f * velFactor) * (1f + 0.14f * press)
    val squash = (1f - 0.12f * velFactor) * (1f + 0.18f * press)
    return if (horizontal) LiquidDeformation(stretch, squash) else LiquidDeformation(squash, stretch)
}

internal fun computeRubberBandDockOffset(
    dragDeltaPx: Float,
    containerSpanPx: Float,
    maxOffsetPx: Float,
): Float {
    if (containerSpanPx <= 0f || maxOffsetPx <= 0f) return 0f
    val norm = (dragDeltaPx / containerSpanPx).coerceIn(-1f, 1f)
    val absNorm = abs(norm)
    return sign(norm) * maxOffsetPx * (1f - (1f - absNorm) * (1f - absNorm))
}

internal class Spring1D(
    initial: Float,
    private val stiffness: Float,
    private val dampingRatio: Float,
) {
    var target: Float = initial
    var value: Float = initial
    var velocity: Float = 0f

    fun snapTo(v: Float) {
        target = v
        value = v
        velocity = 0f
    }

    fun step(dtSec: Float): Boolean {
        val clamped = dtSec.coerceIn(0f, 0.032f)
        val steps = ceil(clamped / 0.008f).toInt().coerceAtLeast(1)
        val stepDt = clamped / steps
        val damping = dampingRatio * 2f * sqrt(stiffness)
        repeat(steps) {
            velocity += ((-stiffness * (value - target)) - (velocity * damping)) * stepDt
            value += velocity * stepDt
        }
        if (abs(target - value) < 0.001f && abs(velocity) < 0.006f) {
            value = target
            velocity = 0f
            return false
        }
        return true
    }
}

@Stable
internal class LiquidCapsuleMotionState(
    initialIndex: Int,
    private val horizontal: Boolean,
) {
    var visualIndex by mutableFloatStateOf(initialIndex.toFloat())
        private set
    var scaleX by mutableFloatStateOf(1f)
        private set
    var scaleY by mutableFloatStateOf(1f)
        private set
    var press by mutableFloatStateOf(0f)
        private set
    var touchGlow by mutableFloatStateOf(0f)
        private set
    var panelOffsetPx by mutableFloatStateOf(0f)
        private set
    var touchPos by mutableStateOf(Offset.Unspecified)
        private set

    var highlightedIndex by mutableIntStateOf(initialIndex)
        private set
    var isPressed by mutableStateOf(false)
        private set
    var isMagnifying by mutableStateOf(false)
        private set
    var isGliding by mutableStateOf(false)
        private set

    internal var activeSignal by mutableIntStateOf(0)
        private set

    private val indexSpring = Spring1D(initialIndex.toFloat(), stiffness = 920f, dampingRatio = 0.90f)
    private val stretchSpring = Spring1D(0f, stiffness = 190f, dampingRatio = 0.74f)
    private val pressSpring = Spring1D(0f, stiffness = 280f, dampingRatio = 0.98f)
    private val swellXSpring = Spring1D(1f, stiffness = 190f, dampingRatio = 0.70f)
    private val swellYSpring = Spring1D(1f, stiffness = 210f, dampingRatio = 0.74f)
    private val panelSpring = Spring1D(0f, stiffness = 240f, dampingRatio = 0.88f)
    private val glowSpring = Spring1D(0f, stiffness = 420f, dampingRatio = 0.95f)

    private var restingIndex = initialIndex
    private var isPointerActive = false
    val pointerActive: Boolean
        get() = isPointerActive
    private var isDragging = false
    private var releaseAfterSnap = false
    private var loopRunning = false

    var reduceMotion: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (value) snapImmediate(restingIndex)
            }
        }

    private fun wake() {
        if (!loopRunning && !reduceMotion) {
            activeSignal++
        }
    }

    private fun snapImmediate(index: Int) {
        releaseAfterSnap = false
        indexSpring.snapTo(index.toFloat())
        stretchSpring.snapTo(0f)
        pressSpring.snapTo(0f)
        swellXSpring.snapTo(1f)
        swellYSpring.snapTo(1f)
        panelSpring.snapTo(0f)
        glowSpring.snapTo(0f)
        visualIndex = index.toFloat()
        scaleX = 1f
        scaleY = 1f
        press = 0f
        touchGlow = 0f
        panelOffsetPx = 0f
        highlightedIndex = index
        isMagnifying = false
        isGliding = false
    }

    private fun setPressTarget(pressed: Boolean) {
        pressSpring.target = if (pressed) 1f else 0f
        swellXSpring.target = if (pressed) 1.15f else 1f
        swellYSpring.target = if (pressed) 1.22f else 1f
    }

    fun syncSelectedIndex(index: Int) {
        restingIndex = index
        if (isPointerActive) return
        if (reduceMotion) {
            snapImmediate(index)
            return
        }
        val targetChanged = abs(indexSpring.target - index.toFloat()) > 0.001f
        if (targetChanged) {
            indexSpring.target = index.toFloat()
            releaseAfterSnap = true
            setPressTarget(true)
            isGliding = abs(indexSpring.value - index.toFloat()) > 0.08f
            isMagnifying = true
            wake()
        }
        highlightedIndex = index
    }

    fun onPointerDown(pos: Offset, continuousIndex: Float, tabCount: Int) {
        isPointerActive = true
        isDragging = false
        releaseAfterSnap = false
        isPressed = true
        isMagnifying = !reduceMotion
        isGliding = !reduceMotion
        touchPos = pos
        val hovered = continuousIndex.roundToInt().coerceIn(0, (tabCount - 1).coerceAtLeast(0))
        if (reduceMotion) {
            indexSpring.snapTo(continuousIndex)
            visualIndex = continuousIndex
            scaleX = 1f
            scaleY = 1f
            press = 0f
            panelOffsetPx = 0f
            highlightedIndex = hovered
            return
        }
        indexSpring.target = continuousIndex
        setPressTarget(true)
        glowSpring.target = 1f
        highlightedIndex = hovered
        wake()
    }

    fun onPointerDrag(pos: Offset, continuousIndex: Float, rubberBandOffsetPx: Float, tabCount: Int) {
        isDragging = true
        touchPos = pos
        val hovered = continuousIndex.roundToInt().coerceIn(0, (tabCount - 1).coerceAtLeast(0))
        if (reduceMotion) {
            indexSpring.snapTo(continuousIndex)
            visualIndex = continuousIndex
            scaleX = 1f
            scaleY = 1f
            panelOffsetPx = 0f
            if (hovered != highlightedIndex) highlightedIndex = hovered
            return
        }
        indexSpring.target = continuousIndex
        panelSpring.target = rubberBandOffsetPx
        if (hovered != highlightedIndex) {
            highlightedIndex = hovered
        }
        wake()
    }

    fun onPointerRelease(commitIndex: Int) {
        val remaining = abs(indexSpring.value - commitIndex.toFloat())
        val keepInflated = !isDragging && remaining > 0.25f
        isPointerActive = false
        isDragging = false
        isPressed = false
        restingIndex = commitIndex
        if (reduceMotion) {
            snapImmediate(commitIndex)
            return
        }
        indexSpring.target = commitIndex.toFloat()
        if (keepInflated) {
            releaseAfterSnap = true
            setPressTarget(true)
        } else {
            releaseAfterSnap = false
            setPressTarget(false)
        }
        glowSpring.target = 0f
        panelSpring.target = 0f
        highlightedIndex = commitIndex
        isGliding = remaining > 0.08f
        wake()
    }

    fun onPointerCancel() {
        isPointerActive = false
        isDragging = false
        releaseAfterSnap = false
        isPressed = false
        if (reduceMotion) {
            snapImmediate(restingIndex)
            return
        }
        indexSpring.target = restingIndex.toFloat()
        isGliding = abs(indexSpring.value - restingIndex.toFloat()) > 0.08f
        setPressTarget(false)
        glowSpring.target = 0f
        panelSpring.target = 0f
        highlightedIndex = restingIndex
        wake()
    }

    internal fun stepFrame(dtSec: Float): Boolean {
        val dt = dtSec.coerceIn(0f, 0.032f)
        if (releaseAfterSnap && abs(indexSpring.target - indexSpring.value) < 0.35f) {
            releaseAfterSnap = false
            setPressTarget(false)
        }

        val moving = indexSpring.step(dt)
        stretchSpring.target = (abs(indexSpring.velocity) / 9f).coerceIn(0f, 1f)
        val stretching = stretchSpring.step(dt)
        val pressing = pressSpring.step(dt)
        val swellingX = swellXSpring.step(dt)
        val swellingY = swellYSpring.step(dt)
        val panning = panelSpring.step(dt)
        val glowing = glowSpring.step(dt)

        visualIndex = indexSpring.value
        press = pressSpring.value.coerceIn(0f, 1f)
        touchGlow = glowSpring.value.coerceIn(0f, 1f)
        panelOffsetPx = panelSpring.value

        val stretch = stretchSpring.value.coerceIn(0f, 1f)
        val primaryScale = swellXSpring.value * (1f + 0.22f * stretch)
        val crossScale = swellYSpring.value * (1f - 0.12f * stretch)
        if (horizontal) {
            scaleX = primaryScale
            scaleY = crossScale
        } else {
            scaleX = crossScale
            scaleY = primaryScale
        }

        val nextMagnifying = isPressed || press > 0.015f
        if (isMagnifying != nextMagnifying) isMagnifying = nextMagnifying
        val nextGliding = isPointerActive || abs(indexSpring.target - indexSpring.value) > 0.08f
        if (isGliding != nextGliding) isGliding = nextGliding

        return moving || stretching || pressing || swellingX || swellingY || panning || glowing || isPointerActive || releaseAfterSnap
    }

    suspend fun runLoop() {
        if (loopRunning) return
        loopRunning = true
        var prevNanos = 0L
        try {
            while (true) {
                val keepRunning = withFrameNanos { now ->
                    val dt = if (prevNanos == 0L) 1f / 60f else (now - prevNanos) / 1_000_000_000f
                    prevNanos = now
                    stepFrame(dt)
                }
                if (!keepRunning) break
            }
        } finally {
            loopRunning = false
            if (!isPointerActive) {
                isGliding = false
                if (!isPressed && press <= 0.015f) isMagnifying = false
            }
        }
    }
}
