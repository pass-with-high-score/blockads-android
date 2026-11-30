package app.pwhs.blockads.data.entities

import androidx.annotation.DrawableRes
import app.pwhs.blockads.R

data class DnsProvider(
    val id: String,
    val name: String,
    val category: DnsCategory,
    val ipAddress: String,
    val dohUrl: String? = null,
    val description: String,
    @DrawableRes val iconRes: Int? = null,
    val odohRelayUrl: String? = null
)

enum class DnsCategory {
    STANDARD,
    PRIVACY,
    UNCENSORED,
    FAMILY,
    CUSTOM
}

object DnsProviders {
    val SYSTEM = DnsProvider(
        id = "system",
        name = "System Default",
        category = DnsCategory.STANDARD,
        ipAddress = "0.0.0.0", // Dynamically resolved at runtime
        dohUrl = null,
        description = "Use your network's default DNS servers",
        iconRes = R.drawable.ic_dns_system
    )

    val GOOGLE = DnsProvider(
        id = "google",
        name = "Google DNS",
        category = DnsCategory.STANDARD,
        ipAddress = "8.8.8.8",
        dohUrl = "https://dns.google/dns-query",
        description = "Fast and reliable DNS service by Google",
        iconRes = R.drawable.ic_brand_google
    )

    val CLOUDFLARE = DnsProvider(
        id = "cloudflare",
        name = "Cloudflare DNS",
        category = DnsCategory.PRIVACY,
        ipAddress = "1.1.1.1",
        dohUrl = "https://cloudflare-dns.com/dns-query",
        description = "Privacy-focused, fastest DNS resolver",
        iconRes = R.drawable.ic_dns_cloudflare
    )

    val CLOUDFLARE_ODOH = DnsProvider(
        id = "cloudflare_odoh",
        name = "Cloudflare (ODoH)",
        category = DnsCategory.PRIVACY,
        ipAddress = "1.1.1.1",
        dohUrl = "https://odoh.cloudflare-dns.com/dns-query",
        odohRelayUrl = "https://odoh-relay.edgecompute.app/",
        description = "Oblivious DoH separating IP from DNS queries via Fastly relay",
        iconRes = R.drawable.ic_dns_cloudflare
    )

    val ADGUARD = DnsProvider(
        id = "adguard",
        name = "AdGuard DNS",
        category = DnsCategory.PRIVACY,
        ipAddress = "94.140.14.14",
        dohUrl = "https://dns.adguard-dns.com/dns-query",
        description = "Blocks ads and trackers at DNS level",
        iconRes = R.drawable.ic_dns_adguard
    )

    val QUAD9 = DnsProvider(
        id = "quad9",
        name = "Quad9",
        category = DnsCategory.PRIVACY,
        ipAddress = "9.9.9.9",
        dohUrl = "https://dns.quad9.net/dns-query",
        description = "Security and privacy-focused DNS",
        iconRes = R.drawable.ic_dns_quad9
    )

    val QUAD9_DOQ = DnsProvider(
        id = "quad9_doq",
        name = "Quad9 (DoQ)",
        category = DnsCategory.PRIVACY,
        ipAddress = "9.9.9.9",
        dohUrl = "quic://dns.quad9.net",
        description = "Security and privacy-focused DNS over QUIC",
        iconRes = R.drawable.ic_dns_quad9
    )

    val OPENDNS = DnsProvider(
        id = "opendns",
        name = "OpenDNS",
        category = DnsCategory.STANDARD,
        ipAddress = "208.67.222.222",
        dohUrl = "https://doh.opendns.com/dns-query",
        description = "Reliable DNS with optional content filtering",
        iconRes = R.drawable.ic_dns_opendns
    )

    val OPENDNS_FAMILY = DnsProvider(
        id = "opendns_family",
        name = "OpenDNS Family Shield",
        category = DnsCategory.FAMILY,
        ipAddress = "208.67.222.123",
        dohUrl = "https://doh.familyshield.opendns.com/dns-query",
        description = "Family-safe DNS blocking adult content",
        iconRes = R.drawable.ic_dns_opendns
    )

    val CLOUDFLARE_FAMILY = DnsProvider(
        id = "cloudflare_family",
        name = "Cloudflare Family",
        category = DnsCategory.FAMILY,
        ipAddress = "1.1.1.3",
        dohUrl = "https://family.cloudflare-dns.com/dns-query",
        description = "Cloudflare DNS with malware and adult content blocking",
        iconRes = R.drawable.ic_dns_cloudflare
    )

