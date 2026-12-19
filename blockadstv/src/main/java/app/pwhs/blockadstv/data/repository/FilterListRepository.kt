package app.pwhs.blockadstv.data.repository

import android.content.Context
import app.pwhs.blockadstv.data.dao.CustomDnsRuleDao
import app.pwhs.blockadstv.data.dao.FilterListDao
import app.pwhs.blockadstv.data.dao.WhitelistDomainDao
import app.pwhs.blockadstv.data.entities.FilterList
import app.pwhs.blockadstv.data.remote.FilterDownloadManager
import app.pwhs.blockadstv.data.remote.RemoteFilterList
import app.pwhs.blockadstv.utils.AiDomainClassifier
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File

class FilterListRepository(
    private val context: Context,
    private val filterListDao: FilterListDao,
    private val whitelistDao: WhitelistDomainDao,
    private val customDnsRuleDao: CustomDnsRuleDao,
    private val client: HttpClient,
    private val downloadManager: FilterDownloadManager,
) {

    companion object {
        private const val FILTER_LIST_JSON_URL =
            "https://complier.pwhs.app/api/filters/default"
        private const val BUNDLED_ASSET_PATH = "preset/default_filters.json"
        const val BLOCK_REASON_CUSTOM_RULE = "CUSTOM_RULE"
    }

    private val jsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    @Volatile
    private var adTriePaths: String = ""

    @Volatile
    private var securityTriePaths: String = ""

    @Volatile
    private var adBloomPaths: String = ""

    @Volatile
    private var securityBloomPaths: String = ""

    private val loadMutex = Mutex()

    private val _domainCountFlow = MutableStateFlow(0)
    val domainCountFlow: StateFlow<Int> = _domainCountFlow.asStateFlow()

    fun getAdTriePath(): String = adTriePaths
    fun getSecurityTriePath(): String = securityTriePaths
    fun getAdBloomPath(): String = adBloomPaths
    fun getSecurityBloomPath(): String = securityBloomPaths

    fun getCosmeticCssPath(): String? = null

    @Volatile
    var aiDomainShieldEnabled: Boolean = false

    @Volatile
    var aiDomainShieldThreshold: Float = AiDomainClassifier.DEFAULT_THRESHOLD

    @Volatile
    private var aiClassifierLoaded: Boolean = false

    @Volatile
    private var aiClassifier: AiDomainClassifier? = null

    @Volatile
    private var whitelistedDomains: Set<String> = emptySet()

    @Volatile
    private var customAllowDomains: Set<String> = emptySet()

    @Volatile
    private var customBlockDomains: Set<String> = emptySet()

    suspend fun reloadCustomRules() = withContext(Dispatchers.IO) {
        whitelistedDomains = whitelistDao.getAllDomains()
            .map { it.trim().lowercase().trimEnd('.') }
            .filter { it.isNotEmpty() }
            .toSet()
        customAllowDomains = customDnsRuleDao.getAllowDomains()
            .map { it.trim().lowercase().trimEnd('.') }
            .filter { it.isNotEmpty() }
            .toSet()
        customBlockDomains = customDnsRuleDao.getBlockDomains()
            .map { it.trim().lowercase().trimEnd('.') }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    private fun normalizeDomain(domain: String): String =
        domain.trim().lowercase().trimEnd('.')

    private fun matchesDomainOrParent(domain: String, rules: Set<String>): Boolean {
        if (rules.isEmpty()) return false
        var current = domain
        if (rules.contains(current) || rules.contains("*.$current")) return true
        while (current.contains('.')) {
            current = current.substringAfter('.')
            if (rules.contains(current) || rules.contains("*.$current")) return true
        }
        return false
    }

    private fun isDomainAllowed(normalizedDomain: String): Boolean =
        matchesDomainOrParent(normalizedDomain, whitelistedDomains) ||
            matchesDomainOrParent(normalizedDomain, customAllowDomains)

    private fun isBlockedByAi(domain: String): Boolean {
        if (!aiDomainShieldEnabled) return false
        if (!aiClassifierLoaded) {
            aiClassifierLoaded = true
            aiClassifier = AiDomainClassifier.getOrLoad(context)
        }
        val verdict = aiClassifier?.classify(domain) ?: return false
        return verdict.score >= aiDomainShieldThreshold
    }

    fun reloadAiClassifier() {
        aiClassifier = AiDomainClassifier.reload(context)
        aiClassifierLoaded = aiClassifier != null
    }

    fun isBlocked(domain: String): Boolean {
        val d = normalizeDomain(domain)
        if (isDomainAllowed(d)) return false
        return matchesDomainOrParent(d, customBlockDomains) || isBlockedByAi(d)
    }

    fun hasCustomRule(domain: String): Long {
        val d = normalizeDomain(domain)
        if (isDomainAllowed(d)) return 0L
        if (matchesDomainOrParent(d, customBlockDomains)) return 1L
        if (isBlockedByAi(d)) return 1L
        return -1L
    }

    fun getBlockReason(domain: String): String {
        val d = normalizeDomain(domain)
        if (isDomainAllowed(d)) return ""
        if (matchesDomainOrParent(d, customBlockDomains)) return BLOCK_REASON_CUSTOM_RULE
        return if (isBlockedByAi(d)) AiDomainClassifier.BLOCK_REASON_AI_SHIELD else ""
    }

    suspend fun seedDefaultsIfNeeded() = withContext(Dispatchers.IO) {
        if (app.pwhs.blockadstv.BuildConfig.IS_STORE) {
            val builtIns = filterListDao.getAllSync().filter { it.isBuiltIn }
            if (builtIns.isNotEmpty()) {
                builtIns.forEach { filterListDao.delete(it) }
                Timber.d("Store flavor: deleted ${builtIns.size} built-in filters")
            }
            return@withContext
        }
        val existingBuiltIns = filterListDao.getAllSync().count { it.isBuiltIn }
        if (existingBuiltIns < 90) {
            seedFromBundledAsset()
        }
        fetchAndSyncRemoteFilterLists()
    }

    private suspend fun seedFromBundledAsset() = withContext(Dispatchers.IO) {
        try {
            val assetJson = context.assets.open(BUNDLED_ASSET_PATH).bufferedReader().use { it.readText() }
            val bundledLists = parseRemoteFilterJson(assetJson)
            if (bundledLists.isNotEmpty()) {
                syncFilterLists(bundledLists, allowDelete = false)
                Timber.d("Seeded ${bundledLists.size} TV filters from bundled asset")
            }
        } catch (e: Exception) {
            Timber.w(e, "Failed to seed TV filters from bundled asset")
        }
    }

    suspend fun fetchAndSyncRemoteFilterLists() = withContext(Dispatchers.IO) {
        if (app.pwhs.blockadstv.BuildConfig.IS_STORE) {
            return@withContext
        }
        try {
            val channel = client.get(FILTER_LIST_JSON_URL).bodyAsChannel()
            val buffer = ByteArray(256 * 1024)
            val output = java.io.ByteArrayOutputStream()
            while (!channel.isClosedForRead) {
                val read = channel.readAvailable(buffer)
                if (read > 0) output.write(buffer, 0, read)
            }
            val jsonString = output.toString(Charsets.UTF_8.name())
            val remoteLists = parseRemoteFilterJson(jsonString)
            if (remoteLists.isEmpty()) return@withContext

            syncFilterLists(remoteLists, allowDelete = true)
        } catch (e: Exception) {
            Timber.e(e, "Failed to fetch remote filter list JSON")
        }
    }

    private suspend fun syncFilterLists(remoteLists: List<RemoteFilterList>, allowDelete: Boolean) {
        val existingLists = filterListDao.getAllSync()
        val existingByName = existingLists.associateBy { it.name }

        for (remote in remoteLists) {
            val existing = existingByName[remote.name]
            val category = if (remote.category == "security") FilterList.CATEGORY_SECURITY else FilterList.CATEGORY_AD
            if (existing != null) {
                filterListDao.update(
                    existing.copy(
                        url = remote.originalUrl ?: "",
                        description = remote.description ?: "",
                        category = category,
                        bloomUrl = remote.bloomUrl,
                        trieUrl = remote.trieUrl,
                        domainCount = remote.ruleCount,
                        ruleCount = remote.ruleCount,
                        originalUrl = remote.originalUrl ?: existing.originalUrl,
                        isBuiltIn = true,
                    )
                )
            } else {
                filterListDao.insert(
                    FilterList(
                        name = remote.name,
                        url = remote.originalUrl ?: "",
                        description = remote.description ?: "",
                        isEnabled = remote.isEnabled,
                        isBuiltIn = remote.isBuiltIn,
                        category = category,
                        ruleCount = remote.ruleCount,
                        bloomUrl = remote.bloomUrl,
                        trieUrl = remote.trieUrl,
                        originalUrl = remote.originalUrl ?: "",
                    )
                )
            }
        }

        if (allowDelete) {
            val remoteNames = remoteLists.map { it.name }.toSet()
            val obsolete = existingLists.filter { it.isBuiltIn && it.name !in remoteNames }
            for (o in obsolete) {
                filterListDao.delete(o)
            }
        }
    }

    private fun parseRemoteFilterJson(json: String): List<RemoteFilterList> {
        return try {
            jsonParser.decodeFromString<List<RemoteFilterList>>(json)
                .filter { it.name.isNotBlank() && it.bloomUrl.isNotBlank() && it.trieUrl.isNotBlank() }
        } catch (e: Exception) {
            Timber.e(e, "Failed to parse remote filter JSON")
            emptyList()
        }
    }

    /**
     * Force re-download all enabled filter files, bypassing cache.
     * Use when files may be corrupt from a previous partial download.
     */
    suspend fun forceReloadAllFilters(): Result<Int> = withContext(Dispatchers.IO) {
        loadMutex.withLock {
            try {
                // Delete all cached filter files
                val filterDir = File(context.filesDir, "remote_filters")
                if (filterDir.exists()) {
                    filterDir.listFiles()?.forEach { it.delete() }
                    Timber.d("Cleared filter cache: ${filterDir.absolutePath}")
                }

                // Re-sync from remote
                fetchAndSyncRemoteFilterLists()
            } catch (e: Exception) {
                Timber.e(e, "Failed to clear and re-sync filters")
            }
        }
        // Now download fresh files (loadMutex released, loadAllEnabledFilters will re-acquire)
        loadAllEnabledFilters(forceDownload = true)
    }

    suspend fun loadAllEnabledFilters(forceDownload: Boolean = false): Result<Int> = withContext(Dispatchers.IO) {
        loadMutex.withLock {
            try {
                reloadCustomRules()
                val enabledLists = filterListDao.getEnabled()
                Timber.d("Enabled filters: ${enabledLists.size}")
                if (enabledLists.isEmpty()) {
                    Timber.d("No enabled filters, clearing all paths")
                    adTriePaths = ""
                    securityTriePaths = ""
                    adBloomPaths = ""
                    securityBloomPaths = ""
                    _domainCountFlow.value = 0
                    return@withContext Result.success(0)
                }

                val adTrieSb = StringBuilder()
                val secTrieSb = StringBuilder()
                val adBloomSb = StringBuilder()
                val secBloomSb = StringBuilder()
                var totalCount = 0

                for (filter in enabledLists) {
                    if (filter.bloomUrl.isEmpty() || filter.trieUrl.isEmpty()) {
                        Timber.d("Skipping ${filter.name}: empty bloomUrl or trieUrl")
                        continue
                    }
                    Timber.d("Downloading filter: ${filter.name} (force=$forceDownload)")
                    val result = downloadManager.downloadFilterList(filter, forceUpdate = forceDownload)
                    if (result.isSuccess) {
                        val paths = result.getOrNull() ?: continue
                        Timber.d("  OK: ${filter.name} bloom=${paths.bloomPath}, trie=${paths.triePath}")
                        if (filter.category == FilterList.CATEGORY_SECURITY) {
                            paths.triePath?.let { secTrieSb.append(it).append(",") }
                            paths.bloomPath?.let { secBloomSb.append(it).append(",") }
                        } else {
                            paths.triePath?.let { adTrieSb.append(it).append(",") }
                            paths.bloomPath?.let { adBloomSb.append(it).append(",") }
                        }
                        if (filter.domainCount != filter.ruleCount) {
                            filterListDao.updateStats(
                                id = filter.id,
                                count = filter.ruleCount,
                                timestamp = System.currentTimeMillis(),
                            )
                        }
                        totalCount += filter.ruleCount
                    } else {
                        Timber.e("  FAILED: ${filter.name} - ${result.exceptionOrNull()?.message}")
                    }
                }

                adTriePaths = adTrieSb.toString().trimEnd(',')
                securityTriePaths = secTrieSb.toString().trimEnd(',')
                adBloomPaths = adBloomSb.toString().trimEnd(',')
                securityBloomPaths = secBloomSb.toString().trimEnd(',')

                _domainCountFlow.value = totalCount
                Result.success(totalCount)
            } catch (e: Exception) {
                Timber.e(e, "Failed to load filters")
                Result.failure(e)
            }
        }
    }
}
