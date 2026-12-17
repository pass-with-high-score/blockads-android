package app.pwhs.blockads.utils

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalyticsTrackerTest {

    @After
    fun tearDown() {
        AnalyticsTracker.isEnabledProvider = { io.sentry.Sentry.isEnabled() }
    }

    @Test
    fun attributeWhitelist_allowsSafeKeysAndRejectsPiiKeys() {
        assertTrue(AnalyticsTracker.isAllowedMetricAttribute(AnalyticsTracker.ATTR_FLAVOR))
        assertTrue(AnalyticsTracker.isAllowedMetricAttribute(AnalyticsTracker.ATTR_ROUTING_MODE))
        assertTrue(AnalyticsTracker.isAllowedMetricAttribute(AnalyticsTracker.ATTR_FEATURE))
        assertTrue(AnalyticsTracker.isAllowedMetricAttribute("sentry.environment"))
        assertTrue(AnalyticsTracker.isAllowedMetricAttribute("sdk.name"))

        assertFalse(AnalyticsTracker.isAllowedMetricAttribute("domain"))
        assertFalse(AnalyticsTracker.isAllowedMetricAttribute("ip"))
        assertFalse(AnalyticsTracker.isAllowedMetricAttribute("ssid"))
        assertFalse(AnalyticsTracker.isAllowedMetricAttribute("package_name"))
        assertFalse(AnalyticsTracker.isAllowedMetricAttribute("user.email"))
        assertFalse(AnalyticsTracker.isAllowedMetricAttribute("url"))
    }

    @Test
    fun normalizers_mapKnownValuesAndHideUnknownStrings() {
        assertEquals("direct", AnalyticsTracker.normalizeRoutingMode("VPN"))
        assertEquals("wireguard", AnalyticsTracker.normalizeRoutingMode("WireGuard"))
        assertEquals("proxy", AnalyticsTracker.normalizeRoutingMode("proxy_vpn"))
        assertEquals("root", AnalyticsTracker.normalizeRoutingMode("root"))
        assertEquals("other", AnalyticsTracker.normalizeRoutingMode("custom-secret-name"))

        assertEquals("doh", AnalyticsTracker.normalizeDnsProtocol("DOH"))
        assertEquals("dot", AnalyticsTracker.normalizeDnsProtocol("DOT"))
        assertEquals("plain", AnalyticsTracker.normalizeDnsProtocol("PLAIN"))
        assertEquals("other", AnalyticsTracker.normalizeDnsProtocol("https://my-private-dns.local"))

        assertEquals("illegal_state_exception", AnalyticsTracker.sanitizeEnumToken("Illegal State Exception"))
    }

    @Test
    fun trackCalls_areNoOpWhenSentryDisabled() {
        AnalyticsTracker.isEnabledProvider = { false }
        AnalyticsTracker.syncSessionContext("direct", "doh", true)
        AnalyticsTracker.trackOnboarding(AnalyticsTracker.OnboardingAction.COMPLETED, optIn = false)
        AnalyticsTracker.trackVpnSession(AnalyticsTracker.VpnSessionResult.STARTED)
        AnalyticsTracker.trackVpnStartupDuration(120L, "direct")
        AnalyticsTracker.trackHttpsWizard(AnalyticsTracker.HttpsWizardStep.VERIFIED)
        AnalyticsTracker.trackFeatureToggle(AnalyticsTracker.TrackedFeature.FIREWALL, true)
    }
}