    val DNSBUNKER = DnsProvider(
        id = "dnsbunker",
        name = "DNSBunker",
        category = DnsCategory.PRIVACY,
        ipAddress = "185.250.250.61",
        dohUrl = "https://dnsbunker.org/dns-query",
        description = "Encrypted DNS from Germany with Hagezi ad, tracker & threat blocking",
        iconRes = R.drawable.ic_dns_dnsbunker
    )

    val DNSBUNKER_DOQ = DnsProvider(
        id = "dnsbunker_doq",
        name = "DNSBunker (DoQ)",
        category = DnsCategory.PRIVACY,
        ipAddress = "185.250.250.61",
        dohUrl = "quic://dnsbunker.org",
        description = "DNS over QUIC from Germany with Hagezi ad & threat blocking",
        iconRes = R.drawable.ic_dns_dnsbunker
    )

    val CLOUDFLARE_H3 = DnsProvider(
        id = "cloudflare_h3",
        name = "Cloudflare (HTTP/3)",
        category = DnsCategory.PRIVACY,
        ipAddress = "1.1.1.1",
        dohUrl = "h3://cloudflare-dns.com/dns-query",
        description = "Next-gen DNS over HTTP/3 (QUIC) by Cloudflare",
        iconRes = R.drawable.ic_dns_cloudflare
    )

    val GOOGLE_H3 = DnsProvider(
        id = "google_h3",
        name = "Google (HTTP/3)",
        category = DnsCategory.STANDARD,
        ipAddress = "8.8.8.8",
        dohUrl = "h3://dns.google/dns-query",
        description = "Fast DNS over HTTP/3 by Google",
        iconRes = R.drawable.ic_brand_google
    )

    val ADGUARD_STAMP = DnsProvider(
        id = "adguard_stamp",
        name = "AdGuard (DNS Stamp)",
        category = DnsCategory.PRIVACY,
        ipAddress = "94.140.14.14",
        dohUrl = "sdns://BAEAAAAAAAAADDk0LjE0MC4xNC4xNAATZG5zLmFkZ3VhcmQtZG5zLmNvbQ",
        description = "AdGuard DNS loaded from official DNS Stamp (sdns://)",
        iconRes = R.drawable.ic_dns_adguard
    )

    val CLOUDFLARE_STAMP = DnsProvider(
        id = "cloudflare_stamp",
        name = "Cloudflare (DNS Stamp)",
        category = DnsCategory.PRIVACY,
        ipAddress = "1.1.1.1",
        dohUrl = "sdns://AgMAAAAAAAAABzEuMS4xLjEAEmNsb3VkZmxhcmUtZG5zLmNvbQovZG5zLXF1ZXJ5",
        description = "Cloudflare DNS loaded from official DNS Stamp (sdns://)",
        iconRes = R.drawable.ic_dns_cloudflare
    )

    val ADGUARD_DOQ = DnsProvider(
        id = "adguard_doq",
        name = "AdGuard DNS (DoQ)",
        category = DnsCategory.PRIVACY,
        ipAddress = "94.140.14.14",
        dohUrl = "quic://dns.adguard-dns.com",
        description = "AdGuard DNS over QUIC blocking ads, trackers & phishing",
        iconRes = R.drawable.ic_dns_adguard
    )

    val ADGUARD_UNFILTERED = DnsProvider(
        id = "adguard_unfiltered",
        name = "AdGuard Unfiltered",
        category = DnsCategory.STANDARD,
        ipAddress = "94.140.14.140",
        dohUrl = "https://unfiltered.adguard-dns.com/dns-query",
        description = "Non-filtering, privacy-respecting DoH resolver by AdGuard",
        iconRes = R.drawable.ic_dns_adguard
    )

    val ADGUARD_FAMILY = DnsProvider(
        id = "adguard_family",
        name = "AdGuard Family",
        category = DnsCategory.FAMILY,
        ipAddress = "94.140.14.15",
        dohUrl = "https://family.adguard-dns.com/dns-query",
        description = "Blocks ads, trackers, adult sites & enforces SafeSearch",
        iconRes = R.drawable.ic_dns_adguard
    )

