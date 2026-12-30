package com.puy.matrixcarlauncher

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import com.puy.matrixcarlauncher.databinding.ActivityMainBinding
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Full-screen settings: categories on the left, large rows on the right.
 *
 * Each page is rebuilt from [LauncherPrefs] whenever something changes, so rows never hold state of
 * their own. Sliders only update the preview while dragging and commit once on release.
 */
class SettingsPanel(
    private val activity: MainActivity,
    private val binding: ActivityMainBinding,
    private val prefs: LauncherPrefs
) {

    enum class Page(@StringRes val titleRes: Int, @DrawableRes val iconRes: Int) {
        THEME(R.string.settings_page_theme, R.drawable.ic_palette),
        MUSIC(R.string.settings_page_music, R.drawable.ic_music_note),
        DRIVING(R.string.settings_page_driving, R.drawable.ic_trip_speed),
        SCREEN(R.string.settings_page_screen, R.drawable.ic_moon),
        SHORTCUTS(R.string.settings_page_shortcuts, R.drawable.ic_apps),
        SYSTEM(R.string.settings_page_system, R.drawable.ic_settings)
    }

    var page = Page.THEME
        private set
    val isVisible: Boolean get() = binding.overlaySettings.visibility == View.VISIBLE

    private val context: Context = activity
    private val density = activity.resources.displayMetrics.density
    private val fontBold: Typeface? = ResourcesCompat.getFont(context, R.font.chakra_petch_bold)
    private val fontMedium: Typeface? = ResourcesCompat.getFont(context, R.font.chakra_petch_medium)
    private var editingDayTheme = false
    private val renderRunnable = Runnable { if (isVisible) render() }

    private val primary: Int get() = activity.currentTheme.primaryColor
    private val surface: Int get() = ColorUtils.blendARGB(Color.rgb(17, 22, 27), primary, 0.05f)
    private val content: LinearLayout get() = binding.layoutSettingsPage

    init {
        binding.btnCloseSettings.setOnClickListener { close() }
        binding.overlayChooser.setOnClickListener { closeChooser() }
    }

    fun open(target: Page = page) {
        page = target
        editingDayTheme = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) in 6 until 18
        binding.overlaySettings.visibility = View.VISIBLE
        render()
        binding.scrollSettingsBody.scrollTo(0, 0)
    }

    fun close() {
        closeChooser()
        binding.overlaySettings.visibility = View.GONE
    }

    /** Back key: closes the option list first, then the panel. */
    fun handleBack() {
        if (binding.overlayChooser.visibility == View.VISIBLE) closeChooser() else close()
    }

    /**
     * Rebuilds the page after the current touch event. Removing a slider while it is still handling
     * its own release makes Android send it a cancel in the middle of removeAllViews and crash.
     */
    fun refresh() {
        content.removeCallbacks(renderRunnable)
        content.post(renderRunnable)
    }

    private fun render() {
        binding.tvSettingsHeader.setTextColor(TEXT)
        renderNav()
        content.removeAllViews()
        when (page) {
            Page.THEME -> buildThemePage()
            Page.MUSIC -> buildMusicPage()
            Page.DRIVING -> buildDrivingPage()
            Page.SCREEN -> buildScreenPage()
            Page.SHORTCUTS -> buildShortcutsPage()
            Page.SYSTEM -> buildSystemPage()
        }
    }

    private fun renderNav() {
        val nav = binding.layoutSettingsNav
        nav.removeAllViews()
        Page.entries.forEach { item ->
            val selected = item == page
            val tint = if (selected) primary else TEXT_DIM
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, dp(8), 0)
                background = pressable(if (selected) ColorUtils.setAlphaComponent(primary, 38) else Color.TRANSPARENT, 12)
                isSelected = selected
                setOnClickListener {
                    page = item
                    render()
                    binding.scrollSettingsBody.scrollTo(0, 0)
                }
            }
            row.addView(icon(item.iconRes, tint), LinearLayout.LayoutParams(dp(22), dp(22)))
            row.addView(
                label(context.getString(item.titleRes), 15f, if (selected) primary else TEXT, fontBold).apply {
                    maxLines = 1
                },
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) }
            )
            nav.addView(row, LinearLayout.LayoutParams(MATCH, dp(52)).apply { bottomMargin = dp(4) })
        }
    }

    // region Pages

    private fun editedTheme(): CarHudTheme = when {
        !prefs.autoDayNightTheme -> prefs.theme
        editingDayTheme -> prefs.dayTheme
        else -> prefs.nightTheme
    }

    private fun saveEditedTheme(theme: CarHudTheme) {
        when {
            !prefs.autoDayNightTheme -> prefs.theme = theme
            editingDayTheme -> prefs.dayTheme = theme
            else -> prefs.nightTheme = theme
        }
        activity.applyCurrentTheme()
        refresh()
    }

    private fun buildThemePage() {
        val edited = editedTheme()
        val preview = ThemePreviewView(context, showDigits = true).apply {
            show(edited, prefs.resolveCardOpacityPct(edited))
        }

        if (prefs.autoDayNightTheme) {
            content.addView(
                segments(
                    listOf(true to R.string.settings_edit_day, false to R.string.settings_edit_night),
                    editingDayTheme, stretch = true
                ) {
                    editingDayTheme = it
                    render()
                },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) }
            )
        }

        val top = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val picker = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        picker.addView(caption(R.string.settings_common_colors))
        picker.addView(commonColors(edited))
        picker.addView(caption(R.string.settings_hue), marginTop(10))
        picker.addView(hueRow(edited, preview))
        picker.addView(savedColors(edited), marginTop(6))
        top.addView(picker, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(16) })
        top.addView(preview, LinearLayout.LayoutParams(dp(190), MATCH))
        content.addView(top)

        content.addView(caption(R.string.settings_special_themes), marginTop(14))
        val tiles = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val special = listOf(CarHudTheme.TRON_LEGACY, CarHudTheme.TRON_ARES, CarHudTheme.RAINBOW_RGB)
        special.forEachIndexed { idx, theme ->
            tiles.addView(themeTile(theme, theme == edited), LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                if (idx < special.lastIndex) marginEnd = dp(10)
            })
        }
        content.addView(tiles)

        group(R.string.settings_group_theme_options) {
            switchRow(R.string.settings_switch_auto_theme, R.string.settings_auto_theme_hint, prefs.autoDayNightTheme) {
                prefs.autoDayNightTheme = it
                activity.applyCurrentTheme()
            }
            sliderRow(
                R.string.settings_card_opacity, R.string.settings_card_opacity_hint,
                from = LauncherPrefs.MIN_CARD_OPACITY, to = 100, step = 4,
                value = prefs.resolveCardOpacityPct(edited), format = { "$it%" },
                onDrag = { preview.show(edited, it) }
            ) {
                prefs.setCardOpacityPct(it)
                activity.applyCardOpacity()
            }
            switchRow(R.string.settings_switch_matrix_rain, R.string.settings_matrix_rain_hint, prefs.matrixEnabled) {
                prefs.matrixEnabled = it
                activity.applyBackgroundSettings()
            }
            if (prefs.matrixEnabled) {
                sliderRow(
                    R.string.settings_rain_speed_label, null, from = 4, to = 20, step = 1,
                    value = (prefs.rainSpeed * 10f).roundToInt(),
                    format = { String.format(Locale.US, "%.1fx", it / 10f) }
                ) {
                    prefs.rainSpeed = it / 10f
                    activity.applyBackgroundSettings()
                }
            }
            if (edited.isRainbow) {
                switchRow(R.string.settings_switch_ambient_flow, R.string.settings_ambient_flow_hint, prefs.ambientBorderFlow) {
                    prefs.ambientBorderFlow = it
                    activity.applyCurrentTheme()
                }
            }
            valueRow(
                R.string.settings_cockpit_title, null,
                prefs.cockpitTitle.ifEmpty { context.getString(R.string.settings_cockpit_auto) }
            ) { showCockpitTitleDialog() }
        }
    }

    private fun commonColors(edited: CarHudTheme): View {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        COMMON_COLORS.forEach { (nameRes, theme) ->
            row.addView(
                swatch(theme.primaryColor, theme.id == edited.id, context.getString(nameRes)) { saveEditedTheme(theme) },
                LinearLayout.LayoutParams(0, dp(52), 1f)
            )
        }
        return row
    }

    private fun hueRow(edited: CarHudTheme, preview: ThemePreviewView): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val bar = HueBarView(context).apply {
            hue = edited.hue
            contentDescription = context.getString(R.string.settings_hue)
            onHueChange = { hue, finished ->
                val theme = CarHudTheme.custom(hue)
                if (finished) saveEditedTheme(theme) else preview.show(theme, prefs.resolveCardOpacityPct(theme))
            }
        }
        fun step(delta: Int) = saveEditedTheme(CarHudTheme.custom(edited.hue + delta))
        row.addView(squareButton("−", R.string.settings_hue_prev) { step(-HUE_STEP) }, LinearLayout.LayoutParams(dp(48), dp(48)))
        row.addView(bar, LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginStart = dp(10); marginEnd = dp(10) })
        row.addView(squareButton("+", R.string.settings_hue_next) { step(HUE_STEP) }, LinearLayout.LayoutParams(dp(48), dp(48)))
        return row
    }

    private fun savedColors(edited: CarHudTheme): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val text = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), 0, 0, 0)
        }
        text.addView(label(context.getString(R.string.settings_my_colors), 14f, TEXT, fontMedium))
        text.addView(label(context.getString(R.string.settings_my_colors_hint), 12f, TEXT_DIM, fontMedium))
        row.addView(text, LinearLayout.LayoutParams(0, WRAP, 1f))
        for (slot in 0 until SAVED_SLOTS) {
            val hue = prefs.getSavedHue(slot)
            fun store() {
                if (edited.isTron || edited.isRainbow) {
                    toast(R.string.settings_my_colors_unsupported)
                    return
                }
                prefs.setSavedHue(slot, edited.hue)
                toast(R.string.settings_my_colors_saved)
                render()
            }
            val view = if (hue == null) {
                swatch(null, false, context.getString(R.string.settings_my_colors_empty, slot + 1)) { store() }
            } else {
                val theme = CarHudTheme.custom(hue)
                swatch(theme.primaryColor, theme.id == edited.id, context.getString(R.string.settings_my_colors_slot, slot + 1)) {
                    saveEditedTheme(theme)
                }.apply {
                    setOnLongClickListener { store(); true }
                }
            }
            row.addView(view, LinearLayout.LayoutParams(dp(52), dp(52)))
        }
        return row
    }

    private fun themeTile(theme: CarHudTheme, selected: Boolean): View {
        val tile = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = pressable(surface, 14, if (selected) theme.primaryColor else Color.TRANSPARENT)
            isSelected = selected
            setOnClickListener { saveEditedTheme(theme) }
        }
        tile.addView(
            ThemePreviewView(context, showDigits = false).apply { show(theme, prefs.resolveCardOpacityPct(theme)) },
            LinearLayout.LayoutParams(MATCH, dp(68))
        )
        tile.addView(
            label(context.getString(theme.labelRes), 14f, if (selected) theme.primaryColor else TEXT, fontMedium).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(5), 0, dp(3))
            }
        )
        return tile
    }

    private fun buildMusicPage() {
        group(R.string.settings_group_eq) {
            choiceRow(R.string.settings_section_eq_style, EqStyle.entries.map { it to context.getString(it.labelRes) }, prefs.eqStyle) {
                prefs.eqStyle = it
                binding.audioSpectrum.setEqStyle(it)
            }
            choiceRow(R.string.settings_section_eq_color, EqColorMode.entries.map { it to context.getString(it.labelRes) }, prefs.eqColorMode) {
                prefs.eqColorMode = it
                binding.audioSpectrum.setEqColorMode(it)
            }
        }
        group(R.string.settings_group_music_app) {
            valueRow(R.string.settings_default_music, null, activity.resolveDefaultMusicApp().second) { pickApp(3) }
            valueRow(R.string.settings_btn_music_app_info, R.string.settings_music_app_info_hint, "") { activity.openMusicAppInfo() }
        }
    }

    private fun buildDrivingPage() {
        group(R.string.settings_page_driving) {
            val limit = prefs.speedLimitKmh
            val options = SPEED_PRESETS.map { it to speedLimitText(it) } +
                (CUSTOM_SPEED to context.getString(R.string.speed_limit_custom))
            valueRow(R.string.settings_section_speed_limit, R.string.settings_speed_limit_hint, speedLimitText(limit)) {
                choose(R.string.settings_section_speed_limit, options, if (limit in SPEED_PRESETS) limit else CUSTOM_SPEED) {
                    if (it == CUSTOM_SPEED) {
                        activity.showCustomSpeedLimitDialog()
                    } else {
                        prefs.speedLimitKmh = it
                        activity.evaluateSpeedLimitAlert()
                    }
                }
            }
            switchRow(R.string.settings_switch_startup_sweep, null, prefs.startupSweepEnabled) {
                prefs.startupSweepEnabled = it
            }
        }
    }

    private fun speedLimitText(limit: Int): String =
        if (limit == 0) context.getString(R.string.speed_limit_off) else context.getString(R.string.max_speed_value, limit)

    private fun buildScreenPage() {
        group(R.string.settings_group_brightness) {
            segmentRow(
                R.string.settings_section_dimmer, R.string.settings_dimmer_hint,
                NightDimmerLevel.entries.map { it to it.labelRes }, prefs.nightDimmer
            ) {
                prefs.nightDimmer = it
                activity.applyNightDimmer()
            }
        }
        group(R.string.settings_section_auto_zen) {
            valueRow(R.string.settings_zen_now, R.string.settings_zen_now_hint, "") { activity.startScreenSaver() }
            val delay = prefs.autoZenDelaySeconds
            choiceRow(R.string.settings_auto_zen_delay, AUTO_ZEN_DELAYS.map { (s, r) -> s to context.getString(r) }, delay) {
                prefs.autoZenDelaySeconds = it
                activity.resetAutoZenIdleTimer()
            }
            if (delay > 0) {
                choiceRow(
                    R.string.settings_auto_zen_condition_label,
                    listOf(
                        true to context.getString(R.string.auto_zen_cond_no_media),
                        false to context.getString(R.string.auto_zen_cond_always)
                    ),
                    prefs.autoZenOnlyWhenNoMedia
                ) {
                    prefs.autoZenOnlyWhenNoMedia = it
                    activity.resetAutoZenIdleTimer()
                }
                if (prefs.autoZenOnlyWhenNoMedia) {
                    switchRow(R.string.settings_switch_auto_zen_wake, null, prefs.autoZenWakeOnMedia) {
                        prefs.autoZenWakeOnMedia = it
                    }
                }
            }
            choiceRow(
                R.string.settings_auto_zen_mode_label,
                listOf(
                    LauncherPrefs.AUTO_ZEN_MODE_MINIMAL to context.getString(R.string.auto_zen_mode_minimal),
                    LauncherPrefs.AUTO_ZEN_MODE_PURE to context.getString(R.string.auto_zen_mode_pure)
                ),
                prefs.autoZenTargetMode
            ) { prefs.autoZenTargetMode = it }
            switchRow(R.string.settings_switch_zen_show_media, null, prefs.zenShowMediaLabel) {
                prefs.zenShowMediaLabel = it
                activity.updateZenMediaLabel()
            }
        }
    }

    private fun buildShortcutsPage() {
        group(R.string.settings_section_dock) {
            choiceRow(R.string.settings_section_dock_style, DockStyle.entries.map { it to context.getString(it.labelRes) }, prefs.dockStyle) {
                prefs.dockStyle = it
                activity.applyDockStyle(it)
            }
            switchRow(R.string.settings_switch_dock4_split, null, prefs.dockSlot4IsSplit) {
                prefs.dockSlot4IsSplit = it
                activity.refreshDockSlots()
                activity.applyDockStyle(prefs.dockStyle)
            }
            activity.dockDefaults.forEachIndexed { idx, def ->
                if (idx == 3 && prefs.dockSlot4IsSplit) return@forEachIndexed
                val pkg = prefs.getDockPackage(def.slotIndex, def.defaultPackage)
                valueRow(
                    context.getString(R.string.settings_dock_slot_fmt, idx + 1), null,
                    activity.resolveAppDisplayName(pkg, def.fallbackLabel)
                ) { pickApp(def.slotIndex) }
            }
        }
        group(R.string.settings_section_split) {
            valueRow(
                R.string.settings_split_left, null,
                activity.resolveAppDisplayName(prefs.splitLeftPackage, context.getString(R.string.dock_maps))
            ) { pickApp(10) }
            valueRow(
                R.string.settings_split_right, null,
                activity.resolveAppDisplayName(prefs.splitRightPackage, context.getString(R.string.dock_yt_music))
            ) { pickApp(11) }
            valueRow(R.string.settings_split_swap, null, "⇄") {
                val left = prefs.splitLeftPackage
                prefs.splitLeftPackage = prefs.splitRightPackage
                prefs.splitRightPackage = left
                render()
            }
            valueRow(R.string.split_launch_now, null, "") {
                close()
                SplitScreenBackend.launchPair(activity, prefs.splitLeftPackage, prefs.splitRightPackage)
            }
        }
    }

    private fun buildSystemPage() {
        group(R.string.settings_section_locale_units) {
            choiceRow(
                R.string.settings_lang_label,
                listOf("" to R.string.lang_auto, "th" to R.string.lang_th, "en" to R.string.lang_en)
                    .map { (tag, res) -> tag to context.getString(res) },
                activity.getSelectedLanguageSetting()
            ) { activity.selectLanguage(it) }
            segmentRow(
                R.string.settings_time_format, null,
                listOf(true to R.string.time_24h, false to R.string.time_12h), prefs.timeFormat24h
            ) {
                prefs.timeFormat24h = it
                activity.updateClockViews()
            }
            segmentRow(
                R.string.settings_temp_unit, null,
                listOf(false to R.string.temp_c, true to R.string.temp_f), prefs.tempUnitFahrenheit
            ) {
                prefs.tempUnitFahrenheit = it
                activity.loadCachedWeather()
            }
        }
        group(R.string.settings_group_permissions) {
            statusRow(R.string.settings_perm_home, activity.isDefaultHome()) { activity.openDefaultHomeChooser() }
            statusRow(R.string.settings_perm_gps, activity.hasLocationPermission()) { activity.requestGpsPermission() }
            if (MediaBackend.SUPPORTS_METADATA) {
                statusRow(R.string.settings_perm_media, MediaBackend.hasNotificationAccess(context)) {
                    MediaBackend.openAccessSettings(activity)
                }
            }
            if (SplitScreenBackend.SUPPORTS_SPLIT_ACTION) {
                statusRow(R.string.settings_perm_split, SplitScreenBackend.isServiceEnabled(context)) {
                    SplitScreenBackend.openAccessibilitySettings(activity)
                }
            }
        }
        group(R.string.settings_group_device) {
            valueRow(R.string.settings_btn_car_settings, null, "") { activity.openAndroidSettings() }
            valueRow(R.string.settings_btn_battery_opt, null, "") { activity.openBatterySettings() }
            val updateStatus = if (activity.isCheckingUpdate) {
                context.getString(R.string.update_checking)
            } else {
                "v" + AppUpdater.getCurrentVersionInfo(activity).second
            }
            valueRow(R.string.settings_check_update, null, updateStatus) {
                activity.startCheckForUpdates()
            }
            if (CarLauncherApp.getLastCrashLog(activity) != null) {
                valueRow(R.string.settings_btn_crash_log, null, "", titleColor = WARNING) { activity.showCrashLog() }
            }
        }
    }

    private fun pickApp(slot: Int) {
        binding.overlaySettings.visibility = View.GONE
        activity.openAllAppsDrawer(forDockSlot = slot, returnToSettings = true)
    }

    private fun showCockpitTitleDialog() {
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            filters = arrayOf(InputFilter.LengthFilter(40))
            isSingleLine = true
            hint = context.getString(R.string.settings_cockpit_auto)
            setText(prefs.cockpitTitle)
            setSelection(text.length)
        }
        AlertDialog.Builder(context)
            .setTitle(R.string.settings_cockpit_title)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                prefs.cockpitTitle = input.text?.toString().orEmpty()
                binding.tvCockpitTitle.text = prefs.resolveCockpitTitle(activity.currentTheme)
                refresh()
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
            .tintButtons(activity.currentTheme.primaryColor)
    }

    // endregion

    // region Row builders

    private inner class Group(private val box: LinearLayout) {

        private fun add(row: View) {
            if (box.childCount > 0) {
                box.addView(
                    View(context).apply { setBackgroundColor(Color.argb(18, 255, 255, 255)) },
                    LinearLayout.LayoutParams(MATCH, dp(1)).apply { marginStart = dp(16); marginEnd = dp(16) }
                )
            }
            box.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
        }

        private fun baseRow(title: String, hintRes: Int?, titleColor: Int, trailing: List<Pair<View, LinearLayout.LayoutParams>>): LinearLayout {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                setPadding(dp(16), dp(8), dp(14), dp(8))
            }
            val text = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            text.addView(label(title, 15f, titleColor, fontMedium))
            if (hintRes != null) text.addView(label(context.getString(hintRes), 12f, TEXT_DIM, fontMedium))
            row.addView(text, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(12) })
            trailing.forEach { (view, lp) -> row.addView(view, lp) }
            return row
        }

        fun valueRow(@StringRes titleRes: Int, hintRes: Int?, value: String, titleColor: Int = TEXT, onClick: () -> Unit) =
            valueRow(context.getString(titleRes), hintRes, value, titleColor, TEXT_DIM, onClick)

        fun valueRow(
            title: String, hintRes: Int?, value: String,
            titleColor: Int = TEXT, valueColor: Int = TEXT_DIM, onClick: () -> Unit
        ) {
            val valueView = label(value, 14f, valueColor, fontMedium).apply {
                maxLines = 1
                maxWidth = dp(260)
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val row = baseRow(
                title, hintRes, titleColor,
                listOf(
                    valueView to LinearLayout.LayoutParams(WRAP, WRAP),
                    icon(R.drawable.ic_chevron_right, TEXT_DIM) to LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(4) }
                )
            )
            row.background = pressable(Color.TRANSPARENT, 14)
            row.setOnClickListener { onClick() }
            add(row)
        }

        fun statusRow(@StringRes titleRes: Int, granted: Boolean, onClick: () -> Unit) = valueRow(
            context.getString(titleRes), null,
            context.getString(if (granted) R.string.settings_status_on else R.string.settings_status_off),
            valueColor = if (granted) primary else WARNING, onClick = onClick
        )

        fun <T> choiceRow(@StringRes titleRes: Int, options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) =
            valueRow(titleRes, null, options.firstOrNull { it.first == selected }?.second.orEmpty()) {
                choose(titleRes, options, selected, onPick)
            }

        fun switchRow(@StringRes titleRes: Int, hintRes: Int?, checked: Boolean, onChange: (Boolean) -> Unit) {
            val sw = MaterialSwitch(context).apply {
                isChecked = checked
                isClickable = false
                isFocusable = false
                thumbTintList = checkedStates(Color.rgb(4, 18, 8), Color.rgb(176, 188, 182))
                trackTintList = checkedStates(primary, Color.argb(40, 255, 255, 255))
                trackDecorationTintList = checkedStates(Color.TRANSPARENT, Color.argb(90, 255, 255, 255))
            }
            val row = baseRow(context.getString(titleRes), hintRes, TEXT, listOf(sw to LinearLayout.LayoutParams(WRAP, WRAP)))
            row.background = pressable(Color.TRANSPARENT, 14)
            row.setOnClickListener {
                onChange(!checked)
                refresh()
            }
            add(row)
        }

        fun <T> segmentRow(@StringRes titleRes: Int, hintRes: Int?, options: List<Pair<T, Int>>, selected: T, onPick: (T) -> Unit) {
            val control = segments(options, selected, stretch = false) {
                onPick(it)
                refresh()
            }
            add(baseRow(context.getString(titleRes), hintRes, TEXT, listOf(control to LinearLayout.LayoutParams(WRAP, WRAP))))
        }

        fun sliderRow(
            @StringRes titleRes: Int, hintRes: Int?, from: Int, to: Int, step: Int, value: Int,
            format: (Int) -> String, onDrag: (Int) -> Unit = {}, onCommit: (Int) -> Unit
        ) {
            val valueView = label(format(value), 14f, primary, fontBold).apply { gravity = Gravity.END }
            val slider = Slider(context).apply {
                valueFrom = from.toFloat()
                valueTo = to.toFloat()
                stepSize = step.toFloat()
                this.value = (from + ((value - from).toFloat() / step).roundToInt() * step).coerceIn(from, to).toFloat()
                isTickVisible = false
                trackStopIndicatorSize = 0
                labelBehavior = LabelFormatter.LABEL_GONE
                contentDescription = context.getString(titleRes)
                thumbTintList = ColorStateList.valueOf(primary)
                trackActiveTintList = ColorStateList.valueOf(primary)
                trackInactiveTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(primary, 60))
                addOnChangeListener { _, v, fromUser ->
                    valueView.text = format(v.roundToInt())
                    if (fromUser) onDrag(v.roundToInt())
                }
                addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                    override fun onStartTrackingTouch(slider: Slider) = Unit
                    override fun onStopTrackingTouch(slider: Slider) = onCommit(slider.value.roundToInt())
                })
            }
            add(
                baseRow(
                    context.getString(titleRes), hintRes, TEXT,
                    listOf(
                        slider to LinearLayout.LayoutParams(0, dp(48), 1.2f),
                        valueView to LinearLayout.LayoutParams(dp(52), WRAP)
                    )
                )
            )
        }
    }

    private fun group(@StringRes titleRes: Int, build: Group.() -> Unit) {
        val first = content.childCount == 0
        content.addView(caption(titleRes), marginTop(if (first) 0 else 18))
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(surface, 14)
        }
        content.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
        Group(box).build()
    }

    private fun <T> segments(options: List<Pair<T, Int>>, selected: T, stretch: Boolean, onPick: (T) -> Unit): View {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = rounded(Color.argb(26, 255, 255, 255), 12)
        }
        options.forEach { (value, textRes) ->
            val isOn = value == selected
            val item = label(context.getString(textRes), 14f, if (isOn) ON_PRIMARY else TEXT, fontBold).apply {
                gravity = Gravity.CENTER
                minWidth = dp(60)
                setPadding(dp(12), 0, dp(12), 0)
                background = pressable(if (isOn) primary else Color.TRANSPARENT, 10)
                isSelected = isOn
                setOnClickListener { if (!isOn) onPick(value) }
            }
            box.addView(item, if (stretch) LinearLayout.LayoutParams(0, dp(44), 1f) else LinearLayout.LayoutParams(WRAP, dp(44)))
        }
        return box
    }

    /** Option list drawn inside the app so the HUD keeps window focus and stays full screen. */
    private fun <T> choose(@StringRes titleRes: Int, options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        list.addView(label(context.getString(titleRes), 16f, TEXT, fontBold).apply { setPadding(dp(18), dp(14), dp(18), dp(8)) })
        options.forEach { (value, text) ->
            val isOn = value == selected
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                setPadding(dp(18), dp(6), dp(16), dp(6))
                background = pressable(if (isOn) ColorUtils.setAlphaComponent(primary, 34) else Color.TRANSPARENT, 0)
                isSelected = isOn
                setOnClickListener {
                    closeChooser()
                    onPick(value)
                    refresh()
                }
            }
            row.addView(label(text, 15f, if (isOn) primary else TEXT, fontMedium), LinearLayout.LayoutParams(0, WRAP, 1f))
            if (isOn) row.addView(icon(R.drawable.ic_check, primary), LinearLayout.LayoutParams(dp(22), dp(22)))
            list.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        val card = ScrollView(context).apply {
            background = rounded(ColorUtils.blendARGB(Color.rgb(24, 30, 36), primary, 0.06f), 18)
            clipToOutline = true
            isClickable = true
            setPadding(0, 0, 0, dp(8))
            addView(list)
        }
        binding.overlayChooser.removeAllViews()
        binding.overlayChooser.addView(card, FrameLayout.LayoutParams(dp(420), WRAP, Gravity.CENTER))
        binding.overlayChooser.visibility = View.VISIBLE
    }

    private fun closeChooser() {
        binding.overlayChooser.visibility = View.GONE
        binding.overlayChooser.removeAllViews()
    }

    // endregion

    // region View helpers

    private fun swatch(color: Int?, selected: Boolean, description: String, onClick: () -> Unit): View {
        val size = dp(38)
        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (color != null) {
                    setColor(color)
                } else {
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(2), TEXT_DIM, dp(4).toFloat(), dp(4).toFloat())
                }
            }
        }
        return FrameLayout(context).apply {
            contentDescription = description
            isSelected = selected
            isClickable = true
            if (selected) {
                addView(View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setStroke(dp(2), Color.WHITE)
                    }
                }, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))
            }
            addView(dot, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            setOnClickListener { onClick() }
        }
    }

    private fun squareButton(text: String, @StringRes descriptionRes: Int, onClick: () -> Unit): View =
        label(text, 22f, TEXT, fontBold).apply {
            gravity = Gravity.CENTER
            contentDescription = context.getString(descriptionRes)
            background = pressable(surface, 12)
            setOnClickListener { onClick() }
        }

    private fun caption(@StringRes textRes: Int): TextView =
        label(context.getString(textRes), 13f, TEXT_DIM, fontMedium).apply { setPadding(dp(4), 0, 0, dp(6)) }

    private fun label(text: String, sizeSp: Float, color: Int, font: Typeface?): TextView = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = font
    }

    private fun icon(@DrawableRes res: Int, tint: Int): ImageView = ImageView(context).apply {
        setImageResource(res)
        setColorFilter(tint)
    }

    private fun rounded(color: Int, radiusDp: Int, stroke: Int = Color.TRANSPARENT) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
        if (stroke != Color.TRANSPARENT) setStroke(dp(2), stroke)
    }

    private fun pressable(color: Int, radiusDp: Int, stroke: Int = Color.TRANSPARENT) = RippleDrawable(
        ColorStateList.valueOf(ColorUtils.setAlphaComponent(primary, 70)),
        rounded(color, radiusDp, stroke),
        rounded(Color.WHITE, radiusDp)
    )

    private fun checkedStates(on: Int, off: Int) = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(on, off)
    )

    private fun marginTop(topDp: Int) = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(topDp) }

    private fun toast(@StringRes res: Int) = Toast.makeText(context, res, Toast.LENGTH_SHORT).show()

    private fun dp(value: Int): Int = (value * density).roundToInt()

    // endregion

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

        val TEXT = Color.rgb(236, 243, 240)
        val TEXT_DIM = Color.rgb(156, 170, 163)
        val WARNING = Color.rgb(255, 183, 77)
        val ON_PRIMARY = Color.rgb(4, 18, 8)

        const val HUE_STEP = 5
        const val SAVED_SLOTS = 3
        const val CUSTOM_SPEED = -1
        val SPEED_PRESETS = listOf(0, 60, 80, 100, 120, 140)

        val AUTO_ZEN_DELAYS = listOf(
            0 to R.string.auto_zen_off,
            15 to R.string.auto_zen_15s,
            30 to R.string.auto_zen_30s,
            60 to R.string.auto_zen_1m,
            120 to R.string.auto_zen_2m,
            300 to R.string.auto_zen_5m
        )

        val COMMON_COLORS = listOf(
            R.string.theme_matrix_green to CarHudTheme.MATRIX_GREEN,
            R.string.theme_cyber_cyan to CarHudTheme.CYBER_CYAN,
            R.string.color_blue to CarHudTheme.custom(218),
            R.string.color_purple to CarHudTheme.custom(272),
            R.string.color_pink to CarHudTheme.custom(322),
            R.string.theme_crimson_red to CarHudTheme.CRIMSON_RED,
            R.string.color_orange to CarHudTheme.custom(24),
            R.string.theme_gold_sport to CarHudTheme.GOLD_SPORT
        )
    }
}

/** Dialog buttons follow the theme color instead of the app's default green. */
internal fun AlertDialog.tintButtons(color: Int) {
    listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)
        .forEach { getButton(it)?.setTextColor(color) }
}
