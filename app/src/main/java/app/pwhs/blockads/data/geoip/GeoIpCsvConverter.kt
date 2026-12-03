package app.pwhs.blockads.data.geoip

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream

/**
 * Streams an `ip_range_start,ip_range_end,country_code` CSV (dotted-quad or numeric, plain or
 * gzipped) into the 10-byte record format, merging adjacent ranges of the same country.
 *
 * Streaming keeps a multi-megabyte provider feed off the heap; rows are expected in ascending
 * order, which is what sapics publishes, and overlaps are rejected instead of guessed at.
 */
internal object GeoIpCsvConverter {

    fun convert(input: InputStream, output: OutputStream): Int {
        val reader = BufferedReader(InputStreamReader(gzipAware(input), Charsets.UTF_8))
        BufferedOutputStream(output).use { sink ->
            val record = ByteBuffer.allocate(GeoIpDatabaseValidator.RECORD_SIZE).order(ByteOrder.BIG_ENDIAN)
            var pendingStart = -1L
            var pendingEnd = -1L
            var pendingCode = ""
            var written = 0

            reader.forEachLine { line ->
                val fields = line.split(',', limit = 3)
                if (fields.size < 3) return@forEachLine
                val start = parseIp(fields[0]) ?: return@forEachLine
                val end = parseIp(fields[1]) ?: return@forEachLine
                val code = fields[2].trim().uppercase()
                if (code.length != 2 || code.any { it !in 'A'..'Z' } || start > end) return@forEachLine

                if (pendingStart < 0) {
                    pendingStart = start
                    pendingEnd = end
                    pendingCode = code
                    return@forEachLine
                }
                if (code == pendingCode && start <= pendingEnd + 1) {
                    if (end > pendingEnd) pendingEnd = end
                    return@forEachLine
                }
                if (start <= pendingEnd) {
                    throw IOException("overlapping ranges for $code at $start")
                }
                write(sink, record, pendingStart, pendingEnd, pendingCode)
                written++
                pendingStart = start
                pendingEnd = end
                pendingCode = code
            }

            if (pendingStart < 0) throw IOException("no usable records in CSV source")
            write(sink, record, pendingStart, pendingEnd, pendingCode)
            written++
            return written
        }
    }

    private fun write(sink: OutputStream, record: ByteBuffer, start: Long, end: Long, code: String) {
        record.clear()
        record.putInt(start.toInt())
        record.putInt(end.toInt())
        record.put(code[0].code.toByte())
        record.put(code[1].code.toByte())
        sink.write(record.array(), 0, record.position())
    }

    private fun parseIp(raw: String): Long? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        if (!value.contains('.')) return value.toLongOrNull()?.takeIf { it in 0L..0xFFFFFFFFL }
        val octets = value.split('.')
        if (octets.size != 4) return null
        var result = 0L
        for (octet in octets) {
            val parsed = octet.toIntOrNull()?.takeIf { it in 0..255 } ?: return null
            result = (result shl 8) or parsed.toLong()
        }
        return result
    }

    private fun gzipAware(input: InputStream): InputStream {
        val buffered = BufferedInputStream(input)
        buffered.mark(2)
        val first = buffered.read()
        val second = buffered.read()
        buffered.reset()
        return if (first == 0x1F && second == 0x8B) GZIPInputStream(buffered) else buffered
    }
}
