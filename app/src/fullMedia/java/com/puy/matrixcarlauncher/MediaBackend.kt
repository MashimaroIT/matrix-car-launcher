package com.puy.matrixcarlauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import android.view.KeyEvent

/**
 * Full media backend with NotificationListenerService to read track title, artist, and source app.
 */
object MediaBackend {

    const val SUPPORTS_METADATA = true
    private val uiCallbacks = mutableSetOf<(NowPlayingState) -> Unit>()

    fun addUiCallback(context: Context, cb: (NowPlayingState) -> Unit) {
        uiCallbacks.add(cb)
        cb(readState(context))
    }

    fun removeUiCallback(cb: (NowPlayingState) -> Unit) {
        uiCallbacks.remove(cb)
    }

    fun notifyListeners(context: Context) {
        val state = readState(context)
        uiCallbacks.forEach { it(state) }
    }

    fun hasNotificationAccess(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        val target = ComponentName(context, CarMediaNotificationService::class.java).flattenToString()
        return enabled.split(':').any { it.equals(target, ignoreCase = true) }
    }

    fun openAccessSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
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

    fun readState(context: Context): NowPlayingState {
        val access = hasNotificationAccess(context)
        val audioActive = MediaCommon.isMusicActive(context)
        if (!access) {
            return NowPlayingState(
                supportsMetadata = true,
                hasAccess = false,
                isPlaying = audioActive,
                title = context.getString(if (audioActive) R.string.media_playing_title else R.string.media_need_perm_title),
                artist = context.getString(R.string.media_need_perm_hint),
                sourceApp = context.getString(if (audioActive) R.string.media_source_playing else R.string.media_source_idle)
            )
        }

        return try {
            val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                ?: return fallbackAccessState(context, audioActive)
            val component = ComponentName(context, CarMediaNotificationService::class.java)
            val active = pickBestController(msm.getActiveSessions(component))
                ?: return fallbackAccessState(context, audioActive)

            val meta = active.metadata
            val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
            val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
            val playing = active.playbackState?.state == PlaybackState.STATE_PLAYING || audioActive
            val appLabel = resolveAppLabel(context, active.packageName)

            NowPlayingState(
                supportsMetadata = true,
                hasAccess = true,
                isPlaying = playing,
                title = title.ifEmpty {
                    context.getString(if (playing) R.string.media_playing_title else R.string.media_idle)
                },
                artist = artist.ifEmpty { context.getString(R.string.media_default_artist) },
                sourceApp = appLabel
            )
        } catch (_: SecurityException) {
            NowPlayingState(supportsMetadata = true, hasAccess = false, isPlaying = audioActive)
        } catch (_: Exception) {
            fallbackAccessState(context, audioActive)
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
            MediaCommon.sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }
    }

    fun skipNext(context: Context) {
        val ctrl = findActiveController(context)
        if (ctrl != null) {
            ctrl.transportControls.skipToNext()
        } else {
            MediaCommon.sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
        }
    }

    fun skipPrevious(context: Context) {
        val ctrl = findActiveController(context)
        if (ctrl != null) {
            ctrl.transportControls.skipToPrevious()
        } else {
            MediaCommon.sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        }
    }

    private fun fallbackAccessState(context: Context, audioActive: Boolean): NowPlayingState {
        return NowPlayingState(
            supportsMetadata = true,
            hasAccess = true,
            isPlaying = audioActive,
            title = context.getString(if (audioActive) R.string.media_playing_title else R.string.media_ready_title),
            artist = context.getString(R.string.media_default_artist),
            sourceApp = context.getString(if (audioActive) R.string.media_source_playing else R.string.media_source_idle)
        )
    }

    private fun findActiveController(context: Context): MediaController? {
        if (!hasNotificationAccess(context)) return null
        return try {
            val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                ?: return null
            val component = ComponentName(context, CarMediaNotificationService::class.java)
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
}