    val ADGUARD_FAMILY_DOQ = DnsProvider(
        id = "adguard_family_doq",
        name = "AdGuard Family (DoQ)",
        category = DnsCategory.FAMILY,
        ipAddress = "94.140.14.15",
        dohUrl = "quic://family.adguard-dns.com",
        description = "AdGuard Family protection over DNS-over-QUIC",
        iconRes = R.drawable.ic_dns_adguard
    )

    val CLOUDFLARE_SECURITY = DnsProvider(
        id = "cloudflare_security",
        name = "Cloudflare Security",
        category = DnsCategory.PRIVACY,
        ipAddress = "1.1.1.2",
        dohUrl = "https://security.cloudflare-dns.com/dns-query",
        description = "Cloudflare 1.1.1.2 blocking malware and phishing",
        iconRes = R.drawable.ic_dns_cloudflare
    )

    val CONTROLD_UNFILTERED = DnsProvider(
        id = "controld_unfiltered",
        name = "Control D Unfiltered",
        category = DnsCategory.STANDARD,
        ipAddress = "76.76.2.0",
        dohUrl = "https://freedns.controld.com/p0",
        description = "Fast, uncensored Control D public resolver",
        iconRes = R.drawable.ic_dns_system
    )

    val CONTROLD_MALWARE = DnsProvider(
        id = "controld_malware",
        name = "Control D Malware",
        category = DnsCategory.PRIVACY,
        ipAddress = "76.76.2.1",
        dohUrl = "https://freedns.controld.com/p1",
        description = "Control D DNS blocking malware & phishing",
        iconRes = R.drawable.ic_dns_system
    )

    val CONTROLD_ADS = DnsProvider(
        id = "controld_ads",
        name = "Control D Ads & Trackers",
        category = DnsCategory.PRIVACY,
        ipAddress = "76.76.2.2",
        dohUrl = "https://freedns.controld.com/p2",
        description = "Control D DNS blocking malware, ads, and trackers",
        iconRes = R.drawable.ic_dns_system
    )

    val CONTROLD_FAMILY = DnsProvider(
        id = "controld_family",
        name = "Control D Family",
        category = DnsCategory.FAMILY,
        ipAddress = "76.76.2.4",
        dohUrl = "https://freedns.controld.com/family",
        description = "Control D DNS blocking malware, ads, and adult content",
        iconRes = R.drawable.ic_dns_system
    )

    val CLEANBROWSING_SECURITY = DnsProvider(
        id = "cleanbrowsing_security",
        name = "CleanBrowsing Security",
        category = DnsCategory.PRIVACY,
        ipAddress = "185.228.168.9",
        dohUrl = "https://doh.cleanbrowsing.org/doh/security-filter/",
        description = "Blocks phishing, malware, and spam domains",
        iconRes = R.drawable.ic_dns_system
    )

    val CLEANBROWSING_ADULT = DnsProvider(
        id = "cleanbrowsing_adult",
        name = "CleanBrowsing Adult Filter",
        category = DnsCategory.FAMILY,
        ipAddress = "185.228.168.10",
        dohUrl = "https://doh.cleanbrowsing.org/doh/adult-filter/",
        description = "Blocks adult websites, malware, and phishing domains",
        iconRes = R.drawable.ic_dns_system
    )

    val CLEANBROWSING_FAMILY = DnsProvider(
        id = "cleanbrowsing_family",
        name = "CleanBrowsing Family",
        category = DnsCategory.FAMILY,
        ipAddress = "185.228.168.168",
        dohUrl = "https://doh.cleanbrowsing.org/doh/family-filter/",
        description = "Blocks adult content, proxies, phishing & enforces SafeSearch",
        iconRes = R.drawable.ic_dns_system
    )

    val NEXTDNS = DnsProvider(
        id = "nextdns",
        name = "NextDNS Public",
        category = DnsCategory.PRIVACY,
        ipAddress = "45.90.28.0",
        dohUrl = "https://dns.nextdns.io/dns-query",
        description = "Anycast encrypted DoH resolver by NextDNS",
        iconRes = R.drawable.ic_dns_system
    )

    val DNS_SB = DnsProvider(
        id = "dns_sb",
        name = "DNS.SB",
        category = DnsCategory.PRIVACY,
        ipAddress = "185.222.222.222",
        dohUrl = "https://doh.dns.sb/dns-query",
        description = "No-log, privacy-focused Anycast DoH resolver",
        iconRes = R.drawable.ic_dns_system
    )

