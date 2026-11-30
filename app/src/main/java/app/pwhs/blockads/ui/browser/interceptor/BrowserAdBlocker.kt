package app.pwhs.blockads.ui.browser.interceptor

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.collection.LruCache
import app.pwhs.blockads.ui.browser.rules.BrowserRulePackage
import java.io.ByteArrayInputStream
import java.util.Locale

/**
 * AdGuard-grade network interceptor and scriptlet manager for in-app WebView.
 * Handles fast domain/path matching, HTTP 204 responses, and scriptlet caching.
 */
object BrowserAdBlocker {

    private val scriptCache = LruCache<String, String>(8)

    @Volatile
    private var activeHostSuffixes: Set<String> = emptySet()

    @Volatile
    private var activeGamblingKeywords: List<String> = emptyList()

    @Volatile
    private var activeAdPathPatterns: List<String> = emptyList()

    @Volatile
    private var activeCosmeticCss: String? = null

    @Volatile
    private var activeScriptletsJs: String? = null

    val domainsCount: Int get() = activeHostSuffixes.size
    val keywordsCount: Int get() = activeGamblingKeywords.size

    /**
     * Updates active in-memory rules from dynamic package and invalidates script caches.
     */
    fun applyRulePackage(rulePackage: BrowserRulePackage) {
        if (rulePackage.adDomains.isNotEmpty()) {
            activeHostSuffixes = rulePackage.adDomains.toSet()
        }
        if (rulePackage.gamblingKeywords.isNotEmpty()) {
            activeGamblingKeywords = rulePackage.gamblingKeywords
        }
        if (rulePackage.adPathPatterns.isNotEmpty()) {
            activeAdPathPatterns = rulePackage.adPathPatterns
        }
        activeCosmeticCss = rulePackage.cosmeticCss?.takeIf { it.isNotBlank() }
        scriptCache.remove("adblock_cosmetic.css")

        activeScriptletsJs = rulePackage.scriptletsJs?.takeIf { it.isNotBlank() }
        scriptCache.remove("adguard_scriptlets.js")
    }

    data class BlockMatchResult(val blocked: Boolean, val rule: String = "")

    fun shouldBlock(request: WebResourceRequest): Boolean = matchBlockRule(request).blocked

    fun matchBlockRule(request: WebResourceRequest): BlockMatchResult {
        val url = request.url ?: return BlockMatchResult(false)
        val host = url.host?.lowercase(Locale.US) ?: return BlockMatchResult(false)
        val fullUrl = url.toString().lowercase(Locale.US)

        // 1. Fast host suffix match (O(depth) lookup instead of O(N) loop)
        var checkHost: String? = host
        while (checkHost != null) {
            if (activeHostSuffixes.contains(checkHost)) {
                return BlockMatchResult(true, "||$checkHost^")
            }
            val dot = checkHost.indexOf('.')
            checkHost = if (dot != -1) checkHost.substring(dot + 1) else null
        }

        // 2. Gambling popunder domain keyword match
        for (keyword in activeGamblingKeywords) {
            if (host.contains(keyword)) {
                return BlockMatchResult(true, "keyword:$keyword")
            }
        }

        // 3. Specific ad path patterns match
        for (pattern in activeAdPathPatterns) {
            if (fullUrl.contains(pattern)) {
                return BlockMatchResult(true, "path:$pattern")
            }
        }

        return BlockMatchResult(false)
    }

    /**
     * Evaluates whether an outgoing page navigation should be blocked.
     * Blocks known ad/gambling/tracking URLs according to active rules.
     */
    fun shouldBlockNavigation(request: WebResourceRequest, currentUrl: String?): Boolean {
        return shouldBlock(request)
    }

    /**
     * Creates a blocked response that aborts the network connection with net::ERR_BLOCKED_BY_CLIENT,
     * ensuring JavaScript fetch/XHR and test suites properly detect the network block.
     */
    fun createBlockedResponse(): WebResourceResponse {
        val errorStream = object : java.io.InputStream() {
            override fun read(): Int = throw java.io.IOException("ERR_BLOCKED_BY_CLIENT")
            override fun read(b: ByteArray, off: Int, len: Int): Int = throw java.io.IOException("ERR_BLOCKED_BY_CLIENT")
        }
        return WebResourceResponse(
            "text/plain",
            "UTF-8",
            errorStream
        )
    }

