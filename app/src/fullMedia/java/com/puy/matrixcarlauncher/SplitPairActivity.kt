package com.puy.matrixcarlauncher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Opens an app pair on Android versions that reject GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN.
 *
 * Home cannot be split, so this short-lived activity takes the left half: it opens the second app
 * next to itself, then opens the first app in its own half and finishes.
 */
class SplitPairActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private var started = false

    override fun onResume() {
        super.onResume()
        if (started) return
        started = true
        step(250L) {
            open(intent.getStringExtra(EXTRA_SECOND), Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
            step(900L) {
                Log.i("SplitScreen", "Split entered: $isInMultiWindowMode")
                open(intent.getStringExtra(EXTRA_FIRST), 0)
                step(500L) { finish() }
            }
        }
    }

    /** Runs the next step unless the driver pressed Home meanwhile, so no app pops up over Home. */
    private fun step(delayMs: Long, action: () -> Unit) {
        handler.postDelayed({
            if (SplitScreenBackend.isHomeInForeground) finish() else action()
        }, delayMs)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun open(pkg: String?, extraFlags: Int) {
        val launch = pkg?.let { packageManager.getLaunchIntentForPackage(it) } ?: return
        try {
            startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or extraFlags))
        } catch (e: Exception) {
            Log.w("SplitScreen", "Cannot open $pkg", e)
        }
    }

    companion object {
        private const val EXTRA_FIRST = "first"
        private const val EXTRA_SECOND = "second"

        fun intent(context: Context, firstPkg: String, secondPkg: String): Intent =
            Intent(context, SplitPairActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra(EXTRA_FIRST, firstPkg)
                .putExtra(EXTRA_SECOND, secondPkg)
    }
}
