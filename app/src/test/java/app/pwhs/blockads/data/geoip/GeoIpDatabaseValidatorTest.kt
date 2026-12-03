package app.pwhs.blockads.data.geoip

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GeoIpDatabaseValidatorTest {

    private fun database(vararg ranges: Triple<Long, Long, String>): ByteArray {
        val buffer = ByteBuffer.allocate(ranges.size * GeoIpDatabaseValidator.RECORD_SIZE)
            .order(ByteOrder.BIG_ENDIAN)
        ranges.forEach { (start, end, code) ->
            buffer.putInt(start.toInt())
            buffer.putInt(end.toInt())
            buffer.put(code[0].code.toByte())
            buffer.put(code[1].code.toByte())
        }
        return buffer.array()
    }

    @Test
    fun `accepts well formed ascending records`() {
        val bytes = database(
            Triple(0L, 100L, "VN"),
            Triple(101L, 200L, "US"),
            Triple(201L, 300L, "JP")
        )
        assertNull(GeoIpDatabaseValidator.validate(bytes, 3))
    }

    @Test
    fun `rejects a size that is not a whole number of records`() {
        val reason = GeoIpDatabaseValidator.validate(ByteArray(25), 1)
        assertTrue(reason, reason!!.contains("multiple"))
    }

    @Test
    fun `rejects too few records`() {
        val reason = GeoIpDatabaseValidator.validate(database(Triple(0L, 10L, "VN")), 20_000)
        assertTrue(reason, reason!!.contains("at least"))
    }

    @Test
    fun `rejects a record whose start is after its end`() {
        val reason = GeoIpDatabaseValidator.validate(database(Triple(200L, 100L, "VN")), 1)
        assertTrue(reason, reason!!.contains("start"))
    }

    @Test
    fun `rejects overlapping or unsorted ranges`() {
        val bytes = database(
            Triple(0L, 100L, "VN"),
            Triple(50L, 150L, "US")
        )
        val reason = GeoIpDatabaseValidator.validate(bytes, 2)
        assertTrue(reason, reason!!.contains("overlaps"))
    }

    @Test
    fun `rejects a malformed country code`() {
        val bytes = database(Triple(0L, 100L, "v1"))
        val reason = GeoIpDatabaseValidator.validate(bytes, 1)
        assertTrue(reason, reason!!.contains("country code"))
    }
}
