package app.pwhs.blockads.utils

import android.content.Context
import android.util.LruCache
import java.io.InputStream
import java.net.IDN
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.ln

enum class AiSignal {
    AD_KEYWORD,
    SUBDOMAIN_AD,
    SUSPICIOUS_TLD,
    HIGH_ENTROPY,
    SAFE_SERVICE_PREFIX
}

data class AiDomainVerdict(
    val domain: String,
    val score: Float,
    val isAd: Boolean,
    val signals: List<AiSignal>
)

/**
 * Zero-dependency on-device domain classifier executing the BTRE v1 binary tree ensemble
 * exported from pass-with-high-score/blockads-ai (HistGradientBoostingClassifier v5,
 * 220 trees, 24 lexical/ad/telemetry/threat features).
 */
class AiDomainClassifier private constructor(
    private val nFeatures: Int,
    private val nTrees: Int,
    private val baseValue: Float,
    private val treeOffsets: IntArray,
    private val featureIds: ByteArray,
    private val flags: ByteArray,
    private val trueChildren: IntArray,
    private val falseChildren: IntArray,
    private val values: FloatArray,
    val threshold: Float = DEFAULT_THRESHOLD
) {
    private val cache = LruCache<String, AiDomainVerdict>(4096)

    fun classify(rawDomain: String): AiDomainVerdict {
        val domain = normalizeDomain(rawDomain)
        if (domain.isEmpty() || !domain.contains('.')) {
            return AiDomainVerdict(domain, 0f, false, emptyList())
        }
        cache.get(domain)?.let { return it }

        val features = FloatArray(nFeatures)
        val signals = extractFeatures(domain, features)
        val prob = evaluateTrees(features)
        val verdict = AiDomainVerdict(
            domain = domain,
            score = prob,
            isAd = prob >= threshold,
            signals = signals
        )
        cache.put(domain, verdict)
        return verdict
    }

    internal fun evaluateTrees(features: FloatArray): Float {
        var rawScore = baseValue.toDouble()
        for (t in 0 until nTrees) {
            val baseIdx = treeOffsets[t]
            var rel = 0
            while (true) {
                val idx = baseIdx + rel
                val fid = featureIds[idx].toInt()
                if (fid < 0) {
                    rawScore += values[idx]
                    break
                }
                val fv = features[fid]
                rel = if (fv.isNaN()) {
                    if ((flags[idx].toInt() and 1) != 0) trueChildren[idx] else falseChildren[idx]
                } else if (fv <= values[idx]) {
                    trueChildren[idx]
                } else {
                    falseChildren[idx]
                }
            }
        }
        return (1.0 / (1.0 + exp(-rawScore))).toFloat()
    }

    companion object {
        const val DEFAULT_THRESHOLD = 0.70f
        const val ASSET_PATH = "ai/adblock_trees.bin"
        const val BLOCK_REASON_AI_SHIELD = "ai_shield"

        @Volatile
        private var instance: AiDomainClassifier? = null

        fun getOrLoad(context: Context): AiDomainClassifier? {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: runCatching {
                    context.assets.open(ASSET_PATH).use { fromStream(it) }
                }.getOrNull()?.also { instance = it }
            }
        }

        fun fromStream(input: InputStream, threshold: Float = DEFAULT_THRESHOLD): AiDomainClassifier {
            val bytes = input.readBytes()
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(bytes.size >= 20) { "BTRE file too small" }
            require(
                buf.get() == 'B'.code.toByte() &&
                    buf.get() == 'T'.code.toByte() &&
                    buf.get() == 'R'.code.toByte() &&
                    buf.get() == 'E'.code.toByte()
            ) { "Invalid BTRE magic" }

            val version = buf.short.toInt() and 0xFFFF
            require(version == 1) { "Unsupported BTRE version: $version" }
            val nFeatures = buf.short.toInt() and 0xFFFF
            val nTrees = buf.short.toInt() and 0xFFFF
            buf.short // reserved
            val baseValue = buf.float

            val treeOffsets = IntArray(nTrees) { buf.int }
            val nNodes = buf.int
            val featureIds = ByteArray(nNodes)
            val flags = ByteArray(nNodes)
            val trueChildren = IntArray(nNodes)
            val falseChildren = IntArray(nNodes)
            val values = FloatArray(nNodes)

            for (i in 0 until nNodes) {
                featureIds[i] = buf.get()
                flags[i] = buf.get()
                trueChildren[i] = buf.short.toInt() and 0xFFFF
                falseChildren[i] = buf.short.toInt() and 0xFFFF
                values[i] = buf.float
            }
            return AiDomainClassifier(
                nFeatures = nFeatures,
                nTrees = nTrees,
                baseValue = baseValue,
                treeOffsets = treeOffsets,
                featureIds = featureIds,
                flags = flags,
                trueChildren = trueChildren,
                falseChildren = falseChildren,
                values = values,
                threshold = threshold
            )
        }

        internal fun normalizeDomain(raw: String): String {
            var d = raw.trim().lowercase().trimEnd('.')
            if (d.startsWith("www.")) d = d.substring(4)
            return d
        }

        internal fun extractFeatures(domain: String, out: FloatArray): List<AiSignal> {
            val (normDomain, isIdnSpoof) = decodePunycodeAndHomoglyphs(domain)
            val (subdomains, sld) = splitDomainParts(domain)
            val (_, normSld) = splitDomainParts(normDomain)

            val length = domain.length
            var hyphens = 0
            var digits = 0
            var vowels = 0
            for (ch in domain) {
                if (ch == '-') hyphens++
                if (ch in '0'..'9') digits++
                if (ch == 'a' || ch == 'e' || ch == 'i' || ch == 'o' || ch == 'u') vowels++
            }
            val safeLen = length.coerceAtLeast(1).toFloat()
            val digitRatio = digits / safeLen
            val vowelRatio = vowels / safeLen
            val entropy = shannonEntropy(domain)

            val tokens = splitTokens(domain)
            val normTokens = splitTokens(normDomain)
            val subTokens = subdomains.flatMap { splitTokens(it) }
            val sldTokens = splitTokens(sld)

            val sldCollapsed = sld.replace("-", "")
            val subAdHits = subTokens.sumOf { matchAdRoot(it, isSubdomain = true) }
            var sldAdHits = sldTokens.sumOf { matchAdRoot(it, isSubdomain = false) }
            if (sldAdHits == 0 && sldCollapsed != sld) {
                sldAdHits = matchAdRoot(sldCollapsed, isSubdomain = false)
            }
            val adHits = subAdHits + sldAdHits

            val subBenignHits = subdomains.count { sub ->
                sub in BENIGN_SUB_PREFIXES || splitTokens(sub).any { it in BENIGN_SUB_PREFIXES }
            }
            val effectiveBenign = if (sldAdHits > 0) 0 else subBenignHits
            val isSafeService = if (effectiveBenign > 0) 1f else 0f
            val adIntentDelta = (adHits - effectiveBenign).toFloat()
            val isSuspiciousTld = if (SUSPICIOUS_TLDS.any { domain.endsWith(it) }) 1f else 0f

            out[0] = length.toFloat()
            out[1] = hyphens.toFloat()
            out[2] = digitRatio
            out[3] = entropy
            out[4] = if (adHits > 0) 1f else 0f
            out[5] = if (subAdHits > 0) 1f else 0f
            out[6] = if (sldAdHits > 0) 1f else 0f
            out[7] = adHits.toFloat()
            out[8] = subAdHits.toFloat()
            out[9] = sldAdHits.toFloat()
            out[10] = subBenignHits.toFloat()
            out[11] = isSafeService
            out[12] = adIntentDelta
            out[13] = sld.length.toFloat()
            out[14] = isSuspiciousTld
            out[15] = vowelRatio

            if (out.size >= 24) {
                var hasBrandCombo = 0f
                if (sld !in OFFICIAL_BRAND_SLDS) {
                    if (isTyposquatting(sld) || isTyposquatting(normSld)) {
                        hasBrandCombo = 1f
                    } else {
                        for (brand in BRAND_NAMES) {
                            if ((brand in domain && sld != brand) ||
                                (brand in normDomain && (sld != brand || isIdnSpoof > 0f))
                            ) {
                                hasBrandCombo = 1f
                                break
                            }
                        }
                    }
                }
                val phishHits = tokens.count { it in PHISHING_KEYWORDS } +
                    normTokens.count { it in PHISHING_KEYWORDS }
                val subPhishHits = subTokens.count { it in PHISHING_KEYWORDS }
                val isIdnPunycode = if (isIdnSpoof > 0f || "xn--" in domain) 1f else 0f
                val isFreeHosting = if (FREE_HOSTING_SUFFIXES.any { domain.endsWith(it) }) 1f else 0f
                val isDdnsTunnel = if (DDNS_TUNNEL_PATTERNS.any { it in domain }) 1f else 0f
                val hasCrypto = if (CRYPTO_KEYWORDS.any { it in domain }) 1f else 0f
                val sldEntropy = shannonEntropy(sld)

                out[16] = isIdnPunycode
                out[17] = hasBrandCombo
                out[18] = phishHits.toFloat()
                out[19] = subPhishHits.toFloat()
                out[20] = isFreeHosting
                out[21] = isDdnsTunnel
                out[22] = hasCrypto
                out[23] = sldEntropy
            }

            return buildList(5) {
                if (adHits > 0) add(AiSignal.AD_KEYWORD)
                if (subAdHits > 0) add(AiSignal.SUBDOMAIN_AD)
                if (isSuspiciousTld > 0f) add(AiSignal.SUSPICIOUS_TLD)
                if (entropy >= 3.8f) add(AiSignal.HIGH_ENTROPY)
                if (effectiveBenign > 0 && adHits == 0) add(AiSignal.SAFE_SERVICE_PREFIX)
            }
        }

        private fun decodePunycodeAndHomoglyphs(domain: String): Pair<String, Float> {
            var isSpoofed = 0f
            val decoded = if ("xn--" in domain) {
                isSpoofed = 1f
                runCatching { IDN.toUnicode(domain) }.getOrDefault(domain)
            } else {
                domain
            }

            val sb = StringBuilder(decoded.length)
            var hasCyrillic = false
            for (ch in decoded) {
                val mapped = CYRILLIC_HOMOGLYPHS[ch]
                if (mapped != null) {
                    hasCyrillic = true
                    sb.append(mapped)
                } else {
                    sb.append(ch)
                }
            }
            var norm = sb.toString()
            if (hasCyrillic && ("xn--" in domain || BRAND_NAMES.any { it in norm })) {
                isSpoofed = 1f
            }

            val (_, sld) = splitDomainParts(norm)
            if (sld !in OFFICIAL_BRAND_SLDS) {
                val sldLeet = buildString(sld.length) {
                    for (ch in sld) append(LEET_MAP[ch] ?: ch)
                }
                if (sldLeet != sld && BRAND_NAMES.any { it in sldLeet }) {
                    isSpoofed = 1f
                    norm = norm.replaceFirst(sld, sldLeet)
                }
            }
            return norm to isSpoofed
        }

        private fun isTyposquatting(sld: String): Boolean {
            for (brand in BRAND_NAMES) {
                if (sld == brand) return false
                val maxDist = if (brand.length >= 9) 2 else 1
                if (kotlin.math.abs(sld.length - brand.length) > maxDist) continue
                val dist = levenshtein(sld, brand)
                if (dist in 1..maxDist) return true
            }
            return false
        }

        private fun levenshtein(a: String, b: String): Int {
            var prev = IntArray(b.length + 1) { it }
            var curr = IntArray(b.length + 1)
            for (i in 1..a.length) {
                curr[0] = i
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
                }
                val tmp = prev; prev = curr; curr = tmp
            }
            return prev[b.length]
        }

        private fun splitDomainParts(domain: String): Pair<List<String>, String> {
            val parts = domain.split('.')
            return if (parts.size >= 3 && parts[parts.size - 2] in SECOND_LEVEL_TLDS) {
                parts.subList(0, parts.size - 3) to parts[parts.size - 3]
            } else if (parts.size >= 2) {
                parts.subList(0, parts.size - 2) to parts[parts.size - 2]
            } else {
                emptyList<String>() to parts.firstOrNull().orEmpty()
            }
        }

        private fun splitTokens(s: String): List<String> =
            TOKEN_REGEX.split(s).filter { it.isNotEmpty() }

        private fun matchAdRoot(token: String, isSubdomain: Boolean): Int {
            if (token.isEmpty()) return 0
            if (token == "ad" || token == "ads") return 1
            if (isSubdomain && token in SUB_AD_TOKENS) return 1
            if ((token.startsWith("ad") || token.startsWith("ads")) && token.length > 2) {
                if (token !in BENIGN_AD_WORDS && BENIGN_AD_WORDS.none { token.startsWith(it) }) {
                    return 1
                }
            }
            for (root in AD_ROOTS) {
                if (root in token) return 1
            }
            return 0
        }

        private fun shannonEntropy(s: String): Float {
            if (s.isEmpty()) return 0f
            val counts = HashMap<Char, Int>(16)
            for (ch in s) counts[ch] = (counts[ch] ?: 0) + 1
            val len = s.length.toDouble()
            val invLn2 = 1.0 / ln(2.0)
            var sum = 0.0
            for (c in counts.values) {
                val p = c / len
                sum -= p * ln(p) * invLn2
            }
            return sum.toFloat()
        }

        private val TOKEN_REGEX = Regex("[-._0-9]+")
        private val SECOND_LEVEL_TLDS = setOf("com", "edu", "gov", "org", "net", "co", "ac")

        private val BENIGN_SUB_PREFIXES = setOf(
            "account", "api", "app", "assets", "auth", "blog", "cdn", "cloud",
            "dev", "direct", "docs", "download", "en", "forum", "help", "img",
            "login", "m", "mail", "media", "my", "news", "pay", "portal",
            "s3", "secure", "shop", "static", "store", "support", "upload",
            "vi", "web", "www"
        )

        private val AD_ROOTS = listOf(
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
            "flurry", "tenjin", "bugsnag", "fullstory", "quantserve", "chartbeat"
        )

        private val SUB_AD_TOKENS = setOf(
            "ad", "ads", "adn", "adq", "adx", "dsp", "ssp", "rtb", "trk", "trck",
            "pxl", "hb", "events", "event", "logging", "observe", "aria", "sdkapi",
            "sdkopmetrics", "beacon", "telemetry", "metrics", "analytics",
            "mediation", "mediate", "mtg"
        )

        private val BENIGN_AD_WORDS = setOf(
            "admin", "address", "adult", "advice", "adventure", "admission",
            "advance", "adopt", "admit", "adobe", "add", "addition", "adapt",
            "adjacent", "adjuster", "adequate", "admire", "advocate"
        )

        private val SUSPICIOUS_TLDS = listOf(
            ".work", ".fit", ".surf", ".review", ".asia", ".tokyo", ".cn",
            ".monster", ".info", ".xn--czru2d", ".xyz", ".top", ".click",
            ".link", ".loan", ".buzz", ".gq", ".cf", ".ga", ".ml", ".tk",
            ".men", ".stream", ".date", ".zip", ".mov", ".cam", ".site",
            ".live", ".online", ".icu", ".cyou", ".party", ".trade", ".racing",
            ".win", ".bid", ".vip", ".uno", ".rest", ".sbs", ".cfd", ".quest",
            ".beauty", ".hair", ".skin", ".mom", ".bar", ".degree", ".best", ".casa"
        )

        private val BRAND_NAMES = setOf(
            "google", "apple", "paypal", "microsoft", "facebook", "amazon",
            "netflix", "instagram", "twitter", "telegram", "binance", "coinbase",
            "vietcombank", "techcombank", "mbbank", "vpbank", "bidv", "agribank",
            "shopee", "lazada", "tiki", "zalo", "metamask", "whatsapp"
        )

        private val OFFICIAL_BRAND_SLDS = setOf(
            "google", "googleapis", "googleusercontent", "googlevideo", "googlemail",
            "googlesource", "gstatic", "apple", "icloud", "mzstatic", "paypal",
            "microsoft", "microsoftonline", "microsoftpersonalcontent", "live", "azure",
            "facebook", "fbcdn", "instagram", "whatsapp", "amazon", "amazonaws",
            "cloudfront", "netflix", "nflxvideo", "twitter", "twimg", "telegram",
            "binance", "coinbase", "vietcombank", "techcombank", "mbbank", "vpbank",
            "bidv", "agribank", "shopee", "shopeemobile", "lazada", "tiki", "tikicdn",
            "zalo", "zalocdn", "metamask"
        )

        private val PHISHING_KEYWORDS = setOf(
            "login", "verify", "account", "security", "signin", "auth", "update",
            "banking", "wallet", "recover", "confirm", "support", "alert", "secure",
            "billing", "invoice", "validate", "customer", "portal"
        )

        private val FREE_HOSTING_SUFFIXES = listOf(
            "pages.dev", "vercel.app", "netlify.app", "firebaseapp.com", "web.app",
            "github.io", "gitlab.io", "glitch.me", "render.com", "railway.app"
        )

        private val DDNS_TUNNEL_PATTERNS = listOf(
            "ngrok", "ngrok-free.app", "trycloudflare.com", "loca.lt", "serveo.net",
            "duckdns.org", "no-ip", "ddns.net", "hopto.org", "zapto.org", "dynu.net"
        )

        private val CRYPTO_KEYWORDS = listOf(
            "coinhive", "cryptoloot", "coinimp", "minr", "cryptominer", "crypto-loot",
            "webminer", "monero", "minexmr", "nanopool", "stratum"
        )

        private val CYRILLIC_HOMOGLYPHS = mapOf(
            'а' to 'a', 'с' to 'c', 'е' to 'e', 'о' to 'o', 'р' to 'p', 'х' to 'x',
            'у' to 'y', 'і' to 'i', 'ј' to 'j', 'ѕ' to 's', 'ԁ' to 'd', 'ԛ' to 'q', 'ԝ' to 'w'
        )

        private val LEET_MAP = mapOf(
            '0' to 'o', '1' to 'l', '3' to 'e', '4' to 'a', '5' to 's'
        )
    }
}
