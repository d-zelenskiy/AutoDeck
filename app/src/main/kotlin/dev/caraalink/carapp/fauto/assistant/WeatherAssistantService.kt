package dev.caraalink.carapp.fauto.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import dev.caraalink.settings.AppLocale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.function.Consumer
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt

enum class WeatherIcon { CLEAR, CLOUDY, PARTLY_CLOUDY, FOG, RAIN, SNOW, STORM, UNKNOWN }

data class WeatherReport(
    val place: String,
    val temperatureC: Double,
    val apparentC: Double,
    val weatherCode: Int,
    val description: String,
    val icon: WeatherIcon,
    val windKmh: Double,
    val minC: Double?,
    val maxC: Double?,
    val day: WeatherDay,
    val precipitation: Boolean,
    val iceWarning: Boolean,
    val speech: String,
)

sealed interface WeatherResult {
    data class Success(val report: WeatherReport) : WeatherResult
    data object NoNetwork : WeatherResult
    data class CityNotFound(val city: String) : WeatherResult
    data class Error(val message: String) : WeatherResult
}

data class GeoLocation(val latitude: Double, val longitude: Double, val place: String? = null)

// ---------------------------------------------------------------------------
// Pure WMO helpers (testable without Android)
// ---------------------------------------------------------------------------

fun wmoIcon(code: Int): WeatherIcon = when (code) {
    0 -> WeatherIcon.CLEAR
    1, 2 -> WeatherIcon.PARTLY_CLOUDY
    3 -> WeatherIcon.CLOUDY
    45, 48 -> WeatherIcon.FOG
    in 51..67 -> WeatherIcon.RAIN
    in 71..77 -> WeatherIcon.SNOW
    in 80..82 -> WeatherIcon.RAIN
    85, 86 -> WeatherIcon.SNOW
    in 95..99 -> WeatherIcon.STORM
    else -> WeatherIcon.UNKNOWN
}

fun isPrecipitation(code: Int): Boolean =
    code in 51..67 || code in 71..77 || code in 80..86 || code in 95..99

fun wmoDescription(code: Int, language: String = "ru"): String =
    if (language == "en") wmoDescriptionEn(code) else wmoDescriptionRu(code)

private fun wmoDescriptionRu(code: Int): String = when (code) {
    0 -> "ясно"
    1 -> "преимущественно ясно"
    2 -> "переменная облачность"
    3 -> "облачно"
    45, 48 -> "туман"
    51 -> "небольшая морось"
    53 -> "морось"
    55 -> "сильная морось"
    56, 57 -> "ледяная морось"
    61 -> "небольшой дождь"
    63 -> "дождь"
    65 -> "сильный дождь"
    66, 67 -> "ледяной дождь"
    71 -> "небольшой снег"
    73 -> "снег"
    75 -> "сильный снег"
    77 -> "снежные зерна"
    80 -> "небольшой ливень"
    81 -> "ливень"
    82 -> "сильный ливень"
    85 -> "небольшой снегопад"
    86 -> "сильный снегопад"
    95 -> "гроза"
    96, 99 -> "гроза с градом"
    else -> "неизвестно"
}

private fun wmoDescriptionEn(code: Int): String = when (code) {
    0 -> "clear"
    1 -> "mainly clear"
    2 -> "partly cloudy"
    3 -> "overcast"
    45, 48 -> "fog"
    51 -> "light drizzle"
    53 -> "drizzle"
    55 -> "dense drizzle"
    56, 57 -> "freezing drizzle"
    61 -> "light rain"
    63 -> "rain"
    65 -> "heavy rain"
    66, 67 -> "freezing rain"
    71 -> "light snow"
    73 -> "snow"
    75 -> "heavy snow"
    77 -> "snow grains"
    80 -> "light rain showers"
    81 -> "rain showers"
    82 -> "violent rain showers"
    85 -> "light snow showers"
    86 -> "heavy snow showers"
    95 -> "thunderstorm"
    96, 99 -> "thunderstorm with hail"
    else -> "unknown"
}

