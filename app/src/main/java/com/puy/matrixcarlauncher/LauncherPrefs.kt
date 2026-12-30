package com.puy.matrixcarlauncher

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes

enum class EqStyle(val id: String, @StringRes val labelRes: Int) {
    CLASSIC_BARS("bars", R.string.eq_style_bars),
    SEGMENTED_LED("led", R.string.eq_style_led),
    RETRO_PEAK("retro_peak", R.string.eq_style_retro),
    MIRROR_WAVE("mirror", R.string.eq_style_mirror),
    PULSE_SCOPE("pulse", R.string.eq_style_pulse);

    companion object {
        fun fromId(id: String?): EqStyle =
            entries.firstOrNull { it.id == id } ?: RETRO_PEAK
    }
}

enum class EqColorMode(val id: String, @StringRes val labelRes: Int) {
    FOLLOW_THEME("theme", R.string.eq_color_theme),
    HIFI_CLASSIC("hifi", R.string.eq_color_hifi),
    RAINBOW_RGB("rainbow", R.string.eq_color_rainbow);

    companion object {
        fun fromId(id: String?): EqColorMode =
            entries.firstOrNull { it.id == id } ?: FOLLOW_THEME
    }
}

enum class NightDimmerLevel(val level: Int, val overlayAlpha: Float, @StringRes val labelRes: Int) {
    OFF(0, 0f, R.string.dimmer_0),
    MEDIUM(1, 0.30f, R.string.dimmer_30),
    DEEP(2, 0.55f, R.string.dimmer_55);

    companion object {
        fun fromLevel(level: Int): NightDimmerLevel =
            entries.firstOrNull { it.level == level } ?: OFF
    }
}

enum class DockStyle(val id: String, @StringRes val labelRes: Int) {
    BOXED("boxed", R.string.dock_style_boxed),
    FLOATING_LABEL("floating_label", R.string.dock_style_floating_label),
    FLOATING_ICON("floating_icon", R.string.dock_style_floating_icon),
    GLASS_DOCK("glass", R.string.dock_style_glass);

    companion object {
        fun fromId(id: String?): DockStyle =
            entries.firstOrNull { it.id == id } ?: FLOATING_LABEL
    }
}

/**
 * Centralized SharedPreferences manager for Matrix Car HUD (v2.0).
 * Organized into clear groups (Display, Driving Aids, Locale/Units, Trip, Dock, Weather)
 * to stay clean and easily extensible for future editions.
 */
