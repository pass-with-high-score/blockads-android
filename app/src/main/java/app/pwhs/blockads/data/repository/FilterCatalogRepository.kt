package app.pwhs.blockads.data.repository

import app.pwhs.shared.data.entities.FilterList
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.net.URI

data class FilterCatalogEntry(
    val id: String,
    val name: String,
    val description: String = "",
    val urls: List<String> = emptyList(),
    val category: String = FilterList.CATEGORY_AD,
    val homeUrl: String = "",
    val sourceId: String = "",
    val detailUrl: String = ""
)

class FilterCatalogRepository(private val client: HttpClient) {

    companion object {
        const val DEFAULT_SOURCE_URL = "https://api.filterlists.com/lists"
        private const val FILTERLISTS_API = "https://api.filterlists.com/lists"
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val anchorRegex = Regex(
            "<a\\s+[^>]*href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val plainUrlRegex = Regex("https?://[^\\s\"'<>]+")
        private val tagRegex = Regex("<[^>]+>")

        fun normalizeSource(raw: String): String {
            val trimmed = raw.trim().ifBlank { DEFAULT_SOURCE_URL }
            val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                trimmed
            } else {
                "https://$trimmed"
            }
            val host = runCatching { URI(withScheme).host }.getOrNull().orEmpty().lowercase()
            return when (host) {
                "filterlists.com", "www.filterlists.com", "api.filterlists.com" -> DEFAULT_SOURCE_URL
                else -> withScheme
            }
        }

        fun inferCategory(name: String, description: String): String {
            val text = "$name $description".lowercase()
            val securityTerms = listOf(
                "malware", "phishing", "security", "crypto", "scam", "fraud", "spam",
                "ransom", "botnet", "tracker", "privacy"
            )
            return if (securityTerms.any { text.contains(it) }) FilterList.CATEGORY_SECURITY else FilterList.CATEGORY_AD
        }
    }

    @Volatile
    private var cachedSource: String? = null

    @Volatile
    private var cachedEntries: List<FilterCatalogEntry> = emptyList()

    private val detailsCache = mutableMapOf<String, List<String>>()

    suspend fun fetchCatalog(sourceUrl: String = DEFAULT_SOURCE_URL): Result<List<FilterCatalogEntry>> =
        withContext(Dispatchers.IO) {
            val normalized = normalizeSource(sourceUrl)
            if (normalized == cachedSource && cachedEntries.isNotEmpty()) {
                return@withContext Result.success(cachedEntries)
            }
            runCatching {
                val response = client.get(normalized) {
                    header(HttpHeaders.Accept, "application/json, text/html, text/plain;q=0.9")
                }
                if (!response.status.isSuccess()) {
                    throw IllegalStateException("HTTP ${response.status.value}")
                }
                val entries = parseCatalog(response.bodyAsText(), normalized)
                if (entries.isEmpty()) throw IllegalStateException("No filter lists found at this source")
                cachedSource = normalized
                cachedEntries = entries
                entries
            }
        }

    suspend fun resolveUrls(entry: FilterCatalogEntry, sourceUrl: String = DEFAULT_SOURCE_URL): Result<List<String>> =
        withContext(Dispatchers.IO) {
            if (entry.urls.isNotEmpty()) return@withContext Result.success(entry.urls)
            val detailUrl = entry.detailUrl.ifBlank {
                val source = normalizeSource(sourceUrl)
                if (source == FILTERLISTS_API && entry.sourceId.isNotBlank()) {
                    "$FILTERLISTS_API/${entry.sourceId}"
                } else {
                    ""
                }
            }
            if (detailUrl.isBlank()) {
                return@withContext Result.failure(IllegalStateException("No download URL found for ${entry.name}"))
            }
            runCatching {
                detailsCache[detailUrl]?.let { return@runCatching it }
                val response = client.get(detailUrl) { header(HttpHeaders.Accept, "application/json") }
                if (!response.status.isSuccess()) {
                    throw IllegalStateException("HTTP ${response.status.value}")
                }
                val urls = parseDetailUrls(response.bodyAsText())
                if (urls.isEmpty()) throw IllegalStateException("No download URL found for ${entry.name}")
                detailsCache[detailUrl] = urls
                urls
            }
        }

