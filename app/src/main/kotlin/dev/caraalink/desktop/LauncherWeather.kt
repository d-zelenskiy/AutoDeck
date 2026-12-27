package dev.caraalink.desktop

import android.content.Context
import android.location.Geocoder
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.roundToInt

/** Real weather for the launcher's ENV_SCAN panel from Open-Meteo (no API key needed). */
object LauncherWeather {
    data class Weather(
        val tempC: Double,
        val feelsLikeC: Double,
        val windMs: Double,
        val windDeg: Int,
        val pressureHpa: Double,
        val weatherCode: Int,
        val city: String?,
    ) {
        val windDir: String get() = windDirection(windDeg)
        val pressureMm: Int get() = (pressureHpa * 0.750062).roundToInt()
        val condition: String get() = conditionLabel(weatherCode, tempC)
    }

    fun fetch(context: Context, lat: Double, lon: Double): Weather {
        val url = URL(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,apparent_temperature,wind_speed_10m,wind_direction_10m,surface_pressure,weather_code" +
                "&wind_speed_unit=ms&timezone=auto",
        )
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 12_000
            setRequestProperty("User-Agent", "AutoDeck/Launcher")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val current = JSONObject(text).optJSONObject("current") ?: throw IOException("no current data")
            val temp = current.optDouble("temperature_2m", Double.NaN)
            if (temp.isNaN()) throw IOException("no temperature")
            val city = runCatching {
                @Suppress("DEPRECATION")
                val address = Geocoder(context, Locale.getDefault()).getFromLocation(lat, lon, 1)?.firstOrNull()
                address?.locality ?: address?.subAdminArea
            }.getOrNull()?.takeIf { it.isNotBlank() }
            return Weather(
                tempC = temp,
                feelsLikeC = current.optDouble("apparent_temperature", temp),
                windMs = current.optDouble("wind_speed_10m", 0.0),
                windDeg = current.optInt("wind_direction_10m", 0),
                pressureHpa = current.optDouble("surface_pressure", 1013.0),
                weatherCode = current.optInt("weather_code", -1),
                city = city,
            )
        } finally {
            connection.disconnect()
        }
    }

    fun windDirection(degrees: Int): String {
        val dirs = listOf("С", "СВ", "В", "ЮВ", "Ю", "ЮЗ", "З", "СЗ")
        val normalized = ((degrees % 360) + 360) % 360
        return dirs[(((normalized + 22.5) / 45.0).toInt()) % 8]
    }

    fun conditionLabel(code: Int, tempC: Double): String = when (code) {
        0 -> "ЯСНО"
        1, 2 -> "ОБЛАЧНО"
        3 -> "ПАСМУРНО"
        45, 48 -> "ТУМАН"
        51, 53, 55, 56, 57 -> "МОРОСЬ"
        61, 63, 65, 66, 67 -> "ДОЖДЬ"
        71, 73, 75, 77, 85, 86 -> "СНЕГ"
        80, 81, 82 -> "ЛИВЕНЬ"
        95, 96, 99 -> "ГРОЗА"
        else -> if (tempC <= 0) "МОРОЗ" else "N/A"
    }
}
