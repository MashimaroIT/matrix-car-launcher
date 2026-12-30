package com.puy.matrixcarlauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.widget.Toast

object SplitScreenBackend {

    const val SUPPORTS_SPLIT_ACTION = true
    private const val TAG = "SplitScreen"
    private const val FIRST_APP_TIMEOUT_MS = 6000L
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    internal var isHomeInForeground = false
        private set
    private var lastLaunchElapsedMs = 0L
    private var pendingStep1: Runnable? = null
    private var pendingStep2: Runnable? = null

    fun onHomeVisibilityChanged(visible: Boolean) {
        isHomeInForeground = visible
        if (visible) {
            cancelPendingLaunch()
        }
    }

    fun cancelPendingLaunch() {
        pendingStep1?.let { mainHandler.removeCallbacks(it) }
        pendingStep2?.let { mainHandler.removeCallbacks(it) }
        pendingStep1 = null
        pendingStep2 = null
    }

    fun isServiceEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val target = ComponentName(context, CarSplitScreenService::class.java).flattenToString()
        return enabled.split(':').any { it.equals(target, ignoreCase = true) }
    }

    fun openAccessibilitySettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            val fallback = Intent(Settings.ACTION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(fallback)
        }
    }

    fun launchPair(context: Context, firstPkg: String, secondPkg: String) {
        // Prevent rapid double-taps from toggling split screen back off or freezing the task stack
        val now = SystemClock.elapsedRealtime()
        if (now - lastLaunchElapsedMs < 2000L) return

        val pm = context.packageManager
        val firstIntent = pm.getLaunchIntentForPackage(firstPkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        // NOTE: Do NOT use FLAG_ACTIVITY_MULTIPLE_TASK here — on car head units it stacks orphan
        // split tasks behind Home and causes frozen Home / peeking app edges after reboot.
        val secondIntent = pm.getLaunchIntentForPackage(secondPkg)?.apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        if (firstIntent == null || secondIntent == null) {
            Toast.makeText(context, context.getString(R.string.split_missing_app), Toast.LENGTH_SHORT).show()
            return
        }

        if (firstPkg == secondPkg) {
            Toast.makeText(context, context.getString(R.string.split_same_app), Toast.LENGTH_LONG).show()
            return
        }

        val svc = CarSplitScreenService.instance
        if (svc == null || !isServiceEnabled(context)) {
            Toast.makeText(context, context.getString(R.string.split_need_perm), Toast.LENGTH_LONG).show()
            openAccessibilitySettings(context)
            return
        }

        cancelPendingLaunch()
        lastLaunchElapsedMs = now

        val appCtx = context.applicationContext
        try {
            appCtx.startActivity(firstIntent)

            val step1 = object : Runnable { override fun run() {
                val self = this
                pendingStep1 = null
                // Home still in front means the first app is slow to open (coming back to Home cancels
                // this runnable), so wait for it. Home is NEVER forced into split-screen.
                if (isHomeInForeground) {
                    if (SystemClock.elapsedRealtime() - now < FIRST_APP_TIMEOUT_MS) {
                        pendingStep1 = self
                        mainHandler.postDelayed(self, 250L)
                    }
                    return
                }
                val activeSvc = CarSplitScreenService.instance ?: return
                if (!activeSvc.toggleSplitScreen()) {
                    // Newer Android versions reject the toggle, so pair the apps with launch-adjacent
                    Log.i(TAG, "Split toggle rejected, using launch-adjacent")
                    try {
                        appCtx.startActivity(SplitPairActivity.intent(appCtx, firstPkg, secondPkg))
                    } catch (_: Exception) {
                        Toast.makeText(appCtx, appCtx.getString(R.string.split_failed), Toast.LENGTH_SHORT).show()
                    }
                    return
                }

                val step2 = Runnable {
                    pendingStep2 = null
                    if (isHomeInForeground) return@Runnable
                    try {
                        appCtx.startActivity(secondIntent)
                    } catch (_: Exception) {
                        Toast.makeText(appCtx, appCtx.getString(R.string.split_failed), Toast.LENGTH_SHORT).show()
                    }
                }
                pendingStep2 = step2
                mainHandler.postDelayed(step2, 800L)
            } }
            pendingStep1 = step1
            mainHandler.postDelayed(step1, 700L)
        } catch (_: Exception) {
            cancelPendingLaunch()
            Toast.makeText(appCtx, appCtx.getString(R.string.split_failed), Toast.LENGTH_SHORT).show()
        }
    }
}
