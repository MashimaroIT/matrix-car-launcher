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
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m&hourly=precipitation_probability&forecast_days=1&timezone=auto",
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
                val rainPct = extractCurrentRainProbability(json)
                val pm25 = fetchPm25(lat, lon)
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
                    rainChancePct = rainPct,
                    pm25 = pm25,
                    updatedAtMs = System.currentTimeMillis()
                )
                mainHandler.post { onResult(snap) }
            } catch (_: Exception) {
                // Keep cached weather on transient network failure in car
            }
        }
    }

    private fun extractCurrentRainProbability(json: JSONObject): Int {
        return try {
            val hourly = json.optJSONObject("hourly") ?: return -1
            val probs = hourly.optJSONArray("precipitation_probability") ?: return -1
            if (probs.length() == 0) return -1
            val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                .coerceIn(0, probs.length() - 1)
            if (probs.isNull(hour)) -1 else probs.optDouble(hour, -1.0).roundToInt().coerceIn(0, 100)
        } catch (_: Exception) {
            -1
        }
    }

    private fun fetchPm25(lat: Double, lon: Double): Int {
        return try {
            val aqUrl = String.format(
                Locale.US,
                "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=%.4f&longitude=%.4f&current=pm2_5",
                lat,
                lon
            )
            val conn = (URL(aqUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                requestMethod = "GET"
            }
            val text = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            conn.disconnect()
            val cur = JSONObject(text).optJSONObject("current") ?: return -1
            val valPm = cur.optDouble("pm2_5", -1.0)
            if (valPm >= 0.0) valPm.roundToInt() else -1
        } catch (_: Exception) {
            -1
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
