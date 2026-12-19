package app.pwhs.blockads.utils

import androidx.annotation.DrawableRes
import app.pwhs.blockads.R

data class DnsBrandMatch(
    val id: String,
    val name: String,
    @DrawableRes val iconRes: Int,
)

private data class BrandRule(
    val id: String,
    val name: String,
    @DrawableRes val iconRes: Int,
    val domainSuffixes: List<String>,
    val ips: Set<String> = emptySet(),
    val ipPrefixes: List<String> = emptyList(),
)

object DnsBrandResolver {

    private val SCHEME_PREFIXES = listOf(
        "https://", "http://", "h3://", "quic://", "tls://", "udp://", "tcp://",
    )

    private val RULES = listOf(
        BrandRule(
            id = "nextdns",
            name = "NextDNS",
            iconRes = R.drawable.ic_dns_nextdns,
            domainSuffixes = listOf("nextdns.io"),
            ips = setOf("45.90.28.0", "45.90.30.0"),
            ipPrefixes = listOf("45.90.28.", "45.90.30.", "2a07:a8c0:", "2a07:a8c1:"),
        ),
        BrandRule(
            id = "controld",
            name = "Control D",
            iconRes = R.drawable.ic_dns_controld,
            domainSuffixes = listOf("controld.com", "freedns.controld.com"),
            ips = setOf("76.76.2.0", "76.76.10.0"),
            ipPrefixes = listOf("76.76.2.", "76.76.10.", "2606:1a40:"),
        ),
        BrandRule(
            id = "adguard",
            name = "AdGuard DNS",
            iconRes = R.drawable.ic_dns_adguard,
            domainSuffixes = listOf("adguard-dns.com", "adguard.com"),
            ips = setOf(
                "94.140.14.14", "94.140.15.15", "94.140.14.15",
                "94.140.15.16", "94.140.14.140", "94.140.14.141",
            ),
            ipPrefixes = listOf("2a10:50c0:"),
        ),
        BrandRule(
            id = "cloudflare",
            name = "Cloudflare DNS",
            iconRes = R.drawable.ic_dns_cloudflare,
            domainSuffixes = listOf("cloudflare-dns.com", "one.one.one.one", "cloudflare-gateway.com"),
            ips = setOf("1.1.1.1", "1.0.0.1", "1.1.1.2", "1.0.0.2", "1.1.1.3", "1.0.0.3"),
            ipPrefixes = listOf("2606:4700:4700:"),
        ),
        BrandRule(
            id = "google",
            name = "Google DNS",
            iconRes = R.drawable.ic_brand_google,
            domainSuffixes = listOf("dns.google", "dns.google.com"),
            ips = setOf("8.8.8.8", "8.8.4.4"),
            ipPrefixes = listOf("2001:4860:4860:"),
        ),
        BrandRule(
            id = "quad9",
            name = "Quad9",
            iconRes = R.drawable.ic_dns_quad9,
            domainSuffixes = listOf("quad9.net"),
            ips = setOf(
                "9.9.9.9", "149.112.112.112",
                "9.9.9.10", "149.112.112.10",
                "9.9.9.11", "149.112.112.11",
            ),
            ipPrefixes = listOf("2620:fe:"),
        ),
        BrandRule(
            id = "opendns",
            name = "OpenDNS",
            iconRes = R.drawable.ic_dns_opendns,
            domainSuffixes = listOf("opendns.com", "umbrella.com"),
            ips = setOf(
                "208.67.222.222", "208.67.220.220",
                "208.67.222.123", "208.67.220.123",
                "208.67.222.2", "208.67.220.2",
            ),
            ipPrefixes = listOf("2620:119:35:", "2620:119:53:"),
        ),
        BrandRule(
            id = "mullvad",
            name = "Mullvad DNS",
            iconRes = R.drawable.ic_dns_mullvad,
            domainSuffixes = listOf("dns.mullvad.net", "mullvad.net"),
            ips = setOf(
                "194.242.2.2", "194.242.2.3", "194.242.2.4",
                "194.242.2.5", "194.242.2.6", "194.242.2.9",
            ),
            ipPrefixes = listOf("2a07:e340:"),
        ),
        BrandRule(
            id = "cleanbrowsing",
            name = "CleanBrowsing",
            iconRes = R.drawable.ic_dns_cleanbrowsing,
            domainSuffixes = listOf("cleanbrowsing.org"),
            ips = setOf(
                "185.228.168.9", "185.228.169.9",
                "185.228.168.10", "185.228.169.11",
                "185.228.168.168", "185.228.169.168",
            ),
            ipPrefixes = listOf("2a0d:2a00:"),
        ),
        BrandRule(
            id = "rethinkdns",
            name = "RethinkDNS",
            iconRes = R.drawable.ic_dns_rethinkdns,
            domainSuffixes = listOf("rethinkdns.com", "max.rethinkdns.com", "sky.rethinkdns.com"),
        ),
        BrandRule(
            id = "dns0",
            name = "dns0.eu",
            iconRes = R.drawable.ic_dns_dns0,
            domainSuffixes = listOf("dns0.eu"),
            ips = setOf(
                "193.110.81.0", "185.253.5.0",
                "193.110.81.1", "185.253.5.1",
                "193.110.81.9", "185.253.5.9",
            ),
            ipPrefixes = listOf("2a0f:fc80:", "2a0f:fc81:"),
        ),
        BrandRule(
            id = "dns4eu",
            name = "DNS4EU",
            iconRes = R.drawable.ic_dns_dns4eu,
            domainSuffixes = listOf("joindns4.eu", "dns4eu.eu"),
            ips = setOf(
                "86.54.11.1", "86.54.11.100",
                "86.54.11.11", "86.54.11.12",
                "86.54.11.13", "86.54.11.200",
            ),
            ipPrefixes = listOf("2a13:1001:"),
        ),
        BrandRule(
            id = "dnsbunker",
            name = "DNSBunker",
            iconRes = R.drawable.ic_dns_dnsbunker,
            domainSuffixes = listOf("dnsbunker.org"),
            ips = setOf("185.250.250.61", "185.250.250.62"),
        ),
        BrandRule(
            id = "wikimedia",
            name = "Wikimedia DNS",
            iconRes = R.drawable.ic_dns_wikimedia,
            domainSuffixes = listOf("wikimedia-dns.org"),
            ips = setOf("185.71.138.138"),
            ipPrefixes = listOf("2001:67c:930:"),
        ),
        BrandRule(
            id = "libredns",
            name = "LibreDNS",
            iconRes = R.drawable.ic_dns_libredns,
            domainSuffixes = listOf("libredns.gr"),
            ips = setOf("116.202.176.26"),
        ),
        BrandRule(
            id = "alidns",
            name = "AliDNS",
            iconRes = R.drawable.ic_dns_alidns,
            domainSuffixes = listOf("alidns.com"),
            ips = setOf("223.5.5.5", "223.6.6.6"),
            ipPrefixes = listOf("2400:3200:"),
        ),
        BrandRule(
            id = "dnspod",
            name = "DNSPod",
            iconRes = R.drawable.ic_dns_dnspod,
            domainSuffixes = listOf("dnspod.pub", "doh.pub", "dot.pub"),
            ips = setOf("119.29.29.29", "182.254.116.116"),
            ipPrefixes = listOf("2402:4e00:"),
        ),
        BrandRule(
            id = "yandex",
            name = "Yandex DNS",
            iconRes = R.drawable.ic_dns_yandex,
            domainSuffixes = listOf("dns.yandex.net", "dns.yandex.ru", "yandex.net"),
            ips = setOf("77.88.8.8", "77.88.8.1", "77.88.8.88", "77.88.8.2", "77.88.8.7", "77.88.8.3"),
            ipPrefixes = listOf("2a02:6b8:"),
        ),
        BrandRule(
            id = "cira",
            name = "CIRA Canadian Shield",
            iconRes = R.drawable.ic_dns_cira,
            domainSuffixes = listOf("canadianshield.cira.ca"),
            ips = setOf(
                "149.112.121.10", "149.112.122.10",
                "149.112.121.20", "149.112.122.20",
                "149.112.121.30", "149.112.122.30",
            ),
            ipPrefixes = listOf("2620:10a:80bb:", "2620:10a:80bc:"),
        ),
        BrandRule(
            id = "dnswatch",
            name = "DNS.WATCH",
            iconRes = R.drawable.ic_dns_dnswatch,
            domainSuffixes = listOf("dns.watch"),
            ips = setOf("84.200.69.80", "84.200.70.40"),
            ipPrefixes = listOf("2001:1608:10:25:"),
        ),
        BrandRule(
            id = "comodo",
            name = "Comodo Secure DNS",
            iconRes = R.drawable.ic_dns_comodo,
            domainSuffixes = listOf("comododns.com"),
            ips = setOf("8.26.56.26", "8.20.247.20"),
        ),
        BrandRule(
            id = "he",
            name = "Hurricane Electric DNS",
            iconRes = R.drawable.ic_dns_he,
            domainSuffixes = listOf("he.net"),
            ips = setOf("74.82.42.42"),
            ipPrefixes = listOf("2001:470:20:"),
        ),
    )

