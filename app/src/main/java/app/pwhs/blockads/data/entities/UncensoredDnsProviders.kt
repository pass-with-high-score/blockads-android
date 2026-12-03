package app.pwhs.blockads.data.entities

import app.pwhs.blockads.R

/**
 * Curated uncensored, no-filter, and zero-log public DNS resolvers for bypassing ISP/network DNS censorship.
 */
internal object UncensoredDnsProviders {
    val LIBREDNS = DnsProvider(
        id = "libredns",
        name = "LibreDNS",
        category = DnsCategory.UNCENSORED,
        ipAddress = "116.202.176.26",
        dohUrl = "https://doh.libredns.gr/dns-query",
        description = "Open, uncensored, no-log DoH resolver in Germany",
        iconRes = R.drawable.ic_dns_system
    )

    val UNCENSOREDDNS = DnsProvider(
        id = "uncensoreddns",
        name = "UncensoredDNS (Anycast)",
        category = DnsCategory.UNCENSORED,
        ipAddress = "91.239.100.100",
        dohUrl = "https://anycast.uncensoreddns.org/dns-query",
        description = "Uncensored, zero-log Danish DNS resolver (DoH/DoT)",
        iconRes = R.drawable.ic_dns_system
    )

    val UNCENSOREDDNS_UNICAST = DnsProvider(
        id = "uncensoreddns_unicast",
        name = "UncensoredDNS (Unicast)",
        category = DnsCategory.UNCENSORED,
        ipAddress = "89.233.43.71",
        dohUrl = "https://unicast.uncensoreddns.org/dns-query",
        description = "Uncensored direct Copenhagen resolver, no filtering or logging",
        iconRes = R.drawable.ic_dns_system
    )

    val DIGITALE_GESELLSCHAFT = DnsProvider(
        id = "digitale_gesellschaft",
        name = "Digitale Gesellschaft (CH)",
        category = DnsCategory.UNCENSORED,
        ipAddress = "185.95.218.42",
        dohUrl = "https://dns.digitale-gesellschaft.ch/dns-query",
        description = "Swiss non-profit uncensored DoH/DoT resolver, no filtering",
        iconRes = R.drawable.ic_dns_system
    )

    val NJALLA = DnsProvider(
        id = "njalla",
        name = "Njalla DNS",
        category = DnsCategory.UNCENSORED,
        ipAddress = "95.215.19.53",
        dohUrl = "https://dns.njal.la/dns-query",
        description = "Privacy-preserving uncensored DNS resolver (Sweden)",
        iconRes = R.drawable.ic_dns_system
    )

    val MULLVAD_UNCENSORED = DnsProvider(
        id = "mullvad_uncensored",
        name = "Mullvad DNS (Uncensored)",
        category = DnsCategory.UNCENSORED,
        ipAddress = "194.242.2.2",
        dohUrl = "https://dns.mullvad.net/dns-query",
        description = "Unfiltered, no-log DoH resolver by Mullvad VPN",
        iconRes = R.drawable.ic_dns_system
    )

    val APPLIED_PRIVACY = DnsProvider(
        id = "applied_privacy",
        name = "Applied Privacy DNS",
        category = DnsCategory.UNCENSORED,
        ipAddress = "146.255.56.98",
        dohUrl = "https://doh.applied-privacy.net/query",
        description = "Austrian no-log, censorship-free DNS resolver (DoH)",
        iconRes = R.drawable.ic_dns_system
    )

    val QUAD101 = DnsProvider(
        id = "quad101",
        name = "Quad101 (TWNIC)",
        category = DnsCategory.UNCENSORED,
        ipAddress = "101.101.101.101",
        dohUrl = "https://dns.twnic.tw/dns-query",
        description = "TWNIC fast unfiltered anycast DNS resolver",
        iconRes = R.drawable.ic_dns_system
    )

    val ALL = listOf(
        LIBREDNS,
        UNCENSOREDDNS,
        UNCENSOREDDNS_UNICAST,
        DIGITALE_GESELLSCHAFT,
        NJALLA,
        MULLVAD_UNCENSORED,
        APPLIED_PRIVACY,
        QUAD101
    )
}
