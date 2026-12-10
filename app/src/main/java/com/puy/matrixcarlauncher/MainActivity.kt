package com.puy.matrixcarlauncher

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.material.chip.Chip
import com.puy.matrixcarlauncher.databinding.ActivityMainBinding
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity(), LocationListener, SensorEventListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: LauncherPrefs
    private lateinit var weatherFetcher: WeatherFetcher
    private lateinit var appsAdapter: AppsGridAdapter

    private var locationManager: LocationManager? = null
    private var sensorManager: SensorManager? = null
    private var rotationSensor: Sensor? = null
    private var gnssCallback: GnssStatus.Callback? = null

    private var currentTheme = CarHudTheme.MATRIX_GREEN
    private var lastGpsBearingUpdateMs = 0L
    private var lastWeatherFetchMs = 0L
    private var lastLat: Double? = null
    private var lastLon: Double? = null
    private var editingDockSlot: Int? = null
    private var suppressSettingsListeners = false

    private val dockDefaults = listOf(
        DockDefault(0, "com.google.android.apps.maps", "Maps"),
        DockDefault(1, "com.google.android.apps.youtube.music", "YT Music"),
        DockDefault(2, "com.google.android.youtube", "YouTube")
    )

    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockRunnable = object : Runnable {
        override fun run() {
            updateClockViews()
            clockHandler.postDelayed(this, 1000L)
        }
    }

    private val mediaCallback: (NowPlayingState) -> Unit = { state ->
        runOnUiThread { renderMediaState(state) }
    }

    private val requestLocationPermission = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            startLocationUpdates()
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
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        rotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

        setupAppsDrawer()
        setupSettingsPanel()
        setupControls()
        applyCurrentTheme()
        refreshDockSlots()
        loadCachedWeather()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    binding.overlaySettings.visibility == View.VISIBLE ->
                        binding.overlaySettings.visibility = View.GONE
                    binding.overlayAllApps.visibility == View.VISIBLE ->
                        closeAllAppsDrawer()
                    else -> Unit // Home launcher absorbs Back on the root dashboard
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
        hideSystemBarsForCarHud()
        binding.matrixBg.start()
        clockHandler.post(clockRunnable)
        CarMediaListenerService.addUiCallback(this, mediaCallback)

        if (hasLocationPermission()) {
            startLocationUpdates()
        } else {
            binding.tvGpsStatus.text = getString(R.string.gps_need_perm)
        }

        rotationSensor?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    override fun onPause() {
        binding.matrixBg.stop()
        clockHandler.removeCallbacks(clockRunnable)
        CarMediaListenerService.removeUiCallback(mediaCallback)
        stopLocationUpdates()
        sensorManager?.unregisterListener(this)
        super.onPause()
    }

    private fun hideSystemBarsForCarHud() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, binding.root)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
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

        binding.chipGroupHudTheme.setOnCheckedStateChangeListener { group, checkedIds ->
            if (suppressSettingsListeners || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val chip = group.findViewById<Chip>(checkedIds.first())
            val selected = chip?.tag as? CarHudTheme ?: return@setOnCheckedStateChangeListener
            prefs.theme = selected
            applyCurrentTheme()
        }

        binding.switchMatrixRain.setOnCheckedChangeListener { _, checked ->
            if (suppressSettingsListeners) return@setOnCheckedChangeListener
            prefs.matrixEnabled = checked
            applyCurrentTheme()
        }

        binding.sliderRainSpeed.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || suppressSettingsListeners) return@addOnChangeListener
            val speed = value.toInt().coerceIn(4, 20) / 10f
            prefs.rainSpeed = speed
            binding.tvRainSpeedVal.text = String.format(Locale.US, "%.1fx", speed)
            applyCurrentTheme()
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
        binding.btnGrantMedia.setOnClickListener {
            CarMediaListenerService.openNotificationAccessSettings(this)
        }
        binding.btnOpenAndroidSettings.setOnClickListener {
            openAndroidSettings()
        }
        binding.btnChooseDefaultHome.setOnClickListener {
            openDefaultHomeChooser()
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

        binding.btnSwitchHome.setOnClickListener { openDefaultHomeChooser() }

        binding.cardWeather.setOnClickListener {
            val lat = lastLat
            val lon = lastLon
            if (lat != null && lon != null) {
                binding.tvWeatherCondition.text = getString(R.string.weather_loading)
                weatherFetcher.fetch(lat, lon) { snap ->
                    prefs.saveWeatherCache(snap.tempC, snap.conditionText, snap.humidity, snap.placeName)
                    renderWeather(snap)
                }
            } else {
                Toast.makeText(this, "กำลังรอสัญญาณ GPS เพื่อดึงสภาพอากาศ", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnMediaPermHint.setOnClickListener {
            CarMediaListenerService.openNotificationAccessSettings(this)
        }
        binding.btnMediaPrev.setOnClickListener { CarMediaListenerService.skipPrevious(this) }
        binding.btnMediaPlayPause.setOnClickListener { CarMediaListenerService.togglePlayPause(this) }
        binding.btnMediaNext.setOnClickListener { CarMediaListenerService.skipNext(this) }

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
            binding.switchMatrixRain.isChecked = prefs.matrixEnabled
            val step = (prefs.rainSpeed * 10f).roundToInt().coerceIn(4, 20)
            binding.sliderRainSpeed.value = step.toFloat()
            binding.tvRainSpeedVal.text = String.format(Locale.US, "%.1fx", step / 10f)
        } finally {
            suppressSettingsListeners = false
        }
    }

    private fun applyCurrentTheme() {
        currentTheme = prefs.theme
        binding.matrixBg.applySettings(currentTheme, prefs.matrixEnabled, prefs.rainSpeed)
        binding.cardSpeed.setTheme(currentTheme)
        binding.cardClock.setTheme(currentTheme)
        binding.cardWeather.setTheme(currentTheme)
        binding.cardMedia.setTheme(currentTheme)
        binding.speedGauge.setTheme(currentTheme)

        binding.gpsStatusDot.setBackgroundColor(currentTheme.primaryColor)
        binding.tvCompassBadge.setTextColor(currentTheme.primaryColor)
        binding.tvMainClock.setTextColor(currentTheme.primaryColor)
        binding.tvMediaSource.setTextColor(currentTheme.primaryColor)
        binding.dockBtnAllApps.setTextColor(currentTheme.primaryColor)
        binding.btnMediaPlayPause.setBackgroundColor(currentTheme.primaryColor)

        val dockBg = GradientDrawable().apply {
            setColor(Color.argb(205, 10, 20, 14))
            cornerRadius = resources.displayMetrics.density * 14f
            setStroke(
                (resources.displayMetrics.density * 1.2f).toInt().coerceAtLeast(1),
                currentTheme.borderColor
            )
        }
        listOf(binding.dockBtn0, binding.dockBtn1, binding.dockBtn2).forEach {
            it.background = dockBg.constantState?.newDrawable()?.mutate() ?: dockBg
        }
    }

    private fun refreshDockSlots() {
        val slots = listOf(
            Triple(binding.dockBtn0, binding.dockIcon0, binding.dockLabel0),
            Triple(binding.dockBtn1, binding.dockIcon1, binding.dockLabel1),
            Triple(binding.dockBtn2, binding.dockIcon2, binding.dockLabel2)
        )
        val pm = packageManager
        slots.forEachIndexed { idx, (_, iconView, labelView) ->
            val def = dockDefaults[idx]
            val pkg = prefs.getDockPackage(idx, def.defaultPackage)
            try {
                val appInfo = pm.getApplicationInfo(pkg, 0)
                iconView.setImageDrawable(pm.getApplicationIcon(appInfo))
                labelView.text = pm.getApplicationLabel(appInfo).toString()
            } catch (_: Exception) {
                iconView.setImageResource(android.R.drawable.sym_def_app_icon)
                labelView.text = def.fallbackLabel
            }
        }
    }

    private fun openAllAppsDrawer(forDockSlot: Int?) {
        editingDockSlot = forDockSlot
        binding.tvAppsDrawerTitle.text = if (forDockSlot != null) {
            "เลือกแอปสำหรับปุ่มลัด #${forDockSlot + 1}"
        } else {
            "แอปทั้งหมดในเครื่อง (กดเพื่อเปิด)"
        }
        val apps = loadInstalledLaunchableApps()
        appsAdapter.submitList(apps)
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
            val intent = Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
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
        binding.tvTopClock.text = hm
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

    private fun renderMediaState(state: NowPlayingState) {
        if (!state.hasAccess) {
            binding.btnMediaPermHint.visibility = View.VISIBLE
            binding.tvMediaSource.text = "MEDIA"
            binding.tvMediaTitle.text = getString(R.string.media_idle)
            binding.tvMediaArtist.text = "ปุ่ม ⏮ ⏯ ⏭ ยังสั่งคุมสื่อได้ทันที"
            return
        }

        binding.btnMediaPermHint.visibility = View.GONE
        binding.tvMediaSource.text = state.sourceApp.ifEmpty { "MEDIA" }.uppercase(Locale.US)
        binding.tvMediaTitle.text = state.title.ifEmpty { getString(R.string.media_idle) }
        binding.tvMediaArtist.text = state.artist.ifEmpty { "YouTube Music / Spotify" }
        binding.btnMediaPlayPause.text = if (state.isPlaying) "⏸" else "▶"
    }

    private fun loadCachedWeather() {
        prefs.loadWeatherCache()?.let { renderWeather(it) }
    }

    private fun renderWeather(snap: LauncherPrefs.WeatherSnapshot) {
        binding.tvWeatherPlace.text = snap.placeName
        binding.tvWeatherCondition.text = "${snap.conditionText} • ความชื้น ${snap.humidity}%"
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
    private fun startLocationUpdates() {
        val lm = locationManager ?: return
        if (!hasLocationPermission()) return

        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 600L, 0f, this)
                lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { onLocationChanged(it) }
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 10f, this)
                if (lastLat == null) {
                    lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)?.let { onLocationChanged(it) }
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && gnssCallback == null) {
                val cb = object : GnssStatus.Callback() {
                    override fun onSatelliteStatusChanged(status: GnssStatus) {
                        var used = 0
                        for (i in 0 until status.satelliteCount) {
                            if (status.usedInFix(i)) used++
                        }
                        if (used > 0) {
                            binding.tvGpsStatus.text = getString(R.string.gps_locked, used)
                        } else {
                            binding.tvGpsStatus.text = getString(R.string.gps_searching)
                        }
                    }
                }
                gnssCallback = cb
                lm.registerGnssStatusCallback(cb, Handler(Looper.getMainLooper()))
            }
        } catch (_: Exception) {
            binding.tvGpsStatus.text = getString(R.string.gps_searching)
        }
    }

    private fun stopLocationUpdates() {
        val lm = locationManager ?: return
        try {
            lm.removeUpdates(this)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                gnssCallback?.let { lm.unregisterGnssStatusCallback(it) }
                gnssCallback = null
            }
        } catch (_: Exception) {
        }
    }

    override fun onLocationChanged(location: Location) {
        lastLat = location.latitude
        lastLon = location.longitude

        val speedKmh = if (location.hasSpeed()) (location.speed * 3.6f) else 0f
        val cleanSpeed = if (speedKmh < 1.5f) 0f else speedKmh
        binding.speedGauge.setSpeedKmh(cleanSpeed)

        if (location.hasBearing() && cleanSpeed >= 2.5f) {
            lastGpsBearingUpdateMs = System.currentTimeMillis()
            updateCompass(location.bearing)
        }

        val now = System.currentTimeMillis()
        if (now - lastWeatherFetchMs > 15 * 60 * 1000L) {
            lastWeatherFetchMs = now
            weatherFetcher.fetch(location.latitude, location.longitude) { snap ->
                prefs.saveWeatherCache(snap.tempC, snap.conditionText, snap.humidity, snap.placeName)
                renderWeather(snap)
            }
        }
    }

    @Deprecated("Required on older Android APIs")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_ROTATION_VECTOR) return
        // Prefer GPS bearing when actively driving; use magnetometer only when stationary
        if (System.currentTimeMillis() - lastGpsBearingUpdateMs < 5000L) return

        val rotMatrix = FloatArray(9)
        val orientation = FloatArray(3)
        SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
        SensorManager.getOrientation(rotMatrix, orientation)
        var deg = Math.toDegrees(orientation[0].toDouble()).toFloat()
        if (deg < 0f) deg += 360f
        updateCompass(deg)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun updateCompass(degreesRaw: Float) {
        val deg = ((degreesRaw % 360f) + 360f) % 360f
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