/** Ice is possible when precipitation/fog coincides with temperatures around freezing. */
fun isIceWarning(
    weatherCode: Int,
    temperatureC: Double,
    minC: Double? = null,
    maxC: Double? = null,
): Boolean {
    val wet = isPrecipitation(weatherCode) || wmoIcon(weatherCode) == WeatherIcon.FOG
    if (!wet) return false
    if (temperatureC in -3.0..2.0) return true
    if (minC != null && maxC != null) return minC <= 2.0 && maxC >= -3.0
    if (minC != null) return minC in -3.0..2.0
    if (maxC != null) return maxC in -3.0..2.0
    return false
}

fun degreesWord(n: Int): String {
    val a = abs(n) % 100
    if (a in 11..14) return "градусов"
    return when (a % 10) {
        1 -> "градус"
        2, 3, 4 -> "градуса"
        else -> "градусов"
    }
}

private fun formatNumber(value: Double): String {
    val n = value.roundToInt()
    return if (n < 0) "минус ${abs(n)}" else n.toString()
}

private fun formatDegrees(value: Double): String {
    val n = value.roundToInt()
    return "${formatNumber(value)} ${degreesWord(n)}"
}

private fun degreesRangeWord(n: Int): String {
    val a = abs(n) % 100
    if (a in 11..14) return "градусов"
    return if (a % 10 == 1) "градуса" else "градусов"
}

/** Candidate nominative city forms for a Russian locative/inflected query, original last. */
fun normalizeCityQuery(raw: String): List<String> {
    val original = raw.trim().replace(Regex("\\s+"), " ")
    if (original.isEmpty()) return emptyList()
    val words = original.split(' ')
    val lastWord = words.last()
    val prefixWords = words.dropLast(1)
    val lastForms = wordCityForms(lastWord)

    val prefixVariants: List<List<String>> = if (prefixWords.isEmpty()) {
        listOf(emptyList())
    } else {
        var combos = listOf(emptyList<String>())
        for (w in prefixWords) {
            val options = (adjectiveNominativeForms(w) + w).distinctBy { it.lowercase(Locale.ROOT) }
            combos = combos.flatMap { base -> options.map { base + it } }.take(4)
        }
        combos
    }

    val out = LinkedHashMap<String, String>()
    fun add(candidate: String) {
        val t = candidate.trim()
        if (t.isEmpty()) return
        val key = t.lowercase(Locale.ROOT)
        if (!out.containsKey(key)) out[key] = t
    }
    for (prefix in prefixVariants) {
        for (last in lastForms) {
            add((prefix + last).joinToString(" "))
        }
    }
    val result = out.values.take(5).toMutableList()
    if (result.none { it.equals(original, ignoreCase = true) }) result += original
    return result
}

private fun simpleCityForms(word: String): List<String> {
    val lower = word.lowercase(Locale.ROOT)
    val out = mutableListOf<String>()
    fun add(drop: Int, suffix: String) {
        if (word.length > drop) {
            val stem = word.dropLast(drop)
            if (stem.isNotEmpty()) out += stem + suffix
        }
    }
    when {
        lower.endsWith("ии") -> add(2, "ия")
        lower.endsWith("е") -> { add(1, ""); add(1, "а"); add(1, "я") }
        lower.endsWith("ы") -> { add(1, "а"); add(1, "") }
        lower.endsWith("у") -> { add(1, "а"); add(1, "я") }
        lower.endsWith("ю") -> { add(1, "я"); add(1, "а") }
        lower.endsWith("и") -> { add(1, "ь"); add(1, "а") }
        lower.endsWith("ах") || lower.endsWith("ях") -> { add(2, "и"); add(2, "а"); add(2, "я") }
        lower.endsWith("ом") -> { add(2, ""); add(2, "ий"); add(2, "ый") }
        lower.endsWith("ем") -> { add(2, ""); add(2, "ий"); add(2, "ый") }
    }
    return out.filter { it.length >= 2 && !it.equals(word, ignoreCase = true) }
        .distinctBy { it.lowercase(Locale.ROOT) }
}

