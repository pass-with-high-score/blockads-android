package app.pwhs.blockads.utils

import app.pwhs.blockads.data.entities.DnsLogEntry
import app.pwhs.blockads.data.geoip.GeoIpLookup

data class DnsLogDisplayInfo(
    val title: String,
    val rawAddress: String,
    val protocolOrType: String,
    val isRawConnection: Boolean,
    val countryCode: String,
    val flagEmoji: String,
    val displayAppName: String
)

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

    val appLabel = when {
        appName.isBlank() || appName == "uid:0" || appName.equals("unknown", ignoreCase = true) -> unknownAppLabel
        appName.startsWith("uid:") -> unknownAppLabel
        else -> appName
    }

    return DnsLogDisplayInfo(
        title = rawAddress,
        rawAddress = rawAddress,
        protocolOrType = effectiveProto,
        isRawConnection = isRaw,
        countryCode = cleanCountryCode,
        flagEmoji = flag,
        displayAppName = appLabel
    )
}
