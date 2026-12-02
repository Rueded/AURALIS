package com.auralis.app

import org.junit.Assert.assertTrue
import org.junit.Test

class CrashLoggerTest {

    @Test
    fun summarizesRootCauseAndFormatsReadableReport() {
        val root = IllegalStateException("AudioSink overflow")
        val outer = RuntimeException("Player failed", root)
        val report = CrashLogger.formatCrashReport(
            threadName = "main",
            throwable = outer,
            versionName = "15.0",
            versionCode = 25,
            deviceDesc = "TestDevice (Android 15, API 35)",
            timestampMs = 1_700_000_000_000L
        )
        assertTrue(report.contains("=== AURALIS CRASH REPORT ==="))
        assertTrue(report.contains("Version: v15.0 (25)"))
        assertTrue(report.contains("Thread: main"))
        assertTrue(report.contains("Root Exception: java.lang.IllegalStateException: AudioSink overflow"))
        assertTrue(report.contains("CrashLoggerTest"))
    }
}
