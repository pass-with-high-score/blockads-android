package app.pwhs.blockads.utils

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.Process
import android.os.SystemClock
import app.pwhs.blockads.BuildConfig
import app.pwhs.blockads.service.AdBlockVpnService
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Collects and formats detailed device environment info, Android process exit history,
 * Timber file logs, and noise-filtered system logcat output for offline debugging.
 */
object LogcatExporter {

    private const val MAX_LOGCAT_LINES = 2500
    private const val MAX_FILE_LOG_LINES = 1000
    private const val MAX_TRIAGE_LINES = 60

    internal data class LogcatFilterResult(
        val lines: List<String>,
        val filteredCount: Int,
    )

    private val CRITICAL_KEYWORDS = listOf(
        "blockads",
        "tunnel",
        "wireguard",
        "vpn",
        "panic",
        "fatal",
        "androidruntime",
        "sigsegv",
        "sigabrt",
        "tombstone",
        "outofmemory",
        "anr",
        "exception",
        "backtrace",
        "gomobile",
        "go.runtime",
    )

    private val NOISY_PATTERNS = listOf(
        "gralloc4",
        "qdgralloc",
        "Empty SMPTE 2094-40",
        "ScrollIdentify",
        "libPerfCtl",
        "RenderInspector",
        "BLASTBufferQueue",
        "BufferQueueProducer",
        "BufferQueueConsumer",
        "ImeTracker",
        "InsetsController",
        "InputTransport",
        "Choreographer",
        "OpenGLRenderer",
        "OnBackInvokedCallback",
        "SurfaceSyncGroup",
        "ViewRootImpl",
        "DecorView",
        "AutofillManager",
        "VRI[",
    )

    private val LOGCAT_WARN_OR_ERROR_REGEX = Regex("""\s[WEF]\s""")

    private val TRIAGE_KEYWORDS = listOf(
        "onDestroy",
        "onRevoke",
        "revoked",
        "Process started:",
        "system restart",
        "panic",
        "fatal",
        "exception",
        "SIGSEGV",
        "SIGABRT",
        "OutOfMemory",
        "ANR",
        "still running after",
        "Failed to ",
    )

    fun collectDeviceInfo(context: Context): String {
        val sb = StringBuilder()
        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US)
        val now = dateFormat.format(Date())

        sb.appendLine("================================================================================")
        sb.appendLine("  BLOCKADS DIAGNOSTIC & LOGCAT REPORT")
        sb.appendLine("  Generated: $now")
        sb.appendLine("================================================================================")
        sb.appendLine()

