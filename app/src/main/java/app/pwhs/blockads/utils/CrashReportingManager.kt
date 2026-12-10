package app.pwhs.blockads.utils

import android.content.Context
import app.pwhs.blockads.BuildConfig
import io.sentry.Sentry
import io.sentry.android.core.SentryAndroid
import timber.log.Timber
import java.io.File

object CrashReportingManager {

    fun toggleSentry(context: Context, isEnabled: Boolean) {
        if (isEnabled) {
            enableSentry(context)
        } else {
            disableSentry(context)
        }
    }

    private fun enableSentry(context: Context) {
        if (!Sentry.isEnabled()) {
            SentryAndroid.init(context) { options ->
                options.isEnableAutoSessionTracking = true
                options.environment = if (BuildConfig.DEBUG) "debug" else "production"
                options.setTag("flavor", BuildConfig.FLAVOR)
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