    val LIBREDNS = UncensoredDnsProviders.LIBREDNS
    val UNCENSOREDDNS = UncensoredDnsProviders.UNCENSOREDDNS
    val UNCENSOREDDNS_UNICAST = UncensoredDnsProviders.UNCENSOREDDNS_UNICAST
    val DIGITALE_GESELLSCHAFT = UncensoredDnsProviders.DIGITALE_GESELLSCHAFT
    val NJALLA = UncensoredDnsProviders.NJALLA
    val MULLVAD_UNCENSORED = UncensoredDnsProviders.MULLVAD_UNCENSORED
    val APPLIED_PRIVACY = UncensoredDnsProviders.APPLIED_PRIVACY
    val QUAD101 = UncensoredDnsProviders.QUAD101

    val LIBREDNS_NOADS = DnsProvider(
        id = "libredns_noads",
        name = "LibreDNS (No-Ads)",
        category = DnsCategory.PRIVACY,
        ipAddress = "116.202.176.26",
        dohUrl = "https://doh.libredns.gr/noads",
        description = "LibreDNS blocking ads, trackers & malware",
        iconRes = R.drawable.ic_dns_system
    )

    val FFMUC = DnsProvider(
        id = "ffmuc",
        name = "FFMUC DNS",
        category = DnsCategory.PRIVACY,
        ipAddress = "5.1.66.255",
        dohUrl = "https://doh.ffmuc.net/dns-query",
        description = "Freifunk Munich community-run, no-log DoH resolver",
        iconRes = R.drawable.ic_dns_system
    )

    val FFMUC_DOQ = DnsProvider(
        id = "ffmuc_doq",
        name = "FFMUC DNS (DoQ)",
        category = DnsCategory.PRIVACY,
        ipAddress = "5.1.66.255",
        dohUrl = "quic://doq.ffmuc.net",
        description = "Freifunk Munich community DNS over QUIC",
        iconRes = R.drawable.ic_dns_system
    )

    val DNSFORGE = DnsProvider(
        id = "dnsforge",
        name = "dnsforge.de",
        category = DnsCategory.PRIVACY,
        ipAddress = "176.9.93.198",
        dohUrl = "https://dnsforge.de/dns-query",
        description = "German ad, tracker & malware blocking DoH resolver",
        iconRes = R.drawable.ic_dns_system
    )

    val WIKIMEDIA = DnsProvider(
        id = "wikimedia",
        name = "Wikimedia DNS",
        category = DnsCategory.PRIVACY,
        ipAddress = "185.71.138.138",
        dohUrl = "https://wikimedia-dns.org/dns-query",
        description = "Privacy-focused non-filtering DoH by Wikimedia Foundation",
        iconRes = R.drawable.ic_dns_system
    )

    val TIARAP = DnsProvider(
        id = "tiarap",
        name = "Tiarap Public DNS",
        category = DnsCategory.PRIVACY,
        ipAddress = "174.138.29.175",
        dohUrl = "https://doh.tiar.app/dns-query",
        description = "Singapore-based DoH resolver with ad & tracker filtering",
        iconRes = R.drawable.ic_dns_system
    )

    val ALIDNS = DnsProvider(
        id = "alidns",
        name = "AliDNS",
        category = DnsCategory.STANDARD,
        ipAddress = "223.5.5.5",
        dohUrl = "https://dns.alidns.com/dns-query",
        description = "Fast Anycast DoH resolver by Alibaba Cloud",
        iconRes = R.drawable.ic_dns_system
    )

    val ALIDNS_DOQ = DnsProvider(
        id = "alidns_doq",
        name = "AliDNS (DoQ)",
        category = DnsCategory.STANDARD,
        ipAddress = "223.5.5.5",
        dohUrl = "quic://dns.alidns.com:853",
        description = "Alibaba Cloud DNS over QUIC",
        iconRes = R.drawable.ic_dns_system
    )

    val DNSPOD = DnsProvider(
        id = "dnspod",
        name = "DNSPod Public DNS",
        category = DnsCategory.STANDARD,
        ipAddress = "119.29.29.29",
        dohUrl = "https://dns.pub/dns-query",
        description = "Fast Anycast DoH resolver operated by DNSPod",
        iconRes = R.drawable.ic_dns_system
    )

