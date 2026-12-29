package dev.caraalink.carapp

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.os.BatteryManager
import android.os.Build
import androidx.car.app.hardware.common.CarUnit
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.info.Accelerometer
import androidx.car.app.hardware.info.CarHardwareLocation
import androidx.car.app.hardware.info.Compass
import androidx.car.app.hardware.info.EnergyLevel
import androidx.car.app.hardware.info.Gyroscope
import androidx.car.app.hardware.info.Model
import androidx.car.app.hardware.info.Speed

/**
 * Car App Library CarInfo/CarSensors results. AutoDeck has no AAP sensor channel in this
 * standalone mode, so the host only answers what Android itself provides: the phone's location,
 * heading, GPS speed, accelerometer, gyroscope, device model and battery level. Everything else
 * is reported as unsupported (null).
 */
object CarHardwareResults {
    // ICarHardwareResultTypes (car-app-projected)
    const val MODEL = 1
    const val ENERGY_PROFILE = 2
    const val TOLL = 3
    const val ENERGY_LEVEL = 4
    const val SPEED = 5
    const val MILEAGE = 6
    const val EV_STATUS = 7
    const val ACCELEROMETER = 20
    const val COMPASS = 21
    const val GYROSCOPE = 22
    const val CAR_LOCATION = 23

    /** Hardware results derived from location data; only shared with an app holding location permission. */
    val LOCATION_DATA_TYPES = setOf(CAR_LOCATION, SPEED)

    /** Subscribed results pushed to apps when the host environment reports fresh car/sensor data. */
    val PUSH_TYPES = setOf(ENERGY_LEVEL, SPEED, ACCELEROMETER, COMPASS, GYROSCOPE, CAR_LOCATION)

    fun build(type: Int, context: Context, env: HostEnvironment): Any? {
        val now = System.currentTimeMillis()
        return when (type) {
            MODEL -> model(now)

            ENERGY_LEVEL -> batteryPercent(context)?.let { percent ->
                EnergyLevel.Builder()
                    .setBatteryPercent(CarValue(percent, now, CarValue.STATUS_SUCCESS))
                    .setFuelPercent(CarValue.UNKNOWN_FLOAT)
                    .setEnergyIsLow(CarValue(percent <= LOW_BATTERY_PERCENT, now, CarValue.STATUS_SUCCESS))
                    .setRangeRemainingMeters(CarValue.UNKNOWN_FLOAT)
                    .setDistanceDisplayUnit(CarValue.UNKNOWN_INTEGER)
                    .setFuelVolumeDisplayUnit(CarValue.UNKNOWN_INTEGER)
                    .build()
            }
            SPEED -> env.carSpeedMps?.let { speed ->
                val value = CarValue(speed, now, CarValue.STATUS_SUCCESS)
                Speed.Builder()
                    .setRawSpeedMetersPerSecond(value)
                    .setDisplaySpeedMetersPerSecond(value)
                    .setSpeedDisplayUnit(CarValue(CarUnit.KILOMETERS_PER_HOUR, now, CarValue.STATUS_SUCCESS))
                    .build()
            }
            ACCELEROMETER -> env.carAccelerometer?.takeIf { it.size >= 3 }?.let { values ->
                val forces: List<Float> = values.take(3)
                Accelerometer(CarValue(forces, now, CarValue.STATUS_SUCCESS))
            }
            COMPASS -> env.carHeading?.let { h ->
                val orientations: List<Float> = listOf(h)
                Compass(CarValue(orientations, now, CarValue.STATUS_SUCCESS))
            }
            GYROSCOPE -> env.carGyroscope?.takeIf { it.size >= 3 }?.let { values ->
                val rotations: List<Float> = values.take(3)
                Gyroscope(CarValue(rotations, now, CarValue.STATUS_SUCCESS))
            }
            CAR_LOCATION -> env.carLocation?.let { loc ->
                location(loc, now)
            }
            else -> null
        }
    }

    private fun location(loc: Location, now: Long) =
        CarHardwareLocation(CarValue(loc, now, CarValue.STATUS_SUCCESS))

    private fun model(now: Long): Model {
        // Build fields are platform types and can be blank/null on some devices; every CarValue
        // is set explicitly (the car-app getters require non-null fields).
        val modelName = (Build.MODEL ?: "").trim()
        val manufacturer = (Build.MANUFACTURER ?: "").trim()
        val device = (Build.DEVICE ?: "").trim()
        val name = modelName.ifEmpty { manufacturer }.ifEmpty { device }
        val nameValue = if (name.isNotEmpty()) CarValue(name, now, CarValue.STATUS_SUCCESS) else CarValue.UNKNOWN_STRING
        val manufacturerValue =
            if (manufacturer.isNotEmpty()) CarValue(manufacturer, now, CarValue.STATUS_SUCCESS) else CarValue.UNKNOWN_STRING
        return Model.Builder()
            .setName(nameValue)
            .setYear(CarValue.UNKNOWN_INTEGER)
            .setManufacturer(manufacturerValue)
            .build()
    }

    /** The phone's battery percentage (0..100) from BatteryManager, else the sticky battery broadcast. */
    private fun batteryPercent(context: Context): Float? {
        val app = context.applicationContext ?: context
        runCatching {
            val bm = app.getSystemService(BatteryManager::class.java)
            val capacity = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            if (capacity in 0..100) return capacity.toFloat()
        }
        val intent = runCatching {
            app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return null
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return null
        return (level * 100f / scale).coerceIn(0f, 100f)
    }

    private const val LOW_BATTERY_PERCENT = 15f
}
