package com.puy.matrixcarlauncher

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Minimal AccessibilityService used solely to trigger Android's native Split-Screen action
 * (GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN) when launching paired apps from Matrix Car HUD+.
 */
class CarSplitScreenService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    fun toggleSplitScreen(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
    }

    companion object {
        @Volatile
        var instance: CarSplitScreenService? = null
    }
}
