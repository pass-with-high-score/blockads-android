package app.pwhs.blockads.data.geoip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPOutputStream

class GeoIpCsvConverterTest {

    private data class Record(val start: Long, val end: Long, val code: String)

    private fun convert(csv: String): Pair<Int, List<Record>> {
        val output = ByteArrayOutputStream()
        val count = GeoIpCsvConverter.convert(csv.byteInputStream(), output)
        val buffer = ByteBuffer.wrap(output.toByteArray()).order(ByteOrder.BIG_ENDIAN)
        val records = (0 until count).map {
            val offset = it * GeoIpDatabaseValidator.RECORD_SIZE
            Record(
                start = buffer.getInt(offset).toLong() and 0xFFFFFFFFL,
                end = buffer.getInt(offset + 4).toLong() and 0xFFFFFFFFL,
                code = "${buffer.get(offset + 8).toInt().toChar()}${buffer.get(offset + 9).toInt().toChar()}"
            )
        }
        return count to records
    }

    @Test
    fun `converts numeric rows into ten byte records`() {
        val (count, records) = convert("0,100,VN\n101,200,us\n")

        assertEquals(2, count)
        assertEquals(Record(0, 100, "VN"), records[0])
        assertEquals(Record(101, 200, "US"), records[1])
    }

    @Test
    fun `merges adjacent ranges of the same country`() {
        val (count, records) = convert("0,100,VN\n101,200,VN\n300,400,US\n")

        assertEquals(2, count)
        assertEquals(Record(0, 200, "VN"), records[0])
        assertEquals(Record(300, 400, "US"), records[1])
    }

    @Test
    fun `accepts dotted quad addresses and skips a header row`() {
        val (count, records) = convert("ip_range_start,ip_range_end,country_code\n1.0.0.0,1.0.0.255,AU\n")

        assertEquals(1, count)
        assertEquals(Record(16777216L, 16777471L, "AU"), records[0])
    }

    @Test
    fun `reads gzipped csv`() {
        val raw = "0,100,VN\n"
        val gzipped = ByteArrayOutputStream().also { buffer ->
            GZIPOutputStream(buffer).use { it.write(raw.toByteArray()) }
        }.toByteArray()

        val output = ByteArrayOutputStream()
        val count = GeoIpCsvConverter.convert(ByteArrayInputStream(gzipped), output)

        assertEquals(1, count)
        assertEquals(GeoIpDatabaseValidator.RECORD_SIZE, output.size())
    }

    @Test
    fun `rejects overlapping ranges of different countries`() {
        try {
            convert("0,100,VN\n50,150,US\n")
            fail("expected an IOException for overlapping ranges")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("overlapping"))
        }
    }

    @Test
    fun `rejects input without usable rows`() {
        try {
            convert("<html><body>rate limited</body></html>\n")
            fail("expected an IOException for a non-CSV payload")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("no usable records"))
        }
    }
}