    fun resolve(vararg inputs: String?): DnsBrandMatch? {
        for (raw in inputs) {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) continue

            val candidates = extractCandidates(trimmed)
            for (candidate in candidates) {
                matchCandidate(candidate)?.let { return it }
            }
        }
        return null
    }

    private fun extractCandidates(input: String): List<String> {
        if (DnsStampParser.isStamp(input)) {
            val parsed = DnsStampParser.parse(input) ?: return emptyList()
            return buildList {
                if (parsed.hostname.isNotBlank()) add(normalizeHost(parsed.hostname))
                if (parsed.url.isNotBlank()) add(normalizeHost(parsed.url))
                if (parsed.serverAddr.isNotBlank()) add(normalizeHost(parsed.serverAddr))
            }.filter { it.isNotEmpty() }.distinct()
        }
        val normalized = normalizeHost(input)
        return if (normalized.isNotEmpty()) listOf(normalized) else emptyList()
    }

    private fun normalizeHost(raw: String): String {
        var value = raw.trim().lowercase()
        for (prefix in SCHEME_PREFIXES) {
            if (value.startsWith(prefix)) {
                value = value.removePrefix(prefix)
                break
            }
        }
        value = value.substringBefore('/').substringBefore('?').substringBefore('#').trim()
        if (value.isEmpty()) return ""

        // Strip port safely without truncating raw IPv6 literals.
        value = when {
            value.startsWith("[") -> value.substringAfter('[').substringBefore(']')
            value.count { it == ':' } == 1 -> value.substringBefore(':')
            else -> value
        }
        return value.trimEnd('.')
    }

    private fun matchCandidate(candidate: String): DnsBrandMatch? {
        for (rule in RULES) {
            val ipHit = candidate in rule.ips ||
                rule.ipPrefixes.any { candidate.startsWith(it) }
            val domainHit = rule.domainSuffixes.any { suffix ->
                candidate == suffix || candidate.endsWith(".$suffix")
            }
            if (ipHit || domainHit) {
                return DnsBrandMatch(id = rule.id, name = rule.name, iconRes = rule.iconRes)
            }
        }
        return null
    }
}
