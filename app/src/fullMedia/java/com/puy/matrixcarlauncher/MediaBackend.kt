package com.puy.matrixcarlauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.provider.Settings
import android.view.KeyEvent
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

/**
 * Full media backend with NotificationListenerService to read track title, artist, source app, and album art.
 */
object MediaBackend {

    const val SUPPORTS_METADATA = true
    // Album art loads on its own thread and also calls the listeners
    private val uiCallbacks = CopyOnWriteArraySet<(NowPlayingState) -> Unit>()
    private val artExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var cachedArtUri: String? = null
    @Volatile
    private var cachedArtBitmap: Bitmap? = null
    @Volatile
    private var loadingArtUri: String? = null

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
            val sessions = msm.getActiveSessions(component)
            val active = pickBestController(sessions)
                ?: sessions.firstOrNull { audioActive && it.metadata != null }
                ?: return fallbackAccessState(context, audioActive)

            val meta = active.metadata
            val pb = active.playbackState
            val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
            val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
            val playing = pb?.state == PlaybackState.STATE_PLAYING || audioActive
            val appLabel = resolveAppLabel(context, active.packageName)
            val albumArt = resolveAlbumArt(context, meta)
            val durationMs = (meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)
            val positionMs = (pb?.position ?: 0L).coerceAtLeast(0L)
            val updatedAt = pb?.lastPositionUpdateTime ?: android.os.SystemClock.elapsedRealtime()
            val speed = pb?.playbackSpeed ?: if (playing) 1f else 0f

            NowPlayingState(
                supportsMetadata = true,
                hasAccess = true,
                hasSession = true,
                isPlaying = playing,
                title = title.ifEmpty {
                    context.getString(if (playing) R.string.media_playing_title else R.string.media_idle)
                },
                artist = artist.ifEmpty { context.getString(R.string.media_default_artist) },
                sourceApp = appLabel,
                sourcePackage = active.packageName,
                albumArt = albumArt,
                durationMs = durationMs,
                positionMs = positionMs,
                positionUpdatedAtElapsedMs = updatedAt,
                playbackSpeed = speed
            )
        } catch (_: SecurityException) {
            NowPlayingState(supportsMetadata = true, hasAccess = false, isPlaying = audioActive)
        } catch (_: Exception) {
            fallbackAccessState(context, audioActive)
        }
    }

    fun hasActiveSession(context: Context): Boolean = findActiveController(context) != null

    fun seekTo(context: Context, positionMs: Long) {
        val ctrl = findActiveController(context) ?: return
        ctrl.transportControls.seekTo(positionMs.coerceAtLeast(0L))
    }

    fun togglePlayPause(context: Context) {
        val ctrl = findActiveController(context)
        if (ctrl != null) {
            if (isPlayingOrLoading(ctrl)) {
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
            hasSession = audioActive,
            isPlaying = audioActive,
            title = context.getString(if (audioActive) R.string.media_playing_title else R.string.media_no_session_title),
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
        // Closed players leave stopped or empty sessions behind that ignore play. Skipping them lets
        // the play button open the default music app instead of doing nothing.
        val usable = controllers.filter { isPlayingOrLoading(it) || it.playbackState?.state == PlaybackState.STATE_PAUSED }
        return usable.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: usable.firstOrNull { isPlayingOrLoading(it) }
            // Head units keep a paused Bluetooth session open all the time, so it comes last
            ?: usable.firstOrNull { !it.packageName.contains("bluetooth", ignoreCase = true) }
            ?: usable.firstOrNull()
    }

    private fun isPlayingOrLoading(controller: MediaController): Boolean {
        return when (controller.playbackState?.state) {
            PlaybackState.STATE_PLAYING,
            PlaybackState.STATE_BUFFERING,
            PlaybackState.STATE_CONNECTING -> true
            else -> false
        }
    }

    private fun resolveAlbumArt(context: Context, meta: MediaMetadata?): Bitmap? {
        if (meta == null) return null

        val direct = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        if (direct != null && !direct.isRecycled) {
            return scaleArtIfNeeded(direct)
        }

        val uriStr = meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
            ?: meta.getString(MediaMetadata.METADATA_KEY_ART_URI)
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
            ?: return null

        if (uriStr.isBlank()) return null
        if (uriStr == cachedArtUri) {
            return cachedArtBitmap?.takeIf { !it.isRecycled }
        }
        if (uriStr == loadingArtUri) {
            return null
        }

        loadingArtUri = uriStr
        val appCtx = context.applicationContext
        artExecutor.execute {
            val loaded = decodeArtFromUri(appCtx, uriStr)
            cachedArtUri = uriStr
            cachedArtBitmap = loaded
            loadingArtUri = null
            if (loaded != null) {
                notifyListeners(appCtx)
            }
        }
        return null
    }

    private fun decodeArtFromUri(context: Context, uriStr: String): Bitmap? {
        return try {
            val raw: Bitmap? = if (uriStr.startsWith("http://", ignoreCase = true) ||
                uriStr.startsWith("https://", ignoreCase = true)
            ) {
                val conn = (URL(uriStr).openConnection() as? HttpURLConnection)?.apply {
                    connectTimeout = 4000
                    readTimeout = 4000
                    instanceFollowRedirects = true
                } ?: return null
                try {
                    if (conn.responseCode in 200..299) {
                        conn.inputStream.use { BitmapFactory.decodeStream(it) }
                    } else {
                        null
                    }
                } finally {
                    conn.disconnect()
                }
            } else {
                val uri = Uri.parse(uriStr)
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            }
            raw?.let { scaleArtIfNeeded(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun scaleArtIfNeeded(bmp: Bitmap): Bitmap {
        val maxDim = 256
        val w = bmp.width
        val h = bmp.height
        if (w <= maxDim && h <= maxDim) return bmp
        val scale = maxDim.toFloat() / maxOf(w, h).toFloat()
        val nw = (w * scale).toInt().coerceAtLeast(1)
        val nh = (h * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bmp, nw, nh, true)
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
