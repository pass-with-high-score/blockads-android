package app.pwhs.blockads.protonvpn.ui

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class ProtonRegion {
    ALL,
    EUROPE,
    AMERICAS,
    ASIA_PACIFIC,
    OTHER,
}

enum class ProtonFeatureFilter(val bitmask: Int) {
    P2P(4),
    STREAMING(8),
    TOR(2),
    SECURE_CORE(1),
}

object ProtonCountryUtils {

    private const val FEATURE_SECURE_CORE = 1
    private const val FEATURE_TOR = 2
    private const val FEATURE_P2P = 4
    private const val FEATURE_STREAMING = 8
    private const val FEATURE_IPV6 = 16

    private val EUROPE_CODES = setOf(
        "AL", "AD", "AT", "BY", "BE", "BA", "BG", "HR", "CY", "CZ", "DK", "EE",
        "FI", "FR", "DE", "GR", "HU", "IS", "IE", "IT", "LV", "LI", "LT", "LU",
        "MT", "MD", "MC", "ME", "NL", "MK", "NO", "PL", "PT", "RO", "RU", "RS",
        "SK", "SI", "ES", "SE", "CH", "UA", "GB", "UK",
    )

    private val AMERICAS_CODES = setOf(
        "AR", "BO", "BR", "CA", "CL", "CO", "CR", "DO", "EC", "SV", "GT", "HN",
        "MX", "NI", "PA", "PY", "PE", "PR", "US", "UY", "VE",
    )

    private val ASIA_PACIFIC_CODES = setOf(
        "AU", "BD", "KH", "CN", "HK", "IN", "ID", "JP", "KZ", "KR", "LA", "MY",
        "MM", "NP", "NZ", "PK", "PH", "SG", "LK", "TW", "TH", "VN",
    )

    fun regionOf(countryCode: String): ProtonRegion {
        val code = countryCode.trim().uppercase(Locale.US)
        return when (code) {
            in EUROPE_CODES -> ProtonRegion.EUROPE
            in AMERICAS_CODES -> ProtonRegion.AMERICAS
            in ASIA_PACIFIC_CODES -> ProtonRegion.ASIA_PACIFIC
            else -> ProtonRegion.OTHER
        }
    }

    fun countryCodeToFlag(countryCode: String): String {
        val normalized = countryCode.trim().uppercase(Locale.US)
        if (normalized.length != 2 || !normalized[0].isLetter() || !normalized[1].isLetter()) {
            return "\uD83C\uDF10"
        }
        val first = Character.codePointAt(normalized, 0) - 0x41 + 0x1F1E6
        val second = Character.codePointAt(normalized, 1) - 0x41 + 0x1F1E6
        return String(Character.toChars(first)) + String(Character.toChars(second))
    }

    private val countryNameCache = ConcurrentHashMap<String, String>()

    @Suppress("DEPRECATION")
    fun countryDisplayName(countryCode: String, locale: Locale = Locale.getDefault()): String {
        val normalized = countryCode.trim().uppercase(Locale.US)
        if (normalized.length != 2) return normalized
        val cacheKey = "${locale.toLanguageTag()}:$normalized"
        return countryNameCache.getOrPut(cacheKey) {
            Locale("", normalized).getDisplayCountry(locale).ifBlank { normalized }
        }
    }

    fun featureLabels(featuresBitmask: Int): List<String> = buildList {
        if ((featuresBitmask and FEATURE_P2P) != 0) add("P2P")
        if ((featuresBitmask and FEATURE_TOR) != 0) add("TOR")
        if ((featuresBitmask and FEATURE_STREAMING) != 0) add("STREAM")
        if ((featuresBitmask and FEATURE_IPV6) != 0) add("IPv6")
        if ((featuresBitmask and FEATURE_SECURE_CORE) != 0) add("SC")
    }
}
