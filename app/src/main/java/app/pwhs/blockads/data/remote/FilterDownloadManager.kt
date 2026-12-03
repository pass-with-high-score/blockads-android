package app.pwhs.blockads.data.remote

import android.content.Context
import app.pwhs.blockads.data.entities.FilterList
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream

data class DownloadedFilterPaths(
    val bloomPath: String?,
    val triePath: String?,
    val cssPath: String?,
    val scriptletPath: String?,
    val modulesPath: String? = null,
    val ipsPath: String? = null
)

class FilterDownloadManager(
    private val context: Context,
    private val client: HttpClient
) {
    private val filterDir = File(context.filesDir, "remote_filters").apply { 
        if (!exists()) mkdirs() 
    }

    /**
     * Downloads the required filter files (.bloom, .trie, and optional .css / .scriptlets).
     * Automatically handles .zip archives if downloadUrl is provided.
     */
    suspend fun downloadFilterList(
        filter: FilterList,
        forceUpdate: Boolean = false
    ): Result<DownloadedFilterPaths> = withContext(Dispatchers.IO) {
        try {
            val bloomFile = File(filterDir, "${filter.id}.bloom")
            val trieFile = File(filterDir, "${filter.id}.trie")
            val cssFile = File(filterDir, "${filter.id}.css")
            val scriptletFile = File(filterDir, "${filter.id}.scriptlets")
            val modulesFile = File(filterDir, "${filter.id}.modules.json")
            val ipsFile = File(filterDir, "${filter.id}.ips")
            val infoFile = File(filterDir, "${filter.id}.info.json")

            if (!forceUpdate && bloomFile.exists() && bloomFile.length() > 0 && trieFile.exists() && trieFile.length() > 0) {
                Timber.d("Filter ${filter.id} already cached locally")
                return@withContext Result.success(
                    DownloadedFilterPaths(
                        bloomPath = bloomFile.absolutePath,
                        triePath = trieFile.absolutePath,
                        cssPath = cssFile.takeIf { it.exists() && it.length() > 0 }?.absolutePath,
                        scriptletPath = scriptletFile.takeIf { it.exists() && it.length() > 0 }?.absolutePath,
                        modulesPath = modulesFile.takeIf { it.exists() && it.length() > 0 }?.absolutePath,
                        ipsPath = ipsFile.takeIf { it.exists() && it.length() > 0 }?.absolutePath
                    )
                )
            }

            val zipUrl = when {
                filter.url.contains(".zip") -> filter.url
                filter.bloomUrl.contains(".bloom") -> filter.bloomUrl.replace(".bloom", ".zip")
                filter.trieUrl.contains(".trie") -> filter.trieUrl.replace(".trie", ".zip")
                else -> ""
            }

            if (zipUrl.isNotEmpty()) {
                val zipSuccess = downloadAndExtractZip(zipUrl, bloomFile, trieFile, cssFile, scriptletFile, modulesFile, ipsFile, infoFile)
                if (zipSuccess && bloomFile.exists() && trieFile.exists()) {
                    return@withContext Result.success(
                        DownloadedFilterPaths(
                            bloomPath = bloomFile.absolutePath,
                            triePath = trieFile.absolutePath,
                            cssPath = cssFile.takeIf { it.exists() && it.length() > 0 }?.absolutePath,
                            scriptletPath = scriptletFile.takeIf { it.exists() && it.length() > 0 }?.absolutePath,
                            modulesPath = modulesFile.takeIf { it.exists() && it.length() > 0 }?.absolutePath,
                            ipsPath = ipsFile.takeIf { it.exists() && it.length() > 0 }?.absolutePath
                        )
                    )
                }
            }

            val bloomPath = if (filter.bloomUrl.isNotEmpty()) downloadFile(filter.bloomUrl, bloomFile, forceUpdate) else null
            val triePath = if (filter.trieUrl.isNotEmpty()) downloadFile(filter.trieUrl, trieFile, forceUpdate) else null

            var cssPath: String? = null
            if (filter.cssUrl.isNotEmpty()) {
                cssPath = downloadFile(filter.cssUrl, cssFile, forceUpdate)
            }

            var scriptletPath: String? = null
            if (filter.scriptletsUrl.isNotEmpty()) {
                scriptletPath = downloadFile(filter.scriptletsUrl, scriptletFile, forceUpdate)
            }

            if (bloomPath != null && triePath != null) {
                Result.success(
                    DownloadedFilterPaths(
                        bloomPath = bloomPath,
                        triePath = triePath,
                        cssPath = cssPath,
                        scriptletPath = scriptletPath,
                        modulesPath = modulesFile.takeIf { it.exists() && it.length() > 0 }?.absolutePath,
                        ipsPath = ipsFile.takeIf { it.exists() && it.length() > 0 }?.absolutePath
                    )
                )
            } else {
                Result.failure(Exception("Failed to download core filter files (.bloom or .trie) for ${filter.id}"))
            }
        } catch (e: Exception) {
            Timber.e(e, "Error downloading filter list ${filter.id}")
            Result.failure(e)
        }
    }

    private suspend fun downloadAndExtractZip(
        url: String,
        bloomFile: File,
        trieFile: File,
        cssFile: File,
        scriptletFile: File,
        modulesFile: File,
        ipsFile: File,
        infoFile: File
    ): Boolean = withContext(Dispatchers.IO) {
        val tempZip = File(filterDir, "temp_${System.currentTimeMillis()}.zip")
        try {
            Timber.d("Downloading filter zip from $url")
            val response = client.get(url)
            if (response.status.value !in 200..299) {
                Timber.e("HTTP ${response.status.value} downloading zip $url")
                return@withContext false
            }

            val channel = response.bodyAsChannel()
            var zipDownloaded = 0L
            FileOutputStream(tempZip).use { output ->
                val buffer = ByteArray(16 * 1024)
                var bytesRead: Int
                while (channel.readAvailable(buffer).also { bytesRead = it } >= 0) {
                    if (bytesRead > 0) {
                        zipDownloaded += bytesRead
                        if (zipDownloaded > MAX_ZIP_DOWNLOAD_BYTES) {
                            throw IllegalStateException("Aborting ZIP download: exceeded max size limit ($MAX_ZIP_DOWNLOAD_BYTES bytes)")
                        }
                        output.write(buffer, 0, bytesRead)
                    }
                }
            }

            val stagedPairs = mutableListOf<Pair<File, File>>()
            try {
                java.util.zip.ZipFile(tempZip).use { zip ->
                    val entries = zip.entries()
                    var totalExtracted = 0L
                    val buf = ByteArray(16 * 1024)
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.isDirectory) continue
                        val targetFile = when {
                            entry.name.endsWith(".bloom") -> bloomFile
                            entry.name.endsWith(".trie") -> trieFile
                            entry.name.endsWith(".css") -> cssFile
                            entry.name.endsWith(".scriptlets") -> scriptletFile
                            entry.name.endsWith(".modules.json") -> modulesFile
                            entry.name.endsWith(".ips") -> ipsFile
                            entry.name == "info.json" || entry.name.endsWith("/info.json") -> infoFile
                            else -> null
                        }
                        targetFile?.let { out ->
                            val tempOut = File(filterDir, "${out.name}.part")
                            stagedPairs.add(tempOut to out)
                            zip.getInputStream(entry).use { input ->
                                FileOutputStream(tempOut).use { output ->
                                    var read: Int
                                    while (input.read(buf).also { read = it } >= 0) {
                                        if (read > 0) {
                                            totalExtracted += read
                                            if (totalExtracted > MAX_ZIP_EXTRACTED_BYTES) {
                                                throw IllegalStateException(
                                                    "Aborting ZIP extraction: exceeded max uncompressed size ($MAX_ZIP_EXTRACTED_BYTES bytes)"
                                                )
                                            }
                                            output.write(buf, 0, read)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                // Commit staged files atomically only after the whole archive validates cleanly.
                for ((tempOut, targetOut) in stagedPairs) {
                    if (targetOut.exists()) targetOut.delete()
                    if (!tempOut.renameTo(targetOut)) {
                        tempOut.copyTo(targetOut, overwrite = true)
                        tempOut.delete()
                    }
                }
            } catch (e: Exception) {
                stagedPairs.forEach { (tempOut, _) -> tempOut.delete() }
                throw e
            }
            Timber.d("Successfully extracted zip for filter")
            true
        } catch (e: Exception) {
            Timber.e(e, "Failed to download and extract filter zip: $url")
            false
        } finally {
            tempZip.delete()
        }
    }

    /**
     * Downloads a single file from the given URL and saves it to [destFile].
     * Uses a temporary file during download to prevent partial corruption.
     */
    private suspend fun downloadFile(url: String, destFile: File, forceUpdate: Boolean): String? {
        // Custom filters use "local://" sentinel URLs — files are already on disk
        if (url.startsWith("local://")) {
            return if (destFile.exists() && destFile.length() > 0) destFile.absolutePath else null
        }

        if (!forceUpdate && destFile.exists() && destFile.length() > 0) {
            Timber.d("File already exists: ${destFile.name}")
            return destFile.absolutePath
        }

        return try {
            Timber.d("Downloading from $url to ${destFile.name}")
            val response = client.get(url)
            if (response.status.value !in 200..299) {
                Timber.e("HTTP ${response.status.value} downloading $url")
                return null
            }
            val channel = response.bodyAsChannel()

            val tempFile = File(destFile.parent, "${destFile.name}.tmp")
            withContext(Dispatchers.IO) {
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(8 * 1024)
                    var bytesRead: Int
                    while (channel.readAvailable(buffer).also { bytesRead = it } >= 0) {
                        if (bytesRead > 0) {
                            output.write(buffer, 0, bytesRead)
                        }
                    }
                }
            }

            if (tempFile.renameTo(destFile)) {
                Timber.d("Successfully downloaded to ${destFile.absolutePath}")
                destFile.absolutePath
            } else {
                Timber.e("Failed to rename temp file to ${destFile.name}")
                tempFile.delete()
                null
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to download $url")
            null
        }
    }

    companion object {
        // Hard upper bounds protect device storage against malformed or malicious filter archives.
        private const val MAX_ZIP_DOWNLOAD_BYTES = 100L * 1024L * 1024L
        private const val MAX_ZIP_EXTRACTED_BYTES = 250L * 1024L * 1024L

        /**
         * Streams normalized AdBlock cosmetic lines from [file] directly to [writer]
         * without buffering the whole file in heap memory.
         */
        fun writeInjectableCss(file: File, writer: java.io.Writer): Int {
            if (!file.exists() || file.length() == 0L) {
                return 0
            }

            var linesWritten = 0
            try {
                file.forEachLine { line ->
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith("!") ||
                        (trimmed.startsWith("#") &&
                            !trimmed.startsWith("##") &&
                            !trimmed.startsWith("#@#") &&
                            !trimmed.startsWith("#$#") &&
                            !trimmed.startsWith("#?#"))
                    ) {
                        return@forEachLine
                    }
                    if (trimmed.contains("##+js") || trimmed.contains("#@#+js") || trimmed.contains("##^")) {
                        return@forEachLine
                    }
                    when {
                        trimmed.contains("##") || trimmed.contains("#@#") ||
                            trimmed.contains("#$#") || trimmed.contains("#?#") -> writer.write(trimmed)
                        trimmed.contains("{") -> writer.write(trimmed)
                        else -> {
                            writer.write("##")
                            writer.write(trimmed)
                        }
                    }
                    writer.write("\n")
                    linesWritten++
                }
            } catch (e: Exception) {
                Timber.e(e, "Error reading CSS file ${file.absolutePath}")
                return 0
            }
            return linesWritten
        }
    }

    /**
     * Reads a downloaded CSS file containing cosmetic rules (`##selector`, `domain##selector`,
     * or bare selectors) and returns normalized AdBlock cosmetic lines for the Go CosmeticStore.
     */
    fun getInjectableCss(file: File): String {
        if (!file.exists() || file.length() == 0L) {
            return ""
        }
        val writer = java.io.StringWriter()
        writeInjectableCss(file, writer)
        return writer.toString()
    }
}
