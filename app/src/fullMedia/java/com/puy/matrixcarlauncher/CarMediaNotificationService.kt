package com.puy.matrixcarlauncher

import android.service.notification.NotificationListenerService

class CarMediaNotificationService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        MediaBackend.notifyListeners(this)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        MediaBackend.notifyListeners(this)
    }
}
