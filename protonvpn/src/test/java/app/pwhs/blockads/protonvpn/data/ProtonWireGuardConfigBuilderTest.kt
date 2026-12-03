package app.pwhs.blockads.protonvpn.data

import app.pwhs.blockads.protonvpn.ui.ProtonCountryUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtonWireGuardConfigBuilderTest {

    private fun sampleServer(
        name: String = "NL-FREE#12",
        country: String = "NL",
        city: String? = "Amsterdam",
        load: Int = 34,
        tier: Int = 0,
    ) = ProtonLogicalServer(
        id = "srv-$name",
        name = name,
        entryCountry = country,
        exitCountry = country,
        city = city,
        tier = tier,
        load = load,
        status = 1,
        servers = listOf(
            ProtonPhysicalServer(
                id = "phys-1",
                entryIp = "198.51.100.1",
                status = 1,
                x25519PublicKey = "SERVER_PUB_KEY_BASE64",
                entryPerProtocol = mapOf(
                    "WireGuardUDP" to ProtonProtocolEntry(
                        ipv4 = "198.51.100.99",
                        ports = listOf(443, 51820),
                    )
                ),
            )
        ),
    )

    @Test
    fun build_omitsProtonDnsByDefaultForBlockAdsFiltering() {
        val payload = ProtonWireGuardConfigBuilder.build("CLIENT_PRIV_KEY_BASE64", sampleServer())
        assertNotNull(payload)
        assertTrue(payload!!.profileName.contains("Proton NL-FREE#12 (Amsterdam)"))
        assertTrue(payload.configText.contains("PrivateKey = CLIENT_PRIV_KEY_BASE64"))
        assertTrue(payload.configText.contains("Address = 10.2.0.2/32"))
        assertFalse(payload.configText.contains("DNS = 10.2.0.1"))
        assertTrue(payload.configText.contains("PublicKey = SERVER_PUB_KEY_BASE64"))
        assertTrue(payload.configText.contains("Endpoint = 198.51.100.99:443"))
    }

    @Test
    fun build_includesProtonDnsAndCustomNameWhenRequested() {
        val payload = ProtonWireGuardConfigBuilder.build(
            privateKeyBase64 = "CLIENT_PRIV_KEY_BASE64",
            server = sampleServer(),
            customProfileName = "My Custom NL",
            includeProtonDns = true,
        )
        assertNotNull(payload)
        assertEquals("My Custom NL", payload!!.profileName)
        assertTrue(payload.configText.contains("DNS = 10.2.0.1"))
    }

    @Test
    fun build_returnsNullWhenOffline() {
        val offline = ProtonLogicalServer(
            id = "srv-off",
            name = "JP-FREE#1",
            status = 1,
            servers = listOf(ProtonPhysicalServer(entryIp = "198.51.100.2", status = 0, x25519PublicKey = "KEY")),
        )
        assertNull(ProtonWireGuardConfigBuilder.build("PRIV", offline))
    }

    @Test
    fun buildSyncSnapshot_picksFastestFreeAndIndexesByName() {
        val s1 = sampleServer(name = "NL-FREE#12", load = 60)
        val s2 = sampleServer(name = "JP-FREE#4", country = "JP", city = "Tokyo", load = 18)
        val snapshot = ProtonWireGuardConfigBuilder.buildSyncSnapshot("NEW_KEY", listOf(s1, s2))

        assertEquals("NEW_KEY", snapshot.privateKeyBase64)
        assertEquals(2, snapshot.serversByName.size)
        assertEquals("JP-FREE#4", snapshot.fastestFreeServer?.serverName)
        assertEquals("198.51.100.99:443", snapshot.serversByName["NL-FREE#12"]?.endpoint)
    }

    @Test
    fun countryUtils_convertsCodeToFlagAndFeatures() {
        assertEquals("\uD83C\uDDF3\uD83C\uDDF1", ProtonCountryUtils.countryCodeToFlag("NL"))
        assertEquals(listOf("P2P", "IPv6"), ProtonCountryUtils.featureLabels(4 or 16))
    }
}
