package com.auralis.app

import android.app.ActivityManager
import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CrashSummary(
    val exceptionType: String,
    val message: String,
    val originFrame: String,
    val fullReport: String
)

/**
 * Offline uncaught exception + historical native/ANR process-exit logger.
 * Saves sanitized reports locally and launches [CrashReportActivity] in `:crash`.
 */
object CrashLogger {
    private const val TAG = "AuralisCrash"
    private const val PREFS = "AuralisCrashPrefs"
    private const val KEY_LAST_EXIT_TS = "last_recorded_exit_ts"
    private const val CRASH_DIR = "crash_logs"
    private const val LATEST_CRASH_FILE = "latest_crash.txt"
    private const val LATEST_NATIVE_FILE = "latest_native_crash.txt"

    @Volatile
    private var installed = false

    fun install(app: Application) {
        if (installed) return
        val proc = Application.getProcessName()
        if (proc.endsWith(":crash")) return
        installed = true

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            var launched = false
            try {
                val report = formatCrashReport(
                    threadName = thread.name,
                    throwable = throwable,
                    versionName = BuildConfig.VERSION_NAME,
                    versionCode = BuildConfig.VERSION_CODE,
                    deviceDesc = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})"
                )
                val logFile = writeInternalCrashFile(app, LATEST_CRASH_FILE, report)
                writeToPublicDownloads(app, report)

                val intent = Intent(app, CrashReportActivity::class.java).apply {
                    putExtra(CrashReportActivity.EXTRA_REPORT_TEXT, report)
                    putExtra(CrashReportActivity.EXTRA_REPORT_PATH, logFile.absolutePath)
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TASK or
                            Intent.FLAG_ACTIVITY_NO_ANIMATION
                    )
                }
                app.startActivity(intent)
                launched = true
            } catch (t: Throwable) {
                Log.e(TAG, "Failed writing crash report: ${t.message}")
            }

            if (launched) {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            } else {
                previous?.uncaughtException(thread, throwable)
            }
        }

        // Capture prior native / ANR exits on Android 11+ asynchronously without blocking startup
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Thread({
                recordHistoricalNativeExit(app)
            }, "auralis-exit-audit").start()
        }
    }

    fun getLatestCrashFile(context: Context): File? {
        val primary = File(File(context.filesDir, CRASH_DIR), LATEST_CRASH_FILE)
        if (primary.exists() && primary.length() > 0L) return primary
        val native = File(File(context.filesDir, CRASH_DIR), LATEST_NATIVE_FILE)
        if (native.exists() && native.length() > 0L) return native
        return null
    }

    fun summarizeThrowable(throwable: Throwable): CrashSummary {
        var root: Throwable = throwable
        while (root.cause != null && root.cause !== root) {
            root = root.cause!!
        }
        val origin = root.stackTrace
            .firstOrNull { it.className.startsWith("com.auralis.app") }
            ?.let { "${it.className.substringAfterLast('.')}.${it.methodName}(${it.fileName}:${it.lineNumber})" }
            ?: root.stackTrace.firstOrNull()?.toString().orEmpty()
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        return CrashSummary(
            exceptionType = root.javaClass.name,
            message = root.message.orEmpty().ifBlank { throwable.message.orEmpty() },
            originFrame = origin,
            fullReport = sw.toString()
        )
    }

    fun formatCrashReport(
        threadName: String,
        throwable: Throwable,
        versionName: String,
        versionCode: Int,
        deviceDesc: String,
        timestampMs: Long = System.currentTimeMillis()
    ): String {
        val summary = summarizeThrowable(throwable)
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(Date(timestampMs))
        return buildString {
            appendLine("=== AURALIS CRASH REPORT ===")
            appendLine("Time: $ts")
            appendLine("Version: v$versionName ($versionCode)")
            appendLine("Device: $deviceDesc")
            appendLine("Thread: $threadName")
            appendLine("Root Exception: ${summary.exceptionType}: ${summary.message}")
            if (summary.originFrame.isNotBlank()) {
                appendLine("App Origin: ${summary.originFrame}")
            }
            appendLine()
            appendLine("--- Stack Trace ---")
            append(summary.fullReport)
        }
    }

    private fun writeInternalCrashFile(context: Context, name: String, content: String): File {
        val dir = File(context.filesDir, CRASH_DIR).apply { mkdirs() }
        val file = File(dir, name)
        file.writeText(content, Charsets.UTF_8)
        return file
    }

    private fun writeToPublicDownloads(context: Context, content: String) {
        try {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val filename = "auralis-crash-$stamp.log"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, filename)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Auralis")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
            resolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (_: Throwable) {
            // Public Downloads export is best-effort; internal crash file always succeeds.
        }
    }

    private fun recordHistoricalNativeExit(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val lastSeen = prefs.getLong(KEY_LAST_EXIT_TS, 0L)
            val reasons = am.getHistoricalProcessExitReasons(context.packageName, 0, 5)
            val target = reasons.firstOrNull { info ->
                info.timestamp > lastSeen &&
                    !info.processName.endsWith(":crash") &&
                    (info.reason == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE ||
                        info.reason == android.app.ApplicationExitInfo.REASON_ANR ||
                        info.reason == android.app.ApplicationExitInfo.REASON_LOW_MEMORY)
            } ?: return
            prefs.edit().putLong(KEY_LAST_EXIT_TS, target.timestamp).apply()
            val trace = target.traceInputStream?.bufferedReader()?.use { it.readText().take(24_000) }.orEmpty()
            val report = buildString {
                appendLine("=== AURALIS HISTORICAL PROCESS EXIT ===")
                appendLine("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date(target.timestamp))}")
                appendLine("Version: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                appendLine("Process: ${target.processName}")
                appendLine("Reason: ${target.reason} (${target.description.orEmpty()})")
                if (trace.isNotBlank()) {
                    appendLine()
                    appendLine("--- Trace ---")
                    appendLine(trace)
                }
            }
            writeInternalCrashFile(context, LATEST_NATIVE_FILE, report)
        } catch (_: Throwable) {}
    }
}
