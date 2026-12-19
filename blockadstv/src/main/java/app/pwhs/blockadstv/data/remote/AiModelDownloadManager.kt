package app.pwhs.blockadstv.data.remote

import android.content.Context
import android.net.Uri
import app.pwhs.blockadstv.utils.AiCharNgramModel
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

private data class ReleaseAssetUrls(
    val tag: String?,
    val treesUrl: String,
    val metaUrl: String,
    val ngramUrl: String
)

/**
 * Downloads and updates the on-device AI model (`adblock_trees.bin` + `adblock_char_ngram.bin`
 * + `model_meta.json`) atomically on demand from `pass-with-high-score/blockads-ai` GitHub Releases
 * so the APK stays 100% source-only (F-Droid compliant) while users receive OTA AI upgrades.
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
        private const val DIRECT_NGRAM_URL =
            "https://github.com/pass-with-high-score/blockads-ai/releases/latest/download/adblock_char_ngram.bin"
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
        val ngram = AiDomainClassifier.charNgramFile(context)
        val downloaded = bin.isFile && bin.length() >= 20
        val totalSize = if (downloaded) {
            bin.length() + (if (ngram.isFile) ngram.length() else 0L)
        } else 0L
        return AiModelInfo(
            isDownloaded = downloaded,
            version = if (downloaded) getInstalledVersion() else null,
            fileSizeBytes = totalSize,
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
                val existingNgram = AiDomainClassifier.charNgramFile(context).takeIf { it.isFile }?.let {
                    runCatching { it.inputStream().use { s -> AiCharNgramModel.fromStream(s) } }.getOrNull()
                }
                tmpTrees.inputStream().use {
                    AiDomainClassifier.fromStream(it, AiModelConfig.DEFAULT, charNgramModel = existingNgram)
                }
                val finalTrees = File(dir, AiDomainClassifier.MODEL_FILENAME)
                swapFile(tmpTrees, finalTrees)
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
            File(dir, AiDomainClassifier.CHAR_NGRAM_FILENAME).delete()
            File(dir, AiDomainClassifier.META_FILENAME).delete()
            File(dir, VERSION_FILE).delete()
            AiDomainClassifier.reload(context)
        }
    }

    /**
     * Checks latest release and downloads/updates the AI model atomically if not installed or outdated.
     * For 25-feature v12 models, both `adblock_trees.bin` and `adblock_char_ngram.bin` are validated
     * together before swapping live files; if either fails, the existing installed model stays intact.
     */
    suspend fun downloadOrUpdate(force: Boolean = false): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val dir = aiDir()
            val tmpTrees = File(dir, "${AiDomainClassifier.MODEL_FILENAME}.tmp")
            val tmpNgram = File(dir, "${AiDomainClassifier.CHAR_NGRAM_FILENAME}.tmp")
            val tmpMeta = File(dir, "${AiDomainClassifier.META_FILENAME}.tmp")
            runCatching {
                val assets = resolveLatestReleaseUrls()
                val installed = getInstalledVersion()
                if (!force && installed != null && assets.tag != null && installed == assets.tag && isModelDownloaded()) {
                    Timber.d("AI model already up to date ($installed)")
                    return@runCatching installed
                }

                val treesResp = client.get(assets.treesUrl)
                check(treesResp.status.isSuccess()) { "Failed to download AI model: HTTP ${treesResp.status.value}" }
                val treesBytes = treesResp.bodyAsBytes()
                check(treesBytes.size >= 20) { "Downloaded AI model is truncated (${treesBytes.size} bytes)" }
                val nFeatures = AiDomainClassifier.peekFeatureCount(treesBytes)
                tmpTrees.writeBytes(treesBytes)

                val parsedConfig = runCatching {
                    val metaResp = client.get(assets.metaUrl)
                    if (metaResp.status.isSuccess()) {
                        val metaText = metaResp.bodyAsText()
                        tmpMeta.writeText(metaText)
                        AiModelConfig.fromJson(metaText)
                    } else {
                        AiModelConfig.DEFAULT
                    }
                }.getOrDefault(AiModelConfig.DEFAULT)

                var parsedNgram: AiCharNgramModel? = null
                if (nFeatures == 25) {
                    val ngramResp = client.get(assets.ngramUrl)
                    check(ngramResp.status.isSuccess()) {
                        "Failed to download CNGR char n-gram model: HTTP ${ngramResp.status.value}"
                    }
                    val ngramBytes = ngramResp.bodyAsBytes()
                    tmpNgram.writeBytes(ngramBytes)
                    parsedNgram = tmpNgram.inputStream().use { AiCharNgramModel.fromStream(it) }
                }

                // Validate full classifier pair before swapping any live files
                tmpTrees.inputStream().use {
                    AiDomainClassifier.fromStream(it, parsedConfig, charNgramModel = parsedNgram)
                }

                val finalTrees = File(dir, AiDomainClassifier.MODEL_FILENAME)
                val finalNgram = File(dir, AiDomainClassifier.CHAR_NGRAM_FILENAME)
                val finalMeta = File(dir, AiDomainClassifier.META_FILENAME)
                if (tmpNgram.exists()) {
                    swapFile(tmpNgram, finalNgram)
                } else if (nFeatures < 25) {
                    finalNgram.delete()
                }
                swapFile(tmpTrees, finalTrees)
                if (tmpMeta.exists()) {
                    swapFile(tmpMeta, finalMeta)
                }

                val versionLabel = assets.tag ?: parsedConfig.version
                File(dir, VERSION_FILE).writeText(versionLabel)
                AiDomainClassifier.reload(context)
                Timber.i("Updated on-device AI model to $versionLabel ($nFeatures features)")
                versionLabel
            }.onFailure { e ->
                tmpTrees.delete()
                tmpNgram.delete()
                tmpMeta.delete()
                Timber.w(e, "Failed to download/update AI model")
            }
        }
    }

    private fun swapFile(tmp: File, target: File) {
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private suspend fun resolveLatestReleaseUrls(): ReleaseAssetUrls {
        return runCatching {
            val resp = client.get(LATEST_RELEASE_API) {
                header("Accept", "application/vnd.github+json")
            }
            if (!resp.status.isSuccess()) {
                return@runCatching ReleaseAssetUrls(null, DIRECT_TREES_URL, DIRECT_META_URL, DIRECT_NGRAM_URL)
            }
            val json = JSONObject(resp.bodyAsText())
            val tag = json.optString("tag_name").trim().ifEmpty { null }
            val assets = json.optJSONArray("assets")
            var treesUrl = DIRECT_TREES_URL
            var metaUrl = DIRECT_META_URL
            var ngramUrl = DIRECT_NGRAM_URL
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val url = asset.optString("browser_download_url").takeIf { it.isNotBlank() } ?: continue
                    when (asset.optString("name")) {
                        AiDomainClassifier.MODEL_FILENAME -> treesUrl = url
                        AiDomainClassifier.META_FILENAME -> metaUrl = url
                        AiDomainClassifier.CHAR_NGRAM_FILENAME -> ngramUrl = url
                    }
                }
            }
            ReleaseAssetUrls(tag, treesUrl, metaUrl, ngramUrl)
        }.getOrDefault(ReleaseAssetUrls(null, DIRECT_TREES_URL, DIRECT_META_URL, DIRECT_NGRAM_URL))
    }
}
