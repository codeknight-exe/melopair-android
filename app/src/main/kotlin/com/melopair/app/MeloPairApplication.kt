package com.melopair.app

import android.app.Application
import android.util.Log
import com.melopair.app.security.SecurityManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

class MeloPairApplication : Application() {

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        setupGlobalCrashHandler()

        // Background asynchronous initialization - ZERO Main-Thread blocking
        applicationScope.launch {
            runCatching {
                // Initialize security manager (EncryptedSharedPreferences)
                SecurityManager.init(applicationContext)
            }.onFailure { Log.w("MeloPairApp", "SecurityManager async init notice: ${it.message}") }
        }
    }

    private fun setupGlobalCrashHandler() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                val pw = PrintWriter(sw)
                throwable.printStackTrace(pw)
                val rawStackTrace = sw.toString()

                // Defensive secret redaction before writing to disk
                val redactedStackTrace = SecurityManager.redactSecrets(rawStackTrace)

                val crashFile = File(filesDir, "last_crash.txt")
                crashFile.writeText(
                    """
                    |=== MELOPAIR CRASH REPORT ===
                    |Time: ${System.currentTimeMillis()}
                    |Thread: ${thread.name}
                    |Exception: ${throwable.javaClass.name}: ${throwable.message}
                    |
                    |$redactedStackTrace
                    """.trimMargin()
                )
            } catch (e: Exception) {
                // Ignore errors during crash reporting
            } finally {
                defaultHandler?.uncaughtException(thread, throwable)
            }
        }
    }
}