    internal fun parseCatalog(body: String, sourceUrl: String): List<FilterCatalogEntry> {
        val trimmed = body.trim().removePrefix("\uFEFF")
        if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
            val parsed = runCatching { parseJsonCatalog(trimmed, sourceUrl) }.getOrNull()
            if (!parsed.isNullOrEmpty()) return parsed
        }
        return scrapeHtmlCatalog(trimmed, sourceUrl)
    }

    private fun parseJsonCatalog(body: String, sourceUrl: String): List<FilterCatalogEntry> {
        val element = json.parseToJsonElement(body)
        val items: JsonArray = when (element) {
            is JsonArray -> element
            is JsonObject -> (element["lists"] ?: element["data"] ?: element["items"] ?: element["filters"]) as? JsonArray
                ?: return emptyList()
            else -> return emptyList()
        }
        return items.mapNotNull { parseJsonEntry(it, sourceUrl) }.distinctBy { it.id }
    }

    private fun parseJsonEntry(element: JsonElement, sourceUrl: String): FilterCatalogEntry? {
        val obj = element as? JsonObject ?: return null
        val name = obj.string("name") ?: obj.string("title") ?: obj.string("displayName") ?: return null
        val description = obj.string("description").orEmpty()
        val urls = extractUrls(obj)
        val homeUrl = obj.string("homeUrl") ?: obj.string("homepage") ?: obj.string("website") ?: ""
        val rawId = obj["id"]?.let { if (it is JsonPrimitive) it.content else null } ?: name
        val isFilterlistsSummary = sourceUrl.contains("api.filterlists.com") && urls.isEmpty()
        return FilterCatalogEntry(
            id = if (sourceUrl.contains("api.filterlists.com")) "filterlists:$rawId" else "$sourceUrl#$rawId",
            name = name.trim(),
            description = description.trim(),
            urls = urls,
            category = inferCategory(name, description),
            homeUrl = homeUrl,
            sourceId = if (isFilterlistsSummary) rawId else "",
            detailUrl = if (isFilterlistsSummary) "$FILTERLISTS_API/$rawId" else ""
        )
    }

    private fun extractUrls(obj: JsonObject): List<String> {
        val out = mutableListOf<String>()
        fun add(el: JsonElement?) {
            when (el) {
                is JsonPrimitive -> if (el.isString) out.add(el.content)
                is JsonArray -> el.forEach { add(it) }
                is JsonObject -> {
                    val url = el.string("url") ?: el.string("downloadUrl") ?: el.string("sourceUrl") ?: el.string("href")
                    if (!url.isNullOrBlank()) out.add(url)
                }
                else -> Unit
            }
        }
        listOf("viewUrls", "mirrorUrls", "urls", "url", "downloadUrl", "sourceUrl").forEach { add(obj[it]) }
        return out.map { it.trim() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .distinct()
    }

    private fun parseDetailUrls(body: String): List<String> {
        val element = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        val obj = element as? JsonObject ?: return emptyList()
        data class ViewUrl(val segment: Int, val primariness: Int, val url: String)
        val viewUrls = obj["viewUrls"] as? JsonArray
        val parsed = viewUrls?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val url = o.string("url")?.trim() ?: return@mapNotNull null
            if (!url.startsWith("http://") && !url.startsWith("https://")) return@mapNotNull null
            ViewUrl(
                segment = (o["segmentNumber"] as? JsonPrimitive)?.intOrNull ?: 1,
                primariness = (o["primariness"] as? JsonPrimitive)?.intOrNull ?: 99,
                url = url
            )
        }.orEmpty()
        if (parsed.isEmpty()) return extractUrls(obj)
        return parsed.groupBy { it.segment }
            .toSortedMap()
            .values
            .mapNotNull { group -> group.minByOrNull { it.primariness }?.url }
            .distinct()
    }

    private fun scrapeHtmlCatalog(body: String, sourceUrl: String): List<FilterCatalogEntry> {
        val host = runCatching { URI(sourceUrl).host }.getOrNull().orEmpty()
        val entries = mutableListOf<FilterCatalogEntry>()
        anchorRegex.findAll(body).forEach { match ->
            val href = decodeEntities(match.groupValues[1]).trim()
            val text = decodeEntities(match.groupValues[2].replace(tagRegex, " "))
                .replace(Regex("\\s+"), " ")
                .trim()
            if (!href.startsWith("http://") && !href.startsWith("https://")) return@forEach
            if (!looksLikeFilterUrl(href, text)) return@forEach
            val name = text.ifBlank { fileNameOf(href) }.take(120)
            entries.add(
                FilterCatalogEntry(
                    id = href,
                    name = name,
                    description = host,
                    urls = listOf(href),
                    category = inferCategory(name, ""),
                    homeUrl = sourceUrl
                )
            )
        }
        if (entries.isEmpty()) {
            plainUrlRegex.findAll(body).forEach { match ->
                val href = match.value.trimEnd('.', ',', ')', '"', '\'')
                if (!looksLikeFilterUrl(href, "")) return@forEach
                val name = fileNameOf(href).take(120)
                entries.add(
                    FilterCatalogEntry(
                        id = href,
                        name = name,
                        urls = listOf(href),
                        category = inferCategory(href, ""),
                        homeUrl = sourceUrl
                    )
                )
            }
        }
        return entries.distinctBy { it.urls.firstOrNull() ?: it.id }.take(500)
    }

    private fun fileNameOf(url: String): String =
        url.substringAfterLast('/').substringBefore('?').ifBlank { url }

    private fun looksLikeFilterUrl(href: String, text: String): Boolean {
        val lower = href.lowercase()
        if (lower.matches(Regex(".*\\.(png|jpe?g|gif|svg|webp|ico|css|js|woff2?)$"))) return false
        val keywords = listOf(
            ".txt", ".list", ".hosts", "filter", "blocklist", "hosts", "adblock",
            "easylist", "raw.githubusercontent", "rules"
        )
        if (keywords.any { lower.contains(it) }) return true
        return text.contains("filter", ignoreCase = true) || text.contains("blocklist", ignoreCase = true)
    }

    private fun decodeEntities(input: String): String = input
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&nbsp;", " ")

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
}
