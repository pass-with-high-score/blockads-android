package app.pwhs.blockads.data.geoip

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.ktor.utils.io.jvm.javaio.toInputStream
import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/**
 * Downloads one [GeoIpSource] into a temp file, verifying its published SHA-256 and converting it
 * to the app's record format. Returns null on success or a short reason to move on to the next
 * source. The caller still validates the result structurally before installing it.
 */
internal class GeoIpFetcher(private val client: HttpClient) {

    suspend fun fetch(source: GeoIpSource, target: File): String? {
        val scratch = File(target.parentFile, "${target.name}.src")
        return try {
            download(source.url, scratch)?.let { return it }
            verifyChecksum(source, scratch)?.let { return it }
            when (source.format) {
                GeoIpFormat.BIN_GZIP -> decompress(scratch, target)
                GeoIpFormat.BIN_RAW -> scratch.copyTo(target, overwrite = true)
                GeoIpFormat.CSV -> FileInputStream(scratch).use { input ->
                    FileOutputStream(target).use { output -> GeoIpCsvConverter.convert(input, output) }
                }
            }
            null
        } catch (error: Exception) {
            Timber.w(error, "GeoIP source ${source.id} failed")
            error.message ?: error.javaClass.simpleName
        } finally {
            scratch.delete()
        }
    }

    private suspend fun download(url: String, target: File): String? {
        val response = client.get(url)
        if (!response.status.isSuccess()) return "HTTP ${response.status.value}"
        response.bodyAsChannel().toInputStream().use { input ->
            FileOutputStream(target).use { output -> input.copyTo(output) }
        }
        return if (target.length() == 0L) "empty response body" else null
    }

    private suspend fun verifyChecksum(source: GeoIpSource, file: File): String? {
        val checksumUrl = source.checksumUrl ?: return null
        val document = runCatching {
            client.get(checksumUrl).let { response ->
                if (response.status.isSuccess()) response.bodyAsText() else null
            }
        }.getOrNull()

        val expected = document?.trim()?.split(WHITESPACE)?.firstOrNull()?.lowercase()
        if (expected == null || !expected.isSha256()) {
            // Assets published before checksum support exist for older releases; structure checks still run.
            Timber.w("No usable checksum for ${source.id}, relying on structural validation")
            return null
        }
        val actual = sha256(file)
        if (actual == expected) return null
        return "checksum mismatch (expected ${expected.take(12)}, got ${actual.take(12)})"
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val chunk = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(chunk)
                if (read <= 0) break
                digest.update(chunk, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun decompress(source: File, target: File) {
        GZIPInputStream(FileInputStream(source)).use { input ->
            FileOutputStream(target).use { output -> input.copyTo(output) }
        }
    }

    private fun String.isSha256(): Boolean = length == 64 && all { it in '0'..'9' || it in 'a'..'f' }

    private companion object {
        val WHITESPACE = Regex("\\s+")
    }
}
