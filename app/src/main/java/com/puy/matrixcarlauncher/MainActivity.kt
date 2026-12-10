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
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.puy.matrixcarlauncher.databinding.ActivityMainBinding
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.roundToInt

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
    private var editingDockSlot: Int? = null
    private var suppressSettingsListeners = false
    private var isResumedState = false
    private var screenReceiverRegistered = false
    private var locationStarted = false

    private val dockDefaults = listOf(
        DockDefault(0, "com.google.android.apps.maps", "Maps"),
        DockDefault(1, "com.google.android.apps.youtube.music", "YouTube Music"),
        DockDefault(2, "com.google.android.youtube", "YouTube")
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    private val clockRunnable = object : Runnable {
        override fun run() {
            updateClockViews()
            scheduleAsyncStatusRefresh()
            mainHandler.postDelayed(this, 1000L)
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

        gpsThread = HandlerThread("CarGpsThread").apply { start() }
        gpsHandler = Handler(gpsThread!!.looper)

        setupAppsDrawer()
        setupSettingsPanel()
        setupControls()
        applyCurrentTheme()
        refreshDockSlots()
        loadCachedWeather()
        restoreLastCompass()
        registerScreenReceiver()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    binding.overlaySettings.visibility == View.VISIBLE ->
                        binding.overlaySettings.visibility = View.GONE
                    binding.overlayAllApps.visibility == View.VISIBLE ->
                        closeAllAppsDrawer()
                    else -> Unit
                }
            }
        })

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

    override fun onResume() {
        super.onResume()
        isResumedState = true
        hideSystemBarsForCarHud()
        // Delay GPS/sensor re-bind slightly on ACC ON so car head unit drivers settle cleanly without ANR.
        resumeActiveWork(delayHardwareMs = 1100L)
    }

    override fun onPause() {
        isResumedState = false
        pauseActiveWork()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            // Pause animations immediately when reverse camera or system overlay takes focus
            stopVisualAnimations()
        } else if (isResumedState) {
            hideSystemBarsForCarHud()
            startVisualAnimations()
        }
    }

    override fun onDestroy() {
        unregisterScreenReceiver()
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
        binding.cardSpeed.startAmbient()
        binding.cardClock.startAmbient()
        binding.cardWeather.startAmbient()
        binding.cardMedia.startAmbient()
        binding.dockBtn0.startAmbient()
        binding.dockBtn1.startAmbient()
        binding.dockBtn2.startAmbient()
        binding.dockBtnSettings.startAmbient()
        binding.dockBtnAllApps.startAmbient()
    }

    private fun stopVisualAnimations() {
        binding.matrixBg.stop()
        binding.audioSpectrum.stop()
        binding.cardSpeed.stopAmbient()
        binding.cardClock.stopAmbient()
        binding.cardWeather.stopAmbient()
        binding.cardMedia.stopAmbient()
        binding.dockBtn0.stopAmbient()
        binding.dockBtn1.stopAmbient()
        binding.dockBtn2.stopAmbient()
        binding.dockBtnSettings.stopAmbient()
        binding.dockBtnAllApps.stopAmbient()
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
                prefs.setDockPackage(slot, app.packageName)
                refreshDockSlots()
                closeAllAppsDrawer()
                Toast.makeText(this, "ตั้งปุ่มลัดเป็น ${app.label} แล้ว", Toast.LENGTH_SHORT).show()
            } else {
                closeAllAppsDrawer()
                launchPackage(app.packageName, app.label)
            }
        }
        binding.rvAllApps.layoutManager = GridLayoutManager(this, 5)
        binding.rvAllApps.adapter = appsAdapter

        binding.btnCloseAllApps.setOnClickListener { closeAllAppsDrawer() }
    }

    private fun setupSettingsPanel() {
        CarHudTheme.entries.forEach { theme ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = theme.label
                tag = theme
                isCheckable = true
                setEnsureMinTouchTargetSize(false)
            }
            binding.chipGroupHudTheme.addView(chip)
        }

        EqStyle.entries.forEach { eq ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = eq.label
                tag = eq
                isCheckable = true
                setEnsureMinTouchTargetSize(false)
            }
            binding.chipGroupEqStyle.addView(chip)
        }

        EqColorMode.entries.forEach { mode ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = mode.label
                tag = mode
                isCheckable = true
                setEnsureMinTouchTargetSize(false)
            }
            binding.chipGroupEqColor.addView(chip)
        }

        binding.chipGroupHudTheme.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val chip = group.findViewById<Chip>(checkedIds.first())
            val selected = chip?.tag as? CarHudTheme ?: return@setOnCheckedStateChangeListener
            prefs.theme = selected
            applyCurrentTheme()
        }

        binding.chipGroupEqStyle.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val chip = group.findViewById<Chip>(checkedIds.first())
            val selected = chip?.tag as? EqStyle ?: return@setOnCheckedStateChangeListener
            prefs.eqStyle = selected
            binding.audioSpectrum.setEqStyle(selected)
        }

        binding.chipGroupEqColor.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val chip = group.findViewById<Chip>(checkedIds.first())
            val selected = chip?.tag as? EqColorMode ?: return@setOnCheckedStateChangeListener
            prefs.eqColorMode = selected
            binding.audioSpectrum.setEqColorMode(selected)
        }

        binding.editCockpitTitle.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppressSettingsListeners) return
                prefs.cockpitTitle = s?.toString().orEmpty()
                binding.tvCockpitTitle.text = prefs.cockpitTitle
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

        binding.sliderRainSpeed.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || suppressSettingsListeners) return@addOnChangeListener
            val speed = value.toInt().coerceIn(4, 20) / 10f
            prefs.rainSpeed = speed
            binding.tvRainSpeedVal.text = String.format(Locale.US, "%.1fx", speed)
            applyCurrentTheme()
        }

        binding.btnPickDock0.setOnClickListener {
            binding.overlaySettings.visibility = View.GONE
            openAllAppsDrawer(forDockSlot = 0)
        }
        binding.btnPickDock1.setOnClickListener {
            binding.overlaySettings.visibility = View.GONE
            openAllAppsDrawer(forDockSlot = 1)
        }
        binding.btnPickDock2.setOnClickListener {
            binding.overlaySettings.visibility = View.GONE
            openAllAppsDrawer(forDockSlot = 2)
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
        binding.btnViewCrashLog.setOnClickListener {
            val log = CarLauncherApp.getLastCrashLog(this) ?: "ไม่มีประวัติ Error"
            AlertDialog.Builder(this)
                .setTitle("ประวัติ Error ล่าสุด")
                .setMessage(log)
                .setPositiveButton("ปิด", null)
                .setNegativeButton("ล้างประวัติ") { _, _ ->
                    CarLauncherApp.clearCrashLog(this)
                    binding.btnViewCrashLog.visibility = View.GONE
                }
                .show()
        }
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
            binding.tvMaxSpeed.text = "0 km/h"
            Toast.makeText(this, "รีเซ็ตความเร็วสูงสุดแล้ว", Toast.LENGTH_SHORT).show()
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
                Toast.makeText(this, "กำลังรอสัญญาณ GPS เพื่อดึงสภาพอากาศ", Toast.LENGTH_SHORT).show()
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
            MediaBackend.togglePlayPause(this)
            mainHandler.postDelayed({ scheduleAsyncStatusRefresh() }, 250L)
        }
        binding.btnMediaNext.setOnClickListener {
            MediaBackend.skipNext(this)
            mainHandler.postDelayed({ scheduleAsyncStatusRefresh() }, 250L)
        }

        binding.btnQuickYtMusic.setOnClickListener {
            val pkg = prefs.getDockPackage(1, "com.google.android.apps.youtube.music")
            launchPackage(pkg, "YT Music")
        }
        binding.btnQuickAltPlayer.setOnClickListener {
            val customPkg = prefs.getDockPackage(3, "")
            if (customPkg.isNotEmpty()) {
                launchPackage(customPkg, "เครื่องเล่นเพลง")
            } else {
                openAllAppsDrawer(forDockSlot = 3)
            }
        }
        binding.btnQuickAltPlayer.setOnLongClickListener {
            openAllAppsDrawer(forDockSlot = 3)
            true
        }

        val dockViews = listOf(binding.dockBtn0, binding.dockBtn1, binding.dockBtn2)
        dockViews.forEachIndexed { idx, view ->
            val def = dockDefaults[idx]
            view.setOnClickListener {
                val pkg = prefs.getDockPackage(idx, def.defaultPackage)
                launchPackage(pkg, def.fallbackLabel)
            }
            view.setOnLongClickListener {
                openAllAppsDrawer(forDockSlot = idx)
                true
            }
        }

        binding.dockBtnSettings.setOnClickListener {
            syncSettingsUi()
            binding.overlaySettings.visibility = View.VISIBLE
        }
        binding.dockBtnAllApps.setOnClickListener {
            openAllAppsDrawer(forDockSlot = null)
        }
    }

    private fun syncSettingsUi() {
        suppressSettingsListeners = true
        try {
            val theme = prefs.theme
            for (i in 0 until binding.chipGroupHudTheme.childCount) {
                val chip = binding.chipGroupHudTheme.getChildAt(i) as? Chip
                if (chip?.tag == theme) {
                    binding.chipGroupHudTheme.check(chip.id)
                    break
                }
            }

            val eq = prefs.eqStyle
            for (i in 0 until binding.chipGroupEqStyle.childCount) {
                val chip = binding.chipGroupEqStyle.getChildAt(i) as? Chip
                if (chip?.tag == eq) {
                    binding.chipGroupEqStyle.check(chip.id)
                    break
                }
            }

            val eqCol = prefs.eqColorMode
            for (i in 0 until binding.chipGroupEqColor.childCount) {
                val chip = binding.chipGroupEqColor.getChildAt(i) as? Chip
                if (chip?.tag == eqCol) {
                    binding.chipGroupEqColor.check(chip.id)
                    break
                }
            }

            binding.editCockpitTitle.setText(prefs.cockpitTitle)
            binding.switchMatrixRain.isChecked = prefs.matrixEnabled
            binding.switchAmbientFlow.isChecked = prefs.ambientBorderFlow
            val step = (prefs.rainSpeed * 10f).roundToInt().coerceIn(4, 20)
            binding.sliderRainSpeed.value = step.toFloat()
            binding.tvRainSpeedVal.text = String.format(Locale.US, "%.1fx", step / 10f)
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
    }

    private fun applyCurrentTheme() {
        currentTheme = prefs.theme
        val primary = currentTheme.primaryColor
        val softPrimary = ColorUtils.setAlphaComponent(primary, 90)
        val strokeColorList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(primary, 130))
        val primaryColorList = ColorStateList.valueOf(primary)

        val ambient = prefs.ambientBorderFlow
        binding.tvCockpitTitle.text = prefs.cockpitTitle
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
        binding.ivSettingsIcon.setColorFilter(Color.rgb(225, 240, 230))
        binding.ivAppsIcon.setColorFilter(primary)
        binding.tvAllAppsLabel.setTextColor(primary)

        binding.tvCompassBadge.setTextColor(primary)
        binding.tvMainClock.setTextColor(primary)
        binding.tvMediaSource.setTextColor(primary)
        binding.tvRainSpeedVal.setTextColor(primary)
        binding.tvSettingsHeader.setTextColor(primary)
        binding.tvAppsDrawerTitle.setTextColor(primary)
        binding.cardSettingsDialog.strokeColor = primary

        // Play/Pause filled button + all outlined controls sync with theme
        binding.btnMediaPlayPause.backgroundTintList = primaryColorList
        binding.btnMediaPlayPause.iconTint = ColorStateList.valueOf(Color.rgb(4, 18, 8))
        binding.btnChooseDefaultHome.backgroundTintList = primaryColorList
        binding.btnChooseDefaultHome.setTextColor(Color.rgb(4, 18, 8))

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
            binding.btnGrantGps,
            binding.btnGrantMedia,
            binding.btnOpenAndroidSettings
        )
        outlinedButtons.forEach { btn ->
            styleOutlinedButton(btn, primary, strokeColorList)
        }

        // Slider & Switch tint sync
        binding.sliderRainSpeed.thumbTintList = primaryColorList
        binding.sliderRainSpeed.trackActiveTintList = primaryColorList
        binding.sliderRainSpeed.trackInactiveTintList = ColorStateList.valueOf(softPrimary)
        binding.switchMatrixRain.thumbTintList = primaryColorList
        binding.switchMatrixRain.trackTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(softPrimary, Color.argb(90, 255, 255, 255))
        )
        binding.switchAmbientFlow.thumbTintList = primaryColorList
        binding.switchAmbientFlow.trackTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(softPrimary, Color.argb(90, 255, 255, 255))
        )

        // All 5 bottom dock buttons get synchronized Ambient Light border flow with sequential phase offset
        val dockViews = listOf(
            binding.dockBtn0,
            binding.dockBtn1,
            binding.dockBtn2,
            binding.dockBtnSettings,
            binding.dockBtnAllApps
        )
        dockViews.forEachIndexed { idx, view ->
            view.setTheme(currentTheme, ambient, idx * 40f)
        }
    }

    private fun styleOutlinedButton(btn: MaterialButton, primary: Int, stroke: ColorStateList) {
        btn.strokeColor = stroke
        btn.iconTint = ColorStateList.valueOf(primary)
        btn.setTextColor(Color.rgb(232, 245, 236))
    }

    private fun refreshDockSlots() {
        val slots = listOf(
            Triple(binding.dockBtn0, binding.dockIcon0, binding.dockLabel0),
            Triple(binding.dockBtn1, binding.dockIcon1, binding.dockLabel1),
            Triple(binding.dockBtn2, binding.dockIcon2, binding.dockLabel2)
        )
        val pm = packageManager
        val settingsPickLabels = listOf(binding.btnPickDock0, binding.btnPickDock1, binding.btnPickDock2)

        slots.forEachIndexed { idx, (_, iconView, labelView) ->
            val def = dockDefaults[idx]
            val pkg = prefs.getDockPackage(idx, def.defaultPackage)
            try {
                val appInfo = pm.getApplicationInfo(pkg, 0)
                val appLabel = pm.getApplicationLabel(appInfo).toString()
                iconView.setImageDrawable(pm.getApplicationIcon(appInfo))
                labelView.text = appLabel
                settingsPickLabels[idx].text = "ปุ่ม ${idx + 1}: $appLabel"
            } catch (_: Exception) {
                iconView.setImageResource(android.R.drawable.sym_def_app_icon)
                labelView.text = def.fallbackLabel
                settingsPickLabels[idx].text = "ปุ่ม ${idx + 1}: ${def.fallbackLabel}"
            }
        }

        val altPkg = prefs.getDockPackage(3, "")
        if (altPkg.isNotEmpty()) {
            try {
                val appInfo = pm.getApplicationInfo(altPkg, 0)
                binding.btnQuickAltPlayer.text = pm.getApplicationLabel(appInfo).toString()
            } catch (_: Exception) {
                binding.btnQuickAltPlayer.text = "แอปเพลง"
            }
        } else {
            binding.btnQuickAltPlayer.text = "แอปเพลง"
        }
    }

    private fun openAllAppsDrawer(forDockSlot: Int?) {
        editingDockSlot = forDockSlot
        binding.tvAppsDrawerTitle.text = when (forDockSlot) {
            0, 1, 2 -> "เลือกแอปสำหรับปุ่มลัด Dock #${forDockSlot + 1}"
            3 -> "เลือกแอปวิทยุ / เครื่องเล่นเพลงประจำรถ"
            else -> "แอปทั้งหมดในเครื่อง (กดเพื่อเปิด)"
        }
        appsAdapter.submitList(loadInstalledLaunchableApps())
        binding.overlayAllApps.visibility = View.VISIBLE
    }

    private fun closeAllAppsDrawer() {
        editingDockSlot = null
        binding.overlayAllApps.visibility = View.GONE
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
                "ไม่พบแอป $label ในเครื่อง (กดค้างปุ่มเพื่อเลือกแอปอื่นได้ค่ะ)",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun openAndroidSettings() {
        try {
            startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            Toast.makeText(this, "ไม่สามารถเปิดหน้าตั้งค่าระบบได้", Toast.LENGTH_SHORT).show()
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
            startActivity(Intent.createChooser(selector, "เลือกหน้าจอหลัก (Home Launcher)"))
        }
    }

    private fun updateClockViews() {
        val now = Calendar.getInstance()
        val hm = SimpleDateFormat("HH:mm", Locale.US).format(now.time)
        val sec = SimpleDateFormat(":ss", Locale.US).format(now.time)
        binding.tvMainClock.text = hm
        binding.tvMainSeconds.text = sec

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
            val cm = connectivityManager ?: return false to "OFFLINE"
            val network = cm.activeNetwork ?: return false to "OFFLINE"
            val caps = cm.getNetworkCapabilities(network) ?: return false to "OFFLINE"
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> true to "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> false to "4G/5G"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> true to "LAN"
                else -> true to "ONLINE"
            }
        } catch (_: Exception) {
            false to "OFFLINE"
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
        val (isWifiOrOnline, label) = netStatus
        val primary = currentTheme.primaryColor
        val muted = Color.rgb(142, 169, 152)

        binding.ivNetIcon.setImageResource(
            if (label == "4G/5G") R.drawable.ic_cellular else R.drawable.ic_wifi
        )
        binding.tvNetStatus.text = label
        val netColor = if (label == "OFFLINE") muted else primary
        binding.ivNetIcon.setColorFilter(netColor)
        binding.tvNetStatus.setTextColor(if (label == "OFFLINE") muted else Color.rgb(236, 249, 240))

        binding.tvBtStatus.text = if (btOn) "BT ON" else "BT OFF"
        binding.ivBtIcon.setColorFilter(if (btOn) primary else muted)
        binding.tvBtStatus.setTextColor(if (btOn) Color.rgb(236, 249, 240) else muted)
    }

    private fun renderMediaState(state: NowPlayingState) {
        binding.audioSpectrum.setPlaying(state.isPlaying)
        binding.tvMediaSource.text = state.sourceApp.ifEmpty { "MEDIA" }.uppercase(Locale.US)
        binding.tvMediaTitle.text = state.title
        binding.tvMediaArtist.text = state.artist
        binding.btnMediaPlayPause.setIconResource(
            if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        )

        if (state.supportsMetadata && !state.hasAccess) {
            binding.btnMediaPermHint.visibility = View.VISIBLE
        } else {
            binding.btnMediaPermHint.visibility = View.GONE
        }
    }

    private fun loadCachedWeather() {
        prefs.loadWeatherCache()?.let { renderWeather(it) }
    }

    private fun renderWeather(snap: LauncherPrefs.WeatherSnapshot) {
        val compactPlace = snap.placeName
            .replace("อำเภอ", "อ.")
            .replace("จังหวัด", "จ.")
            .replace("  ", " ")
            .trim()
        binding.tvWeatherEmoji.text = snap.iconEmoji
        binding.tvWeatherPlace.text = compactPlace
        binding.tvWeatherCondition.text = snap.conditionText
        binding.tvWeatherDetails.text = "ชื้น ${snap.humidity}% • ลม ${snap.windKmh} km/h • รู้สึก ${snap.feelsLikeC}°"
        binding.tvWeatherTemp.text = "${snap.tempC}°C"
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

        val speedKmh = if (location.hasSpeed()) (location.speed * 3.6f) else 0f
        val cleanSpeed = if (speedKmh < 1.5f) 0f else speedKmh
        binding.speedGauge.setSpeedKmh(cleanSpeed)

        if (cleanSpeed > maxSpeedKmh) {
            maxSpeedKmh = cleanSpeed
            binding.tvMaxSpeed.text = "${maxSpeedKmh.roundToInt()} km/h"
        }

        if (location.hasAltitude()) {
            binding.tvAltitude.text = "${location.altitude.roundToInt()} m"
        }

        if (location.hasBearing() && cleanSpeed >= 2.5f) {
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
        val thaiDirs = arrayOf(
            "ทิศเหนือ", "ตะวันออกเฉียงเหนือ", "ทิศตะวันออก", "ตะวันออกเฉียงใต้",
            "ทิศใต้", "ตะวันตกเฉียงใต้", "ทิศตะวันตก", "ตะวันตกเฉียงเหนือ"
        )
        binding.tvCompassBadge.text = String.format(Locale.US, "%s %03d°", shortDirs[idx], deg.roundToInt())
        binding.tvCompassThai.text = thaiDirs[idx]
    }

    private data class DockDefault(
        val slotIndex: Int,
        val defaultPackage: String,
        val fallbackLabel: String
    )
}
