package app.pwhs.blockads.utils

import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.DnsProtocol
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DiagnosticAttachmentBuilderTest {

    @Test
    fun `buildSafeConfigJson includes expected non-PII fields and omits sensitive data`() = runTest {
        val prefs = mockk<AppPreferences>(relaxed = true)
        coEvery { prefs.getRoutingModeSnapshot() } returns AppPreferences.ROUTING_MODE_DIRECT
        every { prefs.vpnEnabled } returns flowOf(true)
        every { prefs.dnsProviderId } returns flowOf("custom")
        every { prefs.dnsProtocol } returns flowOf(DnsProtocol.DOH3)
        every { prefs.dnsResponseType } returns flowOf("zero_ip")
        coEvery { prefs.getPreferredIPTypeSnapshot() } returns AppPreferences.PREFERRED_IP_IPV4
        every { prefs.httpsFilteringEnabled } returns flowOf(true)
        coEvery { prefs.getFilterHttp3Snapshot() } returns true
        coEvery { prefs.getUseBuiltInHttpsRulesSnapshot() } returns true
        every { prefs.firewallEnabled } returns flowOf(false)
        every { prefs.autoReconnect } returns flowOf(true)
        every { prefs.excludeLan } returns flowOf(true)
        every { prefs.allowAppBypass } returns flowOf(false)
        coEvery { prefs.getBlockDohBypassSnapshot() } returns true
        coEvery { prefs.getBlockWebRtcLeakSnapshot() } returns true
        every { prefs.useWireGuardDns } returns flowOf(false)
        coEvery { prefs.getRootOutboundProxyEnabledSnapshot() } returns false
        coEvery { prefs.getActiveProxyTypeSnapshot() } returns "none"
        coEvery { prefs.getAiDomainShieldEnabledSnapshot() } returns false
        every { prefs.safeSearchEnabled } returns flowOf(false)
        coEvery { prefs.getFilterBuildModeSnapshot() } returns "standard"
        every { prefs.diagnosticLoggingEnabled } returns flowOf(true)
        coEvery { prefs.getWhitelistedAppsSnapshot() } returns setOf("com.secret.app.one", "com.secret.app.two")
        every { prefs.getSelectedBrowsersOrNullSnapshot() } returns setOf("com.android.chrome")
        every { prefs.themeMode } returns flowOf("dark")
        every { prefs.appLanguage } returns flowOf("en")

        val json = DiagnosticAttachmentBuilder.buildSafeConfigJson(prefs)

        assertEquals(AppPreferences.ROUTING_MODE_DIRECT, json.getString("routing_mode"))
        assertTrue(json.getBoolean("vpn_enabled"))
        assertEquals("custom", json.getString("dns_provider_id"))
        assertEquals("DOH3", json.getString("dns_protocol"))
        assertEquals("zero_ip", json.getString("dns_response_type"))
        assertEquals(AppPreferences.PREFERRED_IP_IPV4, json.getString("preferred_ip_type"))
        assertTrue(json.getBoolean("https_filtering_enabled"))
        assertTrue(json.getBoolean("filter_http3"))
        assertTrue(json.getBoolean("use_built_in_https_rules"))
        assertFalse(json.getBoolean("firewall_enabled"))
        assertTrue(json.getBoolean("auto_reconnect"))
        assertTrue(json.getBoolean("exclude_lan"))
        assertFalse(json.getBoolean("allow_app_bypass"))
        assertTrue(json.getBoolean("block_doh_bypass"))
        assertTrue(json.getBoolean("block_webrtc_leak"))
        assertFalse(json.getBoolean("use_wireguard_dns"))
        assertFalse(json.getBoolean("root_outbound_proxy_enabled"))
        assertEquals("none", json.getString("active_proxy_type"))
        assertFalse(json.getBoolean("ai_domain_shield_enabled"))
        assertFalse(json.getBoolean("safe_search_enabled"))
        assertEquals("standard", json.getString("filter_build_mode"))
        assertTrue(json.getBoolean("diagnostic_logging_enabled"))
        assertEquals(2, json.getInt("whitelisted_app_count"))
        assertEquals(1, json.getInt("selected_browser_count"))
        assertEquals("dark", json.getString("theme_mode"))
        assertEquals("en", json.getString("app_language"))

        val serialized = json.toString()
        assertFalse(serialized.contains("com.secret.app.one"))
        assertFalse(serialized.contains("com.android.chrome"))
        assertFalse(serialized.contains("doh_url"))
        assertFalse(serialized.contains("trusted_ssids"))
        assertFalse(serialized.contains("upstream_dns"))
        assertFalse(serialized.contains("wg_config"))

        val attachment = DiagnosticAttachmentBuilder.buildSafeConfigAttachment(prefs)
        assertNotNull(attachment)
        assertEquals("app_config.json", attachment!!.filename)
        assertEquals("application/json", attachment.mimeType)
    }
}
