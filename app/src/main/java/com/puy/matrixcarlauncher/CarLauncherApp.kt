package com.puy.matrixcarlauncher

import android.app.Application
import android.content.Context
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CarLauncherApp : Application() {

    override fun onCreate() {
        super.onCreate()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            saveCrashLog(this, thread.name, throwable)
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    companion object {
        private const val CRASH_PREFS = "matrix_crash_log_prefs"
        private const val KEY_LAST_CRASH = "last_crash"
        private const val KEY_APP_VER = "app_ver"

        fun getCrashAppVersion(context: Context): Long {
            return context.getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
                .getLong(KEY_APP_VER, -1L)
        }

        fun setCrashAppVersion(context: Context, ver: Long) {
            context.getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_APP_VER, ver)
                .apply()
        }

        fun saveCrashLog(context: Context, threadName: String, throwable: Throwable) {
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val report = "[$ts] Thread=$threadName\n${sw.toString().take(1800)}"
                context.getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_LAST_CRASH, report)
                    .commit() // Synchronous commit before process dies
            } catch (_: Throwable) {
            }
        }

        fun getLastCrashLog(context: Context): String? {
            return context.getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_LAST_CRASH, null)
        }

        fun clearCrashLog(context: Context) {
            context.getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_LAST_CRASH)
                .apply()
        }
    }
}
