package app.pwhs.blockadstv.utils

import org.json.JSONArray
import org.json.JSONObject

/**
 * Dynamic classifier metadata parsed from `model_meta.json` downloaded alongside
 * `adblock_trees.bin`, allowing OTA updates to keywords and thresholds without app releases.
 */
data class AiModelConfig(
    val version: String = "v7",
    val decisionThreshold: Float = DEFAULT_THRESHOLD,
    val adRoots: List<String> = DEFAULT_AD_ROOTS,
    val subAdTokens: Set<String> = DEFAULT_SUB_AD_TOKENS,
    val benignAdWords: Set<String> = DEFAULT_BENIGN_AD_WORDS,
    val benignSubPrefixes: Set<String> = DEFAULT_BENIGN_SUB_PREFIXES,
    val suspiciousTlds: List<String> = DEFAULT_SUSPICIOUS_TLDS,
    val brandNames: Set<String> = DEFAULT_BRAND_NAMES,
    val phishingKeywords: Set<String> = DEFAULT_PHISHING_KEYWORDS
) {
    companion object {
        const val DEFAULT_THRESHOLD = 0.70f

        fun fromJson(rawJson: String): AiModelConfig {
            val obj = JSONObject(rawJson)
            return AiModelConfig(
                version = obj.optString("version", DEFAULT.version).ifBlank { DEFAULT.version },
                decisionThreshold = obj.optDouble("decision_threshold", DEFAULT_THRESHOLD.toDouble())
                    .toFloat().coerceIn(0.1f, 0.99f),
                adRoots = obj.optJSONArray("ad_roots")?.toStringList()?.ifEmpty { null }
                    ?: DEFAULT_AD_ROOTS,
                subAdTokens = obj.optJSONArray("sub_ad_tokens")?.toStringSet()?.ifEmpty { null }
                    ?: DEFAULT_SUB_AD_TOKENS,
                benignAdWords = obj.optJSONArray("benign_ad_words")?.toStringSet()?.ifEmpty { null }
                    ?: DEFAULT_BENIGN_AD_WORDS,
                benignSubPrefixes = obj.optJSONArray("benign_sub_prefixes")?.toStringSet()?.ifEmpty { null }
                    ?: DEFAULT_BENIGN_SUB_PREFIXES,
                suspiciousTlds = obj.optJSONArray("suspicious_tlds")?.toStringList()?.ifEmpty { null }
                    ?: DEFAULT_SUSPICIOUS_TLDS,
                brandNames = obj.optJSONArray("brand_names")?.toStringSet()?.ifEmpty { null }
                    ?: DEFAULT_BRAND_NAMES,
                phishingKeywords = obj.optJSONArray("phishing_keywords")?.toStringSet()?.ifEmpty { null }
                    ?: DEFAULT_PHISHING_KEYWORDS
            )
        }

        private fun JSONArray.toStringList(): List<String> = buildList(length()) {
            for (i in 0 until length()) {
                val v = optString(i).trim().lowercase()
                if (v.isNotEmpty()) add(v)
            }
        }

        private fun JSONArray.toStringSet(): Set<String> = toStringList().toHashSet()

        val DEFAULT_BENIGN_SUB_PREFIXES = setOf(
            "account", "api", "app", "assets", "auth", "blog", "cdn", "cloud",
            "dev", "direct", "docs", "download", "en", "forum", "help", "img",
            "login", "m", "mail", "media", "my", "news", "pay", "portal",
            "s3", "secure", "shop", "static", "store", "support", "upload",
            "vi", "web", "www"
        )

        val DEFAULT_AD_ROOTS = listOf(
            "adservice", "adserver", "pagead", "doubleclick", "syndicat", "telemetry",
            "adnxs", "pixel", "pxl", "track", "trck", "analytic", "metric", "banner",
            "popunder", "popup", "affiliat", "adzerk", "outbrain", "taboola", "criteo",
            "adjust", "appsflyer", "kochava", "singular", "clevertap", "mixpanel",
            "hotjar", "amplitude", "scorecardresearch", "moatads",
            "applovin", "pangle", "tiktokpangle", "pglstatp", "mintegral", "mtgglobals",
            "rayjump", "unityads", "moloco", "vungle", "inmobi", "ironsource",
            "inneractive", "adcolony", "chartboost", "tapjoy", "startapp", "fyber",
            "liftoff", "bidmachine", "pubmatic", "openx", "rubicon", "appnexus",
            "bidswitch", "smartadserver", "smaato", "admob", "mopub", "mediation",
            "mediate", "fundingchoices",
            "appcenter", "crashlytics", "firebaselogging", "appmeasurement",
            "flurry", "tenjin", "bugsnag", "fullstory", "quantserve", "chartbeat",
            "samsungads", "partnerads", "iadsdk", "offerwall", "metrika",
            "mistat", "logservice", "logser", "logbak"
        )

        val DEFAULT_SUB_AD_TOKENS = setOf(
            "ad", "ads", "adn", "adq", "adx", "dsp", "ssp", "rtb", "trk", "trck",
            "pxl", "hb", "events", "event", "log", "logging", "observe", "aria", "sdkapi",
            "sdkopmetrics", "beacon", "telemetry", "metrics", "analytics",
            "mediation", "mediate", "mtg"
        )

        val DEFAULT_BENIGN_AD_WORDS = setOf(
            "adblock", "adguard", "admin", "address", "adult", "advice", "adventure", "admission",
            "advance", "adopt", "admit", "adobe", "add", "addition", "adapt",
            "adjacent", "adjuster", "adequate", "admire", "advocate"
        )

        val DEFAULT_SUSPICIOUS_TLDS = listOf(
            ".work", ".fit", ".surf", ".review", ".asia", ".tokyo", ".cn",
            ".monster", ".info", ".xn--czru2d", ".xyz", ".top", ".click",
            ".link", ".loan", ".buzz", ".gq", ".cf", ".ga", ".ml", ".tk",
            ".men", ".stream", ".date", ".zip", ".mov", ".cam", ".site",
            ".live", ".online", ".icu", ".cyou", ".party", ".trade", ".racing",
            ".win", ".bid", ".vip", ".uno", ".rest", ".sbs", ".cfd", ".quest",
            ".beauty", ".hair", ".skin", ".mom", ".bar", ".degree", ".best", ".casa"
        )

        val DEFAULT_BRAND_NAMES = setOf(
            "google", "apple", "paypal", "microsoft", "facebook", "amazon",
            "netflix", "instagram", "twitter", "telegram", "binance", "coinbase",
            "vietcombank", "techcombank", "mbbank", "vpbank", "bidv", "agribank",
            "shopee", "lazada", "tiki", "zalo", "metamask", "whatsapp"
        )

        val DEFAULT_PHISHING_KEYWORDS = setOf(
            "login", "verify", "account", "security", "signin", "auth", "update",
            "banking", "wallet", "recover", "confirm", "support", "alert", "secure",
            "billing", "invoice", "validate", "customer", "portal"
        )

        val DEFAULT = AiModelConfig()
    }
}
