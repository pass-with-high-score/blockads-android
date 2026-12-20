package app.pwhs.blockads.utils

import android.content.Context
import android.os.Build
import app.pwhs.blockads.BuildConfig
import io.sentry.Sentry
import timber.log.Timber
import java.io.File

/**
 * Arms Go's runtime/debug.SetCrashOutput to persist fatal Go tunnel stack traces
 * across native aborts (SIGABRT/SIGBUS) and forwards any previous dump on next launch.
 */
object GoCrashDumpManager {

    const val CRASH_FILE_NAME = "go_tunnel_crash.log"
    const val LAST_CRASH_FILE_NAME = "go_tunnel_last_crash.log"
    private const val MAX_CRASH_BYTES = 64 * 1024
    private const val DEFAULT_HEADLINE = "Go tunnel native crash"

    private val HEADLINE_REGEX = Regex("""(panic:|fatal error:|SIG[A-Z]+).*""")

    fun installAndConsumePrevious(context: Context, sentryEnabled: Boolean) {
        val crashFile = File(context.filesDir, CRASH_FILE_NAME)
        val lastCrashFile = File(context.filesDir, LAST_CRASH_FILE_NAME)

        consumeDumpFile(crashFile, lastCrashFile)?.let { (headline, scrubbedDump) ->
            if (sentryEnabled && Sentry.isEnabled()) {
                CrashReportingManager.reportGoTunnelCrash(headline, scrubbedDump)
            } else if (LocalCrashCapture.readPending(context) == null) {
                LocalCrashCapture.writeReport(
                    context,
                    PendingCrashReport(
                        timestampMs = System.currentTimeMillis(),
                        appVersion = BuildConfig.VERSION_NAME,
                        versionCode = BuildConfig.VERSION_CODE,
                        flavor = BuildConfig.FLAVOR,
                        androidSdk = Build.VERSION.SDK_INT,
                        deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                        threadName = "go-runtime",
                        exceptionClass = "GoTunnelCrash",
                        exceptionMessage = headline.take(300),
                        stackTrace = LocalCrashCapture.truncateStackTrace(scrubbedDump),
                    ),
                )
            }
        }

        armCrashOutput(crashFile)
    }

    fun readLastCrashDump(context: Context): String? {
        val file = File(context.filesDir, LAST_CRASH_FILE_NAME)
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching { LocalCrashCapture.scrubText(file.readText()) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    internal fun consumeDumpFile(crashFile: File, lastCrashFile: File): Pair<String, String>? {
        if (!crashFile.isFile || crashFile.length() <= 0L) return null
        val scrubbedDump = runCatching {
            val rawBytes = crashFile.readBytes()
            val tailBytes = if (rawBytes.size > MAX_CRASH_BYTES) {
                var start = rawBytes.size - MAX_CRASH_BYTES
                while (start < rawBytes.size && (rawBytes[start].toInt() and 0xC0) == 0x80) {
                    start++
                }
                rawBytes.copyOfRange(start, rawBytes.size)
            } else {
                rawBytes
            }
            LocalCrashCapture.scrubText(String(tailBytes, Charsets.UTF_8))
        }.getOrNull()?.takeIf { it.isNotBlank() }

        runCatching { crashFile.delete() }
        if (scrubbedDump == null) return null

        runCatching {
            lastCrashFile.parentFile?.mkdirs()
            lastCrashFile.writeText(scrubbedDump)
        }

        val headline = scrubbedDump.lineSequence()
            .map { it.trim() }
            .firstOrNull { HEADLINE_REGEX.containsMatchIn(it) }
            ?.take(200)
            ?: DEFAULT_HEADLINE

        return headline to scrubbedDump
    }

    private fun armCrashOutput(crashFile: File) {
        // Use reflection so builds against an older pinned tunnel.aar still compile;
        // activates automatically once a tunnel.aar containing SetCrashOutput is built/published.
        runCatching {
            val method = Class.forName("tunnel.Tunnel")
                .getMethod("setCrashOutput", String::class.java)
            method.invoke(null, crashFile.absolutePath)
        }.onSuccess {
            Timber.d("Go crash output armed at %s", crashFile.name)
        }.onFailure { err ->
            Timber.d("Go SetCrashOutput unavailable in current tunnel.aar: %s", err.javaClass.simpleName)
        }
    }
}
