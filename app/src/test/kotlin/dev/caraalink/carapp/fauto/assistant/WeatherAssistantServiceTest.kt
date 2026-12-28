package dev.caraalink.carapp.fauto.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherAssistantServiceTest {
    private val forecastJson = """
        {
          "latitude": 55.75,
          "longitude": 37.62,
          "current": {
            "temperature_2m": -1.0,
            "apparent_temperature": -5.0,
            "weather_code": 71,
            "wind_speed_10m": 12.5
          },
          "daily": {
            "temperature_2m_max": [1.0, 2.0],
            "temperature_2m_min": [-4.0, -3.0],
            "weather_code": [73, 61]
          }
        }
    """.trimIndent()

    private val clearJson = """
        {
          "current": {
            "temperature_2m": 5.4,
            "apparent_temperature": 3.0,
            "weather_code": 0,
            "wind_speed_10m": 4.0
          },
          "daily": {
            "temperature_2m_max": [6.0, 7.0],
            "temperature_2m_min": [1.0, 2.0],
            "weather_code": [0, 0]
          }
        }
    """.trimIndent()

    @Test
    fun `wmo codes map to icons descriptions and precipitation`() {
        assertEquals(WeatherIcon.CLEAR, wmoIcon(0))
        assertEquals(WeatherIcon.PARTLY_CLOUDY, wmoIcon(2))
        assertEquals(WeatherIcon.CLOUDY, wmoIcon(3))
        assertEquals(WeatherIcon.FOG, wmoIcon(45))
        assertEquals(WeatherIcon.RAIN, wmoIcon(61))
        assertEquals(WeatherIcon.SNOW, wmoIcon(71))
        assertEquals(WeatherIcon.RAIN, wmoIcon(81))
        assertEquals(WeatherIcon.STORM, wmoIcon(95))
        assertEquals(WeatherIcon.UNKNOWN, wmoIcon(999))

        assertEquals("ясно", wmoDescription(0))
        assertEquals("облачно", wmoDescription(3))
        assertEquals("туман", wmoDescription(48))
        assertEquals("небольшой дождь", wmoDescription(61))
        assertEquals("небольшой снег", wmoDescription(71))
        assertEquals("гроза", wmoDescription(95))
        assertEquals("неизвестно", wmoDescription(-1))

        assertFalse(isPrecipitation(0))
        assertFalse(isPrecipitation(45))
        assertTrue(isPrecipitation(51))
        assertTrue(isPrecipitation(61))
        assertTrue(isPrecipitation(71))
        assertTrue(isPrecipitation(80))
        assertTrue(isPrecipitation(95))
    }

    @Test
    fun `ice warning requires wet weather near freezing`() {
        assertTrue(isIceWarning(71, -2.0))
        assertTrue(isIceWarning(61, 1.5))
        assertTrue(isIceWarning(45, 0.0))
        assertTrue(isIceWarning(71, 10.0, minC = -4.0, maxC = 1.0))
        assertFalse(isIceWarning(61, 10.0))
        assertFalse(isIceWarning(0, -2.0))
        assertFalse(isIceWarning(61, 3.0, minC = 3.0, maxC = 8.0))
    }

    @Test
    fun `degrees pluralization`() {
        assertEquals("градус", degreesWord(1))
        assertEquals("градуса", degreesWord(2))
        assertEquals("градуса", degreesWord(4))
        assertEquals("градусов", degreesWord(5))
        assertEquals("градусов", degreesWord(11))
        assertEquals("градусов", degreesWord(14))
        assertEquals("градус", degreesWord(21))
        assertEquals("градуса", degreesWord(22))
    }

    @Test
    fun `city prepositional form`() {
        assertEquals("Москве", russianPlaceIn("Москва"))
        assertEquals("Казани", russianPlaceIn("Казань"))
        assertEquals("Твери", russianPlaceIn("Тверь"))
        assertEquals("Санкт-Петербурге", russianPlaceIn("Санкт-Петербург"))
        assertEquals("Сочи", russianPlaceIn("Сочи"))
    }

    @Test
    fun `speech today matches natural russian template`() {
        val speech = buildSpeech(
            place = "Москва",
            temperatureC = -2.0,
            apparentC = -5.0,
            description = "небольшой снег",
            weatherCode = 71,
            day = WeatherDay.TODAY,
            askPrecipitation = false,
            iceWarning = true,
        )
        assertEquals(
            "Сегодня в Москве минус 2 градуса, ощущается как минус 5, небольшой снег. На дорогах возможен гололёд.",
            speech,
        )
    }

    @Test
    fun `speech tomorrow uses min and max range`() {
        val speech = buildSpeech(
            place = "Москва",
            temperatureC = -0.5,
            apparentC = -0.5,
            description = "снег",
            weatherCode = 73,
            day = WeatherDay.TOMORROW,
            askPrecipitation = false,
            iceWarning = false,
            minC = -3.0,
            maxC = 2.0,
        )
        assertEquals("Завтра в Москве ожидается от минус 3 до 2 градусов, снег.", speech)
    }

    @Test
    fun `speech precipitation question answers yes or no`() {
        val noRain = buildSpeech(
            place = "Москва",
            temperatureC = 5.0,
            apparentC = 3.0,
            description = "ясно",
            weatherCode = 0,
            day = WeatherDay.TODAY,
            askPrecipitation = true,
            iceWarning = false,
        )
        assertTrue(noRain.contains("Осадков не ожидается."))

        val rain = buildSpeech(
            place = "Москва",
            temperatureC = 10.0,
            apparentC = 8.0,
            description = "дождь",
            weatherCode = 63,
            day = WeatherDay.TODAY,
            askPrecipitation = true,
            iceWarning = false,
        )
        assertTrue(rain.contains("Ожидаются осадки."))
    }

    @Test
    fun `speech for current location omits city`() {
        val speech = buildSpeech(
            place = "Ваше местоположение",
            temperatureC = 4.0,
            apparentC = 2.0,
            description = "облачно",
            weatherCode = 3,
            day = WeatherDay.TODAY,
            askPrecipitation = false,
            iceWarning = false,
        )
        assertEquals("Сейчас 4 градуса, ощущается как 2, облачно.", speech)
    }

    @Test
    fun `parse forecast json today`() {
        val report = parseForecastJson(forecastJson, "Москва", WeatherDay.TODAY, askPrecipitation = false)
        assertEquals("Москва", report.place)
        assertEquals(-1.0, report.temperatureC, 0.001)
        assertEquals(-5.0, report.apparentC, 0.001)
        assertEquals(71, report.weatherCode)
        assertEquals("небольшой снег", report.description)
        assertEquals(WeatherIcon.SNOW, report.icon)
        assertEquals(12.5, report.windKmh, 0.001)
        assertEquals(-4.0, report.minC!!, 0.001)
        assertEquals(1.0, report.maxC!!, 0.001)
        assertEquals(WeatherDay.TODAY, report.day)
        assertTrue(report.precipitation)
        assertTrue(report.iceWarning)
        assertEquals(
            "Сегодня в Москве минус 1 градус, ощущается как минус 5, небольшой снег. На дорогах возможен гололёд.",
            report.speech,
        )
    }

    @Test
    fun `parse forecast json tomorrow uses daily values`() {
        val report = parseForecastJson(forecastJson, "Москва", WeatherDay.TOMORROW, askPrecipitation = true)
        assertEquals(-0.5, report.temperatureC, 0.001)
        assertEquals(-0.5, report.apparentC, 0.001)
        assertEquals(61, report.weatherCode)
        assertEquals("небольшой дождь", report.description)
        assertEquals(WeatherIcon.RAIN, report.icon)
        assertEquals(-3.0, report.minC!!, 0.001)
        assertEquals(2.0, report.maxC!!, 0.001)
        assertEquals(WeatherDay.TOMORROW, report.day)
        assertTrue(report.precipitation)
        assertTrue(report.iceWarning)
        assertEquals(
            "Завтра в Москве ожидается от минус 3 до 2 градусов, небольшой дождь. Ожидаются осадки. На дорогах возможен гололёд.",
            report.speech,
        )
    }

    @Test
    fun `parse clear json has no precipitation or ice`() {
        val report = parseForecastJson(clearJson, "Москва", WeatherDay.TODAY, askPrecipitation = true)
        assertEquals(5.4, report.temperatureC, 0.001)
        assertEquals(3.0, report.apparentC, 0.001)
        assertEquals(WeatherIcon.CLEAR, report.icon)
        assertFalse(report.precipitation)
        assertFalse(report.iceWarning)
        assertNotNull(report.minC)
        assertTrue(report.speech.contains("Осадков не ожидается."))
    }

    @Test
    fun `tomorrow without daily data throws`() {
        val onlyToday = """{"current":{"temperature_2m":1.0,"weather_code":0},"daily":{"temperature_2m_max":[2.0],"temperature_2m_min":[0.0],"weather_code":[0]}}"""
        assertThrows(IllegalArgumentException::class.java) {
            parseForecastJson(onlyToday, "Москва", WeatherDay.TOMORROW, askPrecipitation = false)
        }
    }

    @Test
    fun `city query generates nominative forms preserving original fallback`() {
        fun forms(q: String) = normalizeCityQuery(q)

        assertTrue(forms("Москве").contains("Москва"))
        assertTrue(forms("Москвы").contains("Москва"))
        assertTrue(forms("Москву").contains("Москва"))
        assertTrue(forms("Санкт-Петербурге").contains("Санкт-Петербург"))
        assertTrue(forms("Твери").contains("Тверь"))
        assertTrue(forms("Казани").contains("Казань"))
        assertTrue(forms("Перми").contains("Пермь"))
        assertTrue(forms("Самаре").contains("Самара"))
        assertTrue(forms("Уфе").contains("Уфа"))
        assertTrue(forms("Воронеже").contains("Воронеж"))
        assertTrue(forms("Екатеринбурге").contains("Екатеринбург"))
        assertTrue(forms("Калининграде").contains("Калининград"))
        assertTrue(forms("Нижнем Новгороде").contains("Нижний Новгород"))
        assertTrue(forms("Ростове-на-Дону").contains("Ростов-на-Дону"))
        assertEquals("Сочи", forms("Сочи").last())
        assertEquals("Москве", forms("Москве").last())
        assertTrue(forms("Москве").size <= 6)
        assertTrue(forms("Нижнем Новгороде").size <= 6)
        assertTrue(forms("  ").isEmpty())
    }

    @Test
    fun `geocode selection rejects wrong nearby names`() {
        val moscowForms = normalizeCityQuery("Москве")
        val wrong = GeocodeCandidate("Москверо", 55.0, 37.0, "RU", "PPL", 1000)
        assertNull(selectGeocodeCandidate(moscowForms, listOf(wrong), originalQuery = "Москве"))

        val tverForms = normalizeCityQuery("Твери")
        val fake = GeocodeCandidate("Тверия", 55.0, 37.0, "RU", "PPL", 1000)
        assertNull(selectGeocodeCandidate(tverForms, listOf(fake), originalQuery = "Твери"))

        val real = GeocodeCandidate("Тверь", 56.85, 35.9, "RU", "PPLA", 400_000)
        assertEquals(real, selectGeocodeCandidate(tverForms, listOf(real), originalQuery = "Твери"))
    }

    @Test
    fun `geocode selection prefers exact then RU then feature code and population`() {
        val forms = normalizeCityQuery("Москве")
        val exactOther = GeocodeCandidate("Москва", 55.0, 37.0, "KZ", "PPLC", 1_000_000)
        val exactRuVillage = GeocodeCandidate("Москва", 55.1, 37.1, "RU", "PPL", 100)
        val exactRuCapital = GeocodeCandidate("Москва", 55.75, 37.62, "RU", "PPLC", 12_000_000)
        val exactRuSmall = GeocodeCandidate("Москва", 55.2, 37.2, "RU", "PPLA", 50_000)

        assertEquals(
            exactRuCapital,
            selectGeocodeCandidate(forms, listOf(exactOther, exactRuVillage, exactRuCapital, exactRuSmall), "Москве"),
        )
        assertEquals(
            exactRuVillage,
            selectGeocodeCandidate(forms, listOf(exactOther, exactRuVillage), "Москве"),
        )
    }

    @Test
    fun `geocode result parser reads metadata and normalizes hyphenated names`() {
        val json = """
            {"results":[
              {"name":"Санкт-Петербург","latitude":59.93,"longitude":30.36,"country_code":"RU","feature_code":"PPLA","population":5600000},
              {"name":"Санкт Петербург","latitude":59.0,"longitude":30.0,"country_code":"US","feature_code":"PPL","population":10}
            ]}
        """.trimIndent()
        val parsed = parseGeocodeResults(json)
        assertEquals(2, parsed.size)
        assertEquals("RU", parsed[0].countryCode)
        assertEquals("PPLA", parsed[0].featureCode)
        assertEquals(5_600_000L, parsed[0].population)

        val forms = normalizeCityQuery("Санкт-Петербурге")
        val chosen = selectGeocodeCandidate(forms, parsed, originalQuery = "Санкт-Петербурге")
        assertEquals(parsed[0], chosen)
    }

    @Test
    fun `english wmo descriptions and speech`() {
        assertEquals("light snow", wmoDescription(71, "en"))
        assertEquals("clear", wmoDescription(0, "en"))
        assertEquals("ясно", wmoDescription(0))

        val speech = buildSpeech(
            place = "Moscow",
            temperatureC = -2.0,
            apparentC = -5.0,
            description = "light snow",
            weatherCode = 71,
            day = WeatherDay.TODAY,
            askPrecipitation = false,
            iceWarning = true,
            language = "en",
        )
        assertEquals("Today in Moscow -2 degrees, feels like -5, light snow. Roads may be icy.", speech)

        val noRain = buildSpeech(
            place = "Moscow",
            temperatureC = 5.0,
            apparentC = 3.0,
            description = "clear",
            weatherCode = 0,
            day = WeatherDay.TODAY,
            askPrecipitation = true,
            iceWarning = false,
            language = "en",
        )
        assertTrue(noRain.contains("No precipitation is expected."))

        val near = buildSpeech(
            place = "Near you",
            temperatureC = 4.0,
            apparentC = 2.0,
            description = "overcast",
            weatherCode = 3,
            day = WeatherDay.TODAY,
            askPrecipitation = false,
            iceWarning = false,
            language = "en",
        )
        assertEquals("Right now 4 degrees, feels like 2, overcast.", near)
    }

    @Test
    fun `parse forecast json english localization`() {
        val report = parseForecastJson(forecastJson, "Moscow", WeatherDay.TODAY, false, language = "en")
        assertEquals("light snow", report.description)
        assertEquals(
            "Today in Moscow -1 degree, feels like -5, light snow. Roads may be icy.",
            report.speech,
        )
        val tomorrow = parseForecastJson(forecastJson, "Moscow", WeatherDay.TOMORROW, false, language = "en")
        assertEquals("light rain", tomorrow.description)
        assertEquals(
            "Tomorrow in Moscow from -3 to 2 degrees, light rain. Roads may be icy.",
            tomorrow.speech,
        )
    }

    @Test
    fun `russian speech for near you label omits city`() {
        val speech = buildSpeech(
            place = "Рядом с вами",
            temperatureC = 4.0,
            apparentC = 2.0,
            description = "облачно",
            weatherCode = 3,
            day = WeatherDay.TODAY,
            askPrecipitation = false,
            iceWarning = false,
        )
        assertEquals("Сейчас 4 градуса, ощущается как 2, облачно.", speech)
    }
}
