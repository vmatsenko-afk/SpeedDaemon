package com.speeddaemon.app

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*

enum class PositionStatus { WAIT, NO_PERMISSION, GPS_OFF, WEAK, READY }
enum class Page { DRIVE, OPTIONS, TRIPS, MAPS }

class MainActivity : ComponentActivity(), LocationListener {
    private val host get() = application as SpeedDaemon
    private val gps by lazy { getSystemService(LocationManager::class.java)!! }
    private val book by lazy { LogBook(host::upsert) }
    private val filter = SpeedFilter()
    private val gate = ToneGate()
    private var tone: ToneGenerator? = null
    private var options by mutableStateOf(Options())
    private var reading by mutableStateOf(Reading())
    private var position by mutableStateOf(PositionStatus.WAIT)
    private var active by mutableStateOf<Trip?>(null)
    private var loaded = false
    private var visible = false
    private var listening = false
    private var lastFix = -1L
    private var serial = 0L
    private var lookup: Job? = null
    private var ticker: Job? = null
    private var driving = true
    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (visible) startGps()
    }
    private val choose = registerForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) host.installFile(it)
    }

    override fun onCreate(bundle: Bundle?) {
        super.onCreate(bundle)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        applyBars()
        setContent {
            SpeedTheme {
                var page by rememberSaveable { mutableStateOf(Page.DRIVE) }
                val saved by host.saved.collectAsState()
                val error by host.error.collectAsState()
                val transfer by host.downloads.status.collectAsState()
                val regions by host.atlas.regions.collectAsState()
                val busy by host.atlas.working.collectAsState()
                val notice by host.atlas.notice.collectAsState()

                fun back() { page = if (page == Page.OPTIONS) Page.DRIVE else Page.OPTIONS }
                BackHandler(enabled = page != Page.DRIVE) { back() }
                LaunchedEffect(page, options.awake, transfer != null) {
                    driving = page == Page.DRIVE
                    if ((driving && options.awake) || transfer != null)
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    applyBars()
                }
                LaunchedEffect(error) {
                    error?.let { Toast.makeText(this@MainActivity,it,Toast.LENGTH_LONG).show(); host.error.value = null }
                }
                when (page) {
                    Page.DRIVE -> Dashboard(reading,options,position, { page = Page.OPTIONS }, ::fixLocation)
                    Page.OPTIONS -> OptionsPage(options, ::change,
                        { page = Page.TRIPS }, { page = Page.MAPS }, { back() })
                    Page.TRIPS -> TripPage(saved, active, options.logging,
                        { change(options.copy(logging = it)) }, ::deleteTrip, ::finishTrip, { back() })
                    Page.MAPS -> MapsPage(regions, busy, notice, transfer,
                        host.downloads::start, host.downloads::stop,
                        { choose.launch(arrayOf("*/*")) }, host::removeFile, { back() })
                }
            }
        }
        lifecycleScope.launch {
            val disk = host.options.await()
            options = host.latest ?: disk
            loaded = true
            orient()
            if (visible) startGps()
        }
    }

    private fun change(new: Options) {
        if (options.logging && !new.logging) finishTrip()
        val rotate = options.rotate != new.rotate
        options = new.checked()
        host.store(options)
        if (rotate) orient()
    }
    private fun finishTrip() { book.finish(); active = null }
    private fun deleteTrip(id: Long?) {
        if (id == null || id == book.active?.id) { book.finish(keep = false); active = null }
        host.delete(id)
    }
    @SuppressLint("SourceLockedOrientationActivity")
    private fun orient() {
        val desired = if (options.rotate) ActivityInfo.SCREEN_ORIENTATION_SENSOR else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (requestedOrientation != desired) requestedOrientation = desired
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyBars()
    }
    private fun applyBars() {
        WindowCompat.getInsetsController(window,window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (driving) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun precise() = checkSelfPermission(ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun fixLocation() {
        if (!precise()) {
            if (shouldShowRequestPermissionRationale(ACCESS_FINE_LOCATION))
                ask.launch(arrayOf(ACCESS_FINE_LOCATION,ACCESS_COARSE_LOCATION))
            else startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package",packageName,null)))
        } else if (!gps.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        } else startGps()
    }

    override fun onStart() {
        super.onStart()
        visible = true
        ticker = lifecycleScope.launch {
            while (isActive) {
                delay(500)
                val now = SystemClock.elapsedRealtime()
                if (lastFix > 0 && now - lastFix > STALE_MS) reset(PositionStatus.WEAK)
                book.tick(now)
                active = book.active
            }
        }
    }
    override fun onResume() {
        super.onResume()
        if (loaded) startGps()
    }
    @SuppressLint("MissingPermission")
    private fun startGps() {
        if (!visible || !loaded) return
        if (!precise()) {
            reset(PositionStatus.NO_PERMISSION)
            val flags = getSharedPreferences("first_run", MODE_PRIVATE)
            if (!flags.getBoolean("requested",false)) {
                flags.edit().putBoolean("requested",true).apply()
                ask.launch(arrayOf(ACCESS_FINE_LOCATION,ACCESS_COARSE_LOCATION))
            }
            return
        }
        if (listening) {
            if (!gps.isProviderEnabled(LocationManager.GPS_PROVIDER)) reset(PositionStatus.GPS_OFF)
            return
        }
        try {
            position = if (gps.isProviderEnabled(LocationManager.GPS_PROVIDER)) PositionStatus.WAIT else PositionStatus.GPS_OFF
            gps.requestLocationUpdates(LocationManager.GPS_PROVIDER,500L,0f,this,Looper.getMainLooper())
            listening = true
        } catch (_: SecurityException) {
            reset(PositionStatus.NO_PERMISSION)
        } catch (_: IllegalArgumentException) { reset(PositionStatus.GPS_OFF) }
    }

    private fun reset(reason: PositionStatus) {
        lastFix = -1L
        serial++
        lookup?.cancel()
        filter.reset()
        reading = Reading()
        position = reason
        gate.enter(Signal.NORMAL,false,SystemClock.elapsedRealtime())
    }

    override fun onLocationChanged(location: Location) {
        if (!visible || !listening) return
        val time = location.elapsedRealtimeNanos / 1_000_000
        if (time <= lastFix || SystemClock.elapsedRealtime() - time !in -500..STALE_MS) return
        if (!location.hasAccuracy() || location.accuracy !in 0f..40f) {
            reset(PositionStatus.WEAK)
            return
        }
        val mps = location.speed.toDouble().takeIf {
            location.hasSpeed() && (!location.hasSpeedAccuracy() || location.speedAccuracyMetersPerSecond <= 3f)
        }
        val course = location.bearing.toDouble().takeIf {
            (mps ?: 0.0) >= 2.4 && location.hasBearing() &&
                (!location.hasBearingAccuracy() || location.bearingAccuracyDegrees <= 35f)
        }
        val fix = Fix(location.latitude,location.longitude,location.accuracy.toDouble(),time,
            System.currentTimeMillis(),mps,course)
        val (mph,raw) = filter.measure(fix,options.smooth)
        lastFix = time
        if (options.logging && raw != null && fix.accuracy <= 25) {
            book.sample(time,fix.wall,raw)
            active = book.active
        }
        val revision = ++serial
        lookup?.cancel()
        lookup = lifecycleScope.launch {
            val limit = try { withContext(Dispatchers.Default) { host.atlas.limit(fix) } }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            if (revision != serial || !visible || SystemClock.elapsedRealtime() - time > STALE_MS) return@launch
            reading = Reading(mph,limit)
            position = if (mph == null) PositionStatus.WEAK else PositionStatus.READY
            if (gate.enter(options.signal(mph,limit), options.sound && driving, time)) {
                try {
                    if (tone == null) tone = ToneGenerator(AudioManager.STREAM_MUSIC,60)
                    tone?.startTone(ToneGenerator.TONE_PROP_BEEP,180)
                } catch (_: RuntimeException) { /* Visual alerts remain active if audio is unavailable. */ }
            }
        }
    }

    override fun onProviderDisabled(provider: String) { reset(PositionStatus.GPS_OFF) }
    override fun onProviderEnabled(provider: String) { reset(PositionStatus.WAIT) }
    @Deprecated("Legacy Android callback") override fun onStatusChanged(provider: String?,status: Int,extras: Bundle?) = Unit

    override fun onStop() {
        visible = false
        ticker?.cancel()
        if (listening) gps.removeUpdates(this)
        listening = false
        reset(PositionStatus.WAIT)
        finishTrip()
        if (!isChangingConfigurations) host.downloads.stop()
        tone?.release()
        tone = null
        super.onStop()
    }
}
