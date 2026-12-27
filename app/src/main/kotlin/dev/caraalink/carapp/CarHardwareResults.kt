package dev.caraalink.carapp

import android.location.Location
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.info.CarHardwareLocation
import androidx.car.app.hardware.info.Compass

/**
 * Car App Library CarInfo/CarSensors results. AutoDeck has no AAP sensor channel in this
 * standalone mode, so the host only answers what Android itself provides: the phone's location
 * and (if available) heading. Everything else is reported as unsupported.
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

    fun build(type: Int, location: Location?, heading: Float?): Any? = when (type) {
        COMPASS -> heading?.let { h ->
            Compass(CarValue(listOf(h), System.currentTimeMillis(), CarValue.STATUS_SUCCESS))
        }
        CAR_LOCATION -> location?.let { loc ->
            CarHardwareLocation(CarValue(loc, System.currentTimeMillis(), CarValue.STATUS_SUCCESS))
        }
        else -> null
    }
}
