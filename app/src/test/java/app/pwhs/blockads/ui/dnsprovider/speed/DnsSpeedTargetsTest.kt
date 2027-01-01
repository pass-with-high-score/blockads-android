package app.pwhs.blockads.ui.dnsprovider.speed

import app.pwhs.blockads.data.entities.DnsProtocol
import app.pwhs.blockads.data.entities.DnsProviders
import app.pwhs.blockads.ui.dnsprovider.DnsProviderUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsSpeedTargetsTest {
    @Test
    fun `each built-in measures only the protocol shown on its row`() {
        val targets = DnsProviderUiState().speedTargets()
        assertEquals(DnsProviders.ALL_PROVIDERS.map { it.asTarget() }, targets)
        assertEquals(DnsProtocol.DOH, targets.single { it.id == DnsProviders.GOOGLE.id }.protocol)
    }

    @Test
    fun `custom DNS adds just its configured protocol even for the same brand`() {
        val builtIns = DnsProviderUiState().speedTargets()
        for (protocol in DnsProtocol.entries) {
            val targets = DnsProviderUiState(
                isCustomDns = true, activeProviderName = DnsProviders.GOOGLE.name, activeProtocol = protocol,
            ).speedTargets()
            assertEquals(protocol, targets.single { it !in builtIns }.protocol)
            assertEquals(builtIns.size + 1, targets.size)
        }
    }

    @Test
    fun `built-ins include stamps and relay`() {
        val targets = DnsProviderUiState().speedTargets()
        assertEquals(targets.size, targets.distinctBy { it.id }.size)
        assertTrue(targets.map { it.id }.containsAll(DnsProviders.ALL_PROVIDERS.map { it.id }))
        val stamp = targets.single { it.id == DnsProviders.ADGUARD_STAMP.id }
        assertEquals(DnsProtocol.DOQ, stamp.protocol)
        assertEquals("quic://dns.adguard-dns.com", stamp.endpoint)
        assertEquals(DnsProviders.CLOUDFLARE.dohUrl, DnsProviders.CLOUDFLARE_STAMP.asTarget().endpoint)
        assertEquals(DnsProtocol.DOH3, DnsProviders.GOOGLE_H3.asTarget().protocol)
        assertEquals(DnsProviders.CLOUDFLARE_ODOH.odohRelayUrl, DnsProviders.CLOUDFLARE_ODOH.asTarget().relay)
    }

    @Test
    fun `custom DoT keeps its port and ignores previous DoH url and relay`() {
        val state = DnsProviderUiState(
            isCustomDns = true, activeProtocol = DnsProtocol.DOT, upstreamDns = "dns.example:8853",
            dohUrl = "https://previous.example/dns-query", odohRelayUrl = "https://relay.example"
        )
        val custom = state.speedTargets().first()
        assertEquals(DnsProtocol.DOT, custom.protocol)
        assertEquals("dns.example:8853", custom.primary)
        assertEquals("", custom.endpoint)
        assertEquals("", custom.relay)
    }
}
