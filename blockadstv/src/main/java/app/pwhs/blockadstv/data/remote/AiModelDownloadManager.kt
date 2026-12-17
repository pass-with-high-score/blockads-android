package app.pwhs.blockadstv.data.remote

import android.content.Context
import android.net.Uri
import app.pwhs.blockadstv.utils.AiDomainClassifier
import app.pwhs.blockadstv.utils.AiModelConfig
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.File

data class AiModelInfo(
    val isDownloaded: Boolean,
    val version: String?,
    val fileSizeBytes: Long,
    val lastUpdatedMs: Long
)

/**
 * Downloads and updates the on-device AI model (`adblock_trees.bin` + `model_meta.json`)
 * on demand from `pass-with-high-score/blockads-ai` GitHub Releases so the APK stays
 * 100% source-only (F-Droid compliant) while users receive OTA AI upgrades.
 */
class AiModelDownloadManager(
    private val context: Context,
    private val client: HttpClient
) {
    private val mutex = Mutex()

    companion object {
        private const val LATEST_RELEASE_API =
            "https://api.github.com/repos/pass-with-high-score/blockads-ai/releases/latest"
        private const val DIRECT_TREES_URL =
            "https://github.com/pass-with-high-score/blockads-ai/releases/latest/download/adblock_trees.bin"
        private const val DIRECT_META_URL =
            "https://github.com/pass-with-high-score/blockads-ai/releases/latest/download/model_meta.json"
        private const val VERSION_FILE = "version.txt"
    }

    private fun aiDir(): File = File(context.filesDir, AiDomainClassifier.MODEL_DIR).apply { mkdirs() }

    fun isModelDownloaded(): Boolean = AiDomainClassifier.isModelDownloaded(context)

    fun getInstalledVersion(): String? {
        if (!isModelDownloaded()) return null
        val vf = File(aiDir(), VERSION_FILE)
        return runCatching { vf.readText().trim().ifEmpty { null } }.getOrNull()
    }

    fun getModelInfo(): AiModelInfo {
        val bin = AiDomainClassifier.modelFile(context)
        val downloaded = bin.isFile && bin.length() >= 20
        return AiModelInfo(
            isDownloaded = downloaded,
            version = if (downloaded) getInstalledVersion() else null,
            fileSizeBytes = if (downloaded) bin.length() else 0L,
            lastUpdatedMs = if (downloaded) bin.lastModified() else 0L
        )
    }

    suspend fun importLocalModel(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Cannot open selected file")
                check(bytes.size >= 20) { "File too small to be a BTRE model" }
                val dir = aiDir()
                val tmpTrees = File(dir, "${AiDomainClassifier.MODEL_FILENAME}.tmp")
                tmpTrees.writeBytes(bytes)
                tmpTrees.inputStream().use { AiDomainClassifier.fromStream(it, AiModelConfig.DEFAULT) }
                val finalTrees = File(dir, AiDomainClassifier.MODEL_FILENAME)
                if (!tmpTrees.renameTo(finalTrees)) {
                    tmpTrees.copyTo(finalTrees, overwrite = true)
                    tmpTrees.delete()
                }
                val label = "custom"
                File(dir, VERSION_FILE).writeText(label)
                AiDomainClassifier.reload(context)
                label
            }
        }
    }

    suspend fun deleteModel(): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            val dir = aiDir()
            File(dir, AiDomainClassifier.MODEL_FILENAME).delete()
            File(dir, AiDomainClassifier.META_FILENAME).delete()
            File(dir, VERSION_FILE).delete()
            AiDomainClassifier.reload(context)
        }
    }

    /**
     * Checks latest release and downloads/updates the AI model if not installed or outdated.
     * Returns the installed version tag on success.
     */
    suspend fun downloadOrUpdate(force: Boolean = false): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val (tag, treesUrl, metaUrl) = resolveLatestReleaseUrls()
                val installed = getInstalledVersion()
                if (!force && installed != null && tag != null && installed == tag && isModelDownloaded()) {
                    Timber.d("AI model already up to date ($installed)")
                    return@runCatching installed
                }

                val dir = aiDir()
                val tmpTrees = File(dir, "${AiDomainClassifier.MODEL_FILENAME}.tmp")
                val tmpMeta = File(dir, "${AiDomainClassifier.META_FILENAME}.tmp")

                val treesResp = client.get(treesUrl)
                check(treesResp.status.isSuccess()) { "Failed to download AI model: HTTP ${treesResp.status.value}" }
                val treesBytes = treesResp.bodyAsBytes()
                check(treesBytes.size >= 20) { "Downloaded AI model is truncated (${treesBytes.size} bytes)" }
                tmpTrees.writeBytes(treesBytes)

                val parsedConfig = runCatching {
                    val metaResp = client.get(metaUrl)
                    if (metaResp.status.isSuccess()) {
                        val metaText = metaResp.bodyAsText()
                        tmpMeta.writeText(metaText)
                        AiModelConfig.fromJson(metaText)
                    } else {
                        AiModelConfig.DEFAULT
                    }
                }.getOrDefault(AiModelConfig.DEFAULT)

                // Validate binary header, schema version, and feature count before swapping live files
                tmpTrees.inputStream().use { AiDomainClassifier.fromStream(it, parsedConfig) }

                val finalTrees = File(dir, AiDomainClassifier.MODEL_FILENAME)
                val finalMeta = File(dir, AiDomainClassifier.META_FILENAME)
                if (!tmpTrees.renameTo(finalTrees)) {
                    tmpTrees.copyTo(finalTrees, overwrite = true)
                    tmpTrees.delete()
                }
                if (tmpMeta.exists()) {
                    if (!tmpMeta.renameTo(finalMeta)) {
                        tmpMeta.copyTo(finalMeta, overwrite = true)
                        tmpMeta.delete()
                    }
                }

                val versionLabel = tag ?: parsedConfig.version
                File(dir, VERSION_FILE).writeText(versionLabel)
                AiDomainClassifier.reload(context)
                Timber.i("Updated on-device AI model to $versionLabel (${treesBytes.size} bytes)")
                versionLabel
            }.onFailure { e ->
                Timber.w(e, "Failed to download/update AI model")
            }
        }
    }

    private suspend fun resolveLatestReleaseUrls(): Triple<String?, String, String> {
        return runCatching {
            val resp = client.get(LATEST_RELEASE_API) {
                header("Accept", "application/vnd.github+json")
            }
            if (!resp.status.isSuccess()) {
                return@runCatching Triple(null, DIRECT_TREES_URL, DIRECT_META_URL)
            }
            val json = JSONObject(resp.bodyAsText())
            val tag = json.optString("tag_name").trim().ifEmpty { null }
            val assets = json.optJSONArray("assets")
            var treesUrl = DIRECT_TREES_URL
            var metaUrl = DIRECT_META_URL
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    when (asset.optString("name")) {
                        AiDomainClassifier.MODEL_FILENAME ->
                            asset.optString("browser_download_url").takeIf { it.isNotBlank() }?.let { treesUrl = it }
                        AiDomainClassifier.META_FILENAME ->
                            asset.optString("browser_download_url").takeIf { it.isNotBlank() }?.let { metaUrl = it }
                    }
                }
            }
            Triple(tag, treesUrl, metaUrl)
        }.getOrDefault(Triple(null, DIRECT_TREES_URL, DIRECT_META_URL))
    }
}
