package com.puy.matrixcarlauncher

import android.content.Context
import android.content.SharedPreferences

enum class EqStyle(val id: String, val label: String) {
    CLASSIC_BARS("bars", "Classic Bars"),
    SEGMENTED_LED("led", "Segmented LED"),
    RETRO_PEAK("retro_peak", "Retro Peak"),
    MIRROR_WAVE("mirror", "Mirror Wave"),
    PULSE_SCOPE("pulse", "Pulse Scope");

    companion object {
        fun fromId(id: String?): EqStyle =
            entries.firstOrNull { it.id == id } ?: RETRO_PEAK
    }
}

enum class EqColorMode(val id: String, val label: String) {
    FOLLOW_THEME("theme", "ตามสีธีม"),
    HIFI_CLASSIC("hifi", "Hi-Fi เขียว-เหลือง-แดง"),
    RAINBOW_RGB("rainbow", "Rainbow RGB");

    companion object {
        fun fromId(id: String?): EqColorMode =
            entries.firstOrNull { it.id == id } ?: FOLLOW_THEME
    }
}

class LauncherPrefs(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var theme: CarHudTheme
        get() = CarHudTheme.fromId(prefs.getString(KEY_THEME, CarHudTheme.MATRIX_GREEN.id))
        set(value) = prefs.edit().putString(KEY_THEME, value.id).apply()

    var eqStyle: EqStyle
        get() = EqStyle.fromId(prefs.getString(KEY_EQ_STYLE, EqStyle.RETRO_PEAK.id))
        set(value) = prefs.edit().putString(KEY_EQ_STYLE, value.id).apply()

    var eqColorMode: EqColorMode
        get() = EqColorMode.fromId(prefs.getString(KEY_EQ_COLOR, EqColorMode.FOLLOW_THEME.id))
        set(value) = prefs.edit().putString(KEY_EQ_COLOR, value.id).apply()

    var matrixEnabled: Boolean
        get() = prefs.getBoolean(KEY_MATRIX_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_MATRIX_ENABLED, value).apply()

    var ambientBorderFlow: Boolean
        get() = prefs.getBoolean(KEY_AMBIENT_FLOW, true)
        set(value) = prefs.edit().putBoolean(KEY_AMBIENT_FLOW, value).apply()

    var rainSpeed: Float
        get() = prefs.getFloat(KEY_RAIN_SPEED, 1.0f).coerceIn(0.4f, 2.0f)
        set(value) = prefs.edit().putFloat(KEY_RAIN_SPEED, value).apply()

    var cockpitTitle: String
        get() = prefs.getString(KEY_COCKPIT_TITLE, DEFAULT_COCKPIT_TITLE)
            ?.trim()
            ?.ifEmpty { DEFAULT_COCKPIT_TITLE }
            ?: DEFAULT_COCKPIT_TITLE
        set(value) = prefs.edit().putString(KEY_COCKPIT_TITLE, value.trim()).apply()

    var lastBearingDeg: Float
        get() = prefs.getFloat(KEY_LAST_BEARING, -1f)
        set(value) = prefs.edit().putFloat(KEY_LAST_BEARING, value).apply()

    fun getDockPackage(slotIndex: Int, defaultPkg: String): String {
        return prefs.getString("dock_pkg_$slotIndex", defaultPkg) ?: defaultPkg
    }

    fun setDockPackage(slotIndex: Int, pkg: String) {
        prefs.edit().putString("dock_pkg_$slotIndex", pkg).apply()
    }

    fun saveWeatherCache(snap: WeatherSnapshot) {
        prefs.edit()
            .putInt(KEY_WEATHER_TEMP, snap.tempC)
            .putInt(KEY_WEATHER_FEELS, snap.feelsLikeC)
            .putInt(KEY_WEATHER_WIND, snap.windKmh)
            .putString(KEY_WEATHER_ICON, snap.iconEmoji)
            .putString(KEY_WEATHER_COND, snap.conditionText)
            .putInt(KEY_WEATHER_HUMID, snap.humidity)
            .putString(KEY_WEATHER_PLACE, snap.placeName)
            .putLong(KEY_WEATHER_TS, snap.updatedAtMs)
            .apply()
    }

    fun loadWeatherCache(): WeatherSnapshot? {
        if (!prefs.contains(KEY_WEATHER_TEMP)) return null
        return WeatherSnapshot(
            tempC = prefs.getInt(KEY_WEATHER_TEMP, 28),
            feelsLikeC = prefs.getInt(KEY_WEATHER_FEELS, 30),
            windKmh = prefs.getInt(KEY_WEATHER_WIND, 8),
            iconEmoji = prefs.getString(KEY_WEATHER_ICON, "⛅") ?: "⛅",
            conditionText = prefs.getString(KEY_WEATHER_COND, "ท้องฟ้าโปร่ง") ?: "ท้องฟ้าโปร่ง",
            humidity = prefs.getInt(KEY_WEATHER_HUMID, 60),
            placeName = prefs.getString(KEY_WEATHER_PLACE, "ตำแหน่งปัจจุบัน") ?: "ตำแหน่งปัจจุบัน",
            updatedAtMs = prefs.getLong(KEY_WEATHER_TS, 0L)
        )
    }

    data class WeatherSnapshot(
        val tempC: Int,
        val feelsLikeC: Int,
        val windKmh: Int,
        val iconEmoji: String,
        val conditionText: String,
        val humidity: Int,
        val placeName: String,
        val updatedAtMs: Long
    )

    companion object {
        private const val PREFS_NAME = "matrix_car_launcher_prefs"
        private const val KEY_THEME = "hud_theme"
        private const val KEY_EQ_STYLE = "eq_style"
        private const val KEY_EQ_COLOR = "eq_color_mode"
        private const val KEY_MATRIX_ENABLED = "matrix_enabled"
        private const val KEY_AMBIENT_FLOW = "ambient_border_flow"
        private const val KEY_RAIN_SPEED = "rain_speed"
        private const val KEY_COCKPIT_TITLE = "cockpit_title"
        private const val DEFAULT_COCKPIT_TITLE = "PUY'S COCKPIT • MATRIX OS"
        private const val KEY_LAST_BEARING = "last_bearing_deg"
        private const val KEY_WEATHER_TEMP = "weather_temp"
        private const val KEY_WEATHER_FEELS = "weather_feels"
        private const val KEY_WEATHER_WIND = "weather_wind"
        private const val KEY_WEATHER_ICON = "weather_icon"
        private const val KEY_WEATHER_COND = "weather_cond"
        private const val KEY_WEATHER_HUMID = "weather_humid"
        private const val KEY_WEATHER_PLACE = "weather_place"
        private const val KEY_WEATHER_TS = "weather_ts"
    }
}