private fun wordCityForms(word: String): List<String> {
    if (!word.contains('-')) return simpleCityForms(word)
    val parts = word.split('-')
    val out = mutableListOf<String>()
    for (i in parts.indices) {
        for (form in simpleCityForms(parts[i])) {
            val mutated = parts.toMutableList()
            mutated[i] = form
            out += mutated.joinToString("-")
        }
    }
    return out.distinctBy { it.lowercase(Locale.ROOT) }
}

private fun adjectiveNominativeForms(word: String): List<String> {
    if (word.contains('-')) return emptyList()
    val lower = word.lowercase(Locale.ROOT)
    val out = mutableListOf<String>()
    fun add(drop: Int, suffix: String) {
        if (word.length > drop) {
            val stem = word.dropLast(drop)
            if (stem.isNotEmpty()) out += stem + suffix
        }
    }
    when {
        lower.endsWith("ом") -> { add(2, "ий"); add(2, "ый") }
        lower.endsWith("ем") -> { add(2, "ий"); add(2, "ый") }
    }
    return out.distinctBy { it.lowercase(Locale.ROOT) }
}

data class GeocodeCandidate(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val countryCode: String? = null,
    val featureCode: String? = null,
    val population: Long = 0L,
)

/** Parses Open-Meteo geocoding results; exposed for unit tests. */
fun parseGeocodeResults(json: String): List<GeocodeCandidate> {
    val results = JSONObject(json).optJSONArray("results") ?: return emptyList()
    val out = mutableListOf<GeocodeCandidate>()
    for (i in 0 until results.length()) {
        val o = results.optJSONObject(i) ?: continue
        val name = o.optString("name").trim()
        val lat = o.optDouble("latitude", Double.NaN)
        val lon = o.optDouble("longitude", Double.NaN)
        if (name.isEmpty() || lat.isNaN() || lon.isNaN()) continue
        out += GeocodeCandidate(
            name = name,
            latitude = lat,
            longitude = lon,
            countryCode = o.optString("country_code").takeIf { it.isNotBlank() },
            featureCode = o.optString("feature_code").takeIf { it.isNotBlank() },
            population = o.optLong("population", 0L),
        )
    }
    return out
}

private fun normalizeGeoName(name: String): String = name
    .lowercase(Locale.ROOT)
    .replace('ё', 'е')
    .replace(Regex("[^\\p{L}\\p{N}]+"), "")

private fun String.hasCyrillic(): Boolean = any { it in '\u0400'..'\u04FF' }

private fun featureRank(code: String?): Int = when (code?.uppercase(Locale.ROOT)) {
    "PPLC" -> 5
    "PPLA" -> 4
    "PPLA2" -> 3
    "PPL" -> 2
    "PPLA3", "PPLA4" -> 1
    else -> 0
}

private fun levenshteinDistance(a: String, b: String): Int {
    if (a == b) return 0
    if (a.isEmpty()) return b.length
    if (b.isEmpty()) return a.length
    var prev = IntArray(b.length + 1) { it }
    var curr = IntArray(b.length + 1)
    for (i in 1..a.length) {
        curr[0] = i
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
        }
        val tmp = prev
        prev = curr
        curr = tmp
    }
    return prev[b.length]
}

private fun nameMatchLevel(queryForms: List<String>, resultName: String, originalNormalized: String?): Int {
    val rn = normalizeGeoName(resultName)
    if (rn.isEmpty()) return 0
    val forms = queryForms.map { normalizeGeoName(it) }.filter { it.isNotEmpty() }.distinct()
    if (forms.isEmpty()) return 0
    if (forms.any { it == rn }) return 3 // exact match preferred
    var best = 0
    for (form in forms) {
        // The original (possibly inflected) query is only an exact fallback: e.g. "Твери"
        // must not fuzzy-match "Тверия", nor "Москве" match "Москверо".
        if (originalNormalized != null && form == originalNormalized) continue
        val maxLen = maxOf(form.length, rn.length)
        if (maxLen < 5) continue
        val limit = if (maxLen >= 9) 2 else 1
        if (kotlin.math.abs(form.length - rn.length) > limit) continue
        val distance = levenshteinDistance(form, rn)
        if (distance <= limit) {
            val level = if (distance == 1) 2 else 1
            if (level > best) best = level
        }
    }
    return best
}

