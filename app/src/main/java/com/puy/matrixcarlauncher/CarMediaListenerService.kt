package com.puy.matrixcarlauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.KeyEvent

data class NowPlayingState(
    val hasAccess: Boolean = false,
    val isPlaying: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val sourceApp: String = ""
)

class CarMediaListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        notifyListeners(this)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        notifyListeners(this)
    }

    companion object {
        private val uiCallbacks = mutableSetOf<(NowPlayingState) -> Unit>()

        fun addUiCallback(context: Context, cb: (NowPlayingState) -> Unit) {
            uiCallbacks.add(cb)
            cb(readCurrentState(context))
        }

        fun removeUiCallback(cb: (NowPlayingState) -> Unit) {
            uiCallbacks.remove(cb)
        }

        fun notifyListeners(context: Context) {
            val state = readCurrentState(context)
            uiCallbacks.forEach { it(state) }
        }

        fun hasNotificationAccess(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val target = ComponentName(context, CarMediaListenerService::class.java).flattenToString()
            return enabled.split(':').any { it.equals(target, ignoreCase = true) }
        }

        fun openNotificationAccessSettings(context: Context) {
            try {
                val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (_: Exception) {
                // Fallback to general settings if head unit ROM lacks direct screen
                val fallback = Intent(Settings.ACTION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
            }
        }

        fun readCurrentState(context: Context): NowPlayingState {
            val access = hasNotificationAccess(context)
            if (!access) return NowPlayingState(hasAccess = false)

            return try {
                val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                    ?: return NowPlayingState(hasAccess = true)
                val component = ComponentName(context, CarMediaListenerService::class.java)
                val controllers = msm.getActiveSessions(component)
                val active = pickBestController(controllers) ?: return NowPlayingState(hasAccess = true)

                val meta = active.metadata
                val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
                val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
                val playing = active.playbackState?.state == PlaybackState.STATE_PLAYING
                val appLabel = resolveAppLabel(context, active.packageName)

                NowPlayingState(
                    hasAccess = true,
                    isPlaying = playing,
                    title = title,
                    artist = artist,
                    sourceApp = appLabel
                )
            } catch (_: SecurityException) {
                NowPlayingState(hasAccess = false)
            } catch (_: Exception) {
                NowPlayingState(hasAccess = true)
            }
        }

        fun togglePlayPause(context: Context) {
            val ctrl = findActiveController(context)
            if (ctrl != null) {
                val state = ctrl.playbackState?.state
                if (state == PlaybackState.STATE_PLAYING) {
                    ctrl.transportControls.pause()
                } else {
                    ctrl.transportControls.play()
                }
            } else {
                sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            }
        }

        fun skipNext(context: Context) {
            val ctrl = findActiveController(context)
            if (ctrl != null) {
                ctrl.transportControls.skipToNext()
            } else {
                sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
            }
        }

        fun skipPrevious(context: Context) {
            val ctrl = findActiveController(context)
            if (ctrl != null) {
                ctrl.transportControls.skipToPrevious()
            } else {
                sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            }
        }

        private fun findActiveController(context: Context): MediaController? {
            if (!hasNotificationAccess(context)) return null
            return try {
                val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                    ?: return null
                val component = ComponentName(context, CarMediaListenerService::class.java)
                pickBestController(msm.getActiveSessions(component))
            } catch (_: Exception) {
                null
            }
        }

        private fun pickBestController(controllers: List<MediaController>): MediaController? {
            if (controllers.isEmpty()) return null
            return controllers.firstOrNull {
                it.playbackState?.state == PlaybackState.STATE_PLAYING
            } ?: controllers.firstOrNull()
        }

        private fun resolveAppLabel(context: Context, packageName: String): String {
            return try {
                val pm = context.packageManager
                val info = pm.getApplicationInfo(packageName, 0)
                pm.getApplicationLabel(info).toString()
            } catch (_: Exception) {
                packageName
            }
        }

        private fun sendMediaKey(context: Context, keyCode: Int) {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        }
    }
}
