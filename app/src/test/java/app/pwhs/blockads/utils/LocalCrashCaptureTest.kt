package app.pwhs.blockads.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalCrashCaptureTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `scrubText redacts ipv4, ipv6, and user data paths`() {
        val raw = "Failed connecting 192.168.1.42 and 2001:0db8:85a3::8a2e:0370:7334 at /data/user/0/app.pwhs.blockads/files/x"
        val scrubbed = LocalCrashCapture.scrubText(raw)
        assertFalse(scrubbed.contains("192.168.1.42"))
        assertFalse(scrubbed.contains("2001:0db8"))
        assertFalse(scrubbed.contains("/data/user/0/"))
        assertTrue(scrubbed.contains("<ip>"))
        assertTrue(scrubbed.contains("<ipv6>"))
        assertTrue(scrubbed.contains("/data/user/<redacted>/"))
    }

    @Test
    fun `scrubText preserves timestamps and C++ qualifiers while redacting ipv6 variants`() {
        val preserved = listOf(
            "2026-12-20 20:54:31.897 +0800",
            "12-20 08:15:09.447",
            "LayerState::merge",
            "Foo::1",
        )
        preserved.forEach { sample ->
            assertEquals("Expected preserved: $sample", sample, LocalCrashCapture.scrubText(sample))
        }

        val ipv6Samples = listOf(
            "2001:0db8:85a3:0000:0000:8a2e:0370:7334",
            "2001:0db8:85a3::8a2e:0370:7334",
            "2606:4700:3030::6815:1001",
            "fe80::1",
            "::1",
            "2001:db8::",
        )
        ipv6Samples.forEach { addr ->
            assertEquals(
                "Expected redacted: $addr",
                "addr=<ipv6> end",
                LocalCrashCapture.scrubText("addr=$addr end"),
            )
        }
    }

    @Test
    fun `truncateStackTrace caps line count and character length`() {
        val manyLines = (1..80).joinToString("\n") { "at com.example.Class.method$it(File.kt:$it)" }
        val truncatedLines = LocalCrashCapture.truncateStackTrace(manyLines)
        assertEquals(40, truncatedLines.lineSequence().count())

        val hugeLine = "x".repeat(6000)
        val truncatedChars = LocalCrashCapture.truncateStackTrace(hugeLine)
        assertTrue(truncatedChars.endsWith("…(truncated)"))
        assertTrue(truncatedChars.length < 4100)
    }

    @Test
    fun `write and read pending report round trips and handles corruption`() {
        val file = File(tempFolder.root, "pending_crash_report.json")
        val report = PendingCrashReport(
            timestampMs = 123456L,
            appVersion = "7.0.0",
            versionCode = 76,
            flavor = "github",
            androidSdk = 34,
            deviceModel = "Samsung SM-N986N",
            threadName = "main",
            exceptionClass = "java.lang.IllegalStateException",
            exceptionMessage = "Boom <ip>",
            stackTrace = "at app.pwhs.Test.run(Test.kt:10)",
        )
        LocalCrashCapture.writeReportToFile(file, report)
        val loaded = LocalCrashCapture.readPendingFromFile(file)
        assertEquals(report, loaded)

        val preview = LocalCrashCapture.formatPreview(report)
        assertTrue(preview.contains("7.0.0 (76)"))
        assertTrue(preview.contains("IllegalStateException"))

        val sample = LocalCrashCapture.samplePreview("7.0.0", "github")
        assertNotNull(sample)
        assertTrue(sample.contains("neverIncluded"))

        file.writeText("{corrupt-json")
        assertNull(LocalCrashCapture.readPendingFromFile(file))
        assertFalse(file.exists())
    }
}
