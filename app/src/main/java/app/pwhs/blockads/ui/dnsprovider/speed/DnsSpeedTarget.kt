package app.pwhs.blockads.ui.dnsprovider.speed

import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.DnsProtocol
import app.pwhs.blockads.data.entities.DnsProvider
import app.pwhs.blockads.data.entities.DnsProviders
import app.pwhs.blockads.ui.dnsprovider.DnsProviderUiState
import app.pwhs.blockads.utils.DnsStampParser

data class DnsSpeedTarget(
    val id: String,
    val name: String,
    val protocol: DnsProtocol,
    val primary: String,
    val endpoint: String = "",
    val relay: String = "",
)

internal fun DnsProvider.asTarget(): DnsSpeedTarget {
    val url = dohUrl.orEmpty()
    val stamp = DnsStampParser.parse(url)
    val protocol = when {
        stamp != null -> stamp.protocol
        odohRelayUrl != null -> DnsProtocol.ODOH
        url.startsWith("h3://", ignoreCase = true) -> DnsProtocol.DOH3
        url.startsWith("quic://", ignoreCase = true) -> DnsProtocol.DOQ
        url.isNotEmpty() -> DnsProtocol.DOH
        else -> DnsProtocol.PLAIN
    }
    return DnsSpeedTarget(
        id = id,
        name = name,
        protocol = protocol,
        primary = stamp?.serverAddr?.takeIf { it.isNotBlank() } ?: ipAddress,
        endpoint = stamp?.url ?: url,
        relay = odohRelayUrl.orEmpty(),
    )
}

internal fun DnsProviderUiState.speedTargets(): List<DnsSpeedTarget> = buildList {
    if (isCustomDns) {
        add(
            DnsSpeedTarget(
                id = AppPreferences.CUSTOM_DNS_PROVIDER_ID,
                name = activeProviderName,
                protocol = activeProtocol,
                primary = upstreamDns,
                endpoint = when (activeProtocol) {
                    DnsProtocol.DOT, DnsProtocol.PLAIN -> ""
                    else -> dohUrl
                },
                relay = if (activeProtocol == DnsProtocol.ODOH) odohRelayUrl else "",
            )
        )
    }
    DnsProviders.ALL_PROVIDERS.mapTo(this) { it.asTarget() }
}
