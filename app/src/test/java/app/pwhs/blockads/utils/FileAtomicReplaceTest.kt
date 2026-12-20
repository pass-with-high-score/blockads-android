package app.pwhs.blockads.utils

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

class FileAtomicReplaceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `atomicWriteStream replaces existing file and leaves no temp files`() {
        val dir = tempFolder.newFolder("atomic-stream")
        val dest = File(dir, "filter.trie")
        dest.writeBytes(byteArrayOf(1, 2, 3, 4, 5))

        val replacement = byteArrayOf(9, 8, 7)
        FileAtomicReplace.atomicWriteStream(ByteArrayInputStream(replacement), dest)

        assertArrayEquals(replacement, dest.readBytes())
        assertEquals(listOf("filter.trie"), dir.list()?.toList())
    }

    @Test
    fun `atomicCopy replaces existing file and leaves no temp files`() {
        val dir = tempFolder.newFolder("atomic-copy")
        val source = File(dir, "source.bloom").apply { writeText("new-bloom-data") }
        val dest = File(dir, "dest.bloom").apply { writeText("old-longer-bloom-data-1234567890") }

        FileAtomicReplace.atomicCopy(source, dest)

        assertEquals("new-bloom-data", dest.readText())
        assertTrue(source.exists())
        val remaining = dir.list()?.sorted()
        assertEquals(listOf("dest.bloom", "source.bloom"), remaining)
    }
}
