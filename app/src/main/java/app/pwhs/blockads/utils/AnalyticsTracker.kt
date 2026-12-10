package app.pwhs.blockads.utils

import app.pwhs.blockads.BuildConfig
import io.sentry.Sentry
import io.sentry.SentryAttribute
import io.sentry.SentryAttributes
import io.sentry.metrics.MetricsUnit
import io.sentry.metrics.SentryMetricsParameters

/**
 * Privacy-first, strictly opt-in anonymous usage metrics powered by Sentry Application Metrics.
 *
 * - Never runs unless [Sentry.isEnabled] is true (user explicitly opted in).
 * - Uses strict enums for every event and attribute so arbitrary strings (domains, IPs, SSIDs,
 *   package names, custom URLs) can never be accidentally emitted.
 * - Defense-in-depth: [CrashReportingManager] also enforces [ALLOWED_ATTRIBUTE_KEYS] in
 *   `options.metrics.beforeSend`.
 */
object AnalyticsTracker {

    const val ATTR_FLAVOR = "flavor"
    const val ATTR_ROUTING_MODE = "routing_mode"
    const val ATTR_DNS_PROTOCOL = "dns_protocol"
    const val ATTR_HTTPS_ENABLED = "https_enabled"
    const val ATTR_FEATURE = "feature"
    const val ATTR_ACTION = "action"
    const val ATTR_RESULT = "result"
    const val ATTR_STEP = "step"
    const val ATTR_REASON = "reason"
    const val ATTR_OPT_IN = "opt_in"

    /**
     * Whitelist of custom attribute keys allowed on Sentry metrics.
     * Standard `sentry.*` / `sdk.*` / `release` / `environment` keys are preserved by the SDK.
     */
    val ALLOWED_ATTRIBUTE_KEYS: Set<String> = setOf(
        ATTR_FLAVOR,
        ATTR_ROUTING_MODE,
        ATTR_DNS_PROTOCOL,
        ATTR_HTTPS_ENABLED,
        ATTR_FEATURE,
        ATTR_ACTION,
        ATTR_RESULT,
        ATTR_STEP,
        ATTR_REASON,
        ATTR_OPT_IN,
    )

    enum class OnboardingAction(val wire: String) {
        COMPLETED("completed"),
        SKIPPED("skipped"),
    }

    enum class VpnSessionResult(val wire: String) {
        STARTED("started"),
        FAILED("failed"),
        REVOKED("revoked"),
        STALLED_RESTART("stalled_restart"),
    }

    enum class HttpsWizardStep(val wire: String) {
        OPENED("opened"),
        CERT_SAVED("cert_saved"),
        VERIFIED("verified"),
    }

    enum class TrackedFeature(val wire: String) {
        HTTPS_FILTERING("https_filtering"),
        FIREWALL("firewall"),
        TRUSTED_WIFI_PAUSE("trusted_wifi_pause"),
        TRUSTED_WIFI_DNS("trusted_wifi_dns"),
        SNI_PROXY("sni_proxy"),
        PROTON_VPN("proton_vpn"),
        TAILSCALE("tailscale"),
        STORE_DEFAULT_FILTERS("store_default_filters"),
        IN_APP_BROWSER("in_app_browser"),
    }

    enum class FeatureAction(val wire: String) {
        ENABLED("enabled"),
        DISABLED("disabled"),
        OPENED("opened"),
    }

    internal var isEnabledProvider: () -> Boolean = { Sentry.isEnabled() }

    fun syncSessionContext(
        routingMode: String,
        dnsProtocol: String,
        httpsEnabled: Boolean,
    ) {
        if (!isEnabledProvider()) return
        val safeMode = normalizeRoutingMode(routingMode)
        val safeProto = normalizeDnsProtocol(dnsProtocol)
        runCatching {
            Sentry.setAttributes(
                SentryAttributes.of(
                    SentryAttribute.stringAttribute(ATTR_FLAVOR, BuildConfig.FLAVOR),
                    SentryAttribute.stringAttribute(ATTR_ROUTING_MODE, safeMode),
                    SentryAttribute.stringAttribute(ATTR_DNS_PROTOCOL, safeProto),
                    SentryAttribute.booleanAttribute(ATTR_HTTPS_ENABLED, httpsEnabled),
                )
            )
        }
    }

