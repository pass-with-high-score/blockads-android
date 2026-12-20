package app.pwhs.blockads.utils

import android.content.Context
import android.os.Build
import app.pwhs.blockads.BuildConfig
import io.sentry.Sentry
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.atomic.AtomicBoolean

@Serializable
data class PendingCrashReport(
    val timestampMs: Long,
    val appVersion: String,
    val versionCode: Int,
    val flavor: String,
    val androidSdk: Int,
    val deviceModel: String,
    val threadName: String,
    val exceptionClass: String,
    val exceptionMessage: String,
    val stackTrace: String,
)

/**
 * Captures uncaught crashes locally when Sentry is disabled so the next app launch
 * can offer a transparent, opt-in one-shot report without any background telemetry.
 */
object LocalCrashCapture {

    private const val REPORT_FILE_NAME = "pending_crash_report.json"
    private const val MAX_STACK_LINES = 40
    private const val MAX_STACK_CHARS = 4000

    private val installed = AtomicBoolean(false)
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = false
    }

    private val IPV4_REGEX = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")
    private val IPV6_REGEX = Regex(
        """(?<![0-9a-zA-Z:])(?:(?:[0-9a-fA-F]{1,4}:){7}[0-9a-fA-F]{1,4}|(?:[0-9a-fA-F]{1,4}:){1,6}:[0-9a-fA-F]{1,4}(?::[0-9a-fA-F]{1,4}){0,5}|(?:[0-9a-fA-F]{1,4}:){1,7}:|::(?:[0-9a-fA-F]{1,4}:){0,6}[0-9a-fA-F]{1,4})(?![0-9a-zA-Z:])"""
    )
    private val USER_PATH_REGEX = Regex("""/data/user/\d+/""")

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                if (!Sentry.isEnabled()) {
                    writeReport(appContext, buildReport(thread, throwable))
                }
            } catch (_: Throwable) {
                // Never throw inside the uncaught exception handler.
            } finally {
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
    }

    fun buildReport(
        thread: Thread,
        throwable: Throwable,
        nowMs: Long = System.currentTimeMillis(),
    ): PendingCrashReport {
        val rawTrace = StringWriter().also { sw ->
            throwable.printStackTrace(PrintWriter(sw))
        }.toString()
        val scrubbedTrace = truncateStackTrace(scrubText(rawTrace))
        val scrubbedMessage = scrubText(throwable.message.orEmpty()).take(300)
        return PendingCrashReport(
            timestampMs = nowMs,
            appVersion = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            flavor = BuildConfig.FLAVOR,
            androidSdk = Build.VERSION.SDK_INT,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            threadName = thread.name,
            exceptionClass = throwable.javaClass.name,
            exceptionMessage = scrubbedMessage,
            stackTrace = scrubbedTrace,
        )
    }

    fun writeReport(context: Context, report: PendingCrashReport) {
        writeReportToFile(File(context.filesDir, REPORT_FILE_NAME), report)
    }

    internal fun writeReportToFile(file: File, report: PendingCrashReport) {
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(report))
    }

    fun readPending(context: Context): PendingCrashReport? =
        readPendingFromFile(File(context.filesDir, REPORT_FILE_NAME))

    internal fun readPendingFromFile(file: File): PendingCrashReport? {
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching {
            json.decodeFromString<PendingCrashReport>(file.readText())
        }.onFailure { err ->
            Timber.w(err, "Failed to parse pending crash report; clearing file")
            file.delete()
        }.getOrNull()
    }

    fun clearPending(context: Context) {
        runCatching { File(context.filesDir, REPORT_FILE_NAME).delete() }
    }

    fun scrubText(input: String): String =
        input
            .replace(USER_PATH_REGEX, "/data/user/<redacted>/")
            .replace(IPV4_REGEX, "<ip>")
            .replace(IPV6_REGEX, "<ipv6>")

    fun truncateStackTrace(trace: String): String {
        val limitedLines = trace.lineSequence().take(MAX_STACK_LINES).joinToString("\n")
        return if (limitedLines.length > MAX_STACK_CHARS) {
            limitedLines.take(MAX_STACK_CHARS) + "\n…(truncated)"
        } else {
            limitedLines
        }
    }

    fun formatPreview(report: PendingCrashReport): String = buildString {
        appendLine("{")
        appendLine("  \"appVersion\": \"${report.appVersion} (${report.versionCode})\",")
        appendLine("  \"flavor\": \"${report.flavor}\",")
        appendLine("  \"androidSdk\": ${report.androidSdk},")
        appendLine("  \"device\": \"${report.deviceModel}\",")
        appendLine("  \"thread\": \"${report.threadName}\",")
        appendLine("  \"error\": \"${report.exceptionClass}: ${report.exceptionMessage}\"")
        appendLine("}")
        appendLine()
        append(report.stackTrace)
    }

    fun samplePreview(appVersion: String, flavor: String): String = """
        {
          "appVersion": "$appVersion",
          "flavor": "$flavor",
          "androidSdk": ${Build.VERSION.SDK_INT},
          "device": "${Build.MANUFACTURER} ${Build.MODEL}",
          "error": "java.lang.IllegalStateException: Sample stack trace",
          "metrics": [
            "screen_views",
            "feature_toggles",
            "update_health"
          ],
          "neverIncluded": [
            "domains",
            "dns_logs",
            "ip_addresses",
            "personal_data"
          ]
        }
    """.trimIndent()
}
