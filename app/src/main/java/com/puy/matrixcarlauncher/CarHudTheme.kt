package com.puy.matrixcarlauncher

import android.graphics.Color
import androidx.annotation.StringRes
import androidx.core.graphics.ColorUtils

/**
 * HUD color theme. Built-in themes are the named constants below; any other hue is derived
 * from a single 0..359 value by [custom], stored in prefs as "custom_<hue>".
 */
data class CarHudTheme(
    val id: String,
    @StringRes val labelRes: Int,
    val primaryColor: Int,
    val headColor: Int,
    val tailColor: Int,
    val borderColor: Int,
    val panelBgColor: Int,
    val accentColor: Int = primaryColor,
    /** Bright core of the Tron card edges and corners. */
    val edgeColor: Int = headColor,
    val isRainbow: Boolean = false,
    val isTron: Boolean = false,
    val defaultCockpitTitle: String = "MATRIX COCKPIT • HUD OS"
) {
    companion object {
        val MATRIX_GREEN = CarHudTheme(
            id = "matrix_green",
            labelRes = R.string.theme_matrix_green,
            primaryColor = Color.rgb(0, 255, 65),
            headColor = Color.rgb(225, 255, 232),
            tailColor = Color.rgb(0, 75, 22),
            borderColor = Color.argb(120, 0, 255, 65),
            panelBgColor = Color.argb(195, 7, 16, 10)
        )

        val CYBER_CYAN = CarHudTheme(
            id = "cyber_cyan",
            labelRes = R.string.theme_cyber_cyan,
            primaryColor = Color.rgb(0, 229, 255),
            headColor = Color.rgb(225, 252, 255),
            tailColor = Color.rgb(0, 78, 105),
            borderColor = Color.argb(125, 0, 229, 255),
            panelBgColor = Color.argb(195, 7, 15, 22)
        )

        val GOLD_SPORT = CarHudTheme(
            id = "gold_sport",
            labelRes = R.string.theme_gold_sport,
            primaryColor = Color.rgb(255, 213, 79),
            headColor = Color.rgb(255, 250, 224),
            tailColor = Color.rgb(120, 82, 0),
            borderColor = Color.argb(125, 255, 213, 79),
            panelBgColor = Color.argb(195, 18, 14, 7)
        )

        val CRIMSON_RED = CarHudTheme(
            id = "crimson_red",
            labelRes = R.string.theme_crimson_red,
            primaryColor = Color.rgb(255, 59, 92),
            headColor = Color.rgb(255, 228, 234),
            tailColor = Color.rgb(115, 0, 28),
            borderColor = Color.argb(125, 255, 59, 92),
            panelBgColor = Color.argb(195, 20, 8, 12)
        )

        val RAINBOW_RGB = CarHudTheme(
            id = "rainbow_rgb",
            labelRes = R.string.theme_rainbow_rgb,
            primaryColor = Color.rgb(0, 229, 255),
            headColor = Color.rgb(245, 252, 255),
            tailColor = Color.rgb(55, 20, 95),
            borderColor = Color.argb(140, 0, 229, 255),
            panelBgColor = Color.argb(198, 6, 10, 18),
            isRainbow = true
        )

        val TRON_LEGACY = CarHudTheme(
            id = "tron_legacy",
            labelRes = R.string.theme_tron_legacy,
            primaryColor = Color.rgb(0, 240, 255),
            headColor = Color.rgb(236, 255, 255),
            tailColor = Color.rgb(0, 85, 125),
            borderColor = Color.argb(195, 0, 240, 255),
            panelBgColor = Color.argb(200, 4, 12, 22),
            accentColor = Color.rgb(255, 122, 0),
            isTron = true,
            defaultCockpitTitle = "TRON LEGACY • THE GRID"
        )

        val TRON_ARES = CarHudTheme(
            id = "tron_ares",
            labelRes = R.string.theme_tron_ares,
            primaryColor = Color.rgb(255, 30, 48),
            headColor = Color.rgb(255, 240, 243),
            tailColor = Color.rgb(125, 8, 28),
            borderColor = Color.argb(195, 255, 30, 48),
            edgeColor = Color.rgb(255, 66, 80),
            panelBgColor = Color.argb(200, 18, 6, 10),
            accentColor = Color.rgb(0, 240, 255),
            isTron = true,
            defaultCockpitTitle = "TRON ARES • GRID OS"
        )

        /** Built-in themes. */
        val entries = listOf(
            MATRIX_GREEN, CYBER_CYAN, GOLD_SPORT, CRIMSON_RED, RAINBOW_RGB, TRON_LEGACY, TRON_ARES
        )

        private const val CUSTOM_PREFIX = "custom_"

        // Dark blues and purples are lightened until digits stay readable on the near-black cards
        private const val MIN_CONTRAST = 6.0
        private val CONTRAST_BASE = Color.rgb(9, 13, 18)

        fun fromId(id: String?): CarHudTheme {
            if (id != null && id.startsWith(CUSTOM_PREFIX)) {
                id.removePrefix(CUSTOM_PREFIX).toIntOrNull()?.let { return custom(it) }
            }
            return entries.firstOrNull { it.id == id } ?: MATRIX_GREEN
        }

        fun primaryForHue(hue: Int): Int {
            val hsl = floatArrayOf(normalizeHue(hue).toFloat(), 1f, 0.5f)
            var color = ColorUtils.HSLToColor(hsl)
            while (ColorUtils.calculateContrast(color, CONTRAST_BASE) < MIN_CONTRAST && hsl[2] < 0.85f) {
                hsl[2] += 0.02f
                color = ColorUtils.HSLToColor(hsl)
            }
            return color
        }

        fun custom(hue: Int): CarHudTheme {
            val h = normalizeHue(hue)
            val primary = primaryForHue(h)
            return CarHudTheme(
                id = CUSTOM_PREFIX + h,
                labelRes = R.string.theme_custom,
                primaryColor = primary,
                headColor = ColorUtils.blendARGB(primary, Color.WHITE, 0.88f),
                tailColor = ColorUtils.HSLToColor(floatArrayOf(h.toFloat(), 1f, 0.17f)),
                borderColor = ColorUtils.setAlphaComponent(primary, 125),
                panelBgColor = ColorUtils.setAlphaComponent(
                    ColorUtils.HSLToColor(floatArrayOf(h.toFloat(), 0.42f, 0.05f)), 195
                )
            )
        }

        private fun normalizeHue(hue: Int): Int = ((hue % 360) + 360) % 360
    }

    val isCustom: Boolean get() = id.startsWith(CUSTOM_PREFIX)

    /** Hue (0..359) of the primary color, used to position the hue bar for any theme. */
    val hue: Int
        get() {
            if (isCustom) id.removePrefix(CUSTOM_PREFIX).toIntOrNull()?.let { return it }
            val hsl = FloatArray(3)
            ColorUtils.colorToHSL(primaryColor, hsl)
            return hsl[0].toInt().coerceIn(0, 359)
        }

    /** Card opacity used until the driver picks one: Tron keeps its 3D grid more visible. */
    val defaultCardOpacityPct: Int get() = if (isTron) 80 else 88
}
