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

class GoCrashDumpManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `consumeDumpFile returns null for missing or empty files`() {
        val dir = tempFolder.newFolder("go-crash-empty")
        val crashFile = File(dir, GoCrashDumpManager.CRASH_FILE_NAME)
        val lastCrashFile = File(dir, GoCrashDumpManager.LAST_CRASH_FILE_NAME)

        assertNull(GoCrashDumpManager.consumeDumpFile(crashFile, lastCrashFile))
        assertFalse(lastCrashFile.exists())

        crashFile.writeText("")
        assertNull(GoCrashDumpManager.consumeDumpFile(crashFile, lastCrashFile))
        assertFalse(lastCrashFile.exists())
    }

    @Test
    fun `consumeDumpFile extracts headline, scrubs PII, archives, and deletes source`() {
        val dir = tempFolder.newFolder("go-crash-data")
        val crashFile = File(dir, GoCrashDumpManager.CRASH_FILE_NAME)
        val lastCrashFile = File(dir, GoCrashDumpManager.LAST_CRASH_FILE_NAME)

        crashFile.writeText(
            """
            fatal error: unexpected signal during runtime execution
            [signal SIGBUS: bus error code=0x2 addr=0x7f000000]
            goroutine 12 [running]:
            peer=192.168.1.55 v6=2606:4700:3030::6815:1001 file=/data/user/0/app.pwhs.blockads/files/1.trie
            """.trimIndent(),
        )

        val result = GoCrashDumpManager.consumeDumpFile(crashFile, lastCrashFile)
        assertNotNull(result)
        val (headline, scrubbed) = result!!

        assertEquals("fatal error: unexpected signal during runtime execution", headline)
        assertFalse(scrubbed.contains("192.168.1.55"))
        assertFalse(scrubbed.contains("2606:4700:3030::6815:1001"))
        assertFalse(scrubbed.contains("/data/user/0/"))
        assertTrue(scrubbed.contains("<ip>"))
        assertTrue(scrubbed.contains("<ipv6>"))
        assertTrue(scrubbed.contains("/data/user/<redacted>/"))

        assertFalse(crashFile.exists())
        assertTrue(lastCrashFile.isFile)
        assertEquals(scrubbed, lastCrashFile.readText())
    }
}