    /**
     * Creates AdGuard-style mock stub for in-player video ad dependencies,
     * preventing players from getting trapped in infinite wait loops.
     */
    fun getMockInplayerAdxResponse(): WebResourceResponse {
        val mockJs = """
            window.show_adx = 0;
            window.COUNT_VAST = 0;
            window.vastAdx = [];
            window.bannerAdx = [];
            window.funcGetvastAdx = function() { return []; };
            window.funcJWonReadyVAST = function() {};
            window.bannerAdxAllowed = function() { return false; };
            window.hideInplayerBanner = function() {};
        """.trimIndent()
        val headers = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Cache-Control" to "no-store, no-cache, must-revalidate",
            "Content-Type" to "application/javascript; charset=UTF-8"
        )
        return WebResourceResponse(
            "application/javascript",
            "UTF-8",
            200,
            "OK",
            headers,
            ByteArrayInputStream(mockJs.toByteArray(Charsets.UTF_8))
        )
    }

    private val TRANSPARENT_1X1_GIF = android.util.Base64.decode(
        "R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7",
        android.util.Base64.DEFAULT
    )

    /**
     * Checks if a request requires an AdGuard-style surrogate response (stub JS or 1x1 pixel)
     * instead of outright blocking, to defeat anti-adblock detection scripts.
     */
    fun getSurrogateResponse(fullUrl: String): WebResourceResponse? {
        return when {
            fullUrl.contains("inplayer-adx") || fullUrl.contains("player-adx") -> {
                getMockInplayerAdxResponse()
            }
            fullUrl.contains("adsbygoogle.js") -> {
                getMockAdsByGoogleResponse()
            }
            fullUrl.contains("/ads.js") || fullUrl.contains("/banner-ads.js") ||
            fullUrl.contains("openxtag") || fullUrl.contains("sandburstf2b9n") ||
            fullUrl.contains("/tag.min.js") || fullUrl.contains("jnbhi.com") ||
            fullUrl.contains("highperformanceformat.com") ||
            fullUrl.contains("mc.yandex.ru/metrika/tag") -> {
                getMockEmptyJsResponse()
            }
            fullUrl.contains("google-analytics.com/collect") || fullUrl.contains("/collect?v=") -> {
                getTransparentPixelResponse()
            }
            else -> null
        }
    }

    private fun getMockEmptyJsResponse(): WebResourceResponse {
        val headers = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Cache-Control" to "no-store, no-cache, must-revalidate",
            "Content-Type" to "application/javascript; charset=UTF-8"
        )
        return WebResourceResponse(
            "application/javascript",
            "UTF-8",
            200,
            "OK",
            headers,
            ByteArrayInputStream(ByteArray(0))
        )
    }

    private fun getMockAdsByGoogleResponse(): WebResourceResponse {
        val mockJs = """
            (function() {
                window.adsbygoogle = window.adsbygoogle || [];
                window.adsbygoogle.loaded = true;
                window.adsbygoogle.push = function() {};
            })();
        """.trimIndent()
        val headers = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Cache-Control" to "no-store, no-cache, must-revalidate",
            "Content-Type" to "application/javascript; charset=UTF-8"
        )
        return WebResourceResponse(
            "application/javascript",
            "UTF-8",
            200,
            "OK",
            headers,
            ByteArrayInputStream(mockJs.toByteArray(Charsets.UTF_8))
        )
    }

    private fun getTransparentPixelResponse(): WebResourceResponse {
        val headers = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Cache-Control" to "no-store, no-cache, must-revalidate",
            "Content-Type" to "image/gif"
        )
        return WebResourceResponse(
            "image/gif",
            "UTF-8",
            200,
            "OK",
            headers,
            ByteArrayInputStream(TRANSPARENT_1X1_GIF)
        )
    }

    /**
     * AdGuard User-Agent spoofing: Eliminates "Version/4.0" and "; wv" WebView tokens.
     */
    fun spoofChromeUserAgent(defaultUa: String): String {
        val chromeVersionMatch = Regex("Chrome/(\\d+)").find(defaultUa)
        val chromeVersion = chromeVersionMatch?.groupValues?.getOrNull(1) ?: "128"
        return "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeVersion.0.0.0 Mobile Safari/537.36"
    }

    private inline fun getOrCache(key: String, loader: () -> String): String {
        scriptCache[key]?.let { return it }
        val loaded = loader()
        scriptCache.put(key, loaded)
        return loaded
    }

    fun clearTransientCaches() {
        scriptCache.evictAll()
    }

    fun getServiceWorkerKillerScript(context: Context): String {
        return getOrCache("service_worker_killer.js") {
            readAsset(context, "browser/service_worker_killer.js")
        }
    }

    fun getYoutubeSanitizerScript(context: Context): String {
        return getOrCache("youtube_sanitizer.js") {
            readAsset(context, "browser/youtube_sanitizer.js")
        }
    }

    fun getAdguardScriptlets(context: Context): String {
        return activeScriptletsJs?.takeIf { it.isNotBlank() }
            ?: getOrCache("adguard_scriptlets.js") {
                readAsset(context, "browser/adguard_scriptlets.js")
            }
    }

    fun getBackgroundPlayScript(context: Context): String {
        return getOrCache("background_play.js") {
            readAsset(context, "browser/background_play.js")
        }
    }

    fun getCosmeticCssScript(context: Context): String {
        return getOrCache("adblock_cosmetic.css") {
            val rawCss = (activeCosmeticCss?.takeIf { it.isNotBlank() }
                ?: readAsset(context, "browser/adblock_cosmetic.css"))
                .replace("\\", "\\\\")
                .replace("\n", " ")
                .replace("\r", "")
                .replace("\"", "\\\"")
            """
            (function() {
                function inject() {
                    if (document.getElementById('__blockads_cosmetic_style')) return;
                    var target = document.head || document.documentElement;
                    if (!target) {
                        requestAnimationFrame(inject);
                        return;
                    }
                    var style = document.createElement('style');
                    style.id = '__blockads_cosmetic_style';
                    style.textContent = "$rawCss";
                    target.appendChild(style);
                }
                inject();
            })();
            """.trimIndent()
        }
    }

    fun sanitizeSearchUrl(input: String): String {
        val trimmed = input.trim()
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.contains(".") && !trimmed.contains(" ") -> "https://$trimmed"
            else -> "https://www.google.com/search?q=" + Uri.encode(trimmed)
        }
    }

    fun injectEarlyScripts(context: Context, view: WebView?, url: String?) {
        // 1. Cosmetic CSS injected early so layout never renders ad gaps
        val cssScript = getCosmeticCssScript(context)
        if (cssScript.isNotEmpty()) view?.evaluateJavascript(cssScript, null)

        // 2. AdGuard Scriptlets (anti-adblock, synthetic clicks, overlays)
        val scriptlets = getAdguardScriptlets(context)
        if (scriptlets.isNotEmpty()) view?.evaluateJavascript(scriptlets, null)

        // 3. Kill Service Workers
        val swScript = getServiceWorkerKillerScript(context)
        if (swScript.isNotEmpty()) view?.evaluateJavascript(swScript, null)

        // 4. Background Playback
        val bgPlay = getBackgroundPlayScript(context)
        if (bgPlay.isNotEmpty()) view?.evaluateJavascript(bgPlay, null)

        // 5. YouTube Sanitizer
        if (url?.contains("youtube.com") == true) {
            val ytScript = getYoutubeSanitizerScript(context)
            if (ytScript.isNotEmpty()) view?.evaluateJavascript(ytScript, null)
        }
    }

    fun injectLateScripts(context: Context, view: WebView?, url: String?) {
        val cssScript = getCosmeticCssScript(context)
        if (cssScript.isNotEmpty()) view?.evaluateJavascript(cssScript, null)

        val scriptlets = getAdguardScriptlets(context)
        if (scriptlets.isNotEmpty()) view?.evaluateJavascript(scriptlets, null)

        val bgPlay = getBackgroundPlayScript(context)
        if (bgPlay.isNotEmpty()) view?.evaluateJavascript(bgPlay, null)

        if (url?.contains("youtube.com") == true) {
            val ytScript = getYoutubeSanitizerScript(context)
            if (ytScript.isNotEmpty()) view?.evaluateJavascript(ytScript, null)
        }
    }

    fun injectUserElementRules(view: WebView?, selectors: List<String>) {
        if (view == null) return
        if (selectors.isEmpty()) {
            val clearJs = "(function(){ var el = document.getElementById('__blockads_user_css__'); if(el) el.remove(); })();"
            view.evaluateJavascript(clearJs, null)
            return
        }
        val combined = selectors.joinToString(",") { it.trim() }
        val escaped = combined.replace("\\", "\\\\").replace("'", "\\'")
        val js = """(function(){
            try {
                var el = document.getElementById('__blockads_user_css__');
                if (!el) {
                    el = document.createElement('style');
                    el.id = '__blockads_user_css__';
                    (document.head || document.documentElement).appendChild(el);
                }
                el.textContent = '$escaped { display: none !important; }';
            } catch(e) {}
        })();"""
        view.evaluateJavascript(js, null)
    }

    private fun readAsset(context: Context, filename: String): String {
        return runCatching {
            context.assets.open(filename).bufferedReader().use { it.readText() }
        }.getOrDefault("")
    }
}
