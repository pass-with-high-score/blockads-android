package app.pwhs.blockads.utils

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PowerDiagnostics(
    val ignoringBatteryOptimizations: Boolean?,
    val backgroundRestricted: Boolean?,
    val powerSaveMode: Boolean?,
)

/**
 * Collects Android process exit reasons (ApplicationExitInfo) and power/background
 * restriction diagnostics to identify OS kills, native crashes, and ANRs.
 */
object ProcessExitDiagnostics {

    private const val MAX_TRACE_LINES = 12
    private const val MAX_TRACE_CHARS = 1500
    private const val MAX_ANR_MAIN_LINES = 60
    private const val MAX_ANR_RENDER_LINES = 35
    private const val MAX_ANR_TRACE_CHARS = 9000
    private const val MAX_ANR_SCAN_LINES = 6000
    private const val REASON_FREEZER_CODE = 14
    private const val REASON_PACKAGE_STATE_CHANGE_CODE = 15
    private const val REASON_PACKAGE_UPDATED_CODE = 16

    fun collectPowerRestrictionInfo(context: Context): PowerDiagnostics {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager

        val ignoringBatteryOpt = runCatching {
            powerManager?.isIgnoringBatteryOptimizations(context.packageName)
        }.getOrNull()

        val powerSaveMode = runCatching {
            powerManager?.isPowerSaveMode
        }.getOrNull()

        val backgroundRestricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { activityManager?.isBackgroundRestricted }.getOrNull()
        } else {
            null
        }

