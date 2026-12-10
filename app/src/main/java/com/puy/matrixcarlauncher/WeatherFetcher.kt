package com.puy.matrixcarlauncher

import android.content.Context
import android.location.Geocoder
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class WeatherFetcher(private val context: Context) {

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun fetch(
        lat: Double,
        lon: Double,
        onResult: (LauncherPrefs.WeatherSnapshot) -> Unit
    ) {
        executor.execute {
            try {
                val apiUrl = String.format(
                    Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m&timezone=auto",
                    lat,
                    lon
                )
                val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    requestMethod = "GET"
                }

                val responseText = BufferedReader(InputStreamReader(conn.inputStream)).use { reader ->
                    reader.readText()
                }
                conn.disconnect()

                val json = JSONObject(responseText)
                val current = json.getJSONObject("current")
                val temp = current.getDouble("temperature_2m").roundToInt()
                val feels = current.optDouble("apparent_temperature", temp.toDouble()).roundToInt()
                val humidity = current.getDouble("relative_humidity_2m").roundToInt()
                val wind = current.optDouble("wind_speed_10m", 0.0).roundToInt()
                val code = current.getInt("weather_code")
                val (emoji, condText) = mapWmoToThai(code)
                val place = resolvePlaceName(lat, lon)

                val snap = LauncherPrefs.WeatherSnapshot(
                    tempC = temp,
                    feelsLikeC = feels,
                    windKmh = wind,
                    iconEmoji = emoji,
                    conditionText = condText,
                    humidity = humidity,
                    placeName = place,
                    updatedAtMs = System.currentTimeMillis()
                )
                mainHandler.post { onResult(snap) }
            } catch (_: Exception) {
                // Keep cached weather on transient network failure in car
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolvePlaceName(lat: Double, lon: Double): String {
        return try {
            val geocoder = Geocoder(context, Locale("th", "TH"))
            val list = geocoder.getFromLocation(lat, lon, 1)
            val addr = list?.firstOrNull()
            val raw = addr?.subAdminArea
                ?: addr?.adminArea
                ?: addr?.locality
                ?: "ตำแหน่งปัจจุบัน"
            raw.replace("อำเภอ", "อ.")
                .replace("จังหวัด", "จ.")
                .replace("  ", " ")
                .trim()
        } catch (_: Exception) {
            "ตำแหน่งปัจจุบัน"
        }
    }

    private fun mapWmoToThai(code: Int): Pair<String, String> {
        return when (code) {
            0 -> "☀️" to "ท้องฟ้าแจ่มใส"
            1, 2 -> "⛅" to "มีเมฆบางส่วน"
            3 -> "☁️" to "มีเมฆมาก"
            45, 48 -> "🌫️" to "มีหมอก"
            51, 53, 55, 56, 57 -> "🌦️" to "ฝนปรอยๆ"
            61, 63, 65, 66, 67 -> "🌧️" to "ฝนตก"
            80, 81, 82 -> "🌧️" to "ฝนตกหนัก"
            95, 96, 99 -> "⛈️" to "พายุฝนฟ้าคะนอง"
            else -> "🌤️" to "อากาศปกติ"
        }
    }
}
