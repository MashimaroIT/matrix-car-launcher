package com.puy.matrixcarlauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast

object SplitScreenBackend {

    const val SUPPORTS_SPLIT_ACTION = true
    private val mainHandler = Handler(Looper.getMainLooper())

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
        val pm = context.packageManager
        val firstIntent = pm.getLaunchIntentForPackage(firstPkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val secondIntent = pm.getLaunchIntentForPackage(secondPkg)?.apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or
                    Intent.FLAG_ACTIVITY_MULTIPLE_TASK
            )
        }
        if (firstIntent == null || secondIntent == null) {
            Toast.makeText(context, context.getString(R.string.split_missing_app), Toast.LENGTH_SHORT).show()
            return
        }

        val svc = CarSplitScreenService.instance
        if (svc == null || !isServiceEnabled(context)) {
            Toast.makeText(context, context.getString(R.string.split_need_perm), Toast.LENGTH_LONG).show()
            openAccessibilitySettings(context)
            return
        }

        try {
            context.startActivity(firstIntent)
            mainHandler.postDelayed({
                svc.toggleSplitScreen()
                mainHandler.postDelayed({
                    try {
                        context.startActivity(secondIntent)
                    } catch (_: Exception) {
                        Toast.makeText(context, context.getString(R.string.split_failed), Toast.LENGTH_SHORT).show()
                    }
                }, 650L)
            }, 550L)
        } catch (_: Exception) {
            Toast.makeText(context, context.getString(R.string.split_failed), Toast.LENGTH_SHORT).show()
        }
    }
}