        return PowerDiagnostics(
            ignoringBatteryOptimizations = ignoringBatteryOpt,
            backgroundRestricted = backgroundRestricted,
            powerSaveMode = powerSaveMode,
        )
    }

    fun formatDuration(millis: Long): String {
        val totalSeconds = (millis.coerceAtLeast(0L)) / 1000L
        if (totalSeconds < 60L) return "${totalSeconds}s"

        val minutes = (totalSeconds / 60L) % 60L
        val seconds = totalSeconds % 60L
        val totalHours = totalSeconds / 3600L
        if (totalHours == 0L) return "${minutes}m %02ds".format(Locale.US, seconds)

        val days = totalHours / 24L
        val hours = totalHours % 24L
        if (days == 0L) return "${hours}h %02dm %02ds".format(Locale.US, minutes, seconds)

        return "${days}d %02dh %02dm".format(Locale.US, hours, minutes)
    }

    fun collectProcessExitHistory(context: Context, maxEntries: Int = 10): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return "(Unavailable — requires Android 11 / API 30+)\n"
        }

        val result = runCatching {
            val actManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            actManager?.getHistoricalProcessExitReasons(context.packageName, 0, maxEntries).orEmpty()
        }

        val reasons = result.getOrElse { e ->
            return "(Failed to read process exit history: ${e.message})\n"
        }

        if (reasons.isEmpty()) {
            return "(No previous process exits recorded by Android)\n"
        }

        return buildString {
            reasons.forEach { info ->
                val traceSnippet = readTraceSnippetIfRelevant(info)
                appendLine(
                    formatExitEntry(
                        timestampMs = info.timestamp,
                        pid = info.pid,
                        reason = info.reason,
                        status = info.status,
                        importance = info.importance,
                        pssKb = info.pss,
                        rssKb = info.rss,
                        description = info.description,
                        traceSnippet = traceSnippet,
                    )
                )
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun readTraceSnippetIfRelevant(info: ApplicationExitInfo): String? {
        val hasRelevantReason = info.reason == ApplicationExitInfo.REASON_CRASH ||
            info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
            info.reason == ApplicationExitInfo.REASON_ANR
        if (!hasRelevantReason) return null

        return runCatching {
            readTraceSnippet(
                stream = info.traceInputStream,
                isAnr = info.reason == ApplicationExitInfo.REASON_ANR,
            )
        }.getOrNull()
    }

    internal fun readTraceSnippet(stream: InputStream?, isAnr: Boolean = false): String? {
        if (stream == null) return null
        if (isAnr) return readAnrTraceSnippet(stream)
        val sb = StringBuilder()
        var lineCount = 0
        stream.bufferedReader().use { reader ->
            var line = reader.readLine()
            while (line != null && lineCount < MAX_TRACE_LINES && sb.length < MAX_TRACE_CHARS) {
                if (line.isNotBlank()) {
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(line.take(MAX_TRACE_CHARS - sb.length))
                    lineCount++
                }
                line = reader.readLine()
            }
        }
        return sb.toString().takeIf { it.isNotBlank() }
    }

    private fun readAnrTraceSnippet(stream: InputStream): String? {
        val header = mutableListOf<String>()
        val fallback = mutableListOf<String>()
        val mainBlock = mutableListOf<String>()
        val renderBlock = mutableListOf<String>()
        var section = 0 // 0=scanning, 1=main, 2=RenderThread
        var scanned = 0

        stream.bufferedReader().use { reader ->
            var line = reader.readLine()
            while (line != null && scanned < MAX_ANR_SCAN_LINES) {
                scanned++
                when (section) {
                    1 -> {
                        if (line.isBlank() || line.startsWith("\"")) {
                            section = 0
                            if (line.startsWith("\"RenderThread\"")) {
                                section = 2
                                renderBlock.add(line)
                            }
                        } else if (mainBlock.size < MAX_ANR_MAIN_LINES) {
                            mainBlock.add(line)
                        }
                    }
                    2 -> {
                        if (line.isBlank() || line.startsWith("\"")) {
                            section = 0
                        } else if (renderBlock.size < MAX_ANR_RENDER_LINES) {
                            renderBlock.add(line)
                        }
                    }
                    else -> {
                        if (line.isNotBlank() && fallback.size < MAX_TRACE_LINES) {
                            fallback.add(line)
                        }
                        if (mainBlock.isEmpty() && (
                                line.startsWith("Subject:") ||
                                    line.startsWith("RssHwmKb:") ||
                                    line.startsWith("RssKb:") ||
                                    line.startsWith("RssAnonKb:") ||
                                    line.startsWith("----- pid ")
                                )
                        ) {
                            header.add(line)
                        } else if (mainBlock.isEmpty() && line.startsWith("\"main\"")) {
                            section = 1
                            mainBlock.add(line)
                        } else if (renderBlock.isEmpty() && line.startsWith("\"RenderThread\"")) {
                            section = 2
                            renderBlock.add(line)
                        }
                    }
                }
                if (mainBlock.isNotEmpty() && renderBlock.isNotEmpty() && section == 0) break
                line = reader.readLine()
            }
        }

        val combined = if (mainBlock.isNotEmpty()) header + mainBlock + renderBlock else fallback
        if (combined.isEmpty()) return null
        val sb = StringBuilder()
        for (entry in combined) {
            if (sb.length >= MAX_ANR_TRACE_CHARS) break
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(entry.take(MAX_ANR_TRACE_CHARS - sb.length))
        }
        return sb.toString().takeIf { it.isNotBlank() }
    }

    internal fun formatExitEntry(
        timestampMs: Long,
        pid: Int,
        reason: Int,
        status: Int,
        importance: Int,
        pssKb: Long,
        rssKb: Long,
        description: String?,
        traceSnippet: String? = null,
    ): String {
        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US)
        val formattedTime = dateFormat.format(Date(timestampMs))
        val reasonLabel = mapExitReason(reason)
        val importanceLabel = mapImportance(importance)
        val pssMb = pssKb / 1024L
        val rssMb = rssKb / 1024L
        val desc = description?.takeIf { it.isNotBlank() } ?: "none"

        return buildString {
            append("  - ")
            append(formattedTime)
            append(" | PID=").append(pid)
            append(" | reason=").append(reasonLabel)
            append(" | importance=").append(importanceLabel)
            append(" | PSS=").append(pssMb).append("MB")
            append(" | RSS=").append(rssMb).append("MB")
            append(" | status=").append(status)
            append(" | desc=").append(desc)
            if (!traceSnippet.isNullOrBlank()) {
                append('\n')
                traceSnippet.lineSequence().forEach { traceLine ->
                    append("      trace: ").append(traceLine).append('\n')
                }
                if (endsWith('\n')) setLength(length - 1)
            }
        }
    }

    @SuppressLint("InlinedApi")
    internal fun mapExitReason(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_UNKNOWN -> "UNKNOWN"
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY (LMK)"
        ApplicationExitInfo.REASON_CRASH -> "CRASH (Java/Kotlin)"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE (Go/JNI)"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INIT_FAILURE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_OTHER -> "OTHER (OS/OEM kill)"
        REASON_FREEZER_CODE -> "FREEZER"
        REASON_PACKAGE_STATE_CHANGE_CODE -> "PACKAGE_STATE_CHANGE"
        REASON_PACKAGE_UPDATED_CODE -> "PACKAGE_UPDATED"
        else -> "CODE($reason)"
    }

    internal fun mapImportance(importance: Int): String = when (importance) {
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "FOREGROUND"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "FOREGROUND_SERVICE"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_TOP_SLEEPING -> "TOP_SLEEPING"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "VISIBLE"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE -> "PERCEPTIBLE"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_CANT_SAVE_STATE -> "CANT_SAVE_STATE"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE -> "SERVICE"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED -> "CACHED"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE -> "GONE"
        else -> "IMP($importance)"
    }
}