    fun trackOnboarding(action: OnboardingAction, optIn: Boolean) {
        if (!isEnabledProvider()) return
        runCatching {
            Sentry.metrics().count(
                "blockads.onboarding",
                1.0,
                null as String?,
                SentryMetricsParameters.create(
                    SentryAttributes.of(
                        SentryAttribute.stringAttribute(ATTR_FLAVOR, BuildConfig.FLAVOR),
                        SentryAttribute.stringAttribute(ATTR_ACTION, action.wire),
                        SentryAttribute.booleanAttribute(ATTR_OPT_IN, optIn),
                    )
                )
            )
        }
    }

    fun trackVpnSession(result: VpnSessionResult, reason: String? = null) {
        if (!isEnabledProvider()) return
        val attrs = mutableListOf(
            SentryAttribute.stringAttribute(ATTR_FLAVOR, BuildConfig.FLAVOR),
            SentryAttribute.stringAttribute(ATTR_RESULT, result.wire),
        )
        if (!reason.isNullOrBlank()) {
            attrs += SentryAttribute.stringAttribute(ATTR_REASON, sanitizeEnumToken(reason))
        }
        runCatching {
            Sentry.metrics().count(
                "blockads.vpn.session",
                1.0,
                null as String?,
                SentryMetricsParameters.create(SentryAttributes.of(*attrs.toTypedArray()))
            )
        }
    }

    fun trackVpnStartupDuration(durationMs: Long, routingMode: String) {
        if (!isEnabledProvider() || durationMs < 0L) return
        runCatching {
            Sentry.metrics().distribution(
                "blockads.vpn.startup_ms",
                durationMs.toDouble(),
                MetricsUnit.Duration.MILLISECOND,
                SentryMetricsParameters.create(
                    SentryAttributes.of(
                        SentryAttribute.stringAttribute(ATTR_FLAVOR, BuildConfig.FLAVOR),
                        SentryAttribute.stringAttribute(ATTR_ROUTING_MODE, normalizeRoutingMode(routingMode)),
                    )
                )
            )
        }
    }

    fun trackHttpsWizard(step: HttpsWizardStep) {
        if (!isEnabledProvider()) return
        runCatching {
            Sentry.metrics().count(
                "blockads.https_wizard",
                1.0,
                null as String?,
                SentryMetricsParameters.create(
                    SentryAttributes.of(
                        SentryAttribute.stringAttribute(ATTR_FLAVOR, BuildConfig.FLAVOR),
                        SentryAttribute.stringAttribute(ATTR_STEP, step.wire),
                    )
                )
            )
        }
    }

    fun trackFeature(feature: TrackedFeature, action: FeatureAction) {
        if (!isEnabledProvider()) return
        runCatching {
            Sentry.metrics().count(
                "blockads.feature",
                1.0,
                null as String?,
                SentryMetricsParameters.create(
                    SentryAttributes.of(
                        SentryAttribute.stringAttribute(ATTR_FLAVOR, BuildConfig.FLAVOR),
                        SentryAttribute.stringAttribute(ATTR_FEATURE, feature.wire),
                        SentryAttribute.stringAttribute(ATTR_ACTION, action.wire),
                    )
                )
            )
        }
    }

    fun trackFeatureToggle(feature: TrackedFeature, enabled: Boolean) {
        trackFeature(feature, if (enabled) FeatureAction.ENABLED else FeatureAction.DISABLED)
    }

    internal fun isAllowedMetricAttribute(key: String): Boolean {
        return key in ALLOWED_ATTRIBUTE_KEYS ||
            key.startsWith("sentry.") ||
            key.startsWith("sdk.") ||
            key == "release" ||
            key == "environment"
    }

    internal fun normalizeRoutingMode(raw: String): String = when (raw.lowercase()) {
        "direct", "vpn" -> "direct"
        "wireguard" -> "wireguard"
        "proxy", "proxy_vpn", "shadowsocks" -> "proxy"
        "root" -> "root"
        else -> "other"
    }

    internal fun normalizeDnsProtocol(raw: String): String = when (raw.lowercase()) {
        "doh" -> "doh"
        "dot" -> "dot"
        "odoh" -> "odoh"
        "plain" -> "plain"
        "system" -> "system"
        else -> "other"
    }

    internal fun sanitizeEnumToken(raw: String): String =
        raw.lowercase()
            .replace(Regex("[^a-z0-9_]"), "_")
            .take(32)
            .ifBlank { "unknown" }
}
