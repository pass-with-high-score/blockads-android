package app.pwhs.blockads.utils

import android.content.Context
import app.pwhs.blockads.BuildConfig
import io.sentry.Breadcrumb
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import io.sentry.SentryLogEvent
import io.sentry.android.core.SentryAndroid
import io.sentry.protocol.Message
import timber.log.Timber
import java.io.File

object CrashReportingManager {

    private val SENSITIVE_BREADCRUMB_KEY_FRAGMENTS = listOf(
        "url",
        "http",
        "host",
        "domain",
        "ssid",
        "ip",
        "address",
    )

    fun toggleSentry(context: Context, isEnabled: Boolean) {
        if (isEnabled) {
            enableSentry(context)
        } else {
            disableSentry(context)
        }
    }

    fun sendOneTimeCrashReport(
        context: Context,
        report: PendingCrashReport,
        keepEnabled: Boolean,
    ) {
        enableSentry(context)
        try {
            val event = SentryEvent().apply {
                level = SentryLevel.FATAL
                message = Message().apply {
                    formatted = "${report.exceptionClass}: ${report.exceptionMessage}"
                }
                setTag("flavor", report.flavor)
                setTag("thread", report.threadName)
                setTag("post_crash_prompt", "true")
                setExtra("app_version", "${report.appVersion} (${report.versionCode})")
                setExtra("android_sdk", report.androidSdk.toString())
                setExtra("device_model", report.deviceModel)
                setExtra("stack_trace", report.stackTrace)
            }
            Sentry.captureEvent(event)
            AnalyticsTracker.trackPostCrashPrompt(
                if (keepEnabled) AnalyticsTracker.PostCrashAction.SENT_AND_ENABLED
                else AnalyticsTracker.PostCrashAction.SENT_ONCE
            )
            Sentry.flush(3000L)
        } finally {
            if (!keepEnabled) {
                disableSentry(context)
            }
        }
    }

    private fun enableSentry(context: Context) {
        if (!Sentry.isEnabled()) {
            SentryAndroid.init(context) { options ->
                options.isSendDefaultPii = false
                options.isEnableAutoSessionTracking = true
                options.isAnrEnabled = true
                options.anrTimeoutIntervalMillis = 5000L
                options.tracesSampleRate = if (BuildConfig.DEBUG) 1.0 else 0.15
                options.environment = if (BuildConfig.DEBUG) "debug" else "production"
                options.setTag("flavor", BuildConfig.FLAVOR)
                options.setBeforeSend { event, _ -> scrubEvent(event) }
                options.setBeforeBreadcrumb { breadcrumb, _ -> scrubBreadcrumb(breadcrumb) }
                options.logs.isEnabled = true
                options.logs.setBeforeSend { logEvent -> scrubLogEvent(logEvent) }
                // Defense-in-depth PII scrubber: only whitelisted anonymous metric attributes may leave the device.
                options.metrics.setBeforeSend { metric, _ ->
                    val attrs = metric.attributes
                    if (attrs != null) {
                        val disallowed = attrs.keys.filterNot { AnalyticsTracker.isAllowedMetricAttribute(it) }
                        disallowed.forEach { attrs.remove(it) }
                    }
                    metric
                }
            }
            Timber.i("Sentry has been ENABLED (env=%s).", if (BuildConfig.DEBUG) "debug" else "production")
        }
    }

    internal fun scrubEvent(event: SentryEvent): SentryEvent {
        event.user = null
        event.request = null
        event.message?.let { msg ->
            msg.formatted = msg.formatted?.let(LocalCrashCapture::scrubText)
            msg.message = msg.message?.let(LocalCrashCapture::scrubText)
        }
        event.exceptions?.forEach { ex ->
            ex.value = ex.value?.let(LocalCrashCapture::scrubText)
        }
        return event
    }

    internal fun scrubBreadcrumb(breadcrumb: Breadcrumb): Breadcrumb? {
        val type = breadcrumb.type?.lowercase().orEmpty()
        val category = breadcrumb.category?.lowercase().orEmpty()
        val isNetworkBreadcrumb =
            type in setOf("http", "xhr", "fetch") ||
                category in setOf("http", "xhr", "fetch") ||
                category.startsWith("http.") ||
                category.startsWith("network")
        if (isNetworkBreadcrumb) return null

        breadcrumb.message = breadcrumb.message?.let(LocalCrashCapture::scrubText)
        val keysToRemove = breadcrumb.data.keys.filter { key ->
            val lower = key.lowercase()
            SENSITIVE_BREADCRUMB_KEY_FRAGMENTS.any { lower.contains(it) }
        }
        keysToRemove.forEach { breadcrumb.removeData(it) }
        return breadcrumb
    }

    internal fun scrubLogEvent(logEvent: SentryLogEvent): SentryLogEvent {
        logEvent.body = LocalCrashCapture.scrubText(logEvent.body)
        val attrs = logEvent.attributes
        if (attrs != null) {
            val filtered = attrs.filterKeys { AnalyticsTracker.isAllowedMetricAttribute(it) }.toMutableMap()
            logEvent.attributes = filtered
        }
        return logEvent
    }

    private fun disableSentry(context: Context) {
        if (Sentry.isEnabled()) {
            Sentry.close()
            Timber.i("Sentry has been DISABLED by user.")

            // Clean up cached data
            try {
                val sentryCacheDir = File(context.cacheDir, "sentry")
                if (sentryCacheDir.exists()) {
                    sentryCacheDir.deleteRecursively()
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to clear Sentry cache")
            }
        }
    }
}
