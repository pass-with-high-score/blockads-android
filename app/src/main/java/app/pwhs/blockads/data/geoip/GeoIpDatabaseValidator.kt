package app.pwhs.blockads.data.geoip

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Structural check that downloaded bytes really are the app's GeoIP range database and not,
 * say, an HTML error page served with a 200. Lookups binary-search the records, so unsorted or
 * overlapping ranges would silently return wrong countries.
 */
internal object GeoIpDatabaseValidator {

    const val RECORD_SIZE = 10
    const val MIN_IMPORT_RECORDS = 100
    const val MIN_REMOTE_RECORDS = 20_000

    fun validate(file: File, minRecords: Int): String? {
        if (!file.exists() || file.length() == 0L) return "downloaded file is empty"
        return validate(file.readBytes(), minRecords)
    }

    fun validate(bytes: ByteArray, minRecords: Int): String? {
        if (bytes.size % RECORD_SIZE != 0) {
            return "size ${bytes.size} is not a multiple of $RECORD_SIZE bytes"
        }
        val recordCount = bytes.size / RECORD_SIZE
        if (recordCount < minRecords) {
            return "only $recordCount records, expected at least $minRecords"
        }

        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        var previousEnd = -1L
        for (index in 0 until recordCount) {
            val offset = index * RECORD_SIZE
            val start = buffer.getInt(offset).toLong() and 0xFFFFFFFFL
            val end = buffer.getInt(offset + 4).toLong() and 0xFFFFFFFFL
            if (start > end) return "record $index has start $start after end $end"
            if (start <= previousEnd) return "record $index overlaps the previous range (unsorted data)"
            if (!isUpperAscii(buffer.get(offset + 8)) || !isUpperAscii(buffer.get(offset + 9))) {
                return "record $index has an invalid country code"
            }
            previousEnd = end
        }
        return null
    }

    private fun isUpperAscii(value: Byte): Boolean = value.toInt() in 65..90
}
