package com.puy.matrixcarlauncher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Lightweight GitHub Releases OTA updater for sideloaded builds.
 * Selects Safe vs FullMedia APK automatically based on packageName and installs via FileProvider.
 */
object AppUpdater {

    private const val VERSION_JSON_URL =
        "https://github.com/MashimaroIT/matrix-car-launcher/releases/download/latest/version.json"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    data class UpdateInfo(
        val remoteVersionCode: Long,
        val remoteVersionName: String,
        val downloadUrl: String,
        val hasUpdate: Boolean
    )

    fun getCurrentVersionInfo(context: Context): Pair<Long, String> {
        val pkgInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = PackageInfoCompat.getLongVersionCode(pkgInfo)
        val name = pkgInfo.versionName ?: "1.0"
        return code to name
    }

    fun checkForUpdate(
        context: Context,
        onResult: (UpdateInfo) -> Unit,
        onError: (String) -> Unit
    ) {
        val appCtx = context.applicationContext
        val isFullMedia = appCtx.packageName.endsWith(".fullmedia")
        val (localCode, _) = getCurrentVersionInfo(appCtx)

        executor.execute {
            try {
                val urlWithBust = "$VERSION_JSON_URL?t=${System.currentTimeMillis()}"
                val conn = openFollowingRedirects(urlWithBust, connectTimeoutMs = 10_000, readTimeoutMs = 10_000)
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                val json = JSONObject(body)
                val remoteCode = json.getLong("versionCode")
                val remoteName = json.getString("versionName")
                val apkUrl = if (isFullMedia) {
                    json.getString("fullMediaUrl")
                } else {
                    json.getString("safeUrl")
                }

                val info = UpdateInfo(
                    remoteVersionCode = remoteCode,
                    remoteVersionName = remoteName,
                    downloadUrl = apkUrl,
                    hasUpdate = remoteCode > localCode
                )
                mainHandler.post { onResult(info) }
            } catch (e: Exception) {
                mainHandler.post { onError(e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    fun downloadApk(
        context: Context,
        downloadUrl: String,
        onProgress: (percent: Int, kbDownloaded: Int) -> Unit,
        onComplete: (File) -> Unit,
        onError: (String) -> Unit
    ) {
        val appCtx = context.applicationContext
        executor.execute {
            try {
                val updatesDir = File(appCtx.cacheDir, "updates").apply { mkdirs() }
                val targetFile = File(updatesDir, "matrix-car-hud-update.apk")
                val tmpFile = File(updatesDir, "matrix-car-hud-update.apk.tmp")
                if (tmpFile.exists()) tmpFile.delete()
                if (targetFile.exists()) targetFile.delete()

                val conn = openFollowingRedirects(downloadUrl, connectTimeoutMs = 15_000, readTimeoutMs = 30_000)
                val totalBytes = conn.contentLength.toLong()
                var downloaded = 0L
                var lastUiUpdateMs = 0L

                BufferedInputStream(conn.inputStream, 16_384).use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        val buffer = ByteArray(16_384)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (now - lastUiUpdateMs >= 120L) {
                                lastUiUpdateMs = now
                                val pct = if (totalBytes > 0L) {
                                    ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                } else {
                                    -1
                                }
                                val kb = (downloaded / 1024L).toInt()
                                mainHandler.post { onProgress(pct, kb) }
                            }
                        }
                        output.flush()
                    }
                }
                conn.disconnect()

                if (!isValidApkFile(tmpFile)) {
                    tmpFile.delete()
                    mainHandler.post { onError("Invalid APK file downloaded") }
                    return@execute
                }

                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.copyTo(targetFile, overwrite = true)
                    tmpFile.delete()
                }

                mainHandler.post {
                    onProgress(100, (downloaded / 1024L).toInt())
                    onComplete(targetFile)
                }
            } catch (e: Exception) {
                mainHandler.post { onError(e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openUnknownAppSourcesSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File) {
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }

    private fun isValidApkFile(file: File): Boolean {
        if (!file.exists() || file.length() < 1_000_000L) return false
        return try {
            file.inputStream().use { ins ->
                val b0 = ins.read()
                val b1 = ins.read()
                b0 == 0x50 && b1 == 0x4B // 'PK' ZIP/APK signature
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun openFollowingRedirects(
        startUrl: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): HttpURLConnection {
        var currentUrl = startUrl
        repeat(6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                requestMethod = "GET"
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Cache-Control", "no-cache")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Redirect $code without Location header")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else if (code in 200..299) {
                return conn
            } else {
                conn.disconnect()
                throw IllegalStateException("HTTP $code")
            }
        }
        throw IllegalStateException("Too many redirects")
    }
}
