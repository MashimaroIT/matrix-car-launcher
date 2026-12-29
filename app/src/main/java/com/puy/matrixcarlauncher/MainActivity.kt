package com.puy.matrixcarlauncher

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.os.LocaleListCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.materialswitch.MaterialSwitch
import com.puy.matrixcarlauncher.databinding.ActivityMainBinding
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

class MainActivity : AppCompatActivity(), LocationListener, SensorEventListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: LauncherPrefs
    private lateinit var weatherFetcher: WeatherFetcher
    private lateinit var appsAdapter: AppsGridAdapter

    private var locationManager: LocationManager? = null
    private var connectivityManager: ConnectivityManager? = null
    private var sensorManager: SensorManager? = null
    private var rotationSensor: Sensor? = null
    private var gnssCallback: GnssStatus.Callback? = null

    private var gpsThread: HandlerThread? = null
    private var gpsHandler: Handler? = null
    private val bgExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private var currentTheme = CarHudTheme.MATRIX_GREEN
    private var lastGpsBearingUpdateMs = 0L
    private var lastWeatherFetchMs = 0L
    private var lastLat: Double? = null
    private var lastLon: Double? = null
    private var maxSpeedKmh = 0f
    private var currentCleanSpeedKmh = 0f
    private var isOverSpeed = false

    // GPS stationary zero-lock + smoothing filter state
    private var isVehicleMoving = false
    private var movingConfirmCount = 0
    private var lastFilteredSpeedKmh = 0f
    private var lastSpeedFixElapsedMs = 0L
    private var pendingSpikeKmh: Float? = null

    // Trip computer state (real GPS filtered)
    private var tripDistanceMeters = 0.0
    private var tripMovingTimeMs = 0L
    private var lastTripLocation: Location? = null
    private var lastTripElapsedMs = 0L
    private var lastTripSaveElapsedMs = 0L

    private var editingDockSlot: Int? = null
    private var returnToSettingsAfterPick = false
    private var suppressSettingsListeners = false
    private var isResumedState = false
    private var isWindowFocused = false
    private var screenReceiverRegistered = false
    private var locationStarted = false

    private var speedLimitCustomChip: Chip? = null
    private var pendingInstallApkFile: File? = null
    private var zenMode = ZenMode.NORMAL
    private var currentSettingsTab = 0
    private var isMediaPlaying = false
    private var isSeekingMedia = false
    private var latestMediaState: NowPlayingState? = null
    private var autoEnteredZen = false
    private var lastIdleResetElapsedMs = SystemClock.elapsedRealtime()

    private enum class ZenMode { NORMAL, MINIMAL, PURE }

    // Shared synchronized ticker (~10.5 FPS) for Ambient Flow & Speed Limit Red Pulse
    private var hudTickerRunning = false
    private var ambientFlowAngle = 0f
    private var alertPulseTick = 0f

    private val dockDefaults = listOf(
        DockDefault(0, "com.google.android.apps.maps", "Maps"),
        DockDefault(1, "com.google.android.apps.youtube.music", "YouTube Music"),
        DockDefault(2, "com.google.android.youtube", "YouTube"),
        DockDefault(4, "com.android.chrome", "Chrome")
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    private val fadeZenHintRunnable = Runnable {
        if (zenMode != ZenMode.NORMAL) {
            binding.tvZenRestoreHint.animate()
                .alpha(0f)
                .setDuration(600L)
                .withEndAction {
                    if (zenMode != ZenMode.NORMAL) {
                        binding.tvZenRestoreHint.visibility = View.GONE
                    }
                }
                .start()
        }
    }

    private val clockRunnable = object : Runnable {
        override fun run() {
            updateClockViews()
            checkAutoDayNightTheme()
            scheduleAsyncStatusRefresh()
            updateMediaProgressTick()
            evaluateAutoZenIdle()
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private val hudEffectsTicker = object : Runnable {
        override fun run() {
            if (!hudTickerRunning) return
            var keepTicking = false

            if (currentTheme.isRainbow && prefs.ambientBorderFlow) {
                ambientFlowAngle = (ambientFlowAngle + 4.5f) % 360f
                binding.cardClock.setAmbientAngle(ambientFlowAngle)
                binding.cardWeather.setAmbientAngle(ambientFlowAngle)
                binding.cardMedia.setAmbientAngle(ambientFlowAngle)
                if (!isOverSpeed) {
                    binding.cardSpeed.setAmbientAngle(ambientFlowAngle)
                }
                binding.dockBtn0.setAmbientAngle(ambientFlowAngle)
                binding.dockBtn1.setAmbientAngle(ambientFlowAngle)
                binding.dockBtn2.setAmbientAngle(ambientFlowAngle)
                binding.dockBtn3.setAmbientAngle(ambientFlowAngle)
                binding.dockBtnSettings.setAmbientAngle(ambientFlowAngle)
                binding.dockBtnAllApps.setAmbientAngle(ambientFlowAngle)
                keepTicking = true
            }

            if (isOverSpeed) {
                alertPulseTick = (alertPulseTick + 0.55f) % 6.2831855f
                val pulse = 0.5f + 0.5f * sin(alertPulseTick)
                binding.cardSpeed.setAlertState(true, pulse)
                binding.speedGauge.setOverSpeedAlert(true, pulse)
                keepTicking = true
            }

            if (keepTicking) {
                mainHandler.postDelayed(this, 95L)
            } else {
                hudTickerRunning = false
            }
        }
    }

    private val deferredHardwareStart = Runnable {
        if (!isResumedState || isFinishing || isDestroyed) return@Runnable
        if (hasLocationPermission()) {
            startLocationUpdatesAsync()
        }
        rotationSensor?.let {
            try {
                sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
            } catch (_: Exception) {
            }
        }
    }

    private val mediaCallback: (NowPlayingState) -> Unit = { state ->
        runOnUiThread { renderMediaState(state) }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    pauseActiveWork()
                }
                Intent.ACTION_SCREEN_ON -> {
                    if (isResumedState) {
                        resumeActiveWork(delayHardwareMs = 1300L)
                        if (prefs.startupSweepEnabled) {
                            binding.speedGauge.post { binding.speedGauge.playStartupSweep() }
                        }
                    }
                }
            }
        }
    }

    private val requestLocationPermission = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            scheduleHardwareResume(300L)
        } else {
            binding.tvGpsStatus.text = getString(R.string.gps_need_perm)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        hideSystemBarsForCarHud()

        prefs = LauncherPrefs(this)
        weatherFetcher = WeatherFetcher(this)
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        rotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

        tripDistanceMeters = prefs.tripDistanceMeters
        tripMovingTimeMs = prefs.tripMovingTimeMs

        gpsThread = HandlerThread("CarGpsThread").apply { start() }
        gpsHandler = Handler(gpsThread!!.looper)

        setupAppsDrawer()
        setupSettingsPanel()
        setupControls()
        applyCurrentTheme()
        applyNightDimmer()
        refreshDockSlots()
        loadCachedWeather()
        restoreLastCompass()
        renderTripStats()
        binding.tvMaxSpeed.text = getString(R.string.max_speed_value, maxSpeedKmh.roundToInt())
        registerScreenReceiver()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    binding.overlaySettings.visibility == View.VISIBLE ->
                        binding.overlaySettings.visibility = View.GONE
                    binding.overlayAllApps.visibility == View.VISIBLE ->
                        closeAllAppsDrawer()
                    zenMode != ZenMode.NORMAL ->
                        setZenMode(ZenMode.NORMAL)
                    else -> Unit
                }
            }
        })

        // Trigger Ignition Gauge Sweep only on fresh cold launch (not language/config recreate)
        if (savedInstanceState == null && prefs.startupSweepEnabled) {
            binding.speedGauge.post { binding.speedGauge.playStartupSweep() }
        }

        if (!hasLocationPermission()) {
            binding.tvGpsStatus.text = getString(R.string.gps_need_perm)
            requestLocationPermission.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        resetAutoZenIdleTimer()
    }

    override fun onResume() {
        super.onResume()
        isResumedState = true
        SplitScreenBackend.onHomeVisibilityChanged(true)
        resetAutoZenIdleTimer()
        hideSystemBarsForCarHud()
        binding.root.requestLayout()
        // Resume pending OTA update install right after user grants Unknown Sources permission
        val pendingApk = pendingInstallApkFile
        if (pendingApk != null && pendingApk.exists() && AppUpdater.canRequestPackageInstalls(this)) {
            pendingInstallApkFile = null
            AppUpdater.launchApkInstaller(this, pendingApk)
        }
        // Delay GPS/sensor re-bind slightly on ACC ON so car head unit drivers settle cleanly without ANR.
        resumeActiveWork(delayHardwareMs = 1100L)
    }

    override fun onPause() {
        isResumedState = false
        SplitScreenBackend.onHomeVisibilityChanged(false)
        pauseActiveWork()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        isWindowFocused = hasFocus
        if (!hasFocus) {
            stopVisualAnimations()
        } else if (isResumedState) {
            hideSystemBarsForCarHud()
            startVisualAnimations()
        }
    }

    override fun onDestroy() {
        SplitScreenBackend.cancelPendingLaunch()
        unregisterScreenReceiver()
        prefs.saveTripState(tripDistanceMeters, tripMovingTimeMs)
        binding.speedGauge.cancelStartupSweep()
        mainHandler.removeCallbacksAndMessages(null)
        val threadToQuit = gpsThread
        val handler = gpsHandler
        gpsThread = null
        gpsHandler = null
        if (handler != null) {
            handler.removeCallbacksAndMessages(null)
            handler.post {
                stopLocationUpdatesOnGpsThread()
                threadToQuit?.quitSafely()
            }
        } else {
            threadToQuit?.quitSafely()
        }
        try {
            bgExecutor.shutdown()
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }

    private fun startVisualAnimations() {
        binding.matrixBg.start()
        binding.audioSpectrum.start()
        syncHudEffectsTicker()
    }

    private fun stopVisualAnimations() {
        binding.matrixBg.stop()
        binding.audioSpectrum.stop()
        stopHudEffectsTicker()
    }

    private fun syncHudEffectsTicker() {
        val needsTicker = isResumedState && isWindowFocused &&
            ((currentTheme.isRainbow && prefs.ambientBorderFlow) || isOverSpeed)
        if (needsTicker && !hudTickerRunning) {
            hudTickerRunning = true
            mainHandler.removeCallbacks(hudEffectsTicker)
            mainHandler.post(hudEffectsTicker)
        } else if (!needsTicker) {
            stopHudEffectsTicker()
        }
    }

    private fun stopHudEffectsTicker() {
        hudTickerRunning = false
        mainHandler.removeCallbacks(hudEffectsTicker)
    }

    private fun resumeActiveWork(delayHardwareMs: Long) {
        startVisualAnimations()
        mainHandler.removeCallbacks(clockRunnable)
        mainHandler.post(clockRunnable)
        MediaBackend.addUiCallback(this, mediaCallback)

        if (!hasLocationPermission()) {
            binding.tvGpsStatus.text = getString(R.string.gps_need_perm)
        }
        scheduleHardwareResume(delayHardwareMs)
    }

    private fun pauseActiveWork() {
        mainHandler.removeCallbacks(deferredHardwareStart)
        mainHandler.removeCallbacks(clockRunnable)
        stopVisualAnimations()
        MediaBackend.removeUiCallback(mediaCallback)
        stopLocationUpdatesAsync()

        // Flush trip stats cleanly & break segment so parking gap isn't bridged
        prefs.saveTripState(tripDistanceMeters, tripMovingTimeMs)
        lastTripLocation = null
        lastTripElapsedMs = 0L

        // Reset stationary speed filter cleanly while paused
        isVehicleMoving = false
        movingConfirmCount = 0
        lastFilteredSpeedKmh = 0f
        lastSpeedFixElapsedMs = 0L
        pendingSpikeKmh = null
        currentCleanSpeedKmh = 0f
        binding.speedGauge.setSpeedKmh(0f)
        binding.tvZenSpeed.text = "0"

        try {
            sensorManager?.unregisterListener(this)
        } catch (_: Exception) {
        }
    }

    private fun scheduleHardwareResume(delayMs: Long) {
        mainHandler.removeCallbacks(deferredHardwareStart)
        mainHandler.postDelayed(deferredHardwareStart, delayMs)
    }

    private fun registerScreenReceiver() {
        if (screenReceiverRegistered) return
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(screenReceiver, filter)
            }
            screenReceiverRegistered = true
        } catch (_: Throwable) {
        }
    }

    private fun unregisterScreenReceiver() {
        if (!screenReceiverRegistered) return
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Exception) {
        }
        screenReceiverRegistered = false
    }

    private fun hideSystemBarsForCarHud() {
        try {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            val controller = WindowInsetsControllerCompat(window, binding.root)
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } catch (_: Throwable) {
        }
    }

    private fun setupAppsDrawer() {
        appsAdapter = AppsGridAdapter { app ->
            val slot = editingDockSlot
            if (slot != null) {
                when (slot) {
                    10 -> prefs.splitLeftPackage = app.packageName
                    11 -> prefs.splitRightPackage = app.packageName
                    else -> prefs.setDockPackage(slot, app.packageName)
                }
                refreshDockSlots()
                closeAllAppsDrawer()
                Toast.makeText(
                    this,
                    getString(R.string.dock_shortcut_saved, app.label),
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                closeAllAppsDrawer()
                launchPackage(app.packageName, app.label)
            }
        }
        val span = (resources.configuration.screenWidthDp / 160).coerceIn(4, 7)
        binding.rvAllApps.layoutManager = GridLayoutManager(this, span)
        binding.rvAllApps.adapter = appsAdapter

        binding.btnCloseAllApps.setOnClickListener { closeAllAppsDrawer() }
    }

    private fun populateThemeChipGroup(group: com.google.android.material.chip.ChipGroup) {
        CarHudTheme.entries.forEach { theme ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = getString(theme.labelRes)
                tag = theme
                isCheckable = true
                setEnsureMinTouchTargetSize(false)
            }
            group.addView(chip)
        }
    }

    private fun setupSettingsPanel() {
        populateThemeChipGroup(binding.chipGroupHudTheme)
        populateThemeChipGroup(binding.chipGroupDayTheme)
        populateThemeChipGroup(binding.chipGroupNightTheme)

        EqStyle.entries.forEach { eq ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = getString(eq.labelRes)
                tag = eq
                isCheckable = true
                setEnsureMinTouchTargetSize(false)
            }
            binding.chipGroupEqStyle.addView(chip)
        }

        EqColorMode.entries.forEach { mode ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = getString(mode.labelRes)
                tag = mode
                isCheckable = true
                setEnsureMinTouchTargetSize(false)
            }
            binding.chipGroupEqColor.addView(chip)
        }

        DockStyle.entries.forEach { style ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = getString(style.labelRes)
                tag = style
                isCheckable = true
                setEnsureMinTouchTargetSize(false)
            }
            binding.chipGroupDockStyle.addView(chip)
        }

        // Speed Limit Presets (km/h) + Custom
        val speedPresets = listOf(0, 60, 80, 100, 120, 140)
        speedPresets.forEach { limit ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = if (limit == 0) getString(R.string.speed_limit_off) else limit.toString()
                tag = limit
                isCheckable = true
                setEnsureMinTouchTargetSize(false)
            }
            binding.chipGroupSpeedLimit.addView(chip)
        }
        speedLimitCustomChip = Chip(this).apply {
            id = View.generateViewId()
            text = getString(R.string.speed_limit_custom)
            tag = -1
            isCheckable = true
            setEnsureMinTouchTargetSize(false)
            setOnClickListener {
                if (!suppressSettingsListeners) {
                    showCustomSpeedLimitDialog()
                }
            }
        }
        binding.chipGroupSpeedLimit.addView(speedLimitCustomChip)

        // Night Dimmer presets
        NightDimmerLevel.entries.forEach { level ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = getString(level.labelRes)
                tag = level
                isCheckable = true
                setEnsureMinTouchTargetSize(false)
            }
            binding.chipGroupDimmer.addView(chip)
        }

        // Auto Screensaver delay presets (when idle & no media playing)
        listOf(
            0 to R.string.auto_zen_off,
            15 to R.string.auto_zen_15s,
            30 to R.string.auto_zen_30s,
            60 to R.string.auto_zen_1m,
            120 to R.string.auto_zen_2m,
            300 to R.string.auto_zen_5m
        ).forEach { (sec, resId) ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = getString(resId)
                tag = sec
                isCheckable = true
                setEnsureMinTouchTargetSize(false)
            }
            binding.chipGroupAutoZenDelay.addView(chip)
        }

        // Auto Screensaver activation trigger (Only when no music playing vs Always when idle)
        listOf(
            true to R.string.auto_zen_cond_no_media,
            false to R.string.auto_zen_cond_always
        ).forEach { (onlyNoMedia, resId) ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = getString(resId)
                tag = onlyNoMedia
                isCheckable = true
                setEnsureMinTouchTargetSize(false)
            }
            binding.chipGroupAutoZenCondition.addView(chip)
        }

        // Auto Screensaver target style (Minimal vs Pure)
        listOf(
            LauncherPrefs.AUTO_ZEN_MODE_MINIMAL to R.string.auto_zen_mode_minimal,
            LauncherPrefs.AUTO_ZEN_MODE_PURE to R.string.auto_zen_mode_pure
        ).forEach { (modeKey, resId) ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = getString(resId)
                tag = modeKey
                isCheckable = true
                setEnsureMinTouchTargetSize(false)
            }
            binding.chipGroupAutoZenMode.addView(chip)
        }

        // Language chips (System Auto / TH / EN)
        listOf(
            "" to R.string.lang_auto,
            "th" to R.string.lang_th,
            "en" to R.string.lang_en
        ).forEach { (tagCode, resId) ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = getString(resId)
                tag = tagCode
                isCheckable = true
                setEnsureMinTouchTargetSize(false)
            }
            binding.chipGroupLanguage.addView(chip)
        }

        // Time format chips (24h / 12h)
        listOf(true to R.string.time_24h, false to R.string.time_12h).forEach { (is24h, resId) ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = getString(resId)
                tag = is24h
                isCheckable = true
                setEnsureMinTouchTargetSize(false)
            }
            binding.chipGroupTimeFormat.addView(chip)
        }

        // Temperature unit chips (°C / °F)
        listOf(false to R.string.temp_c, true to R.string.temp_f).forEach { (isF, resId) ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = getString(resId)
                tag = isF
                isCheckable = true
                setEnsureMinTouchTargetSize(false)
            }
            binding.chipGroupTempUnit.addView(chip)
        }

        binding.btnTabAppearance.setOnClickListener { selectSettingsTab(0) }
        binding.btnTabDriving.setOnClickListener { selectSettingsTab(1) }
        binding.btnTabSystem.setOnClickListener { selectSettingsTab(2) }

        // Listeners
        binding.chipGroupHudTheme.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val chip = group.findViewById<Chip>(checkedIds.first())
            val selected = chip?.tag as? CarHudTheme ?: return@setOnCheckedStateChangeListener
            if (prefs.autoDayNightTheme) {
                prefs.autoDayNightTheme = false
                suppressSettingsListeners = true
                binding.switchAutoDayNight.isChecked = false
                binding.layoutDayNightPickers.visibility = View.GONE
                suppressSettingsListeners = false
                Toast.makeText(this, R.string.settings_auto_theme_disabled_toast, Toast.LENGTH_SHORT).show()
            }
            prefs.theme = selected
            applyCurrentTheme()
        }

        binding.switchAutoDayNight.setOnCheckedChangeListener { _, checked ->
            if (suppressSettingsListeners) return@setOnCheckedChangeListener
            prefs.autoDayNightTheme = checked
            binding.layoutDayNightPickers.visibility = if (checked) View.VISIBLE else View.GONE
            applyCurrentTheme()
        }

        binding.chipGroupDayTheme.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val selected = group.findViewById<Chip>(checkedIds.first())?.tag as? CarHudTheme ?: return@setOnCheckedStateChangeListener
            prefs.dayTheme = selected
            applyCurrentTheme()
        }

        binding.chipGroupNightTheme.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val selected = group.findViewById<Chip>(checkedIds.first())?.tag as? CarHudTheme ?: return@setOnCheckedStateChangeListener
            prefs.nightTheme = selected
            applyCurrentTheme()
        }

        binding.chipGroupEqStyle.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val selected = group.findViewById<Chip>(checkedIds.first())?.tag as? EqStyle ?: return@setOnCheckedStateChangeListener
            prefs.eqStyle = selected
            binding.audioSpectrum.setEqStyle(selected)
        }

        binding.chipGroupEqColor.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val selected = group.findViewById<Chip>(checkedIds.first())?.tag as? EqColorMode ?: return@setOnCheckedStateChangeListener
            prefs.eqColorMode = selected
            binding.audioSpectrum.setEqColorMode(selected)
        }

        binding.chipGroupDockStyle.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val selected = group.findViewById<Chip>(checkedIds.first())?.tag as? DockStyle ?: return@setOnCheckedStateChangeListener
            prefs.dockStyle = selected
            applyDockStyle(selected)
        }

        binding.editCockpitTitle.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppressSettingsListeners) return
                prefs.cockpitTitle = s?.toString().orEmpty()
                binding.tvCockpitTitle.text = prefs.resolveCockpitTitle(currentTheme)
            }
        })

        binding.switchMatrixRain.setOnCheckedChangeListener { _, checked ->
            if (suppressSettingsListeners) return@setOnCheckedChangeListener
            prefs.matrixEnabled = checked
            applyCurrentTheme()
        }

        binding.switchAmbientFlow.setOnCheckedChangeListener { _, checked ->
            if (suppressSettingsListeners) return@setOnCheckedChangeListener
            prefs.ambientBorderFlow = checked
            applyCurrentTheme()
        }

        binding.switchStartupSweep.setOnCheckedChangeListener { _, checked ->
            if (suppressSettingsListeners) return@setOnCheckedChangeListener
            prefs.startupSweepEnabled = checked
        }

        binding.sliderRainSpeed.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || suppressSettingsListeners) return@addOnChangeListener
            val speed = value.toInt().coerceIn(4, 20) / 10f
            prefs.rainSpeed = speed
            binding.tvRainSpeedVal.text = String.format(Locale.US, "%.1fx", speed)
            applyCurrentTheme()
        }

        binding.chipGroupSpeedLimit.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val tagVal = group.findViewById<Chip>(checkedIds.first())?.tag as? Int ?: return@setOnCheckedStateChangeListener
            if (tagVal >= 0) {
                prefs.speedLimitKmh = tagVal
                speedLimitCustomChip?.text = getString(R.string.speed_limit_custom)
                evaluateSpeedLimitAlert()
            }
        }

        binding.chipGroupDimmer.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val level = group.findViewById<Chip>(checkedIds.first())?.tag as? NightDimmerLevel
                ?: return@setOnCheckedStateChangeListener
            prefs.nightDimmer = level
            applyNightDimmer()
        }

        binding.chipGroupAutoZenDelay.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val delaySec = group.findViewById<Chip>(checkedIds.first())?.tag as? Int
                ?: return@setOnCheckedStateChangeListener
            prefs.autoZenDelaySeconds = delaySec
            binding.layoutAutoZenOptions.visibility = if (delaySec > 0) View.VISIBLE else View.GONE
            resetAutoZenIdleTimer()
        }

        binding.chipGroupAutoZenCondition.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val onlyNoMedia = group.findViewById<Chip>(checkedIds.first())?.tag as? Boolean
                ?: return@setOnCheckedStateChangeListener
            prefs.autoZenOnlyWhenNoMedia = onlyNoMedia
            binding.switchAutoZenWake.visibility = if (onlyNoMedia) View.VISIBLE else View.GONE
            resetAutoZenIdleTimer()
        }

        binding.chipGroupAutoZenMode.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val modeKey = group.findViewById<Chip>(checkedIds.first())?.tag as? String
                ?: return@setOnCheckedStateChangeListener
            prefs.autoZenTargetMode = modeKey
        }

        binding.switchAutoZenWake.setOnCheckedChangeListener { _, checked ->
            if (suppressSettingsListeners) return@setOnCheckedChangeListener
            prefs.autoZenWakeOnMedia = checked
        }

        binding.switchDock4Split.setOnCheckedChangeListener { _, checked ->
            if (suppressSettingsListeners) return@setOnCheckedChangeListener
            prefs.dockSlot4IsSplit = checked
            refreshDockSlots()
            applyDockStyle(prefs.dockStyle)
        }
        binding.switchZenShowMedia.setOnCheckedChangeListener { _, checked ->
            if (suppressSettingsListeners) return@setOnCheckedChangeListener
            prefs.zenShowMediaLabel = checked
            updateZenMediaLabel()
        }

        binding.chipGroupLanguage.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val langTag = group.findViewById<Chip>(checkedIds.first())?.tag as? String ?: return@setOnCheckedStateChangeListener
            val currentSelection = getSelectedLanguageSetting()
            if (currentSelection != langTag) {
                val locales = if (langTag.isEmpty()) {
                    LocaleListCompat.getEmptyLocaleList()
                } else {
                    LocaleListCompat.forLanguageTags(langTag)
                }
                AppCompatDelegate.setApplicationLocales(locales)
            }
        }

        binding.chipGroupTimeFormat.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val is24h = group.findViewById<Chip>(checkedIds.first())?.tag as? Boolean ?: return@setOnCheckedStateChangeListener
            prefs.timeFormat24h = is24h
            updateClockViews()
        }

        binding.chipGroupTempUnit.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val isF = group.findViewById<Chip>(checkedIds.first())?.tag as? Boolean ?: return@setOnCheckedStateChangeListener
            prefs.tempUnitFahrenheit = isF
            loadCachedWeather()
        }

        binding.btnPickDock0.setOnClickListener {
            binding.overlaySettings.visibility = View.GONE
            openAllAppsDrawer(forDockSlot = 0, returnToSettings = true)
        }
        binding.btnPickDock1.setOnClickListener {
            binding.overlaySettings.visibility = View.GONE
            openAllAppsDrawer(forDockSlot = 1, returnToSettings = true)
        }
        binding.btnPickDock2.setOnClickListener {
            binding.overlaySettings.visibility = View.GONE
            openAllAppsDrawer(forDockSlot = 2, returnToSettings = true)
        }
        binding.btnPickDock3.setOnClickListener {
            binding.overlaySettings.visibility = View.GONE
            openAllAppsDrawer(forDockSlot = 4, returnToSettings = true)
        }
        binding.btnPickDefaultMusic.setOnClickListener {
            binding.overlaySettings.visibility = View.GONE
            openAllAppsDrawer(forDockSlot = 3, returnToSettings = true)
        }
        binding.btnPickSplitLeft.setOnClickListener {
            binding.overlaySettings.visibility = View.GONE
            openAllAppsDrawer(forDockSlot = 10, returnToSettings = true)
        }
        binding.btnPickSplitRight.setOnClickListener {
            binding.overlaySettings.visibility = View.GONE
            openAllAppsDrawer(forDockSlot = 11, returnToSettings = true)
        }
        binding.btnSwapSplit.setOnClickListener {
            val left = prefs.splitLeftPackage
            prefs.splitLeftPackage = prefs.splitRightPackage
            prefs.splitRightPackage = left
            refreshDockSlots()
        }
        binding.btnLaunchSplitNow.setOnClickListener {
            binding.overlaySettings.visibility = View.GONE
            SplitScreenBackend.launchPair(this, prefs.splitLeftPackage, prefs.splitRightPackage)
        }
        if (SplitScreenBackend.SUPPORTS_SPLIT_ACTION) {
            binding.btnGrantSplitAccess.visibility = View.VISIBLE
            binding.btnGrantSplitAccess.setOnClickListener {
                SplitScreenBackend.openAccessibilitySettings(this)
            }
        } else {
            binding.btnGrantSplitAccess.visibility = View.GONE
        }

        binding.btnOpenBatteryOpt.setOnClickListener {
            try {
                startActivity(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            } catch (_: Exception) {
                try {
                    startActivity(
                        Intent(Settings.ACTION_SETTINGS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    )
                } catch (_: Exception) {
                }
            }
        }

        binding.btnOpenMusicAppInfo.setOnClickListener {
            val (pkg, _) = resolveDefaultMusicApp()
            try {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", pkg, null)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            } catch (_: Exception) {
                try {
                    startActivity(
                        Intent(Settings.ACTION_SETTINGS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    )
                } catch (_: Exception) {
                }
            }
        }

        binding.btnCloseSettings.setOnClickListener {
            binding.overlaySettings.visibility = View.GONE
        }
        binding.btnGrantGps.setOnClickListener {
            requestLocationPermission.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }

        if (MediaBackend.SUPPORTS_METADATA) {
            binding.btnGrantMedia.visibility = View.VISIBLE
            binding.btnGrantMedia.setOnClickListener {
                MediaBackend.openAccessSettings(this)
            }
        } else {
            binding.btnGrantMedia.visibility = View.GONE
        }

        binding.btnOpenAndroidSettings.setOnClickListener {
            openAndroidSettings()
        }
        binding.btnChooseDefaultHome.setOnClickListener {
            openDefaultHomeChooser()
        }
        val (_, localVerName) = AppUpdater.getCurrentVersionInfo(this)
        binding.btnCheckUpdate.text = getString(R.string.settings_btn_check_update, localVerName)
        binding.btnCheckUpdate.setOnClickListener {
            startCheckForUpdates()
        }
        binding.btnViewCrashLog.setOnClickListener {
            val log = CarLauncherApp.getLastCrashLog(this) ?: getString(R.string.crash_log_empty)
            AlertDialog.Builder(this)
                .setTitle(R.string.crash_log_title)
                .setMessage(log)
                .setPositiveButton(R.string.btn_close, null)
                .setNegativeButton(R.string.crash_log_clear) { _, _ ->
                    CarLauncherApp.clearCrashLog(this)
                    binding.btnViewCrashLog.visibility = View.GONE
                }
                .show()
        }
    }

    private fun showCustomSpeedLimitDialog() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.speed_limit_dialog_hint)
            if (prefs.speedLimitKmh > 0) {
                setText(prefs.speedLimitKmh.toString())
                setSelection(text.length)
            }
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.speed_limit_dialog_title)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val raw = input.text?.toString()?.trim()?.toIntOrNull()
                if (raw == null || (raw != 0 && (raw < 20 || raw > 220))) {
                    Toast.makeText(this, R.string.speed_limit_invalid, Toast.LENGTH_SHORT).show()
                    syncSpeedLimitChips()
                } else {
                    prefs.speedLimitKmh = raw
                    syncSpeedLimitChips()
                    evaluateSpeedLimitAlert()
                }
            }
            .setNegativeButton(R.string.btn_cancel) { _, _ ->
                syncSpeedLimitChips()
            }
            .setOnCancelListener {
                syncSpeedLimitChips()
            }
            .show()
    }

    private fun setupControls() {
        binding.tvGpsStatus.setOnClickListener {
            if (!hasLocationPermission()) {
                requestLocationPermission.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            }
        }

        binding.boxMaxSpeed.setOnClickListener {
            maxSpeedKmh = 0f
            binding.tvMaxSpeed.text = getString(R.string.max_speed_value, 0)
            Toast.makeText(this, R.string.max_speed_reset_toast, Toast.LENGTH_SHORT).show()
        }

        binding.layoutTripBar.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.trip_reset_title)
                .setMessage(R.string.trip_reset_message)
                .setPositiveButton(R.string.trip_reset_confirm) { _, _ ->
                    tripDistanceMeters = 0.0
                    tripMovingTimeMs = 0L
                    lastTripLocation = null
                    lastTripElapsedMs = 0L
                    prefs.resetTripState()
                    renderTripStats()
                    Toast.makeText(this, R.string.trip_reset_done, Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(R.string.btn_cancel, null)
                .show()
        }

        binding.cardWeather.setOnClickListener {
            val lat = lastLat
            val lon = lastLon
            if (lat != null && lon != null) {
                binding.tvWeatherCondition.text = getString(R.string.weather_loading)
                weatherFetcher.fetch(lat, lon) { snap ->
                    prefs.saveWeatherCache(snap)
                    renderWeather(snap)
                }
            } else {
                Toast.makeText(this, R.string.weather_wait_gps, Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnMediaPermHint.setOnClickListener {
            MediaBackend.openAccessSettings(this)
        }
        binding.btnMediaPrev.setOnClickListener {
            MediaBackend.skipPrevious(this)
            mainHandler.postDelayed({ scheduleAsyncStatusRefresh() }, 250L)
        }
        binding.btnMediaPlayPause.setOnClickListener {
            val state = latestMediaState
            if (MediaBackend.SUPPORTS_METADATA && state?.hasAccess == true && !MediaBackend.hasActiveSession(this)) {
                launchDefaultMusicPlayer()
            } else {
                MediaBackend.togglePlayPause(this)
                mainHandler.postDelayed({ scheduleAsyncStatusRefresh() }, 250L)
            }
        }
        binding.btnMediaNext.setOnClickListener {
            MediaBackend.skipNext(this)
            mainHandler.postDelayed({ scheduleAsyncStatusRefresh() }, 250L)
        }

        binding.seekMediaProgress.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val dur = latestMediaState?.durationMs ?: 0L
                if (dur > 0L) {
                    val previewMs = (progress.toLong() * dur) / 1000L
                    binding.tvMediaPos.text = formatDurationMs(previewMs)
                }
            }

            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {
                isSeekingMedia = true
            }

            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {
                val dur = latestMediaState?.durationMs ?: 0L
                if (dur > 0L && seekBar != null) {
                    val targetMs = (seekBar.progress.toLong() * dur) / 1000L
                    MediaBackend.seekTo(this@MainActivity, targetMs)
                }
                isSeekingMedia = false
                mainHandler.postDelayed({ scheduleAsyncStatusRefresh() }, 250L)
            }
        })

        binding.layoutMediaNowPlaying.setOnClickListener {
            val activePkg = latestMediaState?.sourcePackage?.takeIf { it.isNotBlank() }
            if (activePkg != null) {
                launchPackage(activePkg, latestMediaState?.sourceApp.orEmpty().ifEmpty { getString(R.string.dock_yt_music) })
            } else {
                launchDefaultMusicPlayer()
            }
        }
        binding.btnQuickYtMusic.setOnClickListener {
            val pkg = prefs.getDockPackage(1, "com.google.android.apps.youtube.music")
            launchPackage(pkg, getString(R.string.dock_yt_music))
        }
        binding.btnQuickAltPlayer.setOnClickListener {
            val customPkg = prefs.getDockPackage(3, "")
            if (customPkg.isNotEmpty()) {
                launchPackage(customPkg, getString(R.string.media_music_app_fallback))
            } else {
                openAllAppsDrawer(forDockSlot = 3)
            }
        }
        binding.btnQuickAltPlayer.setOnLongClickListener {
            openAllAppsDrawer(forDockSlot = 3)
            true
        }

        val dockViews = listOf(binding.dockBtn0, binding.dockBtn1, binding.dockBtn2, binding.dockBtn3)
        dockViews.forEachIndexed { idx, view ->
            val def = dockDefaults[idx]
            view.setOnClickListener {
                if (idx == 3 && prefs.dockSlot4IsSplit) {
                    SplitScreenBackend.launchPair(this, prefs.splitLeftPackage, prefs.splitRightPackage)
                } else {
                    val pkg = prefs.getDockPackage(def.slotIndex, def.defaultPackage)
                    launchPackage(pkg, def.fallbackLabel)
                }
            }
            view.setOnLongClickListener {
                if (idx == 3 && prefs.dockSlot4IsSplit) {
                    syncSettingsUi()
                    selectSettingsTab(2)
                    binding.overlaySettings.visibility = View.VISIBLE
                } else {
                    openAllAppsDrawer(forDockSlot = def.slotIndex)
                }
                true
            }
        }

        binding.dockBtnSettings.setOnClickListener {
            syncSettingsUi()
            selectSettingsTab(currentSettingsTab)
            binding.overlaySettings.visibility = View.VISIBLE
        }
        binding.dockBtnAllApps.setOnClickListener {
            openAllAppsDrawer(forDockSlot = null)
        }
        binding.btnDimmerToggle.setOnClickListener {
            val next = when (prefs.nightDimmer) {
                NightDimmerLevel.OFF -> NightDimmerLevel.MEDIUM
                NightDimmerLevel.MEDIUM -> NightDimmerLevel.DEEP
                NightDimmerLevel.DEEP -> NightDimmerLevel.OFF
            }
            prefs.nightDimmer = next
            applyNightDimmer()
            Toast.makeText(
                this,
                getString(R.string.dimmer_toast_fmt, getString(next.labelRes)),
                Toast.LENGTH_SHORT
            ).show()
        }
        binding.btnZenToggle.setOnClickListener {
            val next = when (zenMode) {
                ZenMode.NORMAL -> ZenMode.MINIMAL
                ZenMode.MINIMAL -> ZenMode.PURE
                ZenMode.PURE -> ZenMode.NORMAL
            }
            setZenMode(next)
        }
        binding.zenOverlay.setOnClickListener {
            setZenMode(ZenMode.NORMAL)
        }
    }

    private fun resetAutoZenIdleTimer() {
        lastIdleResetElapsedMs = SystemClock.elapsedRealtime()
    }

    private fun evaluateAutoZenIdle() {
        val delaySec = prefs.autoZenDelaySeconds
        if (delaySec <= 0 || !isResumedState || isFinishing || isDestroyed) return
        if (zenMode != ZenMode.NORMAL) return
        if (prefs.autoZenOnlyWhenNoMedia && isMediaPlaying) {
            resetAutoZenIdleTimer()
            return
        }
        if (binding.overlaySettings.visibility == View.VISIBLE ||
            binding.overlayAllApps.visibility == View.VISIBLE
        ) {
            resetAutoZenIdleTimer()
            return
        }
        val elapsedIdleMs = SystemClock.elapsedRealtime() - lastIdleResetElapsedMs
        if (elapsedIdleMs >= delaySec * 1000L) {
            val target = if (prefs.autoZenTargetMode == LauncherPrefs.AUTO_ZEN_MODE_PURE) {
                ZenMode.PURE
            } else {
                ZenMode.MINIMAL
            }
            setZenMode(target, isAuto = true)
        }
    }

    private fun setZenMode(mode: ZenMode, isAuto: Boolean = false) {
        zenMode = mode
        autoEnteredZen = if (mode == ZenMode.NORMAL) false else isAuto
        if (mode == ZenMode.NORMAL) {
            resetAutoZenIdleTimer()
        }
        val showHud = (mode == ZenMode.NORMAL)
        val iconRes = when (mode) {
            ZenMode.NORMAL -> R.drawable.ic_eye
            ZenMode.MINIMAL -> R.drawable.ic_eye_off
            ZenMode.PURE -> R.drawable.ic_apps
        }
        binding.btnZenToggle.setImageResource(iconRes)

        if (showHud) {
            mainHandler.removeCallbacks(fadeZenHintRunnable)
            binding.tvZenRestoreHint.animate().cancel()
            binding.zenOverlay.animate().cancel()
            binding.zenOverlay.visibility = View.GONE
            binding.layoutDashboardColumns.visibility = View.VISIBLE
            binding.layoutBottomDock.visibility = View.VISIBLE
            binding.layoutDashboardColumns.animate().alpha(1f).setDuration(220L).start()
            binding.layoutBottomDock.animate().alpha(1f).setDuration(220L).start()
        } else {
            binding.layoutDashboardColumns.animate().alpha(0f).setDuration(220L).withEndAction {
                if (zenMode != ZenMode.NORMAL) binding.layoutDashboardColumns.visibility = View.INVISIBLE
            }.start()
            binding.layoutBottomDock.animate().alpha(0f).setDuration(220L).withEndAction {
                if (zenMode != ZenMode.NORMAL) binding.layoutBottomDock.visibility = View.INVISIBLE
            }.start()

            binding.layoutZenStats.visibility = if (mode == ZenMode.MINIMAL) View.VISIBLE else View.GONE
            mainHandler.removeCallbacks(fadeZenHintRunnable)
            binding.tvZenRestoreHint.animate().cancel()
            binding.tvZenRestoreHint.alpha = 1f
            binding.tvZenRestoreHint.visibility = View.VISIBLE
            mainHandler.postDelayed(fadeZenHintRunnable, 3000L)

            if (binding.zenOverlay.visibility != View.VISIBLE) {
                binding.zenOverlay.alpha = 0f
                binding.zenOverlay.visibility = View.VISIBLE
            }
            binding.zenOverlay.animate().alpha(1f).setDuration(220L).start()
        }
    }

    private fun checkChipByTag(group: com.google.android.material.chip.ChipGroup, targetTag: Any) {
        for (i in 0 until group.childCount) {
            val chip = group.getChildAt(i) as? Chip
            if (chip?.tag == targetTag) {
                group.check(chip.id)
                return
            }
        }
    }

    private fun syncSpeedLimitChips() {
        val prev = suppressSettingsListeners
        suppressSettingsListeners = true
        try {
            val limit = prefs.speedLimitKmh
            val presets = setOf(0, 60, 80, 100, 120, 140)
            if (limit in presets) {
                speedLimitCustomChip?.text = getString(R.string.speed_limit_custom)
                checkChipByTag(binding.chipGroupSpeedLimit, limit)
            } else {
                speedLimitCustomChip?.let {
                    it.text = getString(R.string.speed_limit_custom_fmt, limit)
                    binding.chipGroupSpeedLimit.check(it.id)
                }
            }
        } finally {
            suppressSettingsListeners = prev
        }
    }

    private fun syncSettingsUi() {
        suppressSettingsListeners = true
        try {
            checkChipByTag(binding.chipGroupHudTheme, prefs.theme)
            binding.switchAutoDayNight.isChecked = prefs.autoDayNightTheme
            binding.layoutDayNightPickers.visibility = if (prefs.autoDayNightTheme) View.VISIBLE else View.GONE
            checkChipByTag(binding.chipGroupDayTheme, prefs.dayTheme)
            checkChipByTag(binding.chipGroupNightTheme, prefs.nightTheme)

            checkChipByTag(binding.chipGroupEqStyle, prefs.eqStyle)
            checkChipByTag(binding.chipGroupEqColor, prefs.eqColorMode)
            checkChipByTag(binding.chipGroupDockStyle, prefs.dockStyle)

            binding.editCockpitTitle.setText(prefs.cockpitTitle)
            binding.switchMatrixRain.isChecked = prefs.matrixEnabled
            binding.switchAmbientFlow.isChecked = prefs.ambientBorderFlow
            binding.switchStartupSweep.isChecked = prefs.startupSweepEnabled

            val step = (prefs.rainSpeed * 10f).roundToInt().coerceIn(4, 20)
            binding.sliderRainSpeed.value = step.toFloat()
            binding.tvRainSpeedVal.text = String.format(Locale.US, "%.1fx", step / 10f)

            checkChipByTag(binding.chipGroupDimmer, prefs.nightDimmer)
            val autoZenSec = prefs.autoZenDelaySeconds
            checkChipByTag(binding.chipGroupAutoZenDelay, autoZenSec)
            binding.layoutAutoZenOptions.visibility = if (autoZenSec > 0) View.VISIBLE else View.GONE
            val onlyNoMedia = prefs.autoZenOnlyWhenNoMedia
            checkChipByTag(binding.chipGroupAutoZenCondition, onlyNoMedia)
            checkChipByTag(binding.chipGroupAutoZenMode, prefs.autoZenTargetMode)
            binding.switchAutoZenWake.isChecked = prefs.autoZenWakeOnMedia
            binding.switchAutoZenWake.visibility = if (onlyNoMedia) View.VISIBLE else View.GONE
            binding.switchZenShowMedia.isChecked = prefs.zenShowMediaLabel
            binding.switchDock4Split.isChecked = prefs.dockSlot4IsSplit
            checkChipByTag(binding.chipGroupLanguage, getSelectedLanguageSetting())
            checkChipByTag(binding.chipGroupTimeFormat, prefs.timeFormat24h)
            checkChipByTag(binding.chipGroupTempUnit, prefs.tempUnitFahrenheit)

            val appVersion = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageManager.getPackageInfo(packageName, 0).longVersionCode
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(packageName, 0).versionCode.toLong()
            }
            if (CarLauncherApp.getCrashAppVersion(this) != appVersion) {
                CarLauncherApp.clearCrashLog(this)
                CarLauncherApp.setCrashAppVersion(this, appVersion)
            }
            binding.btnViewCrashLog.visibility =
                if (CarLauncherApp.getLastCrashLog(this) != null) View.VISIBLE else View.GONE
        } finally {
            suppressSettingsListeners = false
        }
        syncSpeedLimitChips()
    }

    private fun resolveActiveTheme(): CarHudTheme {
        return if (prefs.autoDayNightTheme) {
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            if (hour in 6 until 18) prefs.dayTheme else prefs.nightTheme
        } else {
            prefs.theme
        }
    }

    private fun checkAutoDayNightTheme() {
        if (!prefs.autoDayNightTheme) return
        val expected = resolveActiveTheme()
        if (expected != currentTheme) {
            applyCurrentTheme()
        }
    }

    private fun applyNightDimmer() {
        val level = prefs.nightDimmer
        binding.dimmerOverlay.alpha = level.overlayAlpha
        val iconColor = when (level) {
            NightDimmerLevel.OFF -> if (currentTheme.isTron) currentTheme.headColor else currentTheme.primaryColor
            NightDimmerLevel.MEDIUM -> Color.parseColor("#FFD740")
            NightDimmerLevel.DEEP -> Color.parseColor("#FF9100")
        }
        binding.btnDimmerToggle.setColorFilter(iconColor)
    }

    private fun applyCurrentTheme() {
        currentTheme = resolveActiveTheme()
        val primary = currentTheme.primaryColor
        val softPrimary = ColorUtils.setAlphaComponent(primary, 90)
        val strokeColorList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(primary, 130))
        val primaryColorList = ColorStateList.valueOf(primary)

        val ambient = prefs.ambientBorderFlow
        binding.tvCockpitTitle.text = prefs.resolveCockpitTitle(currentTheme)
        binding.matrixBg.applySettings(currentTheme, prefs.matrixEnabled, prefs.rainSpeed)
        binding.cardSpeed.setTheme(currentTheme, ambient, 0f)
        binding.cardClock.setTheme(currentTheme, ambient, 45f)
        binding.cardWeather.setTheme(currentTheme, ambient, 90f)
        binding.cardMedia.setTheme(currentTheme, ambient, 135f)
        binding.speedGauge.setTheme(currentTheme)
        binding.compassBar.setTheme(currentTheme)
        binding.audioSpectrum.setTheme(currentTheme)
        binding.audioSpectrum.setEqStyle(prefs.eqStyle)
        binding.audioSpectrum.setEqColorMode(prefs.eqColorMode)

        binding.ivGpsIcon.setColorFilter(primary)
        binding.btnZenToggle.setColorFilter(if (currentTheme.isTron) currentTheme.headColor else primary)
        applyNightDimmer()
        binding.tvZenClock.setTextColor(currentTheme.headColor)
        binding.tvZenSpeed.setTextColor(if (currentTheme.isTron) currentTheme.accentColor else primary)
        binding.tvZenMedia.setTextColor(ColorUtils.setAlphaComponent(currentTheme.headColor, 185))
        if (latestMediaState?.albumArt == null) {
            binding.ivMediaEmblem.setColorFilter(primary)
        }
        binding.viewMediaAccentBar.setBackgroundColor(primary)
        binding.ivSettingsIcon.setColorFilter(Color.rgb(225, 240, 230))
        binding.ivAppsIcon.setColorFilter(primary)
        binding.tvAllAppsLabel.setTextColor(primary)

        binding.tvCompassBadge.setTextColor(primary)
        binding.tvMainClock.setTextColor(primary)
        binding.tvMediaSource.setTextColor(ColorUtils.blendARGB(primary, Color.WHITE, 0.35f))
        binding.tvRainSpeedVal.setTextColor(primary)
        binding.tvSettingsHeader.setTextColor(primary)
        binding.tvAppsDrawerTitle.setTextColor(primary)
        binding.cardSettingsDialog.strokeColor = primary
        binding.cardSettingsDialog.setCardBackgroundColor(
            ColorUtils.blendARGB(Color.rgb(9, 13, 18), primary, 0.08f)
        )
        binding.tilCockpitTitle.boxStrokeColor = primary
        binding.tilCockpitTitle.hintTextColor = primaryColorList

        binding.btnMediaPlayPause.backgroundTintList = primaryColorList
        binding.btnMediaPlayPause.iconTint = ColorStateList.valueOf(Color.rgb(4, 18, 8))
        binding.btnMediaPlayPause.rippleColor = ColorStateList.valueOf(Color.argb(100, 255, 255, 255))
        binding.btnChooseDefaultHome.backgroundTintList = primaryColorList
        binding.btnChooseDefaultHome.setTextColor(Color.rgb(4, 18, 8))
        binding.btnChooseDefaultHome.rippleColor = ColorStateList.valueOf(Color.argb(100, 255, 255, 255))

        val outlinedButtons = listOf(
            binding.btnMediaPrev,
            binding.btnMediaNext,
            binding.btnQuickYtMusic,
            binding.btnQuickAltPlayer,
            binding.btnMediaPermHint,
            binding.btnCloseSettings,
            binding.btnCloseAllApps,
            binding.btnPickDock0,
            binding.btnPickDock1,
            binding.btnPickDock2,
            binding.btnPickDock3,
            binding.btnPickDefaultMusic,
            binding.btnPickSplitLeft,
            binding.btnSwapSplit,
            binding.btnPickSplitRight,
            binding.btnLaunchSplitNow,
            binding.btnGrantSplitAccess,
            binding.btnOpenBatteryOpt,
            binding.btnOpenMusicAppInfo,
            binding.btnGrantGps,
            binding.btnGrantMedia,
            binding.btnOpenAndroidSettings,
            binding.btnCheckUpdate
        )
        outlinedButtons.forEach { btn ->
            styleOutlinedButton(btn, primary, strokeColorList)
        }

        listOf(
            binding.chipGroupHudTheme,
            binding.chipGroupDayTheme,
            binding.chipGroupNightTheme,
            binding.chipGroupEqStyle,
            binding.chipGroupEqColor,
            binding.chipGroupDockStyle,
            binding.chipGroupSpeedLimit,
            binding.chipGroupDimmer,
            binding.chipGroupAutoZenDelay,
            binding.chipGroupAutoZenCondition,
            binding.chipGroupAutoZenMode,
            binding.chipGroupLanguage,
            binding.chipGroupTimeFormat,
            binding.chipGroupTempUnit
        ).forEach { group ->
            styleChipGroup(group, primary)
        }
        styleSettingsTabs(primary)

        // Slider & all Switches tint sync
        binding.sliderRainSpeed.thumbTintList = primaryColorList
        binding.sliderRainSpeed.trackActiveTintList = primaryColorList
        binding.sliderRainSpeed.trackInactiveTintList = ColorStateList.valueOf(softPrimary)
        binding.seekMediaProgress.progressTintList = primaryColorList
        binding.seekMediaProgress.thumbTintList = ColorStateList.valueOf(ColorUtils.blendARGB(primary, Color.WHITE, 0.35f))
        binding.seekMediaProgress.progressBackgroundTintList = ColorStateList.valueOf(Color.argb(72, 255, 255, 255))

        val switches = listOf(
            binding.switchAutoDayNight,
            binding.switchMatrixRain,
            binding.switchAmbientFlow,
            binding.switchStartupSweep,
            binding.switchAutoZenWake,
            binding.switchZenShowMedia,
            binding.switchDock4Split
        )
        switches.forEach { sw -> styleSwitch(sw, primaryColorList, softPrimary) }

        val dockViews = listOf(
            binding.dockBtn0,
            binding.dockBtn1,
            binding.dockBtn2,
            binding.dockBtn3,
            binding.dockBtnSettings,
            binding.dockBtnAllApps
        )
        dockViews.forEachIndexed { idx, view ->
            view.setTheme(currentTheme, ambient, idx * 40f)
        }

        applyDockStyle(prefs.dockStyle)
        if (prefs.dockSlot4IsSplit) {
            binding.dockIcon3.setColorFilter(primary)
        }
        syncHudEffectsTicker()
    }

    private fun applyDockStyle(style: DockStyle) {
        val density = resources.displayMetrics.density
        val isShortScreen = resources.configuration.screenHeightDp < 560
        val isBoxed = (style == DockStyle.BOXED)
        val isIconOnly = (style == DockStyle.FLOATING_ICON)
        val isGlass = (style == DockStyle.GLASS_DOCK)

        val dockHeightPx = when (style) {
            DockStyle.BOXED -> resources.getDimensionPixelSize(R.dimen.hud_dock_height)
            DockStyle.FLOATING_ICON -> ((if (isShortScreen) 52 else 62) * density).toInt()
            DockStyle.FLOATING_LABEL, DockStyle.GLASS_DOCK -> ((if (isShortScreen) 64 else 76) * density).toInt()
        }
        val iconSizePx = when (style) {
            DockStyle.BOXED -> resources.getDimensionPixelSize(R.dimen.hud_dock_icon_size)
            DockStyle.FLOATING_ICON -> ((if (isShortScreen) 44 else 52) * density).toInt()
            DockStyle.FLOATING_LABEL, DockStyle.GLASS_DOCK -> ((if (isShortScreen) 40 else 48) * density).toInt()
        }
        val sysIconSizePx = if (isBoxed) (20 * density).toInt() else iconSizePx
        val gapPx = if (isBoxed) resources.getDimensionPixelSize(R.dimen.hud_dock_gap) else 0

        binding.layoutBottomDock.layoutParams = binding.layoutBottomDock.layoutParams.apply {
            height = dockHeightPx
        }
        binding.layoutBottomDock.setBackgroundResource(if (isGlass) R.drawable.bg_glass_dock else 0)
        if (!isGlass) {
            binding.layoutBottomDock.background = null
        }
        val dockPadH = if (isGlass) (16 * density).toInt() else 0
        val dockPadV = if (isGlass) (4 * density).toInt() else 0
        binding.layoutBottomDock.setPadding(dockPadH, dockPadV, dockPadH, dockPadV)

        // Show 4th app shortcut (6 total icons) in mobile modes; keep clean 5 buttons in boxed mode
        binding.dockBtn3.visibility = if (isBoxed) View.GONE else View.VISIBLE

        val appItems = listOf(
            Triple(binding.dockBtn0, binding.dockIcon0, binding.dockLabel0),
            Triple(binding.dockBtn1, binding.dockIcon1, binding.dockLabel1),
            Triple(binding.dockBtn2, binding.dockIcon2, binding.dockLabel2),
            Triple(binding.dockBtn3, binding.dockIcon3, binding.dockLabel3)
        )
        val sysItems = listOf(
            Triple(binding.dockBtnSettings, binding.ivSettingsIcon, binding.tvSettingsLabel),
            Triple(binding.dockBtnAllApps, binding.ivAppsIcon, binding.tvAllAppsLabel)
        )

        val allItems = appItems + sysItems
        allItems.forEachIndexed { idx, (btn, icon, label) ->
            val isMapsHeroPill = isGlass && idx == 0
            btn.setBorderless(!isBoxed)
            btn.orientation = if (isBoxed || isMapsHeroPill) android.widget.LinearLayout.HORIZONTAL else android.widget.LinearLayout.VERTICAL
            btn.gravity = android.view.Gravity.CENTER

            if (isMapsHeroPill) {
                val pillDrawable = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                    cornerRadius = 18f * density
                    setColor(ColorUtils.blendARGB(currentTheme.primaryColor, Color.WHITE, 0.14f))
                }
                btn.background = pillDrawable
            } else {
                btn.background = null
            }

            val hPad = when {
                isMapsHeroPill -> (12 * density).toInt()
                isBoxed -> (8 * density).toInt()
                else -> (2 * density).toInt()
            }
            btn.setPadding(hPad, 0, hPad, 0)

            val lp = btn.layoutParams as? android.widget.LinearLayout.LayoutParams
            if (lp != null) {
                lp.marginEnd = when {
                    idx >= allItems.lastIndex -> 0
                    isBoxed -> gapPx
                    isMapsHeroPill -> (8 * density).toInt()
                    else -> 0
                }
                lp.weight = if (isBoxed) {
                    when (idx) {
                        1 -> 1.1f
                        4 -> 0.82f
                        5 -> 0.95f
                        else -> 1f
                    }
                } else if (isMapsHeroPill) {
                    1.38f
                } else {
                    1f
                }
                btn.layoutParams = lp
            }

            val isSys = idx >= 4
            val size = when {
                isMapsHeroPill -> ((if (isShortScreen) 28 else 32) * density).toInt()
                isSys -> sysIconSizePx
                else -> iconSizePx
            }
            icon.layoutParams = icon.layoutParams.apply {
                width = size
                height = size
            }
            if (isSys) {
                if (isBoxed) {
                    icon.background = null
                    icon.setPadding(0, 0, 0, 0)
                } else {
                    icon.setBackgroundResource(R.drawable.bg_dock_icon_badge)
                    val pad = (size * 0.24f).toInt()
                    icon.setPadding(pad, pad, pad, pad)
                }
            }

            label.visibility = if (isIconOnly) View.GONE else View.VISIBLE
            val lblLp = label.layoutParams as? android.widget.LinearLayout.LayoutParams
            if (lblLp != null) {
                lblLp.marginStart = if (isBoxed || isMapsHeroPill) (6 * density).toInt() else 0
                lblLp.topMargin = if (isBoxed || isMapsHeroPill) 0 else (3 * density).toInt()
                label.layoutParams = lblLp
            }
            when {
                isMapsHeroPill -> {
                    label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, if (isShortScreen) 13f else 15f)
                    label.setTextColor(Color.rgb(6, 18, 12))
                    label.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                }
                isBoxed -> {
                    label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.hud_text_dock))
                    label.setTextColor(if (idx == 5) currentTheme.primaryColor else Color.rgb(232, 245, 236))
                    label.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                }
                else -> {
                    label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, if (isShortScreen) 10f else 11f)
                    label.setTextColor(if (idx == 5) currentTheme.primaryColor else Color.rgb(238, 248, 242))
                    label.setShadowLayer(4f, 0f, 1.5f, Color.argb(230, 0, 0, 0))
                }
            }
        }
        binding.layoutBottomDock.requestLayout()
    }

    private fun styleSwitch(sw: MaterialSwitch, thumbTint: ColorStateList, softPrimary: Int) {
        sw.thumbTintList = thumbTint
        sw.trackTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(softPrimary, Color.argb(90, 255, 255, 255))
        )
    }

    private fun styleOutlinedButton(btn: MaterialButton, primary: Int, stroke: ColorStateList) {
        btn.strokeColor = stroke
        btn.iconTint = ColorStateList.valueOf(primary)
        btn.setTextColor(Color.rgb(232, 245, 236))
        btn.rippleColor = ColorStateList.valueOf(ColorUtils.setAlphaComponent(primary, 80))
        btn.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
    }

    private fun styleChipGroup(group: com.google.android.material.chip.ChipGroup, primary: Int) {
        val checkedBg = ColorUtils.blendARGB(Color.rgb(12, 18, 24), primary, 0.30f)
        val uncheckedBg = Color.argb(28, 255, 255, 255)
        val bgStates = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(checkedBg, uncheckedBg)
        )
        val strokeStates = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(primary, ColorUtils.setAlphaComponent(primary, 85))
        )
        val textStates = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(Color.WHITE, Color.rgb(212, 228, 220))
        )
        val ripple = ColorStateList.valueOf(ColorUtils.setAlphaComponent(primary, 75))
        for (i in 0 until group.childCount) {
            val chip = group.getChildAt(i) as? Chip ?: continue
            chip.chipBackgroundColor = bgStates
            chip.chipStrokeColor = strokeStates
            chip.setTextColor(textStates)
            chip.rippleColor = ripple
            chip.checkedIconTint = ColorStateList.valueOf(primary)
        }
    }

    private fun selectSettingsTab(tabIndex: Int) {
        currentSettingsTab = tabIndex.coerceIn(0, 2)
        binding.layoutTabAppearance.visibility = if (currentSettingsTab == 0) View.VISIBLE else View.GONE
        binding.layoutTabDriving.visibility = if (currentSettingsTab == 1) View.VISIBLE else View.GONE
        binding.layoutTabSystem.visibility = if (currentSettingsTab == 2) View.VISIBLE else View.GONE
        binding.scrollSettingsBody.scrollTo(0, 0)
        styleSettingsTabs(currentTheme.primaryColor)
    }

    private fun styleSettingsTabs(primary: Int) {
        val tabs = listOf(binding.btnTabAppearance, binding.btnTabDriving, binding.btnTabSystem)
        val primaryList = ColorStateList.valueOf(primary)
        val softStroke = ColorStateList.valueOf(ColorUtils.setAlphaComponent(primary, 100))
        val softRipple = ColorStateList.valueOf(ColorUtils.setAlphaComponent(primary, 75))
        val activeRipple = ColorStateList.valueOf(Color.argb(95, 255, 255, 255))
        tabs.forEachIndexed { idx, btn ->
            val selected = (idx == currentSettingsTab)
            if (selected) {
                btn.backgroundTintList = primaryList
                btn.strokeColor = primaryList
                btn.setTextColor(Color.rgb(4, 18, 8))
                btn.rippleColor = activeRipple
            } else {
                btn.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                btn.strokeColor = softStroke
                btn.setTextColor(Color.rgb(218, 236, 226))
                btn.rippleColor = softRipple
            }
        }
    }

    private fun evaluateSpeedLimitAlert() {
        val limit = prefs.speedLimitKmh
        val over = limit > 0 && currentCleanSpeedKmh > limit
        if (over != isOverSpeed) {
            isOverSpeed = over
            if (!over) {
                binding.cardSpeed.setAlertState(false, 0f)
                binding.speedGauge.setOverSpeedAlert(false, 0f)
            }
            syncHudEffectsTicker()
        }
    }

    private fun renderTripStats() {
        val km = tripDistanceMeters / 1000.0
        val avgKmh = if (tripMovingTimeMs >= 3000L) {
            ((tripDistanceMeters / (tripMovingTimeMs / 1000.0)) * 3.6).roundToInt()
        } else {
            0
        }
        val totalSec = (tripMovingTimeMs / 1000L).toInt().coerceAtLeast(0)
        val hours = totalSec / 3600
        val mins = (totalSec % 3600) / 60
        val secs = totalSec % 60
        val timeText = if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }

        val distStr = String.format(Locale.US, "%.1f", km)
        binding.tvTripDist.text = "$distStr km"
        binding.tvTripAvg.text = "$avgKmh km/h"
        binding.tvTripTime.text = timeText
    }

    private fun startCheckForUpdates() {
        val (localCode, localName) = AppUpdater.getCurrentVersionInfo(this)
        binding.btnCheckUpdate.isEnabled = false
        binding.btnCheckUpdate.text = getString(R.string.update_checking)

        AppUpdater.checkForUpdate(
            context = this,
            onResult = { info ->
                if (isFinishing || isDestroyed) return@checkForUpdate
                binding.btnCheckUpdate.isEnabled = true
                binding.btnCheckUpdate.text = getString(R.string.settings_btn_check_update, localName)
                if (info.hasUpdate) {
                    promptDownloadUpdate(localCode, localName, info)
                } else {
                    Toast.makeText(
                        this,
                        getString(R.string.update_up_to_date, localName),
                        Toast.LENGTH_LONG
                    ).show()
                }
            },
            onError = { err ->
                if (isFinishing || isDestroyed) return@checkForUpdate
                binding.btnCheckUpdate.isEnabled = true
                binding.btnCheckUpdate.text = getString(R.string.settings_btn_check_update, localName)
                Toast.makeText(
                    this,
                    getString(R.string.update_error_fmt, err),
                    Toast.LENGTH_LONG
                ).show()
            }
        )
    }

    private fun promptDownloadUpdate(
        localCode: Long,
        localName: String,
        info: AppUpdater.UpdateInfo
    ) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.update_available_title, info.remoteVersionName))
            .setMessage(
                getString(
                    R.string.update_available_msg,
                    localName,
                    localCode,
                    info.remoteVersionName,
                    info.remoteVersionCode
                )
            )
            .setPositiveButton(R.string.update_btn_download) { _, _ ->
                startDownloadAndInstall(info)
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun startDownloadAndInstall(info: AppUpdater.UpdateInfo) {
        val pad = (resources.displayMetrics.density * 20f).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad / 2)
        }
        val statusText = TextView(this).apply {
            text = getString(R.string.update_downloading_pct, info.remoteVersionName, 0)
            textSize = 14f
        }
        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progress = 0
            setPadding(0, pad / 2, 0, 0)
        }
        container.addView(statusText)
        container.addView(progressBar)

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.update_downloading_title)
            .setView(container)
            .setCancelable(false)
            .create()
        dialog.show()

        AppUpdater.downloadApk(
            context = this,
            downloadUrl = info.downloadUrl,
            onProgress = { pct, kb ->
                if (isFinishing || isDestroyed) return@downloadApk
                if (pct >= 0) {
                    progressBar.isIndeterminate = false
                    progressBar.progress = pct
                    statusText.text = getString(R.string.update_downloading_pct, info.remoteVersionName, pct)
                } else {
                    progressBar.isIndeterminate = true
                    statusText.text = getString(R.string.update_downloading_bytes, kb)
                }
            },
            onComplete = { apkFile ->
                if (isFinishing || isDestroyed) return@downloadApk
                dialog.dismiss()
                installDownloadedApk(apkFile)
            },
            onError = { err ->
                if (isFinishing || isDestroyed) return@downloadApk
                dialog.dismiss()
                Toast.makeText(
                    this,
                    getString(R.string.update_error_fmt, err),
                    Toast.LENGTH_LONG
                ).show()
            }
        )
    }

    private fun installDownloadedApk(apkFile: File) {
        if (!AppUpdater.canRequestPackageInstalls(this)) {
            pendingInstallApkFile = apkFile
            AlertDialog.Builder(this)
                .setTitle(R.string.update_need_install_perm_title)
                .setMessage(R.string.update_need_install_perm_msg)
                .setPositiveButton(R.string.update_open_settings) { _, _ ->
                    AppUpdater.openUnknownAppSourcesSettings(this)
                }
                .setNegativeButton(R.string.btn_cancel) { _, _ ->
                    pendingInstallApkFile = null
                }
                .show()
            return
        }
        AppUpdater.launchApkInstaller(this, apkFile)
    }

    private fun refreshDockSlots() {
        val slots = listOf(
            Triple(binding.dockBtn0, binding.dockIcon0, binding.dockLabel0),
            Triple(binding.dockBtn1, binding.dockIcon1, binding.dockLabel1),
            Triple(binding.dockBtn2, binding.dockIcon2, binding.dockLabel2),
            Triple(binding.dockBtn3, binding.dockIcon3, binding.dockLabel3)
        )
        val pm = packageManager
        val settingsPickLabels = listOf(
            binding.btnPickDock0,
            binding.btnPickDock1,
            binding.btnPickDock2,
            binding.btnPickDock3
        )

        slots.forEachIndexed { idx, (_, iconView, labelView) ->
            val def = dockDefaults[idx]
            val pkg = prefs.getDockPackage(def.slotIndex, def.defaultPackage)
            if (idx == 3 && prefs.dockSlot4IsSplit) {
                iconView.setImageResource(R.drawable.ic_split_screen)
                iconView.setColorFilter(currentTheme.primaryColor)
                iconView.setBackgroundResource(R.drawable.bg_dock_icon_badge)
                val pad = (resources.displayMetrics.density * 11f).toInt()
                iconView.setPadding(pad, pad, pad, pad)
                labelView.text = getString(R.string.dock_split_label)
                try {
                    val appInfo = pm.getApplicationInfo(pkg, 0)
                    val appLabel = pm.getApplicationLabel(appInfo).toString()
                    settingsPickLabels[idx].text = getString(R.string.dock_pick_btn_fmt, idx + 1, appLabel)
                } catch (_: Exception) {
                    settingsPickLabels[idx].text = getString(R.string.dock_pick_btn_fmt, idx + 1, def.fallbackLabel)
                }
            } else {
                iconView.clearColorFilter()
                iconView.background = null
                iconView.setPadding(0, 0, 0, 0)
                try {
                    val appInfo = pm.getApplicationInfo(pkg, 0)
                    val appLabel = pm.getApplicationLabel(appInfo).toString()
                    iconView.setImageDrawable(pm.getApplicationIcon(appInfo))
                    labelView.text = appLabel
                    settingsPickLabels[idx].text = getString(R.string.dock_pick_btn_fmt, idx + 1, appLabel)
                } catch (_: Exception) {
                    iconView.setImageResource(android.R.drawable.sym_def_app_icon)
                    labelView.text = def.fallbackLabel
                    settingsPickLabels[idx].text = getString(R.string.dock_pick_btn_fmt, idx + 1, def.fallbackLabel)
                }
            }
        }

        val (_, defaultMusicLabel) = resolveDefaultMusicApp()
        binding.btnQuickAltPlayer.text = defaultMusicLabel
        binding.btnPickDefaultMusic.text = getString(R.string.settings_default_music_btn_fmt, defaultMusicLabel)

        val splitLeftLabel = resolveAppDisplayName(prefs.splitLeftPackage, getString(R.string.dock_maps))
        val splitRightLabel = resolveAppDisplayName(prefs.splitRightPackage, getString(R.string.dock_yt_music))
        binding.btnPickSplitLeft.text = getString(R.string.split_pick_left_fmt, splitLeftLabel)
        binding.btnPickSplitRight.text = getString(R.string.split_pick_right_fmt, splitRightLabel)
    }

    private fun resolveAppDisplayName(pkg: String, fallback: String): String {
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            fallback
        }
    }

    private fun resolveDefaultMusicApp(): Pair<String, String> {
        val pkg = prefs.getDockPackage(3, "com.google.android.apps.youtube.music")
            .ifBlank { "com.google.android.apps.youtube.music" }
        val label = try {
            val appInfo = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(appInfo).toString()
        } catch (_: Exception) {
            if (pkg == "com.google.android.apps.youtube.music") {
                getString(R.string.dock_yt_music)
            } else {
                getString(R.string.media_music_app_fallback)
            }
        }
        return pkg to label
    }

    private fun launchDefaultMusicPlayer() {
        val (pkg, label) = resolveDefaultMusicApp()
        Toast.makeText(this, getString(R.string.media_opening_player_fmt, label), Toast.LENGTH_SHORT).show()
        launchPackage(pkg, label)
    }

    private fun formatDurationMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d", mins, secs)
    }

    private fun updateMediaProgressTick() {
        val state = latestMediaState ?: return
        if (state.durationMs <= 0L || !state.hasSession || isSeekingMedia) return
        val elapsed = if (state.isPlaying && state.positionUpdatedAtElapsedMs > 0L) {
            ((SystemClock.elapsedRealtime() - state.positionUpdatedAtElapsedMs).coerceAtLeast(0L) * state.playbackSpeed).toLong()
        } else {
            0L
        }
        val currentPos = (state.positionMs + elapsed).coerceIn(0L, state.durationMs)
        val progress = ((currentPos * 1000L) / state.durationMs).toInt().coerceIn(0, 1000)
        binding.seekMediaProgress.progress = progress
        binding.tvMediaPos.text = formatDurationMs(currentPos)
        binding.tvMediaDur.text = formatDurationMs(state.durationMs)
    }

    private fun openAllAppsDrawer(forDockSlot: Int?, returnToSettings: Boolean = false) {
        editingDockSlot = forDockSlot
        returnToSettingsAfterPick = returnToSettings
        binding.tvAppsDrawerTitle.text = when (forDockSlot) {
            0, 1, 2 -> getString(R.string.apps_title_dock, forDockSlot + 1)
            4 -> getString(R.string.apps_title_dock, 4)
            3 -> getString(R.string.apps_title_alt_player)
            10 -> getString(R.string.apps_title_split_left)
            11 -> getString(R.string.apps_title_split_right)
            else -> getString(R.string.apps_title_all)
        }
        appsAdapter.submitList(loadInstalledLaunchableApps())
        binding.overlayAllApps.visibility = View.VISIBLE
    }

    private fun closeAllAppsDrawer() {
        val shouldReturn = returnToSettingsAfterPick
        editingDockSlot = null
        returnToSettingsAfterPick = false
        binding.overlayAllApps.visibility = View.GONE
        if (shouldReturn) {
            syncSettingsUi()
            selectSettingsTab(currentSettingsTab)
            binding.overlaySettings.visibility = View.VISIBLE
        }
    }

    private fun loadInstalledLaunchableApps(): List<AppEntry> {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolved = pm.queryIntentActivities(intent, 0)
        return resolved
            .filter { it.activityInfo.packageName != packageName }
            .map {
                AppEntry(
                    label = it.loadLabel(pm).toString(),
                    packageName = it.activityInfo.packageName,
                    icon = it.loadIcon(pm)
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase(Locale.getDefault()) }
    }

    private fun launchPackage(pkg: String, label: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(pkg)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launchIntent)
        } else {
            Toast.makeText(
                this,
                getString(R.string.app_not_found_hint, label),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun openAndroidSettings() {
        try {
            startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            Toast.makeText(this, R.string.settings_cannot_open_android, Toast.LENGTH_SHORT).show()
        }
    }

    private fun openDefaultHomeChooser() {
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            val selector = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(Intent.createChooser(selector, getString(R.string.settings_choose_home_title)))
        }
    }

    private fun getSelectedLanguageSetting(): String {
        val appLocales = AppCompatDelegate.getApplicationLocales()
        if (appLocales.isEmpty) return ""
        return if (appLocales[0]?.language == "th") "th" else "en"
    }

    private fun getActiveLanguageCode(): String {
        val appLocales = AppCompatDelegate.getApplicationLocales()
        val lang = if (!appLocales.isEmpty) {
            appLocales[0]?.language
        } else {
            val configLocale = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                resources.configuration.locales[0]
            } else {
                @Suppress("DEPRECATION")
                resources.configuration.locale
            }
            configLocale?.language
        }
        return if (lang == "th") "th" else "en"
    }

    private fun updateClockViews() {
        val now = Calendar.getInstance()
        val is24h = prefs.timeFormat24h
        val hmPattern = if (is24h) "HH:mm" else "h:mm"
        val secPattern = if (is24h) ":ss" else ":ss a"

        binding.tvMainClock.text = SimpleDateFormat(hmPattern, Locale.US).format(now.time)
        binding.tvMainSeconds.text = SimpleDateFormat(secPattern, Locale.US).format(now.time)
        binding.tvZenClock.text = binding.tvMainClock.text

        if (getActiveLanguageCode() == "th") {
            val thaiDays = arrayOf("อาทิตย์", "จันทร์", "อังคาร", "พุธ", "พฤหัสบดี", "ศุกร์", "เสาร์")
            val thaiMonths = arrayOf(
                "มกราคม", "กุมภาพันธ์", "มีนาคม", "เมษายน", "พฤษภาคม", "มิถุนายน",
                "กรกฎาคม", "สิงหาคม", "กันยายน", "ตุลาคม", "พฤศจิกายน", "ธันวาคม"
            )
            val dayName = thaiDays[now.get(Calendar.DAY_OF_WEEK) - 1]
            val dayNum = now.get(Calendar.DAY_OF_MONTH)
            val monthName = thaiMonths[now.get(Calendar.MONTH)]
            val buddhistYear = now.get(Calendar.YEAR) + 543
            binding.tvMainDate.text = "$dayName $dayNum $monthName $buddhistYear"
        } else {
            val enFmt = SimpleDateFormat("EEEE, MMM d, yyyy", Locale.ENGLISH)
            binding.tvMainDate.text = enFmt.format(now.time)
        }
    }

    private fun scheduleAsyncStatusRefresh() {
        if (bgExecutor.isShutdown || isFinishing || isDestroyed) return
        try {
            bgExecutor.execute {
                try {
                    val mediaState = MediaBackend.readState(this)
                    val netStatus = readNetworkStatus()
                    val btOn = readBluetoothOn()
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        renderMediaState(mediaState)
                        renderConnectivity(netStatus, btOn)
                    }
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun readNetworkStatus(): Pair<Boolean, String> {
        return try {
            val cm = connectivityManager ?: return false to getString(R.string.net_offline)
            val network = cm.activeNetwork ?: return false to getString(R.string.net_offline)
            val caps = cm.getNetworkCapabilities(network) ?: return false to getString(R.string.net_offline)
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> true to getString(R.string.net_wifi)
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> false to getString(R.string.net_cellular)
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> true to getString(R.string.net_lan)
                else -> true to getString(R.string.net_online)
            }
        } catch (_: Exception) {
            false to getString(R.string.net_offline)
        }
    }

    private fun readBluetoothOn(): Boolean {
        return try {
            Settings.Global.getInt(contentResolver, Settings.Global.BLUETOOTH_ON, 0) == 1
        } catch (_: Exception) {
            false
        }
    }

    private fun renderConnectivity(netStatus: Pair<Boolean, String>, btOn: Boolean) {
        val (_, label) = netStatus
        val primary = currentTheme.primaryColor
        val muted = Color.rgb(142, 169, 152)
        val offlineLabel = getString(R.string.net_offline)
        val cellularLabel = getString(R.string.net_cellular)

        binding.ivNetIcon.setImageResource(
            if (label == cellularLabel) R.drawable.ic_cellular else R.drawable.ic_wifi
        )
        binding.tvNetStatus.text = label
        val netColor = if (label == offlineLabel) muted else primary
        binding.ivNetIcon.setColorFilter(netColor)
        binding.tvNetStatus.setTextColor(if (label == offlineLabel) muted else Color.rgb(236, 249, 240))

        binding.tvBtStatus.text = getString(if (btOn) R.string.bt_on else R.string.bt_off)
        binding.ivBtIcon.setColorFilter(if (btOn) primary else muted)
        binding.tvBtStatus.setTextColor(if (btOn) Color.rgb(236, 249, 240) else muted)
    }

    private fun renderMediaState(state: NowPlayingState) {
        val wasPlaying = isMediaPlaying
        isMediaPlaying = state.isPlaying
        latestMediaState = state
        if (prefs.autoZenOnlyWhenNoMedia) {
            if (state.isPlaying) {
                resetAutoZenIdleTimer()
                if (autoEnteredZen && prefs.autoZenWakeOnMedia && zenMode != ZenMode.NORMAL) {
                    setZenMode(ZenMode.NORMAL, isAuto = true)
                }
            } else if (wasPlaying) {
                resetAutoZenIdleTimer()
            }
        }
        updateZenMediaLabel()

        binding.audioSpectrum.setPlaying(state.isPlaying)
        binding.tvMediaSource.text = state.sourceApp
            .ifEmpty { getString(R.string.media_source_idle) }
            .uppercase(Locale.US)
        if (state.supportsMetadata && state.hasAccess && !state.hasSession && !state.isPlaying) {
            val (_, defaultLabel) = resolveDefaultMusicApp()
            binding.tvMediaTitle.text = getString(R.string.media_no_session_title)
            binding.tvMediaArtist.text = getString(R.string.media_no_session_hint_fmt, defaultLabel)
        } else {
            binding.tvMediaTitle.text = state.title
            binding.tvMediaArtist.text = state.artist
        }
        binding.btnMediaPlayPause.setIconResource(
            if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        )

        if (state.durationMs > 0L && state.hasSession) {
            binding.layoutMediaProgress.visibility = View.VISIBLE
            updateMediaProgressTick()
        } else {
            binding.layoutMediaProgress.visibility = View.GONE
        }

        val art = state.albumArt
        val density = resources.displayMetrics.density
        val isShortScreen = resources.configuration.screenHeightDp < 560
        if (art != null && !art.isRecycled && state.supportsMetadata && state.hasAccess) {
            val sizePx = ((if (isShortScreen) 60 else 76) * density).toInt()
            binding.ivMediaEmblem.layoutParams = binding.ivMediaEmblem.layoutParams.apply {
                width = sizePx
                height = sizePx
            }
            binding.ivMediaEmblem.clearColorFilter()
            binding.ivMediaEmblem.setPadding(0, 0, 0, 0)
            binding.ivMediaEmblem.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            binding.ivMediaEmblem.background = null
            binding.ivMediaEmblem.outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, 12f * density)
                }
            }
            binding.ivMediaEmblem.clipToOutline = true
            binding.ivMediaEmblem.setImageBitmap(art)
        } else {
            val sizePx = ((if (isShortScreen) 36 else 44) * density).toInt()
            val padPx = (9 * density).toInt()
            binding.ivMediaEmblem.layoutParams = binding.ivMediaEmblem.layoutParams.apply {
                width = sizePx
                height = sizePx
            }
            binding.ivMediaEmblem.clipToOutline = false
            binding.ivMediaEmblem.setPadding(padPx, padPx, padPx, padPx)
            binding.ivMediaEmblem.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            binding.ivMediaEmblem.setBackgroundColor(Color.parseColor("#18FFFFFF"))
            binding.ivMediaEmblem.setImageResource(R.drawable.ic_music_note)
            binding.ivMediaEmblem.setColorFilter(currentTheme.primaryColor)
        }

        binding.btnMediaPermHint.visibility =
            if (state.supportsMetadata && !state.hasAccess) View.VISIBLE else View.GONE
    }

    private fun updateZenMediaLabel() {
        val state = latestMediaState
        if (!prefs.zenShowMediaLabel || state == null || !state.isPlaying) {
            binding.tvZenMedia.visibility = View.GONE
            return
        }
        val playingFallback = getString(R.string.media_playing_title)
        val label = if (state.supportsMetadata && state.hasAccess && state.title.isNotBlank() && state.title != playingFallback) {
            val cleanArtist = state.artist.trim()
            if (cleanArtist.isNotEmpty() && !cleanArtist.startsWith("กด") && !cleanArtist.startsWith("Use ")) {
                "♪ ${state.title.trim()} — $cleanArtist"
            } else {
                "♪ ${state.title.trim()}"
            }
        } else {
            "♪ ${getString(R.string.zen_media_playing_short)}"
        }
        binding.tvZenMedia.text = label
        binding.tvZenMedia.visibility = View.VISIBLE
    }

    private fun loadCachedWeather() {
        prefs.loadWeatherCache()?.let { renderWeather(it) }
    }

    private fun renderWeather(snap: LauncherPrefs.WeatherSnapshot) {
        val compactPlace = snap.placeName
            .ifEmpty { getString(R.string.weather_place_fallback) }
            .replace("อำเภอ", "อ.")
            .replace("จังหวัด", "จ.")
            .replace("Amphoe ", "", ignoreCase = true)
            .replace("Changwat ", "", ignoreCase = true)
            .replace("Tambon ", "T.", ignoreCase = true)
            .replace("  ", " ")
            .trim()
        binding.tvWeatherEmoji.text = snap.iconEmoji
        binding.tvWeatherPlace.text = compactPlace

        val condText = if (snap.wmoCode >= 0) {
            WeatherFetcher.mapWmoToText(this, snap.wmoCode)
        } else {
            snap.conditionText.ifEmpty { getString(R.string.wmo_normal) }
        }
        binding.tvWeatherCondition.text = condText

        val useF = prefs.tempUnitFahrenheit
        val tempDisplay = if (useF) ((snap.tempC * 9f / 5f) + 32f).roundToInt() else snap.tempC
        val feelsDisplay = if (useF) ((snap.feelsLikeC * 9f / 5f) + 32f).roundToInt() else snap.feelsLikeC
        val unitLabel = if (useF) "°F" else "°C"

        binding.tvWeatherDetails.text = getString(
            R.string.weather_details_fmt,
            snap.humidity,
            snap.windKmh,
            feelsDisplay
        )
        binding.tvWeatherTemp.text = "$tempDisplay$unitLabel"

        val hasRain = snap.rainChancePct >= 0
        val hasPm = snap.pm25 >= 0
        if (hasRain || hasPm) {
            binding.layoutWeatherExtra.visibility = View.VISIBLE
            if (hasRain) {
                binding.tvWeatherRain.visibility = View.VISIBLE
                binding.tvWeatherRain.text = "💧 ${getString(R.string.weather_rain_prob_fmt, snap.rainChancePct)}"
            } else {
                binding.tvWeatherRain.visibility = View.GONE
            }
            if (hasPm) {
                binding.tvWeatherPm25.visibility = View.VISIBLE
                binding.tvWeatherPm25.text = getString(R.string.weather_pm25_fmt, snap.pm25)
                val pmColor = when {
                    snap.pm25 <= 25 -> Color.parseColor("#69F0AE")
                    snap.pm25 <= 50 -> Color.parseColor("#FFD740")
                    snap.pm25 <= 100 -> Color.parseColor("#FFAB40")
                    else -> Color.parseColor("#FF5252")
                }
                binding.tvWeatherPm25.setTextColor(pmColor)
            } else {
                binding.tvWeatherPm25.visibility = View.GONE
            }
        } else {
            binding.layoutWeatherExtra.visibility = View.GONE
        }
    }

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdatesAsync() {
        val handler = gpsHandler ?: return
        handler.post {
            if (!isResumedState || isFinishing || isDestroyed) return@post
            if (locationStarted) return@post
            val lm = locationManager ?: return@post
            if (!hasLocationPermission()) return@post
            try {
                if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 600L, 0f, this, handler.looper)
                    val lastGps = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    if (lastGps != null) {
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) onLocationChanged(lastGps)
                        }
                    }
                }
                if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 10f, this, handler.looper)
                    if (lastLat == null) {
                        val lastNet = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                        if (lastNet != null) {
                            runOnUiThread {
                                if (!isFinishing && !isDestroyed) onLocationChanged(lastNet)
                            }
                        }
                    }
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && gnssCallback == null) {
                    val cb = object : GnssStatus.Callback() {
                        override fun onSatelliteStatusChanged(status: GnssStatus) {
                            try {
                                var used = 0
                                for (i in 0 until status.satelliteCount) {
                                    if (status.usedInFix(i)) used++
                                }
                                runOnUiThread {
                                    if (isFinishing || isDestroyed) return@runOnUiThread
                                    binding.tvGpsStatus.text = if (used > 0) {
                                        getString(R.string.gps_locked, used)
                                    } else {
                                        getString(R.string.gps_searching)
                                    }
                                }
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    gnssCallback = cb
                    lm.registerGnssStatusCallback(cb, handler)
                }
                locationStarted = true
            } catch (_: Throwable) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        binding.tvGpsStatus.text = getString(R.string.gps_searching)
                    }
                }
            }
        }
    }

    private fun stopLocationUpdatesAsync() {
        val handler = gpsHandler ?: return
        handler.removeCallbacksAndMessages(null)
        handler.post {
            stopLocationUpdatesOnGpsThread()
        }
    }

    private fun stopLocationUpdatesOnGpsThread() {
        locationStarted = false
        val lm = locationManager ?: return
        try {
            lm.removeUpdates(this)
        } catch (_: Throwable) {
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                gnssCallback?.let { lm.unregisterGnssStatusCallback(it) }
                gnssCallback = null
            }
        } catch (_: Throwable) {
        }
    }

    override fun onLocationChanged(location: Location) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread {
                if (!isFinishing && !isDestroyed) onLocationChanged(location)
            }
            return
        }

        lastLat = location.latitude
        lastLon = location.longitude

        // Process speed, max speed, speed-limit alert, and trip strictly from reliable GPS fixes
        val filteredSpeed = filterGpsSpeedKmh(location)
        if (filteredSpeed != null) {
            currentCleanSpeedKmh = filteredSpeed
            binding.speedGauge.setSpeedKmh(filteredSpeed)
            binding.tvZenSpeed.text = filteredSpeed.roundToInt().toString()
            evaluateSpeedLimitAlert()

            if (filteredSpeed > maxSpeedKmh) {
                maxSpeedKmh = filteredSpeed
                binding.tvMaxSpeed.text = getString(R.string.max_speed_value, maxSpeedKmh.roundToInt())
            }

            updateTripFromLocation(location, filteredSpeed)
        }

        if (location.hasAltitude()) {
            binding.tvAltitude.text = getString(R.string.altitude_value, location.altitude.roundToInt())
        }

        if (location.hasBearing() && currentCleanSpeedKmh >= 3.0f) {
            lastGpsBearingUpdateMs = System.currentTimeMillis()
            updateCompass(location.bearing)
        }

        val now = System.currentTimeMillis()
        if (now - lastWeatherFetchMs > 15 * 60 * 1000L) {
            lastWeatherFetchMs = now
            weatherFetcher.fetch(location.latitude, location.longitude) { snap ->
                prefs.saveWeatherCache(snap)
                renderWeather(snap)
            }
        }
    }

    /**
     * Filters GPS speed to prevent parked drift (2–4 km/h false spikes) and wild single-tick jumps:
     * - Ignores NETWORK_PROVIDER and poor-accuracy fixes (> 25m)
     * - Requires >= 3.0 km/h (2 fixes) or >= 5.0 km/h to unlock from 0, but tracks down to 1.5 km/h when slowing
     * - Rejects unconfirmed >35 km/h instantaneous GPS glitches and applies light EMA smoothing
     */
    private fun filterGpsSpeedKmh(location: Location): Float? {
        val provider = location.provider ?: ""
        if (provider.equals(LocationManager.NETWORK_PROVIDER, ignoreCase = true)) return null
        if (location.hasAccuracy() && location.accuracy > 25f) return null

        val rawKmh = if (location.hasSpeed()) (location.speed * 3.6f) else 0f
        val nowElapsed = SystemClock.elapsedRealtime()

        if (!isVehicleMoving) {
            if (rawKmh < 3.0f) {
                movingConfirmCount = 0
                lastFilteredSpeedKmh = 0f
                lastSpeedFixElapsedMs = nowElapsed
                return 0f
            }
            movingConfirmCount++
            if (rawKmh < 5.0f && movingConfirmCount < 2) {
                lastSpeedFixElapsedMs = nowElapsed
                return 0f
            }
            isVehicleMoving = true
            pendingSpikeKmh = null
            lastFilteredSpeedKmh = rawKmh
            lastSpeedFixElapsedMs = nowElapsed
            return rawKmh
        }

        if (rawKmh < 1.5f) {
            isVehicleMoving = false
            movingConfirmCount = 0
            pendingSpikeKmh = null
            lastFilteredSpeedKmh = 0f
            lastSpeedFixElapsedMs = nowElapsed
            return 0f
        }

        val dtMs = nowElapsed - lastSpeedFixElapsedMs
        if (lastFilteredSpeedKmh >= 5f && dtMs in 1L..1600L && abs(rawKmh - lastFilteredSpeedKmh) > 35f) {
            val prevSpike = pendingSpikeKmh
            if (prevSpike == null || abs(rawKmh - prevSpike) > 15f) {
                pendingSpikeKmh = rawKmh
                return lastFilteredSpeedKmh
            }
        }
        pendingSpikeKmh = null

        val smoothed = lastFilteredSpeedKmh * 0.22f + rawKmh * 0.78f
        lastFilteredSpeedKmh = smoothed
        lastSpeedFixElapsedMs = nowElapsed
        return smoothed
    }

    private fun updateTripFromLocation(location: Location, cleanSpeedKmh: Float) {
        val isAccurate = !location.hasAccuracy() || location.accuracy <= 35f
        val isGpsMoving = cleanSpeedKmh >= 3.0f && isAccurate &&
            (location.provider == LocationManager.GPS_PROVIDER || location.hasSpeed())

        if (!isGpsMoving) {
            // Break segment cleanly so static drift doesn't add phantom trip distance
            lastTripLocation = null
            lastTripElapsedMs = 0L
            return
        }

        val nowElapsed = SystemClock.elapsedRealtime()
        val prevLoc = lastTripLocation
        val prevElapsed = lastTripElapsedMs
        if (prevLoc != null && prevElapsed > 0L) {
            val dtMs = nowElapsed - prevElapsed
            if (dtMs in 200L..15_000L) {
                val distMeters = prevLoc.distanceTo(location)
                val impliedKmh = (distMeters / (dtMs / 1000f)) * 3.6f
                if (distMeters in 0.5f..500f && impliedKmh <= 260f) {
                    tripDistanceMeters += distMeters
                    tripMovingTimeMs += dtMs
                    renderTripStats()

                    if (nowElapsed - lastTripSaveElapsedMs >= 10_000L) {
                        lastTripSaveElapsedMs = nowElapsed
                        prefs.saveTripState(tripDistanceMeters, tripMovingTimeMs)
                    }
                }
            }
        }

        lastTripLocation = location
        lastTripElapsedMs = nowElapsed
    }

    @Deprecated("Required on older Android APIs")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    override fun onProviderEnabled(provider: String) = Unit

    override fun onProviderDisabled(provider: String) = Unit

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_ROTATION_VECTOR) return
        if (event.values == null || event.values.size < 3) return
        if (System.currentTimeMillis() - lastGpsBearingUpdateMs < 5000L) return

        try {
            val rotMatrix = FloatArray(9)
            val orientation = FloatArray(3)
            SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
            SensorManager.getOrientation(rotMatrix, orientation)
            var deg = Math.toDegrees(orientation[0].toDouble()).toFloat()
            if (deg < 0f) deg += 360f
            updateCompass(deg)
        } catch (_: Throwable) {
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun restoreLastCompass() {
        val saved = prefs.lastBearingDeg
        if (saved >= 0f) {
            updateCompass(saved, persist = false)
        }
    }

    private fun updateCompass(degreesRaw: Float, persist: Boolean = true) {
        val deg = ((degreesRaw % 360f) + 360f) % 360f
        if (persist) {
            prefs.lastBearingDeg = deg
        }
        binding.compassBar.setHeading(deg)

        val idx = (((deg + 22.5f) % 360f) / 45f).toInt().coerceIn(0, 7)
        val shortDirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val dirResIds = intArrayOf(
            R.string.dir_n,
            R.string.dir_ne,
            R.string.dir_e,
            R.string.dir_se,
            R.string.dir_s,
            R.string.dir_sw,
            R.string.dir_w,
            R.string.dir_nw
        )
        binding.tvCompassBadge.text = String.format(Locale.US, "%s %03d°", shortDirs[idx], deg.roundToInt())
        binding.tvCompassThai.text = getString(dirResIds[idx])
    }

    private data class DockDefault(
        val slotIndex: Int,
        val defaultPackage: String,
        val fallbackLabel: String
    )
}
