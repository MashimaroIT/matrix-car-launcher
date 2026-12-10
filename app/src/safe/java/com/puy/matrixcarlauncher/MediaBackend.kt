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
            isPlaying = playing,
            title = if (playing) "กำลังเล่นเสียง / เพลงอยู่" else "พร้อมควบคุมสื่อ",
            artist = "กดปุ่ม ⏮ ⏯ ⏭ หรือเปิด YT Music ด้านล่าง",
            sourceApp = if (playing) "PLAYING" else "AUDIO"
        )
    }

    fun openAccessSettings(@Suppress("UNUSED_PARAMETER") context: Context) = Unit

    fun togglePlayPause(context: Context) {
        MediaCommon.sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
    }

    fun skipNext(context: Context) {
        MediaCommon.sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
    }

    fun skipPrevious(context: Context) {
        MediaCommon.sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }
}
