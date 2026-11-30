package app.pwhs.blockads.ui.component

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidGlassPhysicsTest {

    @Test
    fun `resolveContinuousTabIndex maps positions across tabs and clamps edges`() {
        assertEquals(0f, resolveContinuousTabIndex(positionPx = 0f, innerPaddingPx = 8f, stepPx = 100f, tabCount = 5), 1e-4f)
        assertEquals(0f, resolveContinuousTabIndex(positionPx = 58f, innerPaddingPx = 8f, stepPx = 100f, tabCount = 5), 1e-4f)
        assertEquals(2f, resolveContinuousTabIndex(positionPx = 258f, innerPaddingPx = 8f, stepPx = 100f, tabCount = 5), 1e-4f)
        assertEquals(2.5f, resolveContinuousTabIndex(positionPx = 308f, innerPaddingPx = 8f, stepPx = 100f, tabCount = 5), 1e-4f)
        assertEquals(4f, resolveContinuousTabIndex(positionPx = 900f, innerPaddingPx = 8f, stepPx = 100f, tabCount = 5), 1e-4f)
        assertEquals(0f, resolveContinuousTabIndex(positionPx = 120f, innerPaddingPx = 8f, stepPx = 100f, tabCount = 1), 1e-4f)
    }

    @Test
    fun `computeLiquidDeformation handles rest press swell and velocity stretch`() {
        val rest = computeLiquidDeformation(velocity = 0f, pressProgress = 0f, horizontal = true)
        assertEquals(1f, rest.scaleX, 1e-4f)
        assertEquals(1f, rest.scaleY, 1e-4f)

        val pressed = computeLiquidDeformation(velocity = 0f, pressProgress = 1f, horizontal = true)
        assertEquals(1.14f, pressed.scaleX, 1e-4f)
        assertEquals(1.18f, pressed.scaleY, 1e-4f)

        val fastHoriz = computeLiquidDeformation(velocity = 18f, pressProgress = 0f, horizontal = true)
        assertEquals(1.22f, fastHoriz.scaleX, 1e-4f)
        assertEquals(0.88f, fastHoriz.scaleY, 1e-4f)

        val fastVert = computeLiquidDeformation(velocity = -18f, pressProgress = 0f, horizontal = false)
        assertEquals(0.88f, fastVert.scaleX, 1e-4f)
        assertEquals(1.22f, fastVert.scaleY, 1e-4f)
    }

    @Test
    fun `computeRubberBandDockOffset is zero symmetric and bounded`() {
        assertEquals(0f, computeRubberBandDockOffset(0f, 500f, 10f), 1e-4f)
        assertEquals(0f, computeRubberBandDockOffset(100f, 0f, 10f), 1e-4f)

        val right = computeRubberBandDockOffset(250f, 500f, 10f)
        val left = computeRubberBandDockOffset(-250f, 500f, 10f)
        assertEquals(7.5f, right, 1e-4f)
        assertEquals(-right, left, 1e-4f)

        val clampedMax = computeRubberBandDockOffset(2000f, 500f, 10f)
        assertTrue(clampedMax <= 10f)
        assertEquals(10f, clampedMax, 1e-4f)
    }

    @Test
    fun `Spring1D converges settles cleanly and snapTo resets velocity`() {
        val spring = Spring1D(initial = 0f, stiffness = 920f, dampingRatio = 0.90f)
        spring.target = 3f
        var running = true
        var frames = 0
        while (running && frames < 120) {
            running = spring.step(1f / 60f)
            frames++
        }
        assertFalse(running)
        assertEquals(3f, spring.value, 1e-4f)
        assertEquals(0f, spring.velocity, 1e-4f)

        spring.target = 1f
        assertTrue(spring.step(1f / 60f))
        assertTrue(spring.velocity < 0f)
        spring.snapTo(4f)
        assertEquals(4f, spring.value, 1e-4f)
        assertEquals(4f, spring.target, 1e-4f)
        assertEquals(0f, spring.velocity, 1e-4f)
    }

    @Test
    fun `LiquidGlassPreset fromKey resolves known presets and defaults to balanced`() {
        assertEquals(LiquidGlassPreset.CLEAR, LiquidGlassPreset.fromKey("clear"))
        assertEquals(LiquidGlassPreset.BALANCED, LiquidGlassPreset.fromKey("balanced"))
        assertEquals(LiquidGlassPreset.FROSTED, LiquidGlassPreset.fromKey("frosted"))
        assertEquals(LiquidGlassPreset.BALANCED, LiquidGlassPreset.fromKey("unknown"))
    }

    @Test
    fun `long distance tap glides smoothly without press reversal when syncSelectedIndex fires`() {
        val motion = LiquidCapsuleMotionState(initialIndex = 3, horizontal = true)
        motion.onPointerDown(Offset(100f, 30f), continuousIndex = 0f, tabCount = 4)
        repeat(3) { motion.stepFrame(1f / 60f) }
        val pressAtRelease = motion.press
        assertTrue(motion.isGliding)
        assertTrue(motion.isMagnifying)

        motion.onPointerRelease(0)
        motion.syncSelectedIndex(0)
        repeat(2) { motion.stepFrame(1f / 60f) }
        assertTrue(motion.press >= pressAtRelease)
        assertTrue(motion.isGliding)

        var frames = 0
        while (motion.stepFrame(1f / 60f) && frames < 120) {
            frames++
        }
        assertTrue(frames < 120)
        assertEquals(0f, motion.visualIndex, 1e-3f)
        assertFalse(motion.isGliding)
        assertFalse(motion.isMagnifying)
    }

    @Test
    fun `external syncSelectedIndex glides and settles cleanly`() {
        val motion = LiquidCapsuleMotionState(initialIndex = 3, horizontal = true)
        motion.syncSelectedIndex(0)
        assertTrue(motion.isGliding)
        assertTrue(motion.isMagnifying)

        var frames = 0
        while (motion.stepFrame(1f / 60f) && frames < 120) {
            frames++
        }
        assertTrue(frames < 120)
        assertEquals(0f, motion.visualIndex, 1e-3f)
        assertFalse(motion.isGliding)
        assertFalse(motion.isMagnifying)
    }
}
