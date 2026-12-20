package app.pwhs.blockads.utils

import android.content.Context
import app.pwhs.blockads.data.datastore.AppPreferences
import kotlinx.coroutines.flow.first
import org.json.JSONObject

object DiagnosticAttachmentBuilder {

    const val MAX_DIAGNOSTIC_LOG_BYTES = 512 * 1024

    fun buildScrubbedLogAttachment(context: Context): FeedbackBinaryAttachment? = runCatching {
        val scrubbed = LocalCrashCapture.scrubText(LogcatExporter.generateReport(context))
        val rawBytes = scrubbed.toByteArray(Charsets.UTF_8)
        val finalBytes = if (rawBytes.size > MAX_DIAGNOSTIC_LOG_BYTES) {
            var start = rawBytes.size - MAX_DIAGNOSTIC_LOG_BYTES
            while (start < rawBytes.size && (rawBytes[start].toInt() and 0xC0) == 0x80) {
                start++
            }
            rawBytes.copyOfRange(start, rawBytes.size)
        } else {
            rawBytes
        }
        FeedbackBinaryAttachment("diagnostic_logs.txt", "text/plain", finalBytes)
    }.getOrNull()

    suspend fun buildSafeConfigJson(appPrefs: AppPreferences): JSONObject = JSONObject().apply {
        put("routing_mode", runCatching { appPrefs.getRoutingModeSnapshot() }.getOrNull())
        put("vpn_enabled", runCatching { appPrefs.vpnEnabled.first() }.getOrNull())
        put("dns_provider_id", runCatching { appPrefs.dnsProviderId.first() }.getOrNull())
        put("dns_protocol", runCatching { appPrefs.dnsProtocol.first().name }.getOrNull())
        put("dns_response_type", runCatching { appPrefs.dnsResponseType.first() }.getOrNull())
        put("preferred_ip_type", runCatching { appPrefs.getPreferredIPTypeSnapshot() }.getOrNull())
        put("https_filtering_enabled", runCatching { appPrefs.httpsFilteringEnabled.first() }.getOrNull())
        put("filter_http3", runCatching { appPrefs.getFilterHttp3Snapshot() }.getOrNull())
        put("use_built_in_https_rules", runCatching { appPrefs.getUseBuiltInHttpsRulesSnapshot() }.getOrNull())
        put("firewall_enabled", runCatching { appPrefs.firewallEnabled.first() }.getOrNull())
        put("auto_reconnect", runCatching { appPrefs.autoReconnect.first() }.getOrNull())
        put("exclude_lan", runCatching { appPrefs.excludeLan.first() }.getOrNull())
        put("allow_app_bypass", runCatching { appPrefs.allowAppBypass.first() }.getOrNull())
        put("block_doh_bypass", runCatching { appPrefs.getBlockDohBypassSnapshot() }.getOrNull())
        put("block_webrtc_leak", runCatching { appPrefs.getBlockWebRtcLeakSnapshot() }.getOrNull())
        put("use_wireguard_dns", runCatching { appPrefs.useWireGuardDns.first() }.getOrNull())
        put("root_outbound_proxy_enabled", runCatching { appPrefs.getRootOutboundProxyEnabledSnapshot() }.getOrNull())
        put("active_proxy_type", runCatching { appPrefs.getActiveProxyTypeSnapshot() }.getOrNull())
        put("ai_domain_shield_enabled", runCatching { appPrefs.getAiDomainShieldEnabledSnapshot() }.getOrNull())
        put("safe_search_enabled", runCatching { appPrefs.safeSearchEnabled.first() }.getOrNull())
        put("filter_build_mode", runCatching { appPrefs.getFilterBuildModeSnapshot() }.getOrNull())
        put("diagnostic_logging_enabled", runCatching { appPrefs.diagnosticLoggingEnabled.first() }.getOrNull())
        put("whitelisted_app_count", runCatching { appPrefs.getWhitelistedAppsSnapshot().size }.getOrNull())
        put("selected_browser_count", runCatching { appPrefs.getSelectedBrowsersOrNullSnapshot()?.size }.getOrNull())
        put("theme_mode", runCatching { appPrefs.themeMode.first() }.getOrNull())
        put("app_language", runCatching { appPrefs.appLanguage.first() }.getOrNull())
    }

    suspend fun buildSafeConfigAttachment(appPrefs: AppPreferences): FeedbackBinaryAttachment? = runCatching {
        FeedbackBinaryAttachment(
            filename = "app_config.json",
            mimeType = "application/json",
            bytes = buildSafeConfigJson(appPrefs).toString(2).toByteArray(Charsets.UTF_8),
        )
    }.getOrNull()
}
