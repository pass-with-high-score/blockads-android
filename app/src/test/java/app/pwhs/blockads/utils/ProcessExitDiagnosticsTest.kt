package app.pwhs.blockads.utils

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessExitDiagnosticsTest {

    @Test
    fun `mapExitReason maps standard and OEM reasons`() {
        assertEquals("LOW_MEMORY (LMK)", ProcessExitDiagnostics.mapExitReason(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertEquals("CRASH (Java/Kotlin)", ProcessExitDiagnostics.mapExitReason(ApplicationExitInfo.REASON_CRASH))
        assertEquals("CRASH_NATIVE (Go/JNI)", ProcessExitDiagnostics.mapExitReason(ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertEquals("ANR", ProcessExitDiagnostics.mapExitReason(ApplicationExitInfo.REASON_ANR))
        assertEquals("EXCESSIVE_RESOURCE_USAGE", ProcessExitDiagnostics.mapExitReason(ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE))
        assertEquals("OTHER (OS/OEM kill)", ProcessExitDiagnostics.mapExitReason(ApplicationExitInfo.REASON_OTHER))
        assertEquals("USER_REQUESTED", ProcessExitDiagnostics.mapExitReason(ApplicationExitInfo.REASON_USER_REQUESTED))
        assertEquals("FREEZER", ProcessExitDiagnostics.mapExitReason(14))
        assertEquals("CODE(999)", ProcessExitDiagnostics.mapExitReason(999))
    }

    @Test
    fun `mapImportance maps process importance values`() {
        assertEquals("FOREGROUND", ProcessExitDiagnostics.mapImportance(ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND))
        assertEquals("FOREGROUND_SERVICE", ProcessExitDiagnostics.mapImportance(ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE))
        assertEquals("CACHED", ProcessExitDiagnostics.mapImportance(ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED))
        assertEquals("GONE", ProcessExitDiagnostics.mapImportance(ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE))
        assertEquals("IMP(123)", ProcessExitDiagnostics.mapImportance(123))
    }

    @Test
    fun `formatDuration formats seconds, minutes, hours, and days`() {
        assertEquals("0s", ProcessExitDiagnostics.formatDuration(-500L))
        assertEquals("0s", ProcessExitDiagnostics.formatDuration(0L))
        assertEquals("45s", ProcessExitDiagnostics.formatDuration(45_000L))
        assertEquals("3m 05s", ProcessExitDiagnostics.formatDuration(185_000L))
        assertEquals("2h 04m 09s", ProcessExitDiagnostics.formatDuration(7_449_000L))
        assertEquals("1d 02h 03m", ProcessExitDiagnostics.formatDuration(93_780_000L))
    }

    @Test
    fun `formatExitEntry formats memory, reason, and optional trace snippet`() {
        val withoutTrace = ProcessExitDiagnostics.formatExitEntry(
            timestampMs = 1_700_000_000_000L,
            pid = 12345,
            reason = ApplicationExitInfo.REASON_LOW_MEMORY,
            status = 9,
            importance = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE,
            pssKb = 40 * 1024L,
            rssKb = 95 * 1024L,
            description = "excessive memory",
        )
        assertTrue(withoutTrace.contains("PID=12345"))
        assertTrue(withoutTrace.contains("reason=LOW_MEMORY (LMK)"))
        assertTrue(withoutTrace.contains("importance=FOREGROUND_SERVICE"))
        assertTrue(withoutTrace.contains("PSS=40MB"))
        assertTrue(withoutTrace.contains("RSS=95MB"))
        assertTrue(withoutTrace.contains("desc=excessive memory"))
        assertFalse(withoutTrace.contains("trace:"))

        val withTrace = ProcessExitDiagnostics.formatExitEntry(
            timestampMs = 1_700_000_000_000L,
            pid = 54321,
            reason = ApplicationExitInfo.REASON_CRASH_NATIVE,
            status = 11,
            importance = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE,
            pssKb = 50 * 1024L,
            rssKb = 100 * 1024L,
            description = null,
            traceSnippet = "signal 11 (SIGSEGV)\nbacktrace:\n#00 pc 001234 libgojni.so",
        )
        assertTrue(withTrace.contains("desc=none"))
        assertTrue(withTrace.contains("trace: signal 11 (SIGSEGV)"))
        assertTrue(withTrace.contains("trace: #00 pc 001234 libgojni.so"))
    }

    @Test
    fun `readTraceSnippet extracts main thread stack past CriticalEventLog for ANR`() {
        val sampleAnr = """
            Subject: Input dispatching timed out (MainActivity is not responding)
            RssHwmKb: 609532
            RssKb: 512548
            --- CriticalEventLog ---
            capacity: 20
            events <
              timestamp_ms: 1796565965500
              anr <
                pid: 7029
              >
            >
            ----- pid 7029 at 2026-12-06 21:40:14 -----
            Cmd line: app.pwhs.blockads
            DALVIK THREADS (42):
            "main" prio=5 tid=1 Blocked
              | group="main" sCount=1 ucsCount=0 flags=1 obj=0x73c9c900 self=0xb400007a
              at app.pwhs.blockads.MainActivity.onCreate(MainActivity.kt:42)
              - waiting to lock <0x0a1b2c3d> held by thread 12
              at android.app.ActivityThread.main(ActivityThread.java:8100)

            "Binder:7029_1" prio=5 tid=2 Native
              at android.os.BinderProxy.transactNative(Native method)
        """.trimIndent()

        val snippet = ProcessExitDiagnostics.readTraceSnippet(sampleAnr.byteInputStream(), isAnr = true)
        assertTrue(snippet != null)
        assertTrue(snippet!!.contains("Subject: Input dispatching timed out"))
        assertTrue(snippet.contains("RssHwmKb: 609532"))
        assertTrue(snippet.contains("\"main\" prio=5 tid=1 Blocked"))
        assertTrue(snippet.contains("MainActivity.onCreate(MainActivity.kt:42)"))
        assertFalse(snippet.contains("Binder:7029_1"))
    }
}