private fun isExactGeoNameMatch(queryForms: List<String>, resultName: String): Boolean {
    val rn = normalizeGeoName(resultName)
    if (rn.isEmpty()) return false
    return queryForms.any { normalizeGeoName(it) == rn }
}

private data class RankedGeocode(val candidate: GeocodeCandidate, val match: Int)

/**
 * Picks the best geocoding result among validated name matches:
 * exact name first, then RU for Cyrillic queries, then feature code, then population.
 */
fun selectGeocodeCandidate(
    queryForms: List<String>,
    results: List<GeocodeCandidate>,
    originalQuery: String? = null,
): GeocodeCandidate? {
    if (queryForms.isEmpty() || results.isEmpty()) return null
    // normalizeCityQuery() keeps the original query as its last fallback entry.
    val originalNorm = (originalQuery ?: queryForms.lastOrNull())?.let { normalizeGeoName(it) }
    val preferRu = queryForms.any { it.hasCyrillic() } || originalQuery?.hasCyrillic() == true
    return results.mapNotNull { c ->
        val match = nameMatchLevel(queryForms, c.name, originalNorm)
        if (match <= 0) null else RankedGeocode(c, match)
    }.sortedWith(
        compareByDescending<RankedGeocode> { it.match }
            .thenByDescending { if (preferRu && it.candidate.countryCode.equals("RU", ignoreCase = true)) 1 else 0 }
            .thenByDescending { featureRank(it.candidate.featureCode) }
            .thenByDescending { it.candidate.population },
    ).firstOrNull()?.candidate
}

/** Simple Russian prepositional form for a city name: Москва -> Москве, Казань -> Казани. */
fun russianPlaceIn(place: String): String {
    val p = place.trim()
    if (p.isEmpty()) return p
    if (!p.first().isCyrillic()) return p
    val lower = p.lowercase(Locale.ROOT)
    val stem: String
    val suffix: String
    when {
        lower.endsWith("ия") -> { stem = p.dropLast(2); suffix = "ии" }
        lower.endsWith("а") || lower.endsWith("я") -> { stem = p.dropLast(1); suffix = "е" }
        lower.endsWith("ь") -> { stem = p.dropLast(1); suffix = "и" }
        lower.endsWith("и") || lower.endsWith("ы") || lower.endsWith("у") ||
            lower.endsWith("ю") || lower.endsWith("о") || lower.endsWith("е") -> return p
        else -> { stem = p; suffix = "е" }
    }
    return stem + suffix
}

private fun Char.isCyrillic(): Boolean = this in '\u0400'..'\u04FF'

/**
 * Builds the natural TTS summary for a report (Russian by default, English when
 * [language] is "en"). Kept pure so phrasing and degree pluralization can be tested on the JVM.
 */
fun buildSpeech(
    place: String,
    temperatureC: Double,
    apparentC: Double,
    description: String,
    weatherCode: Int,
    day: WeatherDay,
    askPrecipitation: Boolean,
    iceWarning: Boolean,
    minC: Double? = null,
    maxC: Double? = null,
    language: String = "ru",
): String {
    if (language == "en") {
        return buildSpeechEn(
            place, temperatureC, apparentC, description, weatherCode, day,
            askPrecipitation, iceWarning, minC, maxC,
        )
    }
    val specialPlace = place.isBlank() || place.contains("местоположен", ignoreCase = true) ||
        place.equals("Рядом с вами", ignoreCase = true) || place.equals("Near you", ignoreCase = true)
    val inPlace = if (specialPlace) "" else " в ${russianPlaceIn(place)}"
    val descPart = if (description.isBlank() || description == "неизвестно") "" else ", $description"
    val sb = StringBuilder()
    if (day == WeatherDay.TOMORROW) {
        sb.append("Завтра").append(inPlace).append(" ожидается ")
        if (minC != null && maxC != null) {
            sb.append("от ").append(formatNumber(minC)).append(" до ").append(formatNumber(maxC))
                .append(' ').append(degreesRangeWord(maxC.roundToInt()))
        } else {
            sb.append(formatDegrees(temperatureC))
        }
    } else {
        sb.append(if (specialPlace) "Сейчас" else "Сегодня").append(inPlace)
            .append(' ').append(formatDegrees(temperatureC))
            .append(", ощущается как ").append(formatNumber(apparentC))
    }
    sb.append(descPart).append('.')
    if (askPrecipitation) {
        if (isPrecipitation(weatherCode)) sb.append(" Ожидаются осадки.")
        else sb.append(" Осадков не ожидается.")
    }
    if (iceWarning) sb.append(" На дорогах возможен гололёд.")
    return sb.toString()
}