class LauncherPrefs(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // --- Visual & Theme Settings ---
    var theme: CarHudTheme
        get() = CarHudTheme.fromId(prefs.getString(KEY_THEME, CarHudTheme.MATRIX_GREEN.id))
        set(value) = prefs.edit().putString(KEY_THEME, value.id).apply()

    var autoDayNightTheme: Boolean
        get() = prefs.getBoolean(KEY_AUTO_DAY_NIGHT, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_DAY_NIGHT, value).apply()

    var dayTheme: CarHudTheme
        get() = CarHudTheme.fromId(prefs.getString(KEY_DAY_THEME, CarHudTheme.CYBER_CYAN.id))
        set(value) = prefs.edit().putString(KEY_DAY_THEME, value.id).apply()

    var nightTheme: CarHudTheme
        get() = CarHudTheme.fromId(prefs.getString(KEY_NIGHT_THEME, CarHudTheme.MATRIX_GREEN.id))
        set(value) = prefs.edit().putString(KEY_NIGHT_THEME, value.id).apply()

    // 0 = follow the theme default, otherwise 40..100 percent
    private var cardOpacityOverride: Int
        get() = prefs.getInt(KEY_CARD_OPACITY, 0)
        set(value) = prefs.edit().putInt(KEY_CARD_OPACITY, value).apply()

    fun resolveCardOpacityPct(theme: CarHudTheme): Int =
        cardOpacityOverride.takeIf { it > 0 }?.coerceIn(MIN_CARD_OPACITY, 100) ?: theme.defaultCardOpacityPct

    fun setCardOpacityPct(pct: Int) {
        cardOpacityOverride = pct.coerceIn(MIN_CARD_OPACITY, 100)
    }

    /** "My colors" slots; null = empty. */
    fun getSavedHue(slot: Int): Int? = prefs.getInt("saved_hue_$slot", -1).takeIf { it in 0..359 }

    fun setSavedHue(slot: Int, hue: Int) = prefs.edit().putInt("saved_hue_$slot", hue).apply()

    var eqStyle: EqStyle
        get() = EqStyle.fromId(prefs.getString(KEY_EQ_STYLE, EqStyle.RETRO_PEAK.id))
        set(value) = prefs.edit().putString(KEY_EQ_STYLE, value.id).apply()

    var eqColorMode: EqColorMode
        get() = EqColorMode.fromId(prefs.getString(KEY_EQ_COLOR, EqColorMode.FOLLOW_THEME.id))
        set(value) = prefs.edit().putString(KEY_EQ_COLOR, value.id).apply()

    var dockStyle: DockStyle
        get() = DockStyle.fromId(prefs.getString(KEY_DOCK_STYLE, DockStyle.FLOATING_LABEL.id))
        set(value) = prefs.edit().putString(KEY_DOCK_STYLE, value.id).apply()

    var matrixEnabled: Boolean
        get() = prefs.getBoolean(KEY_MATRIX_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_MATRIX_ENABLED, value).apply()

    // Default false in v2.0 so car head units run smooth static rainbow glow unless user enables flow
    var ambientBorderFlow: Boolean
        get() = prefs.getBoolean(KEY_AMBIENT_FLOW_V2, false)
        set(value) = prefs.edit().putBoolean(KEY_AMBIENT_FLOW_V2, value).apply()

    var rainSpeed: Float
        get() = prefs.getFloat(KEY_RAIN_SPEED, 1.0f).coerceIn(0.4f, 2.0f)
        set(value) = prefs.edit().putFloat(KEY_RAIN_SPEED, value).apply()

    var cockpitTitle: String
        get() {
            val raw = prefs.getString(KEY_COCKPIT_TITLE, "")?.trim().orEmpty()
            return if (raw == DEFAULT_COCKPIT_TITLE) "" else raw
        }
        set(value) {
            val trimmed = value.trim()
            val toStore = if (trimmed == DEFAULT_COCKPIT_TITLE) "" else trimmed
            prefs.edit().putString(KEY_COCKPIT_TITLE, toStore).apply()
        }

    fun resolveCockpitTitle(theme: CarHudTheme): String =
        cockpitTitle.ifEmpty { theme.defaultCockpitTitle }

    // --- Driving Aids & HUD Projection ---
    var startupSweepEnabled: Boolean
        get() = prefs.getBoolean(KEY_STARTUP_SWEEP, true)
        set(value) = prefs.edit().putBoolean(KEY_STARTUP_SWEEP, value).apply()

    // 0 = OFF, otherwise alert threshold in km/h (e.g. 60, 80, 100, 120, 140, custom)
    var speedLimitKmh: Int
        get() = prefs.getInt(KEY_SPEED_LIMIT_KMH, 0).coerceIn(0, 220)
        set(value) = prefs.edit().putInt(KEY_SPEED_LIMIT_KMH, value.coerceIn(0, 220)).apply()

    var nightDimmer: NightDimmerLevel
        get() = NightDimmerLevel.fromLevel(prefs.getInt(KEY_NIGHT_DIMMER, NightDimmerLevel.OFF.level))
        set(value) = prefs.edit().putInt(KEY_NIGHT_DIMMER, value.level).apply()

    // --- Auto Screensaver (Auto Zen when idle & no media playing) ---
    var autoZenDelaySeconds: Int
        get() = prefs.getInt(KEY_AUTO_ZEN_DELAY_SEC, 0).coerceIn(0, 3600)
        set(value) = prefs.edit().putInt(KEY_AUTO_ZEN_DELAY_SEC, value.coerceIn(0, 3600)).apply()

    var autoZenTargetMode: String
        get() = prefs.getString(KEY_AUTO_ZEN_MODE, AUTO_ZEN_MODE_MINIMAL) ?: AUTO_ZEN_MODE_MINIMAL
        set(value) = prefs.edit().putString(KEY_AUTO_ZEN_MODE, value).apply()

    var autoZenWakeOnMedia: Boolean
        get() = prefs.getBoolean(KEY_AUTO_ZEN_WAKE_ON_MEDIA, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_ZEN_WAKE_ON_MEDIA, value).apply()

    var autoZenOnlyWhenNoMedia: Boolean
        get() = prefs.getBoolean(KEY_AUTO_ZEN_ONLY_NO_MEDIA, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_ZEN_ONLY_NO_MEDIA, value).apply()

    var zenShowMediaLabel: Boolean
        get() = prefs.getBoolean(KEY_ZEN_SHOW_MEDIA_LABEL, true)
        set(value) = prefs.edit().putBoolean(KEY_ZEN_SHOW_MEDIA_LABEL, value).apply()

    // --- Time & Temperature Units (Speed fixed to km/h for v2.0 test) ---
    var timeFormat24h: Boolean
        get() = prefs.getBoolean(KEY_TIME_24H, true)
        set(value) = prefs.edit().putBoolean(KEY_TIME_24H, value).apply()

    var tempUnitFahrenheit: Boolean
        get() = prefs.getBoolean(KEY_TEMP_FAHRENHEIT, false)
        set(value) = prefs.edit().putBoolean(KEY_TEMP_FAHRENHEIT, value).apply()

    // --- Persistent Telemetry & Trip Computer ---
    var lastBearingDeg: Float
        get() = prefs.getFloat(KEY_LAST_BEARING, -1f)
        set(value) = prefs.edit().putFloat(KEY_LAST_BEARING, value).apply()

    var tripDistanceMeters: Double
        get() = java.lang.Double.longBitsToDouble(prefs.getLong(KEY_TRIP_DIST_METERS, 0L))
            .takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        private set(value) = prefs.edit()
            .putLong(KEY_TRIP_DIST_METERS, java.lang.Double.doubleToRawLongBits(value.coerceAtLeast(0.0)))
            .apply()

    var tripMovingTimeMs: Long
        get() = prefs.getLong(KEY_TRIP_MOVING_MS, 0L).coerceAtLeast(0L)
        private set(value) = prefs.edit().putLong(KEY_TRIP_MOVING_MS, value.coerceAtLeast(0L)).apply()

    fun saveTripState(distanceMeters: Double, movingTimeMs: Long) {
        prefs.edit()
            .putLong(
                KEY_TRIP_DIST_METERS,
                java.lang.Double.doubleToRawLongBits(distanceMeters.coerceAtLeast(0.0))
            )
            .putLong(KEY_TRIP_MOVING_MS, movingTimeMs.coerceAtLeast(0L))
            .apply()
    }

    fun resetTripState() {
        saveTripState(0.0, 0L)
    }

    // --- Dock Shortcuts ---
    fun getDockPackage(slotIndex: Int, defaultPkg: String): String {
        return prefs.getString("dock_pkg_$slotIndex", defaultPkg) ?: defaultPkg
    }

    fun setDockPackage(slotIndex: Int, pkg: String) {
        prefs.edit().putString("dock_pkg_$slotIndex", pkg).apply()
    }

    var splitLeftPackage: String
        get() = prefs.getString(KEY_SPLIT_LEFT, "com.google.android.apps.maps") ?: "com.google.android.apps.maps"
        set(value) = prefs.edit().putString(KEY_SPLIT_LEFT, value).apply()

    var splitRightPackage: String
        get() = prefs.getString(KEY_SPLIT_RIGHT, "com.google.android.apps.youtube.music") ?: "com.google.android.apps.youtube.music"
        set(value) = prefs.edit().putString(KEY_SPLIT_RIGHT, value).apply()

    var dockSlot4IsSplit: Boolean
        get() = prefs.getBoolean(KEY_DOCK4_IS_SPLIT, true)
        set(value) = prefs.edit().putBoolean(KEY_DOCK4_IS_SPLIT, value).apply()

    // --- Weather Cache ---
    fun saveWeatherCache(snap: WeatherSnapshot) {
        prefs.edit()
            .putInt(KEY_WEATHER_TEMP, snap.tempC)
            .putInt(KEY_WEATHER_FEELS, snap.feelsLikeC)
            .putInt(KEY_WEATHER_WIND, snap.windKmh)
            .putInt(KEY_WEATHER_CODE, snap.wmoCode)
            .putString(KEY_WEATHER_ICON, snap.iconEmoji)
            .putString(KEY_WEATHER_COND, snap.conditionText)
            .putInt(KEY_WEATHER_HUMID, snap.humidity)
            .putString(KEY_WEATHER_PLACE, snap.placeName)
            .putInt(KEY_WEATHER_RAIN_PCT, snap.rainChancePct)
            .putInt(KEY_WEATHER_PM25, snap.pm25)
            .putLong(KEY_WEATHER_TS, snap.updatedAtMs)
            .apply()
    }

    fun loadWeatherCache(): WeatherSnapshot? {
        if (!prefs.contains(KEY_WEATHER_TEMP)) return null
        return WeatherSnapshot(
            tempC = prefs.getInt(KEY_WEATHER_TEMP, 28),
            feelsLikeC = prefs.getInt(KEY_WEATHER_FEELS, 30),
            windKmh = prefs.getInt(KEY_WEATHER_WIND, 8),
            wmoCode = prefs.getInt(KEY_WEATHER_CODE, -1),
            iconEmoji = prefs.getString(KEY_WEATHER_ICON, "⛅") ?: "⛅",
            conditionText = prefs.getString(KEY_WEATHER_COND, "") ?: "",
            humidity = prefs.getInt(KEY_WEATHER_HUMID, 60),
            placeName = prefs.getString(KEY_WEATHER_PLACE, "") ?: "",
            rainChancePct = prefs.getInt(KEY_WEATHER_RAIN_PCT, -1),
            pm25 = prefs.getInt(KEY_WEATHER_PM25, -1),
            updatedAtMs = prefs.getLong(KEY_WEATHER_TS, 0L)
        )
    }

    data class WeatherSnapshot(
        val tempC: Int,
        val feelsLikeC: Int,
        val windKmh: Int,
        val wmoCode: Int,
        val iconEmoji: String,
        val conditionText: String,
        val humidity: Int,
        val placeName: String,
        val rainChancePct: Int = -1,
        val pm25: Int = -1,
        val updatedAtMs: Long
    )

    companion object {
        private const val PREFS_NAME = "matrix_car_launcher_prefs"
        private const val KEY_THEME = "hud_theme"
        private const val KEY_AUTO_DAY_NIGHT = "auto_day_night_theme"
        private const val KEY_DAY_THEME = "day_theme_id"
        private const val KEY_NIGHT_THEME = "night_theme_id"
        private const val KEY_CARD_OPACITY = "card_opacity_pct"
        const val MIN_CARD_OPACITY = 40
        private const val KEY_EQ_STYLE = "eq_style"
        private const val KEY_EQ_COLOR = "eq_color_mode"
        private const val KEY_DOCK_STYLE = "dock_style"
        private const val KEY_MATRIX_ENABLED = "matrix_enabled"
        private const val KEY_AMBIENT_FLOW_V2 = "ambient_flow_enabled"
        private const val KEY_RAIN_SPEED = "rain_speed"
        private const val KEY_COCKPIT_TITLE = "cockpit_title"
        private const val DEFAULT_COCKPIT_TITLE = "MATRIX COCKPIT • HUD OS"

        private const val KEY_STARTUP_SWEEP = "startup_sweep_enabled"
        private const val KEY_SPEED_LIMIT_KMH = "speed_limit_kmh"
        private const val KEY_NIGHT_DIMMER = "night_dimmer_level"
        private const val KEY_AUTO_ZEN_DELAY_SEC = "auto_zen_delay_sec"
        private const val KEY_AUTO_ZEN_MODE = "auto_zen_mode"
        private const val KEY_AUTO_ZEN_WAKE_ON_MEDIA = "auto_zen_wake_on_media"
        private const val KEY_AUTO_ZEN_ONLY_NO_MEDIA = "auto_zen_only_no_media"
        private const val KEY_ZEN_SHOW_MEDIA_LABEL = "zen_show_media_label"
        const val AUTO_ZEN_MODE_MINIMAL = "minimal"
        const val AUTO_ZEN_MODE_PURE = "pure"
        private const val KEY_TIME_24H = "time_format_24h"
        private const val KEY_TEMP_FAHRENHEIT = "temp_unit_fahrenheit"

        private const val KEY_LAST_BEARING = "last_bearing_deg"
        private const val KEY_TRIP_DIST_METERS = "trip_distance_meters_bits"
        private const val KEY_TRIP_MOVING_MS = "trip_moving_time_ms"

        private const val KEY_WEATHER_TEMP = "weather_temp"
        private const val KEY_WEATHER_FEELS = "weather_feels"
        private const val KEY_WEATHER_WIND = "weather_wind"
        private const val KEY_WEATHER_CODE = "weather_wmo_code"
        private const val KEY_WEATHER_ICON = "weather_icon"
        private const val KEY_WEATHER_COND = "weather_cond"
        private const val KEY_WEATHER_HUMID = "weather_humid"
        private const val KEY_WEATHER_PLACE = "weather_place"
        private const val KEY_WEATHER_RAIN_PCT = "weather_rain_pct"
        private const val KEY_WEATHER_PM25 = "weather_pm25"
        private const val KEY_WEATHER_TS = "weather_ts"
        private const val KEY_SPLIT_LEFT = "split_left_pkg"
        private const val KEY_SPLIT_RIGHT = "split_right_pkg"
        private const val KEY_DOCK4_IS_SPLIT = "dock4_is_split"
    }
}
