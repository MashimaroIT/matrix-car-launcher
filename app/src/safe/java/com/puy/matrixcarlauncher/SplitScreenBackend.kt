package com.puy.matrixcarlauncher

import android.content.Context
import android.content.Intent
import android.widget.Toast

/**
 * Play-Protect-safe split-screen fallback without AccessibilityService.
 */
object SplitScreenBackend {

    const val SUPPORTS_SPLIT_ACTION = false

    fun onHomeVisibilityChanged(@Suppress("UNUSED_PARAMETER") visible: Boolean) = Unit

    fun cancelPendingLaunch() = Unit

    fun isServiceEnabled(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = false

    fun openAccessibilitySettings(@Suppress("UNUSED_PARAMETER") context: Context) = Unit

    fun launchPair(context: Context, firstPkg: String, secondPkg: String) {
        val pm = context.packageManager
        val firstIntent = pm.getLaunchIntentForPackage(firstPkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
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
        try {
            context.startActivity(firstIntent)
            context.startActivity(secondIntent)
            Toast.makeText(context, context.getString(R.string.split_safe_hint), Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            Toast.makeText(context, context.getString(R.string.split_failed), Toast.LENGTH_SHORT).show()
        }
    }
}
