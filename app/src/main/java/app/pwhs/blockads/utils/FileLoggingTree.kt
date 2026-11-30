package app.pwhs.blockads.utils

import android.content.Context
import android.util.Log
import timber.log.Timber
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FileLoggingTree(context: Context) : Timber.DebugTree() {

    companion object {
        const val LOG_DIR_NAME = "logs"
        const val LOG_FILE_NAME = "blockads_logs.txt"
        const val OLD_LOG_FILE_NAME = "blockads_logs_old.txt"
        const val MAX_FILE_SIZE_BYTES = 5L * 1024 * 1024
        private const val PREFS_NAME = "blockads_logging_prefs"
        private const val PREF_ENABLED = "diagnostic_logging_enabled"

        @Volatile
        var isEnabled: Boolean = true
            private set

        fun isEnabledOnDisk(context: Context): Boolean = runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(PREF_ENABLED, true)
        }.getOrDefault(true)

        fun setEnabled(context: Context, enabled: Boolean) {
            isEnabled = enabled
            runCatching {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(PREF_ENABLED, enabled)
                    .apply()
            }
        }

        fun logDir(context: Context): File = File(context.filesDir, LOG_DIR_NAME)

        fun legacyLogDir(context: Context): File = File(context.cacheDir, LOG_DIR_NAME)
    }

    private val logDir = logDir(context).apply { mkdirs() }
    private val writeLock = Any()
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    init {
        isEnabled = isEnabledOnDisk(context)
        migrateLegacyLogs(context)
    }

    private val logFile: File
        get() {
            val file = File(logDir, LOG_FILE_NAME)
            if (!file.exists()) {
                file.createNewFile()
            }

            if (file.length() > MAX_FILE_SIZE_BYTES) {
                val backupFile = File(logDir, OLD_LOG_FILE_NAME)
                if (backupFile.exists()) backupFile.delete()
                file.renameTo(backupFile)
                file.createNewFile()
            }
            return file
        }

    private fun migrateLegacyLogs(context: Context) {
        runCatching {
            val legacyDir = legacyLogDir(context)
            val destCurrent = File(logDir, LOG_FILE_NAME)
            val srcCurrent = File(legacyDir, LOG_FILE_NAME)
            if (!destCurrent.exists() && srcCurrent.exists()) {
                moveOrCopyFile(srcCurrent, destCurrent)
            }
            val destOld = File(logDir, OLD_LOG_FILE_NAME)
            val srcOld = File(legacyDir, OLD_LOG_FILE_NAME)
            if (!destOld.exists() && srcOld.exists()) {
                moveOrCopyFile(srcOld, destOld)
            }
        }
    }

    private fun moveOrCopyFile(source: File, destination: File) {
        if (source.renameTo(destination)) return
        source.copyTo(destination, overwrite = false)
        source.delete()
    }

    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        if (app.pwhs.blockads.BuildConfig.DEBUG) {
            super.log(priority, tag, message, t)
        }
        if (!isEnabled) return

        try {
            val priorityStr = when (priority) {
                Log.VERBOSE -> "V"
                Log.DEBUG -> "D"
                Log.INFO -> "I"
                Log.WARN -> "W"
                Log.ERROR -> "E"
                Log.ASSERT -> "WTF"
                else -> "?"
            }
            val threadName = Thread.currentThread().name
            val stackTrace = t?.let { Log.getStackTraceString(it) }

            synchronized(writeLock) {
                val timeStamp = dateFormat.format(Date())
                val logHeader = "$timeStamp $priorityStr/[${tag ?: "BlockAds"}] <$threadName>"
                FileWriter(logFile, true).use { writer ->
                    writer.append("$logHeader: $message\n")
                    stackTrace?.let { writer.append(it).append("\n") }
                }
            }
        } catch (e: Exception) {
            Log.e("FileLoggingTree", "Failed to write local log", e)
        }
    }
}
