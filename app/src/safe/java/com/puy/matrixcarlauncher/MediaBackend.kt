package com.puy.matrixcarlauncher

import android.content.Context
import android.view.KeyEvent

/**
 * Play-Protect-safe media backend using only standard AudioManager calls.
 */
object MediaBackend {

    const val SUPPORTS_METADATA = false

    fun addUiCallback(context: Context, cb: (NowPlayingState) -> Unit) {
        cb(readState(context))
    }

    fun removeUiCallback(@Suppress("UNUSED_PARAMETER") cb: (NowPlayingState) -> Unit) = Unit

    fun readState(context: Context): NowPlayingState {
        val playing = MediaCommon.isMusicActive(context)
        return NowPlayingState(
            supportsMetadata = false,
            hasAccess = true,
            hasSession = playing,
            isPlaying = playing,
            title = context.getString(if (playing) R.string.media_playing_title else R.string.media_ready_title),
            artist = context.getString(R.string.media_safe_hint),
            sourceApp = context.getString(if (playing) R.string.media_source_playing else R.string.media_source_audio)
        )
    }

    fun hasActiveSession(context: Context): Boolean = MediaCommon.isMusicActive(context)

    fun seekTo(@Suppress("UNUSED_PARAMETER") context: Context, @Suppress("UNUSED_PARAMETER") positionMs: Long) = Unit

    fun hasNotificationAccess(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = true

    fun openAccessSettings(@Suppress("UNUSED_PARAMETER") context: Context) = Unit

    fun togglePlayPause(context: Context) {
        val key = if (MediaCommon.isMusicActive(context)) {
            KeyEvent.KEYCODE_MEDIA_PAUSE
        } else {
            KeyEvent.KEYCODE_MEDIA_PLAY
        }
        MediaCommon.sendMediaKey(context, key)
    }

    fun skipNext(context: Context) {
        MediaCommon.sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
    }

    fun skipPrevious(context: Context) {
        MediaCommon.sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }
}