private fun degreesWordEn(n: Int): String {
    val a = abs(n) % 100
    val last = a % 10
    return if (last == 1 && a != 11) "degree" else "degrees"
}

private fun formatDegreesEn(value: Double): String {
    val n = value.roundToInt()
    return "$n ${degreesWordEn(n)}"
}

private fun buildSpeechEn(
    place: String,
    temperatureC: Double,
    apparentC: Double,
    description: String,
    weatherCode: Int,
    day: WeatherDay,
    askPrecipitation: Boolean,
    iceWarning: Boolean,
    minC: Double?,
    maxC: Double?,
): String {
    val specialPlace = place.isBlank() || place.contains("местоположен", ignoreCase = true) ||
        place.equals("Рядом с вами", ignoreCase = true) || place.equals("Near you", ignoreCase = true) ||
        place.equals("Your location", ignoreCase = true)
    val inPlace = if (specialPlace) "" else " in ${place.trim()}"
    val descPart = if (description.isBlank() || description == "unknown" || description == "неизвестно") "" else ", $description"
    val sb = StringBuilder()
    if (day == WeatherDay.TOMORROW) {
        sb.append("Tomorrow").append(inPlace).append(' ')
        if (minC != null && maxC != null) {
            sb.append("from ").append(minC.roundToInt()).append(" to ").append(maxC.roundToInt())
                .append(' ').append(degreesWordEn(maxC.roundToInt()))
        } else {
            sb.append(formatDegreesEn(temperatureC))
        }
    } else {
        sb.append(if (specialPlace) "Right now" else "Today").append(inPlace)
            .append(' ').append(formatDegreesEn(temperatureC))
            .append(", feels like ").append(apparentC.roundToInt())
    }
    sb.append(descPart).append('.')
    if (askPrecipitation) {
        if (isPrecipitation(weatherCode)) sb.append(" Precipitation is expected.")
        else sb.append(" No precipitation is expected.")
    }
    if (iceWarning) sb.append(" Roads may be icy.")
    return sb.toString()
}

private fun nullableDouble(array: JSONArray?, index: Int): Double? {
    if (array == null || index >= array.length() || array.isNull(index)) return null
    val v = array.optDouble(index, Double.NaN)
    return if (v.isNaN()) null else v
}

private fun nullableInt(array: JSONArray?, index: Int): Int? {
    if (array == null || index >= array.length() || array.isNull(index)) return null
    return array.optInt(index, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }
}

private fun optDouble(obj: JSONObject?, key: String): Double? {
    if (obj == null || !obj.has(key) || obj.isNull(key)) return null
    val v = obj.optDouble(key, Double.NaN)
    return if (v.isNaN()) null else v
}

