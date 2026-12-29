package dev.caraalink.carapp

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import androidx.core.content.ContextCompat
import dev.caraalink.aa.AaMicCapture
import dev.caraalink.carapp.fauto.host.CarRuntime
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Real-car host environment for the standalone Car Apps presentation: feeds the phone's GPS
 * location/heading/speed, compass/accelerometer/gyroscope, system night mode and microphone into
 * [CarRuntime], and releases every listener/capture when the car presentation stops.
 *
 * Driving state: the CarbitLink/USB link exposes no head-unit driving/gear bus, so there is no
 * car-provided driving boolean to read. When the GPS reports a speed fix, driving is derived from
 * it with hysteresis (start above [DRIVING_START_SPEED_MPS], stop below [DRIVING_STOP_SPEED_MPS])
 * and a stale fix clears it; without a speed fix driving stays false (never faked).
 */
class CarAppsHostEnvironment(
    context: Context,
    private val runtime: CarRuntime,
) {
    private val appContext = context.applicationContext ?: context
    private val main = Handler(Looper.getMainLooper())
    private val micLock = Any()

    @Volatile private var started = false
    private var configReceiverRegistered = false
    private var locationListener: LocationListener? = null
    private var sensorManager: SensorManager? = null
    private var hasCompassSensor = false
    private var appliedNight: Boolean? = null
    private var sensorNotifyScheduled = false
    private var lastDriving = false
    private var hasSpeedFix = false
    private var lastSpeedAtMs = 0L
    private val mics = mutableSetOf<MicSession>()

    private val rotationMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)
    private val orientation = FloatArray(3)

    private val configReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            applyNightMode()
        }
    }

    private val sensorNotifyRunnable = Runnable {
        sensorNotifyScheduled = false
        if (started) runtime.carSensorsChanged()
    }

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (!started) return
            when (event.sensor.type) {
                Sensor.TYPE_ACCELEROMETER -> {
                    val v = event.values
                    if (v.size >= 3) {
                        runtime.carAccelerometer = listOf(v[0], v[1], v[2])
                        scheduleSensorsChanged()
                    }
                }
                Sensor.TYPE_GYROSCOPE -> {
                    val v = event.values
                    if (v.size >= 3) {
                        runtime.carGyroscope = listOf(v[0], v[1], v[2])
                        scheduleSensorsChanged()
                    }
                }
                Sensor.TYPE_ROTATION_VECTOR -> {
                    val heading = headingFromRotation(event.values)
                    if (heading != null) {
                        runtime.carHeading = heading
                        scheduleSensorsChanged()
                    }
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private val drivingWatchdog = object : Runnable {
        override fun run() {
            if (!started) return
            if (hasSpeedFix && SystemClock.elapsedRealtime() - lastSpeedAtMs > DRIVING_STALE_MS) {
                hasSpeedFix = false
                setDriving(false)
            }
            main.postDelayed(this, DRIVING_WATCH_MS)
        }
    }

    /** Binds the microphone provider and starts location/sensor/night listeners (main thread). */
    fun start() {
        synchronized(micLock) {
            if (started) return
            started = true
            runtime.microphone = { sink, onStopped -> openMicrophone(sink, onStopped) }
        }
        registerConfigReceiver()
        applyNightMode()
        startLocation()
        startSensors()
        main.removeCallbacks(drivingWatchdog)
        main.postDelayed(drivingWatchdog, DRIVING_WATCH_MS)
    }

    /** Stops all listeners, captures and timers and clears the pushed sensor state (main thread). */
    fun stop() {
        val open: List<MicSession>
        synchronized(micLock) {
            if (!started) return
            started = false
            runtime.microphone = null
            open = mics.toList()
            mics.clear()
        }
        unregisterConfigReceiver()
        stopLocation()
        stopSensors()
        main.removeCallbacks(drivingWatchdog)
        main.removeCallbacks(sensorNotifyRunnable)
        sensorNotifyScheduled = false
        open.forEach { runCatching { it.close(notify = true) } }
        runtime.carLocation = null
        runtime.carHeading = null
        runtime.carSpeedMps = null
        runtime.carAccelerometer = null
        runtime.carGyroscope = null
        hasSpeedFix = false
        lastSpeedAtMs = 0L
        setDriving(false)
    }

    /** Re-reads the system night mode (system configuration-change receiver). */
    fun applyNightMode() {
        val night = (appContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        if (night != appliedNight) {
            appliedNight = night
            runtime.carNightMode(night)
        }
    }

    // ------------------------------------------------------------------ microphone

    @SuppressLint("MissingPermission") // checked below; caller (runtime) also checks permissions
    fun openMicrophone(sink: (ByteArray, Int, Int) -> Unit, onStopped: () -> Unit): MicHandle? {
        synchronized(micLock) { if (!started) return null }
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "microphone unavailable: RECORD_AUDIO not granted")
            return null
        }
        val session = MicSession(sink, onStopped)
        val ok = runCatching { session.start() }.getOrDefault(false)
        if (!ok) {
            Log.w(TAG, "microphone capture failed to start")
            session.close()
            return null
        }
        val accepted = synchronized(micLock) {
            if (started) {
                mics += session
                true
            } else false
        }
        if (!accepted) {
            // stop() raced the capture start: tear the new session down immediately.
            session.close()
            return null
        }
        return session
    }

    private inner class MicSession(
        private val sink: (ByteArray, Int, Int) -> Unit,
        private val onStopped: () -> Unit,
    ) : MicHandle {
        private val closed = AtomicBoolean(false)
        private val capture = AaMicCapture(
            context = appContext,
            onChunk = { chunk -> if (!closed.get()) sink(chunk, 0, chunk.size) },
            onStopped = {
                // Capture ended on its own (AudioRecord read failure, already released by AaMicCapture):
                // tell the app once, off the capture/main thread.
                if (closed.compareAndSet(false, true)) {
                    synchronized(micLock) { mics.remove(this) }
                    micTeardown.execute { runCatching { onStopped() } }
                }
            },
        )

        fun start(): Boolean = capture.start()

        override fun close() = close(notify = false)

        fun close(notify: Boolean) {
            if (!closed.compareAndSet(false, true)) return
            synchronized(micLock) { mics.remove(this) }
            // AudioRecord.stop()/release() and the app's onStopRecording binder callback can block:
            // never run them on the main thread.
            micTeardown.execute {
                runCatching { capture.stop() }
                if (notify) runCatching { onStopped() }
            }
        }
    }

    // ------------------------------------------------------------------ location / speed / driving

    private fun startLocation() {
        if (!hasLocationPermission()) {
            Log.i(TAG, "no location permission; car location/heading/speed unavailable")
            return
        }
        val lm = appContext.getSystemService(LocationManager::class.java) ?: return
        val listener = LocationListener { loc -> handleLocation(loc, live = true) }
        locationListener = listener
        // A fresh cached fix seeds location/heading only; driving and speed wait for live updates.
        runCatching {
            lm.getProviders(true).mapNotNull { p ->
                runCatching { lm.getLastKnownLocation(p) }.getOrNull()
            }.maxByOrNull { it.time }
        }.getOrNull()?.let { loc ->
            if (isFresh(loc, LOCATION_FRESH_MS)) handleLocation(loc, live = false)
        }
        for (provider in runCatching { lm.getProviders(true) }.getOrDefault(emptyList())) {
            runCatching {
                lm.requestLocationUpdates(provider, LOCATION_INTERVAL_MS, 0f, listener, main.looper)
            }.onFailure { Log.w(TAG, "location updates unavailable for $provider: $it") }
        }
    }

    private fun stopLocation() {
        val listener = locationListener ?: return
        locationListener = null
        runCatching { appContext.getSystemService(LocationManager::class.java)?.removeUpdates(listener) }
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun handleLocation(loc: Location, live: Boolean) {
        if (!started) return
        if (!isFresh(loc, LOCATION_FRESH_MS)) return
        runtime.carLocation = loc
        if (!hasCompassSensor && loc.hasBearing()) runtime.carHeading = normalizeDegrees(loc.bearing)
        if (live) {
            runtime.carSpeedMps = if (loc.hasSpeed()) loc.speed else null
            updateDriving(loc)
        }
        scheduleSensorsChanged()
    }

    private fun updateDriving(loc: Location) {
        if (!started) return
        if (!loc.hasSpeed() || !isFresh(loc, DRIVING_FRESH_MS)) return
        hasSpeedFix = true
        lastSpeedAtMs = SystemClock.elapsedRealtime()
        val speed = loc.speed
        val next = if (lastDriving) speed > DRIVING_STOP_SPEED_MPS else speed >= DRIVING_START_SPEED_MPS
        setDriving(next)
    }

    /** Location is fresh enough to trust: elapsed-realtime age when present, else wall-clock age. */
    private fun isFresh(loc: Location, maxAgeMs: Long): Boolean {
        val maxAgeNs = maxAgeMs * 1_000_000L
        if (loc.elapsedRealtimeNanos > 0L) {
            val age = SystemClock.elapsedRealtimeNanos() - loc.elapsedRealtimeNanos
            return age in 0..maxAgeNs
        }
        val age = System.currentTimeMillis() - loc.time
        return age in 0..maxAgeMs
    }

    private fun setDriving(driving: Boolean) {
        if (lastDriving == driving) return
        lastDriving = driving
        runtime.carDriving(driving)
    }

    // ------------------------------------------------------------------ sensors

    private fun startSensors() {
        val sm = appContext.getSystemService(SensorManager::class.java) ?: return
        sensorManager = sm
        hasCompassSensor = false
        sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sensor ->
            runCatching { sm.registerListener(sensorListener, sensor, SensorManager.SENSOR_DELAY_UI, main) }
        }
        sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sensor ->
            runCatching { sm.registerListener(sensorListener, sensor, SensorManager.SENSOR_DELAY_UI, main) }
        }
        sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sensor ->
            hasCompassSensor = runCatching {
                sm.registerListener(sensorListener, sensor, SensorManager.SENSOR_DELAY_UI, main)
            }.getOrDefault(false)
        }
    }

    private fun stopSensors() {
        sensorManager?.let { sm -> runCatching { sm.unregisterListener(sensorListener) } }
        sensorManager = null
        hasCompassSensor = false
    }

    private fun headingFromRotation(values: FloatArray): Float? {
        if (values.size < 3) return null
        return runCatching {
            SensorManager.getRotationMatrixFromVector(rotationMatrix, values)
            // Remap the device frame to the current display rotation so a landscape/rotated phone
            // reports the right car heading instead of being off by 90/180/270 degrees.
            val (axisX, axisY) = when (displayRotation()) {
                Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
            }
            SensorManager.remapCoordinateSystem(rotationMatrix, axisX, axisY, remappedMatrix)
            SensorManager.getOrientation(remappedMatrix, orientation)
            normalizeDegrees(Math.toDegrees(orientation[0].toDouble()).toFloat())
        }.getOrNull()
    }

    private fun displayRotation(): Int {
        val direct = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                appContext.display?.rotation
            } else {
                @Suppress("DEPRECATION")
                appContext.getSystemService(WindowManager::class.java)?.defaultDisplay?.rotation
            }
        }.getOrNull()
        if (direct != null) return direct
        return runCatching {
            appContext.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation
        }.getOrNull() ?: Surface.ROTATION_0
    }

    private fun normalizeDegrees(degrees: Float): Float = ((degrees % 360f) + 360f) % 360f

    private fun scheduleSensorsChanged() {
        if (!started || sensorNotifyScheduled) return
        sensorNotifyScheduled = true
        main.postDelayed(sensorNotifyRunnable, SENSOR_NOTIFY_INTERVAL_MS)
    }

    // ------------------------------------------------------------------ night mode

    private fun registerConfigReceiver() {
        if (configReceiverRegistered) return
        val ok = runCatching {
            ContextCompat.registerReceiver(
                appContext,
                configReceiver,
                IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            true
        }.getOrDefault(false)
        configReceiverRegistered = ok
    }

    private fun unregisterConfigReceiver() {
        if (!configReceiverRegistered) return
        configReceiverRegistered = false
        runCatching { appContext.unregisterReceiver(configReceiver) }
    }

    companion object {
        private const val TAG = "CarAppsHostEnv"
        private const val LOCATION_INTERVAL_MS = 1_000L
        private const val LOCATION_FRESH_MS = 15_000L
        private const val DRIVING_FRESH_MS = 10_000L
        private const val SENSOR_NOTIFY_INTERVAL_MS = 500L
        private const val DRIVING_START_SPEED_MPS = 2.0f // ~7.2 km/h
        private const val DRIVING_STOP_SPEED_MPS = 0.5f // ~1.8 km/h
        private const val DRIVING_STALE_MS = 15_000L
        private const val DRIVING_WATCH_MS = 5_000L

        /** AudioRecord teardown and app stop callbacks run here, never on the main thread. */
        private val micTeardown = Executors.newCachedThreadPool { r ->
            Thread(r, "CarAppsMic").apply { isDaemon = true }
        }
    }
}
