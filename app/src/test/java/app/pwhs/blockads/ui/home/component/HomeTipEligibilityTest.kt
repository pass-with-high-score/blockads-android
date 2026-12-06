package app.pwhs.blockads.ui.home.component

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeTipEligibilityTest {

    private val dayMs = 24L * 60L * 60L * 1000L
    private val t0 = 1_700_000_000_000L

    @Test
    fun `first visit with no history is eligible`() {
        assertTrue(isHomeTipEligible(nowMs = t0, firstSeenAt = 0L, lastDismissedAt = 0L))
    }

    @Test
    fun `dismissed tip is hidden during 7-day cooldown`() {
        assertFalse(isHomeTipEligible(nowMs = t0 + 3 * dayMs, firstSeenAt = t0, lastDismissedAt = t0))
        assertFalse(isHomeTipEligible(nowMs = t0 + 7 * dayMs - 1L, firstSeenAt = t0, lastDismissedAt = t0))
    }

    @Test
    fun `tip becomes eligible again after 7-day cooldown`() {
        assertTrue(isHomeTipEligible(nowMs = t0 + 7 * dayMs, firstSeenAt = t0, lastDismissedAt = t0))
        assertTrue(isHomeTipEligible(nowMs = t0 + 21 * dayMs, firstSeenAt = t0, lastDismissedAt = t0 + 14 * dayMs))
    }

    @Test
    fun `all tips are permanently hidden after 30 days from first seen`() {
        assertFalse(isHomeTipEligible(nowMs = t0 + 30 * dayMs, firstSeenAt = t0, lastDismissedAt = t0))
        assertFalse(isHomeTipEligible(nowMs = t0 + 45 * dayMs, firstSeenAt = t0, lastDismissedAt = 0L))
    }
}