/** Parses an Open-Meteo forecast response into a [WeatherReport]; throws on malformed JSON. */
fun parseForecastJson(
    json: String,
    place: String,
    day: WeatherDay,
    askPrecipitation: Boolean,
    language: String = "ru",
): WeatherReport {
    val root = JSONObject(json)
    val current = root.optJSONObject("current")
    val daily = root.optJSONObject("daily")
    val idx = if (day == WeatherDay.TOMORROW) 1 else 0

    val minC = nullableDouble(daily?.optJSONArray("temperature_2m_min"), idx)
    val maxC = nullableDouble(daily?.optJSONArray("temperature_2m_max"), idx)
    val dailyCode = nullableInt(daily?.optJSONArray("weather_code"), idx)
    val currentTemp = optDouble(current, "temperature_2m")
    val currentApparent = optDouble(current, "apparent_temperature")
    val currentCode = current?.optInt("weather_code", Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }
    val wind = optDouble(current, "wind_speed_10m") ?: 0.0

    val temperature: Double
    val apparent: Double
    val code: Int
    if (day == WeatherDay.TOMORROW) {
        require(minC != null && maxC != null) { "Нет данных о погоде на завтра" }
        temperature = (minC + maxC) / 2.0
        apparent = temperature
        code = dailyCode ?: currentCode ?: 0
    } else {
        val average = if (minC != null && maxC != null) (minC + maxC) / 2.0 else null
        temperature = currentTemp ?: average ?: throw IllegalArgumentException("Нет данных о температуре")
        apparent = currentApparent ?: temperature
        code = currentCode ?: dailyCode ?: 0
    }
    val description = wmoDescription(code, language)
    val icon = wmoIcon(code)
    val ice = isIceWarning(code, temperature, minC, maxC)
    val speech = buildSpeech(
        place = place,
        temperatureC = temperature,
        apparentC = apparent,
        description = description,
        weatherCode = code,
        day = day,
        askPrecipitation = askPrecipitation,
        iceWarning = ice,
        minC = minC,
        maxC = maxC,
        language = language,
    )
    return WeatherReport(
        place = place,
        temperatureC = temperature,
        apparentC = apparent,
        weatherCode = code,
        description = description,
        icon = icon,
        windKmh = wind,
        minC = minC,
        maxC = maxC,
        day = day,
        precipitation = isPrecipitation(code),
        iceWarning = ice,
        speech = speech,
    )
}

// ---------------------------------------------------------------------------
// Android service
// ---------------------------------------------------------------------------

/**
 * Fetches current weather/forecast from Open-Meteo for a city or the phone's location.
 * No API key and no Play Services dependency (Device Huawei/Geely friendly).
 */
class WeatherAssistantService(private val context: Context) {
    private sealed interface GeoOutcome {
        data class Found(val location: GeoLocation) : GeoOutcome
        data object NotFound : GeoOutcome
        data object NoNetwork : GeoOutcome
        data class Failed(val message: String) : GeoOutcome
    }

