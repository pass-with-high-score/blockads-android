package app.pwhs.blockadstv.utils

import org.json.JSONArray
import org.json.JSONObject

/**
 * Dynamic classifier metadata parsed from `model_meta.json` downloaded alongside
 * `adblock_trees.bin` and `adblock_char_ngram.bin`, allowing OTA updates to keywords
 * and thresholds without app releases.
 */
data class AiModelConfig(
    val version: String = "v12_hybrid_char_ngram",
    val decisionThreshold: Float = DEFAULT_THRESHOLD,
    val charNgramFile: String? = DEFAULT_CHAR_NGRAM_FILE,
    val adRoots: List<String> = DEFAULT_AD_ROOTS,
    val subAdTokens: Set<String> = DEFAULT_SUB_AD_TOKENS,
    val benignAdWords: Set<String> = DEFAULT_BENIGN_AD_WORDS,
    val benignAdsSuffixes: List<String> = DEFAULT_BENIGN_ADS_SUFFIXES,
    val benignAdsWords: Set<String> = DEFAULT_BENIGN_ADS_WORDS,
    val benignSubPrefixes: Set<String> = DEFAULT_BENIGN_SUB_PREFIXES,
    val suspiciousTlds: List<String> = DEFAULT_SUSPICIOUS_TLDS,
    val brandNames: Set<String> = DEFAULT_BRAND_NAMES,
    val phishingKeywords: Set<String> = DEFAULT_PHISHING_KEYWORDS
) {
    companion object {
        const val DEFAULT_THRESHOLD = 0.75f
        const val DEFAULT_CHAR_NGRAM_FILE = "adblock_char_ngram.bin"

        fun fromJson(rawJson: String): AiModelConfig {
            val obj = JSONObject(rawJson)
            return AiModelConfig(
                version = obj.optString("version", DEFAULT.version).ifBlank { DEFAULT.version },
                decisionThreshold = obj.optDouble("decision_threshold", DEFAULT_THRESHOLD.toDouble())
                    .toFloat().coerceIn(0.1f, 0.99f),
                charNgramFile = obj.optString("char_ngram_file").trim().ifEmpty { null },
                adRoots = obj.optJSONArray("ad_roots")?.toStringList()?.ifEmpty { null }
                    ?: DEFAULT_AD_ROOTS,
                subAdTokens = obj.optJSONArray("sub_ad_tokens")?.toStringSet()?.ifEmpty { null }
                    ?: DEFAULT_SUB_AD_TOKENS,
                benignAdWords = obj.optJSONArray("benign_ad_words")?.toStringSet()?.ifEmpty { null }
                    ?: DEFAULT_BENIGN_AD_WORDS,
                benignAdsSuffixes = obj.optJSONArray("benign_ads_suffixes")?.toStringList()?.ifEmpty { null }
                    ?: DEFAULT_BENIGN_ADS_SUFFIXES,
                benignAdsWords = obj.optJSONArray("benign_ads_words")?.toStringSet()?.ifEmpty { null }
                    ?: DEFAULT_BENIGN_ADS_WORDS,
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
            "account", "adblock", "api", "app", "assets", "auth", "beta", "blog",
            "calendar", "cdn", "chat", "cloud", "code", "console", "content",
            "dashboard", "dev", "dht", "direct", "dl", "docs", "download", "drive",
            "en", "files", "forum", "git", "grs", "help", "hub", "ime", "img",
            "login", "m", "mail", "maps", "media", "mirror", "mirrors", "music",
            "my", "news", "pay", "photos", "play", "portal", "quotes", "raw",
            "registry", "releases", "repo", "s3", "search", "secure", "shop",
            "static", "status", "storage", "store", "support", "sync", "upload",
            "vi", "video", "watch", "web", "wiki", "ws", "www"
        )

        val DEFAULT_AD_ROOTS = listOf(
            "adcolony", "adjust", "admob", "adnxs", "adserver", "adservice",
            "adzerk", "affiliat", "amplitude", "analytic", "appcenter", "applovin",
            "applvn", "appmeasurement", "appnexus", "appsflyer", "banner",
            "bidmachine", "bidswitch", "bugsnag", "chartbeat", "chartboost",
            "clevertap", "crashlytics", "criteo", "doubleclick", "firebaselogging",
            "flurry", "fullstory", "fundingchoices", "fyber", "hotjar", "iadsdk",
            "inmobi", "inneractive", "ironsource", "kochava", "liftoff", "logbak",
            "logser", "logservice", "mediate", "mediation", "metric", "metrika",
            "mintegral", "mistat", "mixpanel", "moatads", "moloco", "mopub",
            "mtgglobals", "offerwall", "openx", "outbrain", "pagead", "pangle",
            "partnerads", "pglstatp", "popunder", "popup", "pubmatic", "pxl",
            "quantserve", "rayjump", "rubicon", "samsungads", "scorecardresearch",
            "singular", "smaato", "smartadserver", "startapp", "syndication",
            "taboola", "tapjoy", "telemetry", "tenjin", "tiktokpangle", "tracking",
            "trck", "unityads", "vungle"
        )

        val DEFAULT_SUB_AD_TOKENS = setOf(
            "ad", "adn", "adq", "ads", "adx", "analytics", "aria", "beacon",
            "dsp", "event", "events", "log", "logging", "mediate", "mediation",
            "metrics", "mtg", "observe", "pixel", "pxl", "rtb", "sdkapi",
            "sdkopmetrics", "ssp", "telemetry", "track", "tracking", "trck", "trk"
        )

        val DEFAULT_BENIGN_AD_WORDS = setOf(
            "adapt", "adaway", "adblock", "adcb", "adclear", "add", "addition",
            "address", "adelaide", "adelfi", "adequate", "adfree", "adguard",
            "adjacent", "adjuster", "admin", "admire", "admission", "admit",
            "adobe", "adopt", "adrules", "adskip", "adtidy", "adult", "advance",
            "advanzia", "advcash", "adventure", "advice", "advocate", "adyen"
        )

        val DEFAULT_BENIGN_ADS_SUFFIXES = listOf(
            "loads", "roads", "heads", "reads", "leads", "steads",
            "lads", "mads", "uads", "iads", "nads"
        )

        val DEFAULT_BENIGN_ADS_WORDS = setOf(
            "ballads", "breads", "broads", "dreads", "dryads", "farads",
            "gonads", "kneads", "monads", "myriads", "nomads", "pleads",
            "salads", "spreads", "squads", "threads", "treads", "triads"
        )

        val DEFAULT_SUSPICIOUS_TLDS = listOf(
            ".bar", ".beauty", ".best", ".bid", ".buzz", ".cam", ".casa", ".cf",
            ".cfd", ".click", ".cyou", ".date", ".degree", ".fit", ".ga", ".gq",
            ".hair", ".icu", ".info", ".link", ".live", ".loan", ".men", ".ml",
            ".mom", ".monster", ".mov", ".online", ".party", ".quest", ".racing",
            ".rest", ".review", ".sbs", ".site", ".skin", ".stream", ".surf",
            ".tk", ".tokyo", ".top", ".trade", ".uno", ".vip", ".win", ".work",
            ".xn--czru2d", ".xyz", ".zip"
        )

        val DEFAULT_BRAND_NAMES = setOf(
            "agribank", "amazon", "apple", "bidv", "binance", "coinbase",
            "facebook", "google", "instagram", "lazada", "mbbank", "metamask",
            "microsoft", "netflix", "paypal", "shopee", "techcombank", "telegram",
            "tiki", "twitter", "vietcombank", "vpbank", "whatsapp", "zalo"
        )

        val DEFAULT_PHISHING_KEYWORDS = setOf(
            "account", "alert", "auth", "banking", "billing", "confirm",
            "customer", "invoice", "login", "portal", "recover", "secure",
            "security", "signin", "support", "update", "validate", "verify", "wallet"
        )

        val DEFAULT = AiModelConfig()
    }
}