        // 1. Application Info
        val processUptime = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                val elapsedMs = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
                ProcessExitDiagnostics.formatDuration(elapsedMs)
            }.getOrElse { "Unknown" }
        } else {
            "Unknown"
        }

        sb.appendLine("--- [1] APPLICATION INFO ---")
        sb.appendLine("  App Name:         BlockAds")
        sb.appendLine("  Package:          ${context.packageName}")
        sb.appendLine("  Version Name:     ${BuildConfig.VERSION_NAME}")
        sb.appendLine("  Version Code:     ${BuildConfig.VERSION_CODE}")
        sb.appendLine("  Build Type:       ${BuildConfig.BUILD_TYPE}")
        sb.appendLine("  Process ID (PID): ${Process.myPid()}")
        sb.appendLine("  Process Uptime:   $processUptime")
        sb.appendLine("  Local File Logs:  ${if (FileLoggingTree.isEnabled) "Enabled" else "Disabled"}")
        sb.appendLine("  Target SDK:       ${context.applicationInfo.targetSdkVersion}")
        sb.appendLine()

        // 2. Device & OS
        sb.appendLine("--- [2] DEVICE & OS ---")
        sb.appendLine("  Manufacturer:     ${Build.MANUFACTURER}")
        sb.appendLine("  Brand / Model:    ${Build.BRAND} ${Build.MODEL}")
        sb.appendLine("  Device / Product: ${Build.DEVICE} (${Build.PRODUCT})")
        sb.appendLine("  Hardware / Board: ${Build.HARDWARE} / ${Build.BOARD}")
        sb.appendLine("  Android Version:  ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            sb.appendLine("  Security Patch:   ${Build.VERSION.SECURITY_PATCH}")
        }
        sb.appendLine("  Supported ABIs:   ${Build.SUPPORTED_ABIS.joinToString(", ")}")
        sb.appendLine("  Locale / TZ:      ${Locale.getDefault()} / ${TimeZone.getDefault().id}")
        sb.appendLine()

        // 3. System Resources & Power Restrictions
        sb.appendLine("--- [3] SYSTEM RESOURCES ---")
        val actManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        actManager?.getMemoryInfo(memInfo)
        val totalMb = memInfo.totalMem / (1024 * 1024)
        val availMb = memInfo.availMem / (1024 * 1024)
        sb.appendLine("  RAM Available:    $availMb MB / $totalMb MB (LowMem: ${memInfo.lowMemory})")

        val rt = Runtime.getRuntime()
        val usedHeapMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val maxHeapMb = rt.maxMemory() / (1024 * 1024)
        sb.appendLine("  JVM Heap:         $usedHeapMb MB used / $maxHeapMb MB max")

        val powerInfo = ProcessExitDiagnostics.collectPowerRestrictionInfo(context)
        sb.appendLine("  Battery Opt:      ${formatBatteryOpt(powerInfo.ignoringBatteryOptimizations)}")
        sb.appendLine("  Background Restr.: ${formatTriState(powerInfo.backgroundRestricted)}")
        sb.appendLine("  Power Save Mode:  ${formatTriState(powerInfo.powerSaveMode)}")
        sb.appendLine()

        // 4. Network & VPN Status
        sb.appendLine("--- [4] NETWORK & PROTECTION STATUS ---")
        val vpnPrepared = VpnService.prepare(context) == null
        sb.appendLine("  VPN Permission:   ${if (vpnPrepared) "Prepared (Granted)" else "Not Prepared"}")

        val connMgr = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            connMgr?.getNetworkCapabilities(connMgr.activeNetwork)
        } else {
            null
        }
        val (networkType, hasInternet, isValidated) = if (caps != null || Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val type = when {
                caps == null -> "None / Disconnected"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN Active"
                else -> "Other"
            }
            val net = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            val valNet = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            Triple(type, net, valNet)
        } else {
            @Suppress("DEPRECATION")
            val info = connMgr?.activeNetworkInfo
            @Suppress("DEPRECATION")
            val type = when {
                info == null || !info.isConnected -> "None / Disconnected"
                info.type == ConnectivityManager.TYPE_WIFI -> "Wi-Fi"
                info.type == ConnectivityManager.TYPE_MOBILE -> "Cellular"
                info.type == ConnectivityManager.TYPE_ETHERNET -> "Ethernet"
                info.type == ConnectivityManager.TYPE_VPN -> "VPN Active"
                else -> "Other"
            }
            @Suppress("DEPRECATION")
            val connected = info?.isConnected == true
            Triple(type, connected, connected)
        }
        sb.appendLine("  Active Network:   $networkType (Internet: $hasInternet, Validated: $isValidated)")

        val vpnStartTs = AdBlockVpnService.startTimestamp
        val vpnUptime = if (vpnStartTs > 0L) {
            ProcessExitDiagnostics.formatDuration((System.currentTimeMillis() - vpnStartTs).coerceAtLeast(0L))
        } else {
            "N/A"
        }
        val lastStopTs = AdBlockVpnService.lastStoppedTimestamp
        val lastStopFormatted = if (lastStopTs > 0L) {
            dateFormat.format(Date(lastStopTs))
        } else {
            "None"
        }
        sb.appendLine("  VPN Service State: ${AdBlockVpnService.state.value}")
        sb.appendLine("  VPN Uptime:       $vpnUptime")
        sb.appendLine("  Last VPN Stop:    $lastStopFormatted")
        sb.appendLine("  Private DNS Strict: ${AdBlockVpnService.privateDnsStrict.value}")
        sb.appendLine()

        return sb.toString()
    }

    private fun formatBatteryOpt(ignoring: Boolean?): String = when (ignoring) {
        true -> "Unrestricted (Ignored)"
        false -> "Restricted (Optimized)"
        null -> "Unknown"
    }

    private fun formatTriState(value: Boolean?): String = when (value) {
        true -> "Yes"
        false -> "No"
        null -> "Unknown"
    }

    internal fun filterLogcatLines(
        lines: Sequence<String>,
        maxLines: Int = MAX_LOGCAT_LINES,
    ): LogcatFilterResult {
        val limit = maxLines.coerceAtLeast(1)
        val ring = ArrayDeque<String>(minOf(limit, 256))
        var filteredCount = 0

        for (line in lines) {
            if (isNoisyLogcatLine(line)) {
                filteredCount++
                continue
            }
            if (ring.size >= limit) {
                ring.removeFirst()
            }
            ring.addLast(line)
        }

        return LogcatFilterResult(
            lines = ring.toList(),
            filteredCount = filteredCount,
        )
    }

    private fun isNoisyLogcatLine(line: String): Boolean {
        val isCritical = CRITICAL_KEYWORDS.any { line.contains(it, ignoreCase = true) }
        if (isCritical) return false
        return NOISY_PATTERNS.any { line.contains(it, ignoreCase = true) }
    }

    internal fun captureLogcatWithStats(maxLines: Int = MAX_LOGCAT_LINES): LogcatFilterResult {
        var process: java.lang.Process? = null
        return try {
            process = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "threadtime"))
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                filterLogcatLines(reader.lineSequence(), maxLines)
            }
        } catch (e: Exception) {
            LogcatFilterResult(
                lines = listOf("Logcat capture unavailable: ${e.message}"),
                filteredCount = 0,
            )
        } finally {
            process?.destroy()
        }
    }

    fun captureLogcat(maxLines: Int = MAX_LOGCAT_LINES): List<String> =
        captureLogcatWithStats(maxLines).lines

    fun readAppFileLogs(context: Context, maxLines: Int = MAX_FILE_LOG_LINES): String {
        val primaryDir = FileLoggingTree.logDir(context)
        val legacyDir = FileLoggingTree.legacyLogDir(context)
        val activeDir = if (hasNonEmptyLogFiles(primaryDir)) primaryDir else legacyDir

        val currentFile = File(activeDir, FileLoggingTree.LOG_FILE_NAME)
        val oldFile = File(activeDir, FileLoggingTree.OLD_LOG_FILE_NAME)

        val currentExists = currentFile.exists() && currentFile.length() > 0L
        val oldExists = oldFile.exists() && oldFile.length() > 0L
        if (!currentExists && !oldExists) {
            return "(No app event logs recorded yet)\n"
        }

        return try {
            val currentLines = if (currentExists) currentFile.readLines() else emptyList()
            val merged = if (currentLines.size < maxLines && oldExists) {
                val remaining = maxLines - currentLines.size
                val oldTail = oldFile.readLines().takeLast(remaining)
                buildList {
                    addAll(oldTail)
                    if (oldTail.isNotEmpty() && currentLines.isNotEmpty()) {
                        add("--- [rotated to new log file] ---")
                    }
                    addAll(currentLines)
                }
            } else {
                if (currentLines.size > maxLines) currentLines.takeLast(maxLines) else currentLines
            }

            if (merged.isEmpty()) {
                "(No app event logs recorded yet)\n"
            } else {
                merged.joinToString("\n") + "\n"
            }
        } catch (e: Exception) {
            "(Failed to read file logs: ${e.message})\n"
        }
    }

    private fun hasNonEmptyLogFiles(dir: File): Boolean {
        val current = File(dir, FileLoggingTree.LOG_FILE_NAME)
        val old = File(dir, FileLoggingTree.OLD_LOG_FILE_NAME)
        return (current.exists() && current.length() > 0L) || (old.exists() && old.length() > 0L)
    }

    internal fun extractErrorSummary(
        appLogs: String,
        logcatLines: List<String>,
        maxLines: Int = MAX_TRIAGE_LINES,
    ): List<String> {
        val matches = mutableListOf<String>()

        appLogs.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isNotEmpty() && isHighSignalAppLogLine(trimmed)) {
                matches.add("[APP] $trimmed")
            }
        }

        logcatLines.forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isNotEmpty() && isHighSignalLogcatLine(trimmed)) {
                matches.add("[SYS] $trimmed")
            }
        }

        val collapsed = mutableListOf<String>()
        for (entry in matches) {
            if (collapsed.lastOrNull() != entry) {
                collapsed.add(entry)
            }
        }
        return if (collapsed.size > maxLines) collapsed.takeLast(maxLines) else collapsed
    }

    private fun isHighSignalAppLogLine(line: String): Boolean {
        if (line.contains(" W/[") || line.contains(" E/[") || line.contains(" WTF/[")) return true
        return TRIAGE_KEYWORDS.any { line.contains(it, ignoreCase = true) }
    }

    private fun isHighSignalLogcatLine(line: String): Boolean {
        if (LOGCAT_WARN_OR_ERROR_REGEX.containsMatchIn(line)) return true
        return TRIAGE_KEYWORDS.any { line.contains(it, ignoreCase = true) }
    }

    fun generateReport(
        context: Context,
        logcatProvider: (() -> List<String>)? = null,
    ): String {
        val sb = StringBuilder()
        sb.append(collectDeviceInfo(context))

        // 5. Process Exit History
        sb.appendLine("================================================================================")
        sb.appendLine("  [5] PROCESS EXIT HISTORY (Android ApplicationExitInfo)")
        sb.appendLine("================================================================================")
        sb.append(ProcessExitDiagnostics.collectProcessExitHistory(context))
        sb.appendLine()

        val appLogs = readAppFileLogs(context)
        val filteredLogcat = if (logcatProvider == null) {
            captureLogcatWithStats()
        } else {
            filterLogcatLines(logcatProvider().asSequence())
        }

        // 6. Quick Triage
        sb.appendLine("================================================================================")
        sb.appendLine("  [6] QUICK TRIAGE (Recent Warnings, Errors & Lifecycle Events)")
        sb.appendLine("================================================================================")
        val triageLines = extractErrorSummary(appLogs, filteredLogcat.lines)
        if (triageLines.isEmpty()) {
            sb.appendLine("(No warnings, errors, or disconnect events found in captured logs)")
        } else {
            triageLines.forEach { sb.appendLine(it) }
        }
        sb.appendLine()

        // 7. Application logs
        sb.appendLine("================================================================================")
        sb.appendLine("  [7] APPLICATION FILE LOGS (Timber Event History)")
        sb.appendLine("================================================================================")
        sb.append(appLogs)
        sb.appendLine()

        // 8. System Logcat dump
        sb.appendLine("================================================================================")
        sb.appendLine("  [8] SYSTEM LOGCAT DUMP (Go Tunnel Engine & Runtime — Noise Filtered)")
        sb.appendLine("================================================================================")
        if (filteredLogcat.filteredCount > 0) {
            sb.appendLine(
                "(Filtered ${filteredLogcat.filteredCount} noisy system/GPU lines; showing ${filteredLogcat.lines.size} relevant lines)"
            )
        }
        if (filteredLogcat.lines.isEmpty()) {
            sb.appendLine("(Logcat buffer empty)")
        } else {
            filteredLogcat.lines.forEach { sb.appendLine(it) }
        }
        sb.appendLine()

        sb.appendLine("================================================================================")
        sb.appendLine("  END OF DIAGNOSTIC REPORT")
        sb.appendLine("================================================================================")

        return sb.toString()
    }

    fun createReportFile(context: Context, reportContent: String = generateReport(context)): File {
        val logDir = File(context.cacheDir, "logs").apply { if (!exists()) mkdirs() }
        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val exportFile = File(logDir, "blockads_logcat_$timeStamp.txt")
        exportFile.writeText(reportContent)
        return exportFile
    }

    fun exportAndShare(context: Context, chooserTitle: String) {
        val reportFile = createReportFile(context)
        ExportHelper.shareFileWithDownloadsFallback(
            context = context,
            file = reportFile,
            mimeType = "text/plain",
            subject = "BlockAds Logcat & Diagnostics",
            chooserTitle = chooserTitle
        )
    }
}
