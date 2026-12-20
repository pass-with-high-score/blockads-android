package app.pwhs.blockads.utils

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

/**
 * Replaces files via sibling temp file + atomic rename so memory-mapped readers
 * (Go mmap tries and bloom filters) never see O_TRUNC or half-written contents.
 */
object FileAtomicReplace {

    fun atomicWriteStream(input: InputStream, dest: File) {
        val parent = dest.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmp = File(parent, "${dest.name}.tmp.${System.nanoTime()}")
        try {
            FileOutputStream(tmp).use { output ->
                input.copyTo(output)
                output.fd.sync()
            }
            moveIntoPlace(tmp, dest)
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
    }

    fun atomicCopy(source: File, dest: File) {
        val parent = dest.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmp = File(parent, "${dest.name}.tmp.${System.nanoTime()}")
        try {
            source.inputStream().use { input ->
                FileOutputStream(tmp).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            moveIntoPlace(tmp, dest)
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
    }

    private fun moveIntoPlace(tmp: File, dest: File) {
        if (tmp.renameTo(dest)) return
        tmp.copyTo(dest, overwrite = true)
        tmp.delete()
    }
}
