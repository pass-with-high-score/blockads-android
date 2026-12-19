package app.pwhs.blockads.utils

import app.pwhs.blockads.data.entities.DnsLogEntry
import app.pwhs.blockads.data.geoip.GeoIpLookup

const val APP_FILTER_UNKNOWN = "__unknown__"

private val MULTI_PART_PUBLIC_SUFFIXES = setOf(
    "co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk",
    "com.vn", "net.vn", "org.vn", "edu.vn", "gov.vn", "io.vn", "id.vn", "biz.vn", "info.vn",
    "com.au", "net.au", "org.au", "edu.au", "gov.au",
    "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp",
    "co.kr", "or.kr", "ne.kr", "go.kr",
    "com.br", "net.br", "org.br", "gov.br",
    "com.cn", "net.cn", "org.cn", "gov.cn",
    "com.tw", "net.tw", "org.tw",
    "com.hk", "net.hk", "org.hk",
    "com.sg", "net.sg", "org.sg",
    "com.my", "net.my", "org.my",
    "co.id", "or.id", "web.id",
    "co.in", "net.in", "org.in",
    "co.th", "in.th", "or.th",
    "com.tr", "net.tr", "org.tr",
    "com.mx", "com.ar", "com.co", "com.pe",
    "co.za", "co.nz", "co.il", "com.ua", "com.pl", "com.ru"
)

private val LOCAL_OR_RESERVED_TLDS = setOf(
    "local", "lan", "arpa", "internal", "home", "invalid", "localhost", "test", "onion"
)

data class DnsLogDisplayInfo(
    val title: String,
    val rawAddress: String,
    val subdomainPrefix: String,
    val rootDomain: String,
    val faviconDomain: String?,
    val protocolOrType: String,
    val isRawConnection: Boolean,
    val isDomainTarget: Boolean,
    val countryCode: String,
    val flagEmoji: String,
    val displayAppName: String,
)

/**
 * Splits a domain into (subdomainPrefixWithTrailingDot, rootRegistrableDomain) for NextDNS-style highlighting.
 * Example: "browser.events.data.msn.com" -> ("browser.events.data.", "msn.com")
 */
fun splitDomainForDisplay(address: String): Pair<String, String> {
    val clean = address.trim().trimEnd('.')
    if (clean.isEmpty() || AiDomainClassifier.isIpAddress(clean) || clean.contains(':') || clean.contains(' ')) {
        return "" to clean
    }
    val labels = clean.split('.')
    if (labels.size <= 2) return "" to clean

    val lastTwo = "${labels[labels.size - 2].lowercase()}.${labels.last().lowercase()}"
    val rootLabelCount = if (lastTwo in MULTI_PART_PUBLIC_SUFFIXES && labels.size >= 3) 3 else 2
    if (labels.size <= rootLabelCount) return "" to clean

    val splitIndex = labels.size - rootLabelCount
    val prefix = labels.subList(0, splitIndex).joinToString(".") + "."
    val root = labels.subList(splitIndex, labels.size).joinToString(".")
    return prefix to root
}

fun extractFaviconRootDomain(address: String): String? {
    val clean = address.trim().trimEnd('.').lowercase()
    if (clean.isEmpty() || clean.contains(':') || clean.contains(' ') || AiDomainClassifier.isIpAddress(clean)) {
        return null
    }
    val labels = clean.split('.')
    if (labels.size < 2) return null
    val tld = labels.last()
    if (tld.length < 2 || tld in LOCAL_OR_RESERVED_TLDS || labels.any { it.isEmpty() }) return null
    return splitDomainForDisplay(clean).second
}

fun DnsLogEntry.isUnknownApp(): Boolean {
    return appName.isBlank() ||
        appName == "uid:0" ||
        appName.startsWith("uid:") ||
        appName.equals("unknown", ignoreCase = true)
}

fun DnsLogEntry.isDomainTarget(): Boolean {
    val isRaw = domain.startsWith("TCP ", ignoreCase = true) ||
        domain.startsWith("UDP ", ignoreCase = true)
    if (isRaw) return false
    val addr = domain.trim()
    return addr.isNotEmpty() && !AiDomainClassifier.isIpAddress(addr) && !addr.contains(':')
}

fun DnsLogEntry.toDisplayInfo(unknownAppLabel: String): DnsLogDisplayInfo {
    val isRaw = domain.startsWith("TCP ", ignoreCase = true) || domain.startsWith("UDP ", ignoreCase = true)
    val rawAddress = if (isRaw) domain.substringAfter(" ").trim() else domain
    val rawProto = if (isRaw) domain.substringBefore(" ").trim().uppercase() else queryType

    val effectiveProto = when {
        isRaw -> rawProto
        queryType == "OTHER" && blockedBy == "connection" -> "TCP"
        else -> queryType
    }

    val cleanCountryCode = countryCode.trim().uppercase().takeIf {
        it.length == 2 && it[0].isLetter() && it[1].isLetter()
    }.orEmpty()

    val flag = if (cleanCountryCode.isNotEmpty()) {
        val emoji = GeoIpLookup.countryCodeToEmoji(cleanCountryCode)
        if (emoji == "🌐") "" else emoji
    } else ""

    val appLabel = if (isUnknownApp()) unknownAppLabel else appName
    val domainTarget = !isRaw &&
        rawAddress.isNotEmpty() &&
        !AiDomainClassifier.isIpAddress(rawAddress) &&
        !rawAddress.contains(':')

    val (subPrefix, rootDom) = if (domainTarget) {
        splitDomainForDisplay(rawAddress)
    } else {
        "" to rawAddress
    }
    val favDomain = if (domainTarget) extractFaviconRootDomain(rawAddress) else null

    return DnsLogDisplayInfo(
        title = rawAddress,
        rawAddress = rawAddress,
        subdomainPrefix = subPrefix,
        rootDomain = rootDom,
        faviconDomain = favDomain,
        protocolOrType = effectiveProto,
        isRawConnection = isRaw,
        isDomainTarget = domainTarget,
        countryCode = cleanCountryCode,
        flagEmoji = flag,
        displayAppName = appLabel
    )
}
