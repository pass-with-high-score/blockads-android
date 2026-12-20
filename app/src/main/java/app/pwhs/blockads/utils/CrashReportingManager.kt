package app.pwhs.blockads.utils

import android.content.Context
import android.os.Build
import app.pwhs.blockads.BuildConfig
import io.sentry.Attachment
import io.sentry.Breadcrumb
import io.sentry.Hint
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import io.sentry.SentryLogEvent
import io.sentry.android.core.SentryAndroid
import io.sentry.protocol.Feedback
import io.sentry.protocol.Message
import timber.log.Timber
import java.io.File

enum class FeedbackType(val wire: String) {
    BUG("bug"),
    FEATURE("feature"),
    MISSED_AD("missed_ad"),
    GENERAL("general"),
}

data class FeedbackBinaryAttachment(
    val filename: String,
    val mimeType: String,
    val bytes: ByteArray,
)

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
        userNote: String? = null,
        routingMode: String? = null,
        extraAttachments: List<FeedbackBinaryAttachment> = emptyList(),
    ) {
        enableSentry(context)
        try {
            val cleanRoutingMode = routingMode?.trim()?.takeIf { it.isNotEmpty() }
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
                cleanRoutingMode?.let {
                    setTag("routing_mode", it)
                    setExtra("routing_mode", it)
                }
            }
            val eventHint = buildAttachmentHint(extraAttachments = extraAttachments)
            val eventId = Sentry.captureEvent(event, eventHint)
            val cleanNote = userNote?.trim().orEmpty()
            if (cleanNote.isNotEmpty()) {
                val feedback = Feedback(cleanNote).apply {
                    setAssociatedEventId(eventId)
                }
                val feedbackHint = buildAttachmentHint(extraAttachments = extraAttachments)
                Sentry.feedback().capture(feedback, feedbackHint) { scope ->
                    scope.setTag("post_crash_prompt", "true")
                    scope.setTag("feedback_type", FeedbackType.BUG.wire)
                    scope.setTag("flavor", report.flavor)
                    cleanRoutingMode?.let {
                        scope.setTag("routing_mode", it)
                        scope.setExtra("routing_mode", it)
                    }
                }
            }
            AnalyticsTracker.trackPostCrashPrompt(
                if (keepEnabled) AnalyticsTracker.PostCrashAction.SENT_AND_ENABLED
                else AnalyticsTracker.PostCrashAction.SENT_ONCE
            )
            Sentry.flush(if (extraAttachments.isNotEmpty()) 8000L else 3000L)
        } finally {
            if (!keepEnabled) {
                disableSentry(context)
            }
        }
    }

    fun sendUserFeedback(
        context: Context,
        type: FeedbackType,
        message: String,
        category: String? = null,
        url: String? = null,
        contactEmail: String? = null,
        includeDiagnostics: Boolean = true,
        routingMode: String? = null,
        screenshots: List<ByteArray> = emptyList(),
        extraAttachments: List<FeedbackBinaryAttachment> = emptyList(),
    ): Result<String> = runCatching {
        val cleanMessage = message.trim()
        require(cleanMessage.isNotEmpty()) { "Feedback message cannot be empty" }
        val wasEnabled = Sentry.isEnabled()
        if (!wasEnabled) {
            enableSentry(context)
        }
        try {
            val cleanCategory = category?.trim()?.takeIf { it.isNotEmpty() }
            val prefix = if (cleanCategory != null) {
                "[${type.name} · $cleanCategory]"
            } else {
                "[${type.name}]"
            }
            val formattedMessage = "$prefix\n$cleanMessage"
            val feedback = Feedback(formattedMessage).apply {
                contactEmail?.trim()?.takeIf { it.isNotEmpty() }?.let { this.contactEmail = it }
                url?.trim()?.takeIf { it.isNotEmpty() }?.let { this.url = it }
            }
            val hint = buildAttachmentHint(screenshots = screenshots, extraAttachments = extraAttachments)
            val feedbackId = Sentry.feedback().capture(feedback, hint) { scope ->
                scope.setTag("feedback_type", type.wire)
                scope.setTag("flavor", BuildConfig.FLAVOR)
                cleanCategory?.let { scope.setTag("feedback_category", it) }
                if (includeDiagnostics) {
                    scope.setExtra("app_version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    scope.setExtra("android_sdk", Build.VERSION.SDK_INT.toString())
                    scope.setExtra("device_model", "${Build.MANUFACTURER} ${Build.MODEL}")
                    routingMode?.takeIf { it.isNotBlank() }?.let {
                        scope.setTag("routing_mode", it)
                        scope.setExtra("routing_mode", it)
                    }
                }
            }
            Sentry.flush(if (screenshots.isNotEmpty() || extraAttachments.isNotEmpty()) 8000L else 4000L)
            feedbackId.toString()
        } finally {
            if (!wasEnabled) {
                disableSentry(context)
            }
        }
    }

    fun reportGoTunnelCrash(headline: String, scrubbedDump: String) {
        if (!Sentry.isEnabled()) return
        val cleanHeadline = LocalCrashCapture.scrubText(headline).take(300)
        val cleanDump = LocalCrashCapture.scrubText(scrubbedDump)
        val event = SentryEvent().apply {
            level = SentryLevel.FATAL
            message = Message().apply {
                formatted = "GoTunnelCrash: $cleanHeadline"
            }
            setTag("source", "go_tunnel_crash")
            setTag("flavor", BuildConfig.FLAVOR)
            setExtra("app_version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            setExtra("android_sdk", Build.VERSION.SDK_INT.toString())
            setExtra("device_model", "${Build.MANUFACTURER} ${Build.MODEL}")
            setExtra("go_stack_trace", cleanDump.take(16_000))
        }
        val attachment = FeedbackBinaryAttachment(
            filename = "go_tunnel_crash.txt",
            mimeType = "text/plain",
            bytes = cleanDump.toByteArray(Charsets.UTF_8),
        )
        Sentry.captureEvent(event, buildAttachmentHint(extraAttachments = listOf(attachment)))
    }

    private fun buildAttachmentHint(
        screenshots: List<ByteArray> = emptyList(),
        extraAttachments: List<FeedbackBinaryAttachment> = emptyList(),
    ): Hint = Hint().apply {
        screenshots.asSequence()
            .filter { it.isNotEmpty() }
            .take(4)
            .forEachIndexed { index, bytes ->
                addAttachment(Attachment(bytes, "screenshot_${index + 1}.jpg", "image/jpeg"))
            }
        extraAttachments.asSequence()
            .filter { it.bytes.isNotEmpty() }
            .forEach { file ->
                addAttachment(Attachment(file.bytes, file.filename, file.mimeType))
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
