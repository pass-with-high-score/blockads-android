package app.pwhs.blockads.utils

import app.pwhs.blockads.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DnsBrandResolverTest {

    @Test
    fun `matches DoH URLs with custom profile paths`() {
        val nextDns = DnsBrandResolver.resolve("https://dns.nextdns.io/abc123")
        assertNotNull(nextDns)
        assertEquals("NextDNS", nextDns?.name)
        assertEquals(R.drawable.ic_dns_nextdns, nextDns?.iconRes)

        val controlD = DnsBrandResolver.resolve("https://freedns.controld.com/p2")
        assertEquals("Control D", controlD?.name)
        assertEquals(R.drawable.ic_dns_controld, controlD?.iconRes)

        val adguard = DnsBrandResolver.resolve("https://d.adguard-dns.com/dns-query/xyz")
        assertEquals("AdGuard DNS", adguard?.name)
        assertEquals(R.drawable.ic_dns_adguard, adguard?.iconRes)

        val rethink = DnsBrandResolver.resolve("https://sky.rethinkdns.com/1:AAQAAg==")
        assertEquals("RethinkDNS", rethink?.name)
        assertEquals(R.drawable.ic_dns_rethinkdns, rethink?.iconRes)

        val dns0 = DnsBrandResolver.resolve("https://zero.dns0.eu/abc123")
        assertEquals("dns0.eu", dns0?.name)
        assertEquals(R.drawable.ic_dns_dns0, dns0?.iconRes)
    }

    @Test
    fun `matches DoT, DoQ and DoH3 endpoints and strips ports safely`() {
        assertEquals("Mullvad DNS", DnsBrandResolver.resolve("quic://dns.mullvad.net")?.name)
        assertEquals("Google DNS", DnsBrandResolver.resolve("h3://dns.google/dns-query")?.name)
        assertEquals("NextDNS", DnsBrandResolver.resolve("tls://abc123.dns.nextdns.io")?.name)
        assertEquals("AdGuard DNS", DnsBrandResolver.resolve("dns.adguard-dns.com:853")?.name)
        assertEquals("CleanBrowsing", DnsBrandResolver.resolve("family-filter-dns.cleanbrowsing.org")?.name)
        assertEquals("DNS4EU", DnsBrandResolver.resolve("protective.joindns4.eu")?.name)
        assertEquals("Wikimedia DNS", DnsBrandResolver.resolve("https://wikimedia-dns.org/dns-query")?.name)
        assertEquals("LibreDNS", DnsBrandResolver.resolve("https://doh.libredns.gr/ads")?.name)
        assertEquals("CIRA Canadian Shield", DnsBrandResolver.resolve("https://protected.canadianshield.cira.ca/dns-query")?.name)
        assertEquals("DNS.WATCH", DnsBrandResolver.resolve("resolver2.dns.watch")?.name)
    }

    @Test
    fun `matches plain IPv4 and IPv6 addresses including bracketed ports`() {
        assertEquals("Cloudflare DNS", DnsBrandResolver.resolve("1.1.1.2")?.name)
        assertEquals("NextDNS", DnsBrandResolver.resolve("45.90.28.0")?.name)
        assertEquals("Control D", DnsBrandResolver.resolve("76.76.2.1")?.name)
        assertEquals("Mullvad DNS", DnsBrandResolver.resolve("194.242.2.4")?.name)
        assertEquals("AliDNS", DnsBrandResolver.resolve("223.5.5.5")?.name)
        assertEquals("DNSPod", DnsBrandResolver.resolve("119.29.29.29")?.name)
        assertEquals("Yandex DNS", DnsBrandResolver.resolve("77.88.8.88")?.name)
        assertEquals("Comodo Secure DNS", DnsBrandResolver.resolve("8.26.56.26")?.name)
        assertEquals("Hurricane Electric DNS", DnsBrandResolver.resolve("74.82.42.42")?.name)
        assertEquals("Cloudflare DNS", DnsBrandResolver.resolve("2606:4700:4700::1111")?.name)
        assertEquals("NextDNS", DnsBrandResolver.resolve("[2a07:a8c0::]:53")?.name)
    }

    @Test
    fun `matches sdns DNS stamps`() {
        val cloudflareStamp = "sdns://AgMAAAAAAAAABzEuMS4xLjEAEmNsb3VkZmxhcmUtZG5zLmNvbQovZG5zLXF1ZXJ5"
        assertEquals("Cloudflare DNS", DnsBrandResolver.resolve(cloudflareStamp)?.name)

        val adguardStamp = "sdns://BAEAAAAAAAAADDk0LjE0MC4xNC4xNAATZG5zLmFkZ3VhcmQtZG5zLmNvbQ"
        assertEquals("AdGuard DNS", DnsBrandResolver.resolve(adguardStamp)?.name)
    }

    @Test
    fun `returns null for unknown domains, LAN IPs and substring spoofs`() {
        assertNull(DnsBrandResolver.resolve("https://dns.myhome.example/dns-query"))
        assertNull(DnsBrandResolver.resolve("192.168.1.1"))
        assertNull(DnsBrandResolver.resolve("my-nextdns.io.evil.com"))
        assertNull(DnsBrandResolver.resolve("notgoogle.com"))
        assertNull(DnsBrandResolver.resolve("   ", null))
    }

    @Test
    fun `falls back to later inputs when earlier input is blank or unrecognized`() {
        assertEquals(
            "NextDNS",
            DnsBrandResolver.resolve("", "https://custom.local/dns-query", "45.90.28.0")?.name
        )
    }
}
