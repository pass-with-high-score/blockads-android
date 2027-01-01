package app.pwhs.blockads.ui.dnsprovider.speed

import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class DnsSpeedProbeTest {
    @Test
    fun `median uses three independent lookups`() = runTest {
        val samples = listOf(44L, 7L, 15L).iterator()
        assertEquals(15L, medianDnsLatency { samples.next() })
    }

    @Test
    fun `failed sample stops the run and preserves the error`() = runTest {
        var count = 0
        val result = medianDnsLatency { if (++count == 2) -3L else 10L }
        assertEquals(-3L, result)
        assertEquals(2, count)
    }

    @Test
    fun `cancellation during native lookup prevents further samples`() = runTest {
        var count = 0
        launch {
            medianDnsLatency {
                count++
                cancel()
                12L
            }
        }.join()
        assertEquals(1, count)
    }
}
