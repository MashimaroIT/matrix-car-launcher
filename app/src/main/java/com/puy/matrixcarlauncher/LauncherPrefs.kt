package com.puy.matrixcarlauncher

import android.content.Context
import android.content.SharedPreferences

class LauncherPrefs(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var theme: CarHudTheme
        get() = CarHudTheme.fromId(prefs.getString(KEY_THEME, CarHudTheme.MATRIX_GREEN.id))
        set(value) = prefs.edit().putString(KEY_THEME, value.id).apply()

    var matrixEnabled: Boolean
        get() = prefs.getBoolean(KEY_MATRIX_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_MATRIX_ENABLED, value).apply()

    var rainSpeed: Float
        get() = prefs.getFloat(KEY_RAIN_SPEED, 1.0f).coerceIn(0.4f, 2.0f)
        set(value) = prefs.edit().putFloat(KEY_RAIN_SPEED, value).apply()

    fun getDockPackage(slotIndex: Int, defaultPkg: String): String {
        return prefs.getString("dock_pkg_$slotIndex", defaultPkg) ?: defaultPkg
    }

    fun setDockPackage(slotIndex: Int, pkg: String) {
        prefs.edit().putString("dock_pkg_$slotIndex", pkg).apply()
    }

    fun saveWeatherCache(tempC: Int, conditionText: String, humidity: Int, placeName: String) {
        prefs.edit()
            .putInt(KEY_WEATHER_TEMP, tempC)
            .putString(KEY_WEATHER_COND, conditionText)
            .putInt(KEY_WEATHER_HUMID, humidity)
            .putString(KEY_WEATHER_PLACE, placeName)
            .putLong(KEY_WEATHER_TS, System.currentTimeMillis())
            .apply()
    }

    fun loadWeatherCache(): WeatherSnapshot? {
        if (!prefs.contains(KEY_WEATHER_TEMP)) return null
        return WeatherSnapshot(
            tempC = prefs.getInt(KEY_WEATHER_TEMP, 28),
            conditionText = prefs.getString(KEY_WEATHER_COND, "ท้องฟ้าโปร่ง") ?: "ท้องฟ้าโปร่ง",
            humidity = prefs.getInt(KEY_WEATHER_HUMID, 60),
            placeName = prefs.getString(KEY_WEATHER_PLACE, "ตำแหน่งปัจจุบัน") ?: "ตำแหน่งปัจจุบัน",
            updatedAtMs = prefs.getLong(KEY_WEATHER_TS, 0L)
        )
    }

    data class WeatherSnapshot(
        val tempC: Int,
        val conditionText: String,
        val humidity: Int,
        val placeName: String,
        val updatedAtMs: Long
    )

    companion object {
        private const val PREFS_NAME = "matrix_car_launcher_prefs"
        private const val KEY_THEME = "hud_theme"
        private const val KEY_MATRIX_ENABLED = "matrix_enabled"
        private const val KEY_RAIN_SPEED = "rain_speed"
        private const val KEY_WEATHER_TEMP = "weather_temp"
        private const val KEY_WEATHER_COND = "weather_cond"
        private const val KEY_WEATHER_HUMID = "weather_humid"
        private const val KEY_WEATHER_PLACE = "weather_place"
        private const val KEY_WEATHER_TS = "weather_ts"
    }
}