    suspend fun forecast(
        city: String?,
        day: WeatherDay = WeatherDay.TODAY,
        askPrecipitation: Boolean = false,
    ): WeatherResult {
        val language = resolveLanguage()
        val location: GeoLocation = if (city.isNullOrBlank()) {
            currentLocation() ?: return WeatherResult.Error(
                if (language == "en") "Could not determine location" else "Не удалось определить местоположение",
            )
        } else {
            when (val geo = withContext(Dispatchers.IO) { geocodeCity(city.trim(), language) }) {
                is GeoOutcome.Found -> geo.location
                is GeoOutcome.NotFound -> return WeatherResult.CityNotFound(city)
                is GeoOutcome.NoNetwork -> return WeatherResult.NoNetwork
                is GeoOutcome.Failed -> return WeatherResult.Error(geo.message)
            }
        }
        val label = location.place?.takeIf { it.isNotBlank() }
            ?: (if (language == "en") "Near you" else "Рядом с вами")
        return withContext(Dispatchers.IO) {
            try {
                val json = httpGet(forecastUrl(location))
                val report = parseForecastJson(json, label, day, askPrecipitation, language)
                WeatherResult.Success(report)
            } catch (e: IOException) {
                WeatherResult.NoNetwork
            } catch (e: Exception) {
                WeatherResult.Error(
                    e.message ?: (if (language == "en") "Could not load forecast" else "Не удалось получить прогноз"),
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun currentLocation(): GeoLocation? = withContext(Dispatchers.IO) {
        val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return@withContext null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return@withContext null
        val candidates = listOf(
            LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER,
        ).mapNotNull { provider -> runCatching { lm.getLastKnownLocation(provider) }.getOrNull() }
        val fresh = candidates.maxByOrNull { it.time }
            ?.takeIf { System.currentTimeMillis() - it.time <= 10 * 60_000L }
        // API 30+ asks for a fresh fix; API 29 or a timed-out request falls back to the
        // newest last-known fix even if it is older than 10 minutes, instead of giving up.
        val location = fresh ?: requestSingleLocation(lm) ?: candidates.maxByOrNull { it.time }
        location?.let {
            GeoLocation(
                latitude = it.latitude,
                longitude = it.longitude,
                place = reversePlaceNameWithTimeout(it.latitude, it.longitude),
            )
        }
    }

    private suspend fun requestSingleLocation(lm: LocationManager): Location? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val provider = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
            ?: return null
        return withTimeoutOrNull(2500) {
            suspendCancellableCoroutine<Location?> { cont ->
                val signal = CancellationSignal()
                var resumed = false
                fun finish(loc: Location?) {
                    if (!resumed && cont.isActive) {
                        resumed = true
                        cont.resume(loc)
                    }
                }
                cont.invokeOnCancellation { runCatching { signal.cancel() } }
                try {
                    lm.getCurrentLocation(
                        provider,
                        signal,
                        context.mainExecutor,
                        Consumer<Location> { loc -> finish(loc) },
                    )
                } catch (e: SecurityException) {
                    finish(null)
                } catch (e: Exception) {
                    finish(null)
                }
            }
        }
    }

    private fun resolveLanguage(): String {
        val tag = runCatching { AppLocale.language(context) }.getOrDefault(AppLocale.SYSTEM)
        if (tag.startsWith("en", ignoreCase = true)) return "en"
        if (tag.startsWith("ru", ignoreCase = true)) return "ru"
        val systemLang = runCatching { context.resources.configuration.locales[0].language }.getOrNull()
            ?: Locale.getDefault().language
        return if (systemLang.startsWith("en", ignoreCase = true)) "en" else "ru"
    }

    private suspend fun reversePlaceNameWithTimeout(latitude: Double, longitude: Double): String? {
        val language = resolveLanguage()
        val deferred = CoroutineScope(Dispatchers.IO).async {
            reversePlaceName(latitude, longitude, language)
        }
        return try {
            withTimeoutOrNull(1500) { deferred.await() }
        } finally {
            if (deferred.isActive) deferred.cancel()
        }
    }

    private fun reversePlaceName(latitude: Double, longitude: Double, language: String): String? = runCatching {
        @Suppress("DEPRECATION")
        val address = Geocoder(context, Locale.forLanguageTag(language)).getFromLocation(latitude, longitude, 1)?.firstOrNull()
        address?.locality ?: address?.subAdminArea ?: address?.adminArea
    }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun geocodeCity(city: String, language: String): GeoOutcome {
        val forms = normalizeCityQuery(city)
        if (forms.isEmpty()) return GeoOutcome.NotFound
        val collected = mutableListOf<GeocodeCandidate>()
        try {
            for (form in forms) {
                val encoded = URLEncoder.encode(form, "UTF-8")
                val url = URL(
                    "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=10&language=$language&format=json",
                )
                val text = httpGet(url)
                collected += parseGeocodeResults(text)
                val selected = selectGeocodeCandidate(forms, collected, originalQuery = city) ?: continue
                val exactRu = selected.countryCode.equals("RU", ignoreCase = true) &&
                    isExactGeoNameMatch(forms, selected.name)
                if (exactRu && (selected.featureCode.equals("PPLC", ignoreCase = true) ||
                        featureRank(selected.featureCode) >= 3)
                ) {
                    break
                }
            }
        } catch (e: IOException) {
            return GeoOutcome.NoNetwork
        } catch (e: Exception) {
            return GeoOutcome.Failed(e.message ?: "Не удалось найти город")
        }
        val selected = selectGeocodeCandidate(forms, collected, originalQuery = city)
            ?: return GeoOutcome.NotFound
        return GeoOutcome.Found(
            GeoLocation(selected.latitude, selected.longitude, selected.name.takeIf { it.isNotBlank() } ?: city),
        )
    }

    private fun forecastUrl(location: GeoLocation): URL {
        val lat = String.format(Locale.ROOT, "%.4f", location.latitude)
        val lon = String.format(Locale.ROOT, "%.4f", location.longitude)
        return URL(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m" +
                "&daily=temperature_2m_max,temperature_2m_min,weather_code" +
                "&timezone=auto&forecast_days=2",
        )
    }

    @Throws(IOException::class)
    private fun httpGet(url: URL): String {
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 3500
            readTimeout = 3500
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "AutoDeck/Voice")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
