package com.puy.matrixcarlauncher

import android.graphics.Color
import androidx.annotation.StringRes

enum class CarHudTheme(
    val id: String,
    @StringRes val labelRes: Int,
    val primaryColor: Int,
    val headColor: Int,
    val tailColor: Int,
    val borderColor: Int,
    val panelBgColor: Int,
    val accentColor: Int = primaryColor,
    val isRainbow: Boolean = false,
    val isTron: Boolean = false,
    val defaultCockpitTitle: String = "MATRIX COCKPIT • HUD OS"
) {
    MATRIX_GREEN(
        id = "matrix_green",
        labelRes = R.string.theme_matrix_green,
        primaryColor = Color.rgb(0, 255, 65),
        headColor = Color.rgb(225, 255, 232),
        tailColor = Color.rgb(0, 75, 22),
        borderColor = Color.argb(120, 0, 255, 65),
        panelBgColor = Color.argb(195, 7, 16, 10)
    ),
    CYBER_CYAN(
        id = "cyber_cyan",
        labelRes = R.string.theme_cyber_cyan,
        primaryColor = Color.rgb(0, 229, 255),
        headColor = Color.rgb(225, 252, 255),
        tailColor = Color.rgb(0, 78, 105),
        borderColor = Color.argb(125, 0, 229, 255),
        panelBgColor = Color.argb(195, 7, 15, 22)
    ),
    GOLD_SPORT(
        id = "gold_sport",
        labelRes = R.string.theme_gold_sport,
        primaryColor = Color.rgb(255, 213, 79),
        headColor = Color.rgb(255, 250, 224),
        tailColor = Color.rgb(120, 82, 0),
        borderColor = Color.argb(125, 255, 213, 79),
        panelBgColor = Color.argb(195, 18, 14, 7)
    ),
    CRIMSON_RED(
        id = "crimson_red",
        labelRes = R.string.theme_crimson_red,
        primaryColor = Color.rgb(255, 59, 92),
        headColor = Color.rgb(255, 228, 234),
        tailColor = Color.rgb(115, 0, 28),
        borderColor = Color.argb(125, 255, 59, 92),
        panelBgColor = Color.argb(195, 20, 8, 12)
    ),
    RAINBOW_RGB(
        id = "rainbow_rgb",
        labelRes = R.string.theme_rainbow_rgb,
        primaryColor = Color.rgb(0, 229, 255),
        headColor = Color.rgb(245, 252, 255),
        tailColor = Color.rgb(55, 20, 95),
        borderColor = Color.argb(140, 0, 229, 255),
        panelBgColor = Color.argb(198, 6, 10, 18),
        isRainbow = true
    ),
    TRON_LEGACY(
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
    ),
    TRON_ARES(
        id = "tron_ares",
        labelRes = R.string.theme_tron_ares,
        primaryColor = Color.rgb(255, 42, 75),
        headColor = Color.rgb(255, 240, 243),
        tailColor = Color.rgb(125, 8, 28),
        borderColor = Color.argb(195, 255, 42, 75),
        panelBgColor = Color.argb(200, 18, 6, 10),
        accentColor = Color.rgb(0, 240, 255),
        isTron = true,
        defaultCockpitTitle = "TRON ARES • GRID OS"
    );

    companion object {
        fun fromId(id: String?): CarHudTheme =
            entries.firstOrNull { it.id == id } ?: MATRIX_GREEN
    }
}
