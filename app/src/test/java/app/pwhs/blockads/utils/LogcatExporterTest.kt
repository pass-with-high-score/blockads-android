package app.pwhs.blockads.utils

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class LogcatExporterTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val logDir = FileLoggingTree.logDir(context)
    private val legacyLogDir = FileLoggingTree.legacyLogDir(context)

    @Before
    fun setUp() {
        logDir.deleteRecursively()
        legacyLogDir.deleteRecursively()
        logDir.mkdirs()
    }

    @Test
    fun `collectDeviceInfo includes application, device, power, and vpn details`() {
        val info = LogcatExporter.collectDeviceInfo(context)

        assertTrue(info.contains("BLOCKADS DIAGNOSTIC & LOGCAT REPORT"))
        assertTrue(info.contains("--- [1] APPLICATION INFO ---"))
        assertTrue(info.contains("App Name:         BlockAds"))
        assertTrue(info.contains("Package:          ${context.packageName}"))
        assertTrue(info.contains("Process Uptime:"))
        assertTrue(info.contains("Local File Logs:"))
        assertTrue(info.contains("--- [2] DEVICE & OS ---"))
        assertTrue(info.contains("Android Version:"))
        assertTrue(info.contains("--- [3] SYSTEM RESOURCES ---"))
        assertTrue(info.contains("RAM Available:"))
        assertTrue(info.contains("JVM Heap:"))
        assertTrue(info.contains("Battery Opt:"))
        assertTrue(info.contains("Background Restr.:"))
        assertTrue(info.contains("--- [4] NETWORK & PROTECTION STATUS ---"))
        assertTrue(info.contains("VPN Permission:"))
        assertTrue(info.contains("VPN Service State:"))
        assertTrue(info.contains("Root Proxy State:"))
        assertTrue(info.contains("Root TPROXY:"))
    }

    @Test
    fun `readAppFileLogs handles missing and existing log files`() {
        val missingText = LogcatExporter.readAppFileLogs(context)
        assertTrue(missingText.contains("(No app event logs recorded yet)"))

        val logFile = File(logDir, FileLoggingTree.LOG_FILE_NAME)
        logFile.writeText("2026-10-06 10:00:00 I/[Engine] VPN started successfully\n")

        val existingText = LogcatExporter.readAppFileLogs(context)
        assertTrue(existingText.contains("VPN started successfully"))
    }

    @Test
    fun `readAppFileLogs merges tail of rotated old log when current log is short`() {
        val oldFile = File(logDir, FileLoggingTree.OLD_LOG_FILE_NAME)
        val currentFile = File(logDir, FileLoggingTree.LOG_FILE_NAME)
        oldFile.writeText(
            "old line 1\nold line 2\nold line 3\n"
        )
        currentFile.writeText("current line 1\ncurrent line 2\n")

        val logs = LogcatExporter.readAppFileLogs(context, maxLines = 4)
        assertTrue(logs.contains("old line 2"))
        assertTrue(logs.contains("old line 3"))
        assertTrue(logs.contains("--- [rotated to new log file] ---"))
        assertTrue(logs.contains("current line 1"))
        assertTrue(logs.contains("current line 2"))
        assertFalse(logs.contains("old line 1"))
    }

    @Test
    fun `readAppFileLogs falls back to legacy cacheDir logs when filesDir is empty`() {
        logDir.deleteRecursively()
        legacyLogDir.mkdirs()
        File(legacyLogDir, FileLoggingTree.LOG_FILE_NAME)
            .writeText("2026-10-06 09:00:00 I/[Legacy] legacy event\n")

        val logs = LogcatExporter.readAppFileLogs(context)
        assertTrue(logs.contains("legacy event"))
    }

    @Test
    fun `filterLogcatLines strips GPU and UI spam while preserving critical crash and tunnel lines`() {
        val raw = sequenceOf(
            "11-29 21:21:05.638 21837 21870 E gralloc4: Empty SMPTE 2094-40 data",
            "11-29 21:21:10.654 21837 21837 I ScrollIdentify: on fling",
            "11-29 21:21:11.611 21837 21864 I libPerfCtl: fbcNotifySbeRescue ret=-1",
            "11-29 21:21:08.374 21837 21870 W RenderInspector: DequeueBuffer time out",
            "11-29 21:21:09.000 21837 21870 E gralloc4: fatal panic in tunnel",
            "11-29 21:21:12.000 21837 21837 I TunnelEngine: WireGuard handshake complete",
            "11-29 21:21:13.000 21837 21837 F libc    : Fatal signal 11 (SIGSEGV)",
            "11-29 21:21:14.000 21837 21837 E AndroidRuntime: java.lang.IllegalStateException",
        )

        val result = LogcatExporter.filterLogcatLines(raw)

        assertEquals(4, result.filteredCount)
        assertEquals(4, result.lines.size)
        assertTrue(result.lines.any { it.contains("fatal panic in tunnel") })
        assertTrue(result.lines.any { it.contains("WireGuard handshake complete") })
        assertTrue(result.lines.any { it.contains("SIGSEGV") })
        assertTrue(result.lines.any { it.contains("AndroidRuntime") })
        assertFalse(result.lines.any { it.contains("Empty SMPTE 2094-40") })
        assertFalse(result.lines.any { it.contains("ScrollIdentify") })
    }

    @Test
    fun `extractErrorSummary surfaces warnings errors and lifecycle events without debug noise`() {
        val appLogs = """
            2026-11-29 21:20:58.489 D/[NetworkMonitor] <main>: Network available: 188
            2026-11-29 21:20:58.500 I/[BlockAdsApplication] <main>: === Process started: BlockAds v7.2.2 (71), pid=21837 ===
            2026-11-29 21:21:01.000 W/[AdBlockVpnService] <main>: VPN service onDestroy called (state=RUNNING)
            2026-11-29 21:21:02.000 E/[VpnSessionController] <worker>: Failed to establish VPN
        """.trimIndent()
        val logcatLines = listOf(
            "11-29 21:21:03.000 21837 21837 D PacketFlow: normal packet",
            "11-29 21:21:04.000 21837 21837 E GoTunnel: panic: runtime error",
        )

        val summary = LogcatExporter.extractErrorSummary(appLogs, logcatLines)

        assertEquals(4, summary.size)
        assertTrue(summary.any { it.contains("Process started:") })
        assertTrue(summary.any { it.contains("onDestroy") })
        assertTrue(summary.any { it.contains("Failed to establish VPN") })
        assertTrue(summary.any { it.contains("panic: runtime error") })
        assertFalse(summary.any { it.contains("Network available") })
        assertFalse(summary.any { it.contains("normal packet") })
    }

    @Test
    fun `generateReport structures all sections and filters logcat lines`() {
        val mockLogcat = listOf(
            "10-06 10:00:00.000 1234 1234 E gralloc4: Empty SMPTE 2094-40 data",
            "10-06 10:00:01.123 1234 1234 I TunnelEngine: DNS proxy listening on 127.0.0.1:53",
            "10-06 10:00:02.456 1234 1234 D PacketFlow: Route table verified",
        )

        val report = LogcatExporter.generateReport(context) { mockLogcat }

        assertTrue(report.contains("--- [1] APPLICATION INFO ---"))
        assertTrue(report.contains("[5] PROCESS EXIT HISTORY"))
        assertTrue(report.contains("[6] QUICK TRIAGE"))
        assertTrue(report.contains("[7] APPLICATION FILE LOGS"))
        assertTrue(report.contains("[8] SYSTEM LOGCAT DUMP"))
        assertTrue(report.contains("Filtered 1 noisy system/GPU lines"))
        assertTrue(report.contains("DNS proxy listening on 127.0.0.1:53"))
        assertTrue(report.contains("PacketFlow: Route table verified"))
        assertFalse(report.contains("Empty SMPTE 2094-40"))
        assertTrue(report.contains("END OF DIAGNOSTIC REPORT"))
    }

    @Test
    fun `createReportFile writes timestamped file to cache logs directory`() {
        val report = "Diagnostic content here"
        val file = LogcatExporter.createReportFile(context, report)

        assertNotNull(file)
        assertTrue(file.exists())
        assertTrue(file.name.startsWith("blockads_logcat_"))
        assertTrue(file.name.endsWith(".txt"))
        assertEquals("Diagnostic content here", file.readText())
    }
}