    val ALL_PROVIDERS = listOf(
        SYSTEM,
        ADGUARD,
        ADGUARD_DOQ,
        ADGUARD_STAMP,
        ADGUARD_UNFILTERED,
        ADGUARD_FAMILY,
        ADGUARD_FAMILY_DOQ,
        CLOUDFLARE,
        CLOUDFLARE_H3,
        CLOUDFLARE_STAMP,
        CLOUDFLARE_ODOH,
        CLOUDFLARE_SECURITY,
        CLOUDFLARE_FAMILY,
        CONTROLD_UNFILTERED,
        CONTROLD_MALWARE,
        CONTROLD_ADS,
        CONTROLD_FAMILY,
        CLEANBROWSING_SECURITY,
        CLEANBROWSING_ADULT,
        CLEANBROWSING_FAMILY,
        DNSBUNKER,
        DNSBUNKER_DOQ,
        DNS_SB,
        DNSFORGE,
        FFMUC,
        FFMUC_DOQ,
        GOOGLE,
        GOOGLE_H3,
        LIBREDNS,
        LIBREDNS_NOADS,
        UNCENSOREDDNS,
        UNCENSOREDDNS_UNICAST,
        DIGITALE_GESELLSCHAFT,
        NJALLA,
        MULLVAD_UNCENSORED,
        APPLIED_PRIVACY,
        QUAD101,
        NEXTDNS,
        OPENDNS,
        OPENDNS_FAMILY,
        QUAD9,
        QUAD9_DOQ,
        TIARAP,
        WIKIMEDIA,
        ALIDNS,
        ALIDNS_DOQ,
        DNSPOD
    )

    fun getById(id: String): DnsProvider? = ALL_PROVIDERS.find { it.id == id }

    fun getByIp(ip: String): DnsProvider? = ALL_PROVIDERS.find { it.ipAddress == ip }

    private val SECONDARY_IPS = mapOf(
        QUAD9.id to "149.112.112.112", QUAD9_DOQ.id to "149.112.112.112",
        CLOUDFLARE.id to "1.0.0.1", CLOUDFLARE_H3.id to "1.0.0.1",
        CLOUDFLARE_STAMP.id to "1.0.0.1", CLOUDFLARE_ODOH.id to "1.0.0.1",
        CLOUDFLARE_SECURITY.id to "1.0.0.2", CLOUDFLARE_FAMILY.id to "1.0.0.3",
        ADGUARD.id to "94.140.14.15", ADGUARD_DOQ.id to "94.140.14.15", ADGUARD_STAMP.id to "94.140.14.15",
        ADGUARD_UNFILTERED.id to "94.140.14.141", ADGUARD_FAMILY.id to "94.140.15.16", ADGUARD_FAMILY_DOQ.id to "94.140.15.16",
        GOOGLE.id to "8.8.4.4", GOOGLE_H3.id to "8.8.4.4",
        OPENDNS.id to "208.67.220.220", OPENDNS_FAMILY.id to "208.67.220.123",
        DNSBUNKER.id to "185.250.250.62", DNSBUNKER_DOQ.id to "185.250.250.62",
        CONTROLD_UNFILTERED.id to "76.76.10.0", CONTROLD_MALWARE.id to "76.76.10.1",
        CONTROLD_ADS.id to "76.76.10.2", CONTROLD_FAMILY.id to "76.76.10.4",
        CLEANBROWSING_SECURITY.id to "185.228.169.9", CLEANBROWSING_ADULT.id to "185.228.169.10", CLEANBROWSING_FAMILY.id to "185.228.169.168",
        NEXTDNS.id to "45.90.30.0", DNS_SB.id to "45.11.45.11",
        FFMUC.id to "185.150.99.255", FFMUC_DOQ.id to "185.150.99.255",
        DNSFORGE.id to "176.9.1.117", ALIDNS.id to "223.6.6.6", ALIDNS_DOQ.id to "223.6.6.6",
        DNSPOD.id to "119.28.28.28", DIGITALE_GESELLSCHAFT.id to "185.95.218.43", QUAD101.id to "101.102.103.104"
    )

    fun getSecondaryIp(provider: DnsProvider): String? = SECONDARY_IPS[provider.id]
}
