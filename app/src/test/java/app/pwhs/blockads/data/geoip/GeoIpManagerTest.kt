package app.pwhs.blockads.data.geoip

import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

class GeoIpManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var filesDir: File

    @Before
    fun setUp() {
        filesDir = tempFolder.newFolder("files")
        context = mockk(relaxed = true) {
            every { filesDir } returns this@GeoIpManagerTest.filesDir
        }
    }

    private fun createSampleGeoIpBytes(count: Int = SAMPLE_RECORDS): ByteArray {
        val buf = ByteBuffer.allocate(count * GeoIpDatabaseValidator.RECORD_SIZE).order(ByteOrder.BIG_ENDIAN)
        for (i in 0 until count) {
            buf.putInt(i * 100)
            buf.putInt(i * 100 + 50)
            buf.put("VN".toByteArray(Charsets.US_ASCII))
        }
        return buf.array()
    }

    private fun sampleCsv(count: Int = SAMPLE_RECORDS): ByteArray = buildString {
        appendLine("ip_range_start,ip_range_end,country_code")
        repeat(count) { appendLine("${it * 100},${it * 100 + 50},VN") }
    }.toByteArray()

    private fun gzip(data: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(data) }
        return bos.toByteArray()
    }

    private fun sha256(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    private fun client(handler: (String) -> Pair<HttpStatusCode, ByteArray?>): Pair<HttpClient, MutableList<String>> {
        val requests = mutableListOf<String>()
        val mocked = HttpClient(MockEngine) {
            engine {
                addHandler { request ->
                    val url = request.url.toString()
                    requests += url
                    val (status, body) = handler(url)
                    respond(
                        content = body ?: ByteArray(0),
                        status = status,
                        headers = headersOf("Content-Type", "application/octet-stream")
                    )
                }
            }
        }
        return mocked to requests
    }

    @Test
    fun `isDatabaseAvailable reflects file existence`() {
        val (mocked, _) = client { HttpStatusCode.OK to "OK".toByteArray() }
        val manager = GeoIpManager(context, mocked)
        assertFalse(manager.isDatabaseAvailable())

        File(filesDir, GeoIpManager.GEOIP_FILE_NAME).writeBytes(createSampleGeoIpBytes())
        assertTrue(manager.isDatabaseAvailable())
    }

    @Test
    fun `checkAndUpdate downloads and decompresses gz database successfully`() = runTest {
        val sampleBytes = createSampleGeoIpBytes()
        val gzipped = gzip(sampleBytes)

        val (mocked, _) = client { url ->
            if (url.endsWith(".gz")) HttpStatusCode.OK to gzipped else HttpStatusCode.NotFound to null
        }
        val manager = GeoIpManager(context, mocked)
        val result = manager.checkAndUpdate(force = true)

        assertTrue(result.isSuccess)
        assertTrue(result.getOrNull() == true)
        assertTrue(manager.isDatabaseAvailable())
        val downloaded = File(filesDir, GeoIpManager.GEOIP_FILE_NAME).readBytes()
        assertTrue(downloaded.contentEquals(sampleBytes))
    }

    @Test
    fun `checkAndUpdate skips when database is already fresh`() = runTest {
        val targetFile = File(filesDir, GeoIpManager.GEOIP_FILE_NAME)
        targetFile.writeBytes(createSampleGeoIpBytes())
        targetFile.setLastModified(System.currentTimeMillis())

        val (mocked, requests) = client { HttpStatusCode.OK to createSampleGeoIpBytes() }
        val manager = GeoIpManager(context, mocked)
        val result = manager.checkAndUpdate(force = false)

        assertTrue(result.isSuccess)
        assertFalse(result.getOrNull() == true) // false indicates skipped
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `checkAndUpdate falls back to the sapics csv source`() = runTest {
        val csv = sampleCsv()

        val (mocked, requests) = client { url ->
            when {
                url.endsWith("user-country-ipv4-num.csv") -> HttpStatusCode.OK to csv
                url.endsWith("user-country-ipv4-num.csv.sha256") -> HttpStatusCode.OK to sha256(csv).toByteArray()
                else -> HttpStatusCode.NotFound to null
            }
        }
        val manager = GeoIpManager(context, mocked)
        val result = manager.checkAndUpdate(force = true)

        assertTrue(result.isSuccess)
        assertEquals(SAMPLE_RECORDS, manager.getDatabaseInfo().recordCount)
        assertTrue(requests.any { it.contains("user-country-ipv4-num.csv") })
        assertFalse(requests.any { it.contains("dbip-country") })
    }

    @Test
    fun `checkAndUpdate rejects a checksum mismatch and keeps the working database`() = runTest {
        val existing = createSampleGeoIpBytes()
        val targetFile = File(filesDir, GeoIpManager.GEOIP_FILE_NAME)
        targetFile.writeBytes(existing)
        val candidate = gzip(createSampleGeoIpBytes(SAMPLE_RECORDS + 1_000))

        val (mocked, _) = client { url ->
            when {
                url.endsWith(".gz") -> HttpStatusCode.OK to candidate
                url.endsWith(".gz.sha256") -> HttpStatusCode.OK to "0".repeat(64).toByteArray()
                else -> HttpStatusCode.NotFound to null
            }
        }
        val manager = GeoIpManager(context, mocked)
        val result = manager.checkAndUpdate(force = true)

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("checksum") == true)
        assertTrue(targetFile.readBytes().contentEquals(existing))
    }

    @Test
    fun `checkAndUpdate rejects payloads that are not a database`() = runTest {
        val existing = createSampleGeoIpBytes()
        val targetFile = File(filesDir, GeoIpManager.GEOIP_FILE_NAME)
        targetFile.writeBytes(existing)
        val errorPage = "<html><body>rate limited</body></html>".toByteArray()

        val (mocked, _) = client { HttpStatusCode.OK to errorPage }
        val manager = GeoIpManager(context, mocked)
        val result = manager.checkAndUpdate(force = true)

        assertTrue(result.isFailure)
        assertTrue(targetFile.readBytes().contentEquals(existing))
    }

    @Test
    fun `checkAndUpdate leaves csv sources alone when disabled`() = runTest {
        val (mocked, requests) = client { HttpStatusCode.NotFound to null }
        val manager = GeoIpManager(context, mocked)
        val result = manager.checkAndUpdate(force = true, includeCsvSources = false)

        assertTrue(result.isFailure)
        assertTrue(requests.isNotEmpty())
        assertFalse(requests.any { it.contains("sapics/ip-location-db") })
    }

    @Test
    fun `importFromStream accepts valid gzipped custom database`() = runTest {
        val sampleBytes = createSampleGeoIpBytes()
        val gzipped = gzip(sampleBytes)

        val (mocked, _) = client { HttpStatusCode.OK to "OK".toByteArray() }
        val manager = GeoIpManager(context, mocked)
        val result = manager.importFromStream(gzipped.inputStream())

        assertTrue(result.isSuccess)
        assertEquals(SAMPLE_RECORDS, result.getOrNull())

        val info = manager.getDatabaseInfo()
        assertTrue(info.isAvailable)
        assertEquals(SAMPLE_RECORDS, info.recordCount)
    }

    private companion object {
        const val SAMPLE_RECORDS = GeoIpDatabaseValidator.MIN_REMOTE_RECORDS + 5_000
    }
}
