package app.pwhs.blockads.utils

import io.sentry.Breadcrumb
import io.sentry.SentryEvent
import io.sentry.SentryLogEvent
import io.sentry.SentryLogEventAttributeValue
import io.sentry.SentryLogLevel
import io.sentry.protocol.Message
import io.sentry.protocol.Request
import io.sentry.protocol.SentryException
import io.sentry.protocol.SentryId
import io.sentry.protocol.User
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        assertTrue(AnalyticsTracker.isAllowedMetricAttribute(AnalyticsTracker.ATTR_SCREEN))
        assertTrue(AnalyticsTracker.isAllowedMetricAttribute(AnalyticsTracker.ATTR_COMPONENT))
        assertTrue(AnalyticsTracker.isAllowedMetricAttribute(AnalyticsTracker.ATTR_CHANNEL))
        assertTrue(AnalyticsTracker.isAllowedMetricAttribute(AnalyticsTracker.ATTR_DURATION_MS))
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
        assertEquals("doq", AnalyticsTracker.normalizeDnsProtocol("DOQ"))
        assertEquals("doh3", AnalyticsTracker.normalizeDnsProtocol("DOH3"))
        assertEquals("plain", AnalyticsTracker.normalizeDnsProtocol("PLAIN"))
        assertEquals("other", AnalyticsTracker.normalizeDnsProtocol("https://my-private-dns.local"))

        assertEquals("stable", AnalyticsTracker.normalizeUpdateChannel("STABLE"))
        assertEquals("beta", AnalyticsTracker.normalizeUpdateChannel("beta"))
        assertEquals("nightly", AnalyticsTracker.normalizeUpdateChannel("Nightly"))
        assertEquals("other", AnalyticsTracker.normalizeUpdateChannel("custom-branch"))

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
        AnalyticsTracker.trackScreenView(AnalyticsTracker.TrackedScreen.HOME)
        AnalyticsTracker.trackUpdate(
            AnalyticsTracker.UpdateComponent.APP,
            AnalyticsTracker.UpdateOutcome.AVAILABLE,
            channel = "beta",
            durationMs = 250L,
        )
        AnalyticsTracker.trackPostCrashPrompt(AnalyticsTracker.PostCrashAction.SENT_ONCE)
        AnalyticsTracker.trackDnsProtocolSelected("DOQ")
        assertNull(AnalyticsTracker.startTransaction("filter.update_all", "filter.sync"))
    }

    @Test
    fun scrubEvent_clearsUserAndRequestAndRedactsSensitiveText() {
        val event = SentryEvent().apply {
            user = User().apply { email = "user@example.com" }
            request = Request().apply { url = "https://secret.example.com" }
            message = Message().apply {
                formatted = "Error at 192.168.1.10 in /data/user/0/app.pwhs.blockads/db"
                message = "IPv6 2001:0db8:85a3::8a2e:0370:7334"
            }
            exceptions = listOf(
                SentryException().apply {
                    value = "Connect failed to 10.0.0.1"
                }
            )
        }

        val scrubbed = CrashReportingManager.scrubEvent(event)
        assertNull(scrubbed.user)
        assertNull(scrubbed.request)
        assertFalse(scrubbed.message!!.formatted!!.contains("192.168.1.10"))
        assertFalse(scrubbed.message!!.formatted!!.contains("/data/user/0/"))
        assertFalse(scrubbed.message!!.message!!.contains("2001:0db8"))
        assertFalse(scrubbed.exceptions!!.first().value!!.contains("10.0.0.1"))
        assertTrue(scrubbed.exceptions!!.first().value!!.contains("<ip>"))
    }

    @Test
    fun scrubBreadcrumb_dropsNetworkBreadcrumbsAndStripsSensitiveKeys() {
        val httpBreadcrumb = Breadcrumb().apply {
            type = "http"
            category = "http"
            message = "GET https://example.com"
        }
        assertNull(CrashReportingManager.scrubBreadcrumb(httpBreadcrumb))

        val networkBreadcrumb = Breadcrumb().apply {
            category = "network.event"
            message = "connected"
        }
        assertNull(CrashReportingManager.scrubBreadcrumb(networkBreadcrumb))

        val safeBreadcrumb = Breadcrumb().apply {
            category = "navigation"
            message = "home from 192.168.1.1"
            setData("url", "https://secret.example.com")
            setData("wifi_ssid", "HomeNet")
            setData("ip_addr", "192.168.1.1")
            setData("screen", "home")
        }
        val scrubbed = CrashReportingManager.scrubBreadcrumb(safeBreadcrumb)
        assertNotNull(scrubbed)
        assertFalse(scrubbed!!.message!!.contains("192.168.1.1"))
        assertFalse(scrubbed.data.containsKey("url"))
        assertFalse(scrubbed.data.containsKey("wifi_ssid"))
        assertFalse(scrubbed.data.containsKey("ip_addr"))
        assertEquals("home", scrubbed.data["screen"])
    }

    @Test
    fun scrubLogEvent_redactsBodyAndStripsDisallowedAttributes() {
        val logEvent = SentryLogEvent(
            SentryId(),
            1.0,
            "Connected 192.168.1.50 at /data/user/0/app",
            SentryLogLevel.INFO,
        ).apply {
            setAttribute(AnalyticsTracker.ATTR_SCREEN, SentryLogEventAttributeValue("string", "home"))
            setAttribute(AnalyticsTracker.ATTR_FLAVOR, SentryLogEventAttributeValue("string", "github"))
            setAttribute(AnalyticsTracker.ATTR_DURATION_MS, SentryLogEventAttributeValue("integer", 120))
            setAttribute("sentry.environment", SentryLogEventAttributeValue("string", "debug"))
            setAttribute("domain", SentryLogEventAttributeValue("string", "secret.example.com"))
            setAttribute("url", SentryLogEventAttributeValue("string", "https://secret.example.com"))
            setAttribute("ssid", SentryLogEventAttributeValue("string", "HomeWifi"))
            setAttribute("ip", SentryLogEventAttributeValue("string", "192.168.1.50"))
        }

        val scrubbed = CrashReportingManager.scrubLogEvent(logEvent)
        assertFalse(scrubbed.body.contains("192.168.1.50"))
        assertFalse(scrubbed.body.contains("/data/user/0/"))
        assertTrue(scrubbed.body.contains("<ip>"))
        assertTrue(scrubbed.body.contains("/data/user/<redacted>/"))

        val attrs = scrubbed.attributes!!
        assertTrue(attrs.containsKey(AnalyticsTracker.ATTR_SCREEN))
        assertTrue(attrs.containsKey(AnalyticsTracker.ATTR_FLAVOR))
        assertTrue(attrs.containsKey(AnalyticsTracker.ATTR_DURATION_MS))
        assertTrue(attrs.containsKey("sentry.environment"))
        assertFalse(attrs.containsKey("domain"))
        assertFalse(attrs.containsKey("url"))
        assertFalse(attrs.containsKey("ssid"))
        assertFalse(attrs.containsKey("ip"))
    }
}
