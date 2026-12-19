package app.pwhs.blockads.utils

import app.pwhs.blockads.BuildConfig
import io.sentry.Breadcrumb
import io.sentry.ITransaction
import io.sentry.Sentry
import io.sentry.SentryAttribute
import io.sentry.SentryAttributes
import io.sentry.SentryLevel
import io.sentry.SentryLogLevel
import io.sentry.logger.SentryLogParameters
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
    const val ATTR_SCREEN = "screen"
    const val ATTR_COMPONENT = "component"
    const val ATTR_CHANNEL = "channel"
    const val ATTR_DURATION_MS = "duration_ms"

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
        ATTR_SCREEN,
        ATTR_COMPONENT,
        ATTR_CHANNEL,
        ATTR_DURATION_MS,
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
        AI_SHIELD("ai_shield"),
        GEO_IP("geo_ip"),
        UPDATES_HUB("updates_hub"),
        BOTTOM_NAV_CUSTOM("bottom_nav_custom"),
    }

    enum class FeatureAction(val wire: String) {
        ENABLED("enabled"),
        DISABLED("disabled"),
        OPENED("opened"),
    }

    enum class TrackedScreen(val wire: String) {
        HOME("home"),
        FILTER_SETUP("filter_setup"),
        PROXY_VPN("proxy_vpn"),
        FIREWALL("firewall"),
        DOMAIN_RULES("domain_rules"),
        LOGS("logs"),
        STATISTICS("statistics"),
        DNS_PROVIDER("dns_provider"),
        AI_SHIELD("ai_shield"),
        APP_MANAGEMENT("app_management"),
        HTTPS_FILTERING("https_filtering"),
        TAILSCALE("tailscale"),
        GEO_IP("geo_ip"),
        TRUSTED_NETWORKS("trusted_networks"),
        SETTINGS("settings"),
        UPDATES("updates"),
        APPEARANCE("appearance"),
        ABOUT("about"),
        BROWSER("browser"),
        OTHER("other"),
    }

    enum class UpdateComponent(val wire: String) {
        APP("app"),
        FILTERS("filters"),
        GEO_IP("geo_ip"),
        AI_MODEL("ai_model"),
    }

    enum class UpdateOutcome(val wire: String) {
        AVAILABLE("available"),
        UP_TO_DATE("up_to_date"),
        UPDATED("updated"),
        STARTED("started"),
        CANCELLED("cancelled"),
        SKIPPED("skipped"),
        FAILED("failed"),
    }

    enum class PostCrashAction(val wire: String) {
        SENT_ONCE("sent_once"),
        SENT_AND_ENABLED("sent_and_enabled"),
        DISMISSED("dismissed"),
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
        val sentryAttrs = SentryAttributes.of(
            SentryAttribute.stringAttribute(ATTR_FLAVOR, BuildConfig.FLAVOR),
            SentryAttribute.stringAttribute(ATTR_ACTION, action.wire),
            SentryAttribute.booleanAttribute(ATTR_OPT_IN, optIn),
        )
        runCatching {
            Sentry.metrics().count("blockads.onboarding", 1.0, null as String?, SentryMetricsParameters.create(sentryAttrs))
            emitStructuredLog(SentryLogLevel.INFO, "onboarding ${action.wire} (opt_in=$optIn)", sentryAttrs)
        }
    }

    fun trackVpnSession(result: VpnSessionResult, reason: String? = null) {
        if (!isEnabledProvider()) return
        val safeReason = reason?.takeIf { it.isNotBlank() }?.let(::sanitizeEnumToken)
        val attrs = mutableListOf(
            SentryAttribute.stringAttribute(ATTR_FLAVOR, BuildConfig.FLAVOR),
            SentryAttribute.stringAttribute(ATTR_RESULT, result.wire),
        )
        if (safeReason != null) {
            attrs += SentryAttribute.stringAttribute(ATTR_REASON, safeReason)
        }
        val sentryAttrs = SentryAttributes.of(*attrs.toTypedArray())
        val level = if (result == VpnSessionResult.STARTED) SentryLogLevel.INFO else SentryLogLevel.WARN
        val msg = if (safeReason != null) "vpn ${result.wire} ($safeReason)" else "vpn ${result.wire}"
        runCatching {
            Sentry.metrics().count("blockads.vpn.session", 1.0, null as String?, SentryMetricsParameters.create(sentryAttrs))
            addSafeBreadcrumb(category = "vpn", message = result.wire)
            emitStructuredLog(level, msg, sentryAttrs)
        }
    }

    fun trackVpnStartupDuration(durationMs: Long, routingMode: String) {
        if (!isEnabledProvider() || durationMs < 0L) return
        val sentryAttrs = SentryAttributes.of(
            SentryAttribute.stringAttribute(ATTR_FLAVOR, BuildConfig.FLAVOR),
            SentryAttribute.stringAttribute(ATTR_ROUTING_MODE, normalizeRoutingMode(routingMode)),
        )
        runCatching {
            Sentry.metrics().distribution(
                "blockads.vpn.startup_ms",
                durationMs.toDouble(),
                MetricsUnit.Duration.MILLISECOND,
                SentryMetricsParameters.create(sentryAttrs),
            )
        }
    }

    fun trackHttpsWizard(step: HttpsWizardStep) {
        if (!isEnabledProvider()) return
        val sentryAttrs = SentryAttributes.of(
            SentryAttribute.stringAttribute(ATTR_FLAVOR, BuildConfig.FLAVOR),
            SentryAttribute.stringAttribute(ATTR_STEP, step.wire),
        )
        runCatching {
            Sentry.metrics().count("blockads.https_wizard", 1.0, null as String?, SentryMetricsParameters.create(sentryAttrs))
            emitStructuredLog(SentryLogLevel.INFO, "https_wizard ${step.wire}", sentryAttrs)
        }
    }

    fun trackFeature(feature: TrackedFeature, action: FeatureAction) {
        if (!isEnabledProvider()) return
        val sentryAttrs = SentryAttributes.of(
            SentryAttribute.stringAttribute(ATTR_FLAVOR, BuildConfig.FLAVOR),
            SentryAttribute.stringAttribute(ATTR_FEATURE, feature.wire),
            SentryAttribute.stringAttribute(ATTR_ACTION, action.wire),
        )
        runCatching {
            Sentry.metrics().count("blockads.feature", 1.0, null as String?, SentryMetricsParameters.create(sentryAttrs))
            addSafeBreadcrumb(category = "feature", message = "${feature.wire}:${action.wire}")
            emitStructuredLog(SentryLogLevel.INFO, "feature ${feature.wire} ${action.wire}", sentryAttrs)
        }
    }

    fun trackFeatureToggle(feature: TrackedFeature, enabled: Boolean) {
        trackFeature(feature, if (enabled) FeatureAction.ENABLED else FeatureAction.DISABLED)
    }

    fun trackScreenView(screen: TrackedScreen) {
        if (!isEnabledProvider()) return
        val sentryAttrs = SentryAttributes.of(
            SentryAttribute.stringAttribute(ATTR_FLAVOR, BuildConfig.FLAVOR),
            SentryAttribute.stringAttribute(ATTR_SCREEN, screen.wire),
        )
        runCatching {
            addSafeBreadcrumb(category = "navigation", message = screen.wire, type = "navigation")
            Sentry.metrics().count("blockads.screen.view", 1.0, null as String?, SentryMetricsParameters.create(sentryAttrs))
            emitStructuredLog(SentryLogLevel.INFO, "screen_view ${screen.wire}", sentryAttrs)
        }
    }

    fun trackUpdate(
        component: UpdateComponent,
        outcome: UpdateOutcome,
        channel: String? = null,
        durationMs: Long? = null,
    ) {
        if (!isEnabledProvider()) return
        val attrs = mutableListOf(
            SentryAttribute.stringAttribute(ATTR_FLAVOR, BuildConfig.FLAVOR),
            SentryAttribute.stringAttribute(ATTR_COMPONENT, component.wire),
            SentryAttribute.stringAttribute(ATTR_RESULT, outcome.wire),
        )
        if (!channel.isNullOrBlank()) {
            attrs += SentryAttribute.stringAttribute(ATTR_CHANNEL, normalizeUpdateChannel(channel))
        }
        val metricAttrs = SentryAttributes.of(*attrs.toTypedArray())
        val logAttrsList = attrs.toMutableList()
        if (durationMs != null && durationMs >= 0L) {
            logAttrsList += SentryAttribute.integerAttribute(ATTR_DURATION_MS, durationMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        }
        val logAttrs = SentryAttributes.of(*logAttrsList.toTypedArray())
        val level = if (outcome == UpdateOutcome.FAILED) SentryLogLevel.WARN else SentryLogLevel.INFO
        runCatching {
            Sentry.metrics().count("blockads.update", 1.0, null as String?, SentryMetricsParameters.create(metricAttrs))
            if (durationMs != null && durationMs >= 0L) {
                Sentry.metrics().distribution(
                    "blockads.update.duration_ms",
                    durationMs.toDouble(),
                    MetricsUnit.Duration.MILLISECOND,
                    SentryMetricsParameters.create(
                        SentryAttributes.of(
                            SentryAttribute.stringAttribute(ATTR_FLAVOR, BuildConfig.FLAVOR),
                            SentryAttribute.stringAttribute(ATTR_COMPONENT, component.wire),
                            SentryAttribute.stringAttribute(ATTR_RESULT, outcome.wire),
                        )
                    )
                )
            }
            addSafeBreadcrumb(category = "update", message = "${component.wire}:${outcome.wire}")
            emitStructuredLog(level, "update ${component.wire} ${outcome.wire}", logAttrs)
        }
    }

    fun trackPostCrashPrompt(action: PostCrashAction) {
        if (!isEnabledProvider()) return
        val sentryAttrs = SentryAttributes.of(
            SentryAttribute.stringAttribute(ATTR_FLAVOR, BuildConfig.FLAVOR),
            SentryAttribute.stringAttribute(ATTR_ACTION, action.wire),
        )
        runCatching {
            Sentry.metrics().count("blockads.post_crash_prompt", 1.0, null as String?, SentryMetricsParameters.create(sentryAttrs))
            emitStructuredLog(SentryLogLevel.INFO, "post_crash_prompt ${action.wire}", sentryAttrs)
        }
    }

    fun trackDnsProtocolSelected(protocol: String) {
        if (!isEnabledProvider()) return
        val safeProto = normalizeDnsProtocol(protocol)
        val sentryAttrs = SentryAttributes.of(
            SentryAttribute.stringAttribute(ATTR_FLAVOR, BuildConfig.FLAVOR),
            SentryAttribute.stringAttribute(ATTR_DNS_PROTOCOL, safeProto),
        )
        runCatching {
            Sentry.metrics().count("blockads.dns.selected", 1.0, null as String?, SentryMetricsParameters.create(sentryAttrs))
            addSafeBreadcrumb(category = "dns", message = "protocol:$safeProto")
            emitStructuredLog(SentryLogLevel.INFO, "dns_selected $safeProto", sentryAttrs)
        }
    }

    fun startTransaction(name: String, operation: String): ITransaction? {
        if (!isEnabledProvider()) return null
        return runCatching { Sentry.startTransaction(name, operation) }.getOrNull()
    }

    private fun emitStructuredLog(
        level: SentryLogLevel,
        message: String,
        attributes: SentryAttributes,
    ) {
        Sentry.logger().log(level, SentryLogParameters.create(attributes), message)
    }

    private fun addSafeBreadcrumb(
        category: String,
        message: String,
        type: String? = null,
    ) {
        val breadcrumb = Breadcrumb().apply {
            this.category = category
            this.message = message
            this.level = SentryLevel.INFO
            if (type != null) this.type = type
        }
        Sentry.addBreadcrumb(breadcrumb)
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
        "doq" -> "doq"
        "doh3" -> "doh3"
        "odoh" -> "odoh"
        "plain" -> "plain"
        "system" -> "system"
        else -> "other"
    }

    internal fun normalizeUpdateChannel(raw: String): String = when (raw.lowercase()) {
        "stable" -> "stable"
        "beta" -> "beta"
        "nightly" -> "nightly"
        else -> "other"
    }

    internal fun sanitizeEnumToken(raw: String): String =
        raw.lowercase()
            .replace(Regex("[^a-z0-9_]"), "_")
            .take(32)
            .ifBlank { "unknown" }
}
