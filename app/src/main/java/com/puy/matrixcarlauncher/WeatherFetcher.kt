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
                val emoji = mapWmoToEmoji(code)
                val condText = mapWmoToText(context, code)
                val place = resolvePlaceName(lat, lon)

                val snap = LauncherPrefs.WeatherSnapshot(
                    tempC = temp,
                    feelsLikeC = feels,
                    windKmh = wind,
                    wmoCode = code,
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
        val fallback = context.getString(R.string.weather_place_fallback)
        return try {
            val locale = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                context.resources.configuration.locales[0]
            } else {
                @Suppress("DEPRECATION")
                context.resources.configuration.locale
            } ?: Locale.getDefault()
            val geocoder = Geocoder(context, locale)
            val list = geocoder.getFromLocation(lat, lon, 1)
            val addr = list?.firstOrNull()
            val raw = addr?.subAdminArea
                ?: addr?.locality
                ?: addr?.adminArea
                ?: fallback
            raw.replace("อำเภอ", "อ.")
                .replace("จังหวัด", "จ.")
                .replace("  ", " ")
                .trim()
        } catch (_: Exception) {
            fallback
        }
    }

    companion object {
        fun mapWmoToEmoji(code: Int): String {
            return when (code) {
                0 -> "☀️"
                1, 2 -> "⛅"
                3 -> "☁️"
                45, 48 -> "🌫️"
                51, 53, 55, 56, 57 -> "🌦️"
                61, 63, 65, 66, 67, 80, 81, 82 -> "🌧️"
                95, 96, 99 -> "⛈️"
                else -> "🌤️"
            }
        }

        fun mapWmoToText(context: Context, code: Int): String {
            val resId = when (code) {
                0 -> R.string.wmo_clear
                1, 2 -> R.string.wmo_partly_cloudy
                3 -> R.string.wmo_overcast
                45, 48 -> R.string.wmo_fog
                51, 53, 55, 56, 57 -> R.string.wmo_drizzle
                61, 63, 65, 66, 67 -> R.string.wmo_rain
                80, 81, 82 -> R.string.wmo_heavy_rain
                95, 96, 99 -> R.string.wmo_thunder
                else -> R.string.wmo_normal
            }
            return context.getString(resId)
        }
    }
}
