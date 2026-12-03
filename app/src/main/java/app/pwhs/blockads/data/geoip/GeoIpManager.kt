package app.pwhs.blockads.data.geoip

import android.content.Context
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.util.zip.GZIPInputStream

data class GeoIpDatabaseInfo(
    val isAvailable: Boolean,
    val recordCount: Int,
    val fileSizeBytes: Long,
    val lastModified: Long
)

/**
 * Manages downloading, caching, custom importing, and auto-updating the binary GeoIP IPv4 database.
 *
 * Keeps the database off the initial APK footprint (benefiting F-Droid and Play Store size)
 * while ensuring offline, on-device lookup after download.
 *
 * Remote updates walk an ordered source chain (see [GeoIpSources]) instead of trusting one host:
 * every candidate is checksum-verified where the provider publishes one, structurally validated,
 * and only then swapped in, so a failed refresh leaves the working database untouched.
 */
class GeoIpManager(
    private val context: Context,
    private val client: HttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {

    companion object {
        const val GEOIP_FILE_NAME = "geoip_ipv4.bin"
        private const val GEOIP_TMP_NAME = "geoip_ipv4.bin.tmp"
        private const val GEOIP_SOURCE_MARKER = "geoip_ipv4.source"

        private const val UPDATE_THRESHOLD_MS = 7L * 24 * 60 * 60 * 1000 // 7 days
    }

    private val fetcher = GeoIpFetcher(client)

    private val _updateEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val updateEvents: SharedFlow<Unit> = _updateEvents.asSharedFlow()

    fun getDatabaseFile(): File = File(context.filesDir, GEOIP_FILE_NAME)

    /** Id of the source that produced the installed database, for licence attribution. */
    fun getActiveSourceId(): String? {
        val marker = File(context.filesDir, GEOIP_SOURCE_MARKER)
        if (!marker.exists()) return null
        return runCatching { marker.readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    fun isDatabaseAvailable(): Boolean {
        val file = getDatabaseFile()
        return file.exists() && file.length() > 0
    }

    fun getDatabaseInfo(): GeoIpDatabaseInfo {
        val file = getDatabaseFile()
        val available = file.exists() && file.length() > 0
        val size = if (available) file.length() else 0L
        return GeoIpDatabaseInfo(
            isAvailable = available,
            recordCount = (size / GeoIpDatabaseValidator.RECORD_SIZE).toInt(),
            fileSizeBytes = size,
            lastModified = if (available) file.lastModified() else 0L
        )
    }

    /**
     * @param includeCsvSources also try the large provider CSV feeds, which are converted on device.
     * Only user-facing updates and the first run enable this; the weekly worker sticks to the
     * small prebuilt asset so it never pulls tens of megabytes on a metered connection.
     */
    suspend fun checkAndUpdate(
        customUrl: String? = null,
        force: Boolean = false,
        includeCsvSources: Boolean = true
    ): Result<Boolean> = withContext(ioDispatcher) {
        val targetFile = getDatabaseFile()
        val isAvailable = targetFile.exists() && targetFile.length() > 0
        val url = customUrl?.trim()?.takeIf { it.isNotEmpty() }

        if (!force && isAvailable && url == null) {
            val age = System.currentTimeMillis() - targetFile.lastModified()
            if (age < UPDATE_THRESHOLD_MS) {
                Timber.d("GeoIP database is fresh (age: ${age / 1000 / 60 / 60}h), skipping download")
                return@withContext Result.success(false)
            }
        }

        val sources = if (url != null) {
            listOf(GeoIpSources.custom(url))
        } else {
            GeoIpSources.defaultChain(includeCsvSources)
        }
        Timber.i("Starting GeoIP download over ${sources.size} source(s) (force=$force, csv=$includeCsvSources)")

        val tmpFile = File(context.filesDir, GEOIP_TMP_NAME)
        val failures = mutableListOf<String>()

        for (source in sources) {
            tmpFile.delete()
            var failure = fetcher.fetch(source, tmpFile)
            if (failure == null) {
                failure = GeoIpDatabaseValidator.validate(tmpFile, GeoIpDatabaseValidator.MIN_REMOTE_RECORDS)
            }
            if (failure == null) {
                if (!installDatabase(tmpFile, targetFile)) {
                    tmpFile.delete()
                    return@withContext Result.failure(
                        IllegalStateException("Failed to store the downloaded GeoIP database")
                    )
                }
                rememberSource(source.id)
                Timber.i("GeoIP database updated from ${source.id}: ${targetFile.length()} bytes")
                GeoIpLookup.reload(context)
                _updateEvents.tryEmit(Unit)
                return@withContext Result.success(true)
            }
            Timber.w("GeoIP source ${source.id} rejected: $failure")
            failures += "${source.id}: $failure"
        }

        tmpFile.delete()
        val reason = failures.joinToString("; ")
        if (isAvailable) {
            Timber.w("GeoIP refresh failed, keeping the existing database ($reason)")
            Result.failure(IllegalStateException("GeoIP refresh failed; keeping the existing database ($reason)"))
        } else {
            Timber.w("GeoIP download failed ($reason)")
            Result.failure(IllegalStateException("Failed to download GeoIP database ($reason)"))
        }
    }

    /**
     * Import custom GeoIP database from an InputStream (supports raw .bin or .bin.gz).
     */
    suspend fun importFromStream(inputStream: java.io.InputStream): Result<Int> = withContext(ioDispatcher) {
        try {
            val bytes = inputStream.readBytes()
            if (bytes.size < GeoIpDatabaseValidator.RECORD_SIZE) {
                return@withContext Result.failure(
                    IllegalArgumentException("File is too small to be a GeoIP database")
                )
            }

            // Detect gzip compression by magic bytes (0x1F, 0x8B)
            val rawBytes = if (bytes.size >= 2 && bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()) {
                GZIPInputStream(bytes.inputStream()).use { it.readBytes() }
            } else {
                bytes
            }

            val invalid = GeoIpDatabaseValidator.validate(rawBytes, GeoIpDatabaseValidator.MIN_IMPORT_RECORDS)
            if (invalid != null) {
                return@withContext Result.failure(IllegalArgumentException(invalid))
            }

            val tmpFile = File(context.filesDir, GEOIP_TMP_NAME)
            tmpFile.delete()
            tmpFile.writeBytes(rawBytes)
            if (!installDatabase(tmpFile, getDatabaseFile())) {
                return@withContext Result.failure(
                    IllegalStateException("Failed to store the imported GeoIP database")
                )
            }

            val count = rawBytes.size / GeoIpDatabaseValidator.RECORD_SIZE
            rememberSource("custom-url")
            GeoIpLookup.reload(context)
            _updateEvents.tryEmit(Unit)
            Timber.i("Successfully imported custom GeoIP database: $count records")
            Result.success(count)
        } catch (e: Exception) {
            Timber.e(e, "Failed to import custom GeoIP database")
            Result.failure(e)
        }
    }

    fun deleteDatabase(): Boolean {
        val file = getDatabaseFile()
        return if (file.exists()) {
            val deleted = file.delete()
            File(context.filesDir, GEOIP_SOURCE_MARKER).delete()
            GeoIpLookup.reload(context)
            _updateEvents.tryEmit(Unit)
            deleted
        } else false
    }

    private fun rememberSource(sourceId: String) {
        runCatching { File(context.filesDir, GEOIP_SOURCE_MARKER).writeText(sourceId) }
            .onFailure { Timber.w(it, "Failed to record GeoIP source") }
    }

    private fun installDatabase(tmpFile: File, targetFile: File): Boolean {
        if (targetFile.exists() && !targetFile.delete()) return false
        if (tmpFile.renameTo(targetFile)) return true
        return runCatching {
            tmpFile.copyTo(targetFile, overwrite = true)
            tmpFile.delete()
            true
        }.getOrDefault(false)
    }
}
