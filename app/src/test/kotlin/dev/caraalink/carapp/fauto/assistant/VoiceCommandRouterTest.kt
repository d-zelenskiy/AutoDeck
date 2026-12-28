package dev.caraalink.carapp.fauto.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandRouterTest {
    @Test
    fun `normalize folds case yo punctuation spaces and fillers`() {
        assertEquals("поехали домой", VoiceCommandRouter.normalize("  Поехали, домой! "))
        assertEquals("еще раз", VoiceCommandRouter.normalize("Ещё... раз"))
        assertEquals("what s the weather", VoiceCommandRouter.normalize("What's the weather?"))
        assertEquals("поехали домой", VoiceCommandRouter.normalize("Пожалуйста, Алиса, поехали домой"))
    }

    @Test
    fun `reply triggers preserve text case and punctuation`() {
        assertEquals(
            VoiceIntent.Reply("что буду через 10 минут!"),
            VoiceCommandRouter.route("Ответь, что буду через 10 минут!"),
        )
        assertEquals(
            VoiceIntent.Reply("Ок, скоро буду"),
            VoiceCommandRouter.route("напиши в ответ: Ок, скоро буду"),
        )
        assertEquals(
            VoiceIntent.Reply("Я приеду."),
            VoiceCommandRouter.route("ответить Я приеду."),
        )
        assertEquals(
            VoiceIntent.Reply("Привет!"),
            VoiceCommandRouter.route("напиши Привет!"),
        )
        assertEquals(
            VoiceIntent.Reply("On my way"),
            VoiceCommandRouter.route("Reply: On my way"),
        )
        assertTrue(VoiceCommandRouter.route("ответь") is VoiceIntent.Unknown)
    }

    @Test
    fun `call triggers extract contact query preserving case`() {
        assertEquals(VoiceIntent.Call("Маме"), VoiceCommandRouter.route("Позвони Маме"))
        assertEquals(VoiceIntent.Call("Ивану Петрову"), VoiceCommandRouter.route("набери Ивану Петрову"))
        assertEquals(VoiceIntent.Call("диспетчеру"), VoiceCommandRouter.route("вызов диспетчеру"))
        assertEquals(VoiceIntent.Call("John Smith"), VoiceCommandRouter.route("call John Smith"))
        assertEquals(VoiceIntent.Call("123"), VoiceCommandRouter.route("позвони по номеру 123"))
    }

    @Test
    fun `weather ru today tomorrow city and precipitation`() {
        assertEquals(
            VoiceIntent.Weather(null, WeatherDay.TODAY, false),
            VoiceCommandRouter.route("Какая погода?"),
        )
        assertEquals(
            VoiceIntent.Weather("Москве", WeatherDay.TODAY, false),
            VoiceCommandRouter.route("погода в Москве"),
        )
        assertEquals(
            VoiceIntent.Weather("Санкт-Петербурге", WeatherDay.TOMORROW, false),
            VoiceCommandRouter.route("Погода на завтра в Санкт-Петербурге"),
        )
        assertEquals(
            VoiceIntent.Weather(null, WeatherDay.TOMORROW, true),
            VoiceCommandRouter.route("Будет ли дождь завтра?"),
        )
        assertEquals(
            VoiceIntent.Weather(null, WeatherDay.TODAY, true),
            VoiceCommandRouter.route("будет ли гололёд"),
        )
        assertEquals(
            VoiceIntent.Weather(null, WeatherDay.TODAY, false),
            VoiceCommandRouter.route("Сколько градусов?"),
        )
        assertEquals(
            VoiceIntent.Weather("Москве", WeatherDay.TODAY, false),
            VoiceCommandRouter.route("Пожалуйста, какая сегодня погода в Москве?"),
        )
    }

    @Test
    fun `weather english`() {
        assertEquals(
            VoiceIntent.Weather(null, WeatherDay.TODAY, false),
            VoiceCommandRouter.route("What's the weather?"),
        )
        assertEquals(
            VoiceIntent.Weather("London", WeatherDay.TOMORROW, true),
            VoiceCommandRouter.route("weather in London tomorrow rain?"),
        )
    }

    @Test
    fun `media transport commands ru and en`() {
        assertEquals(VoiceIntent.Media(MediaCommand.PAUSE), VoiceCommandRouter.route("пауза"))
        assertEquals(VoiceIntent.Media(MediaCommand.PAUSE), VoiceCommandRouter.route("Поставь на паузу"))
        assertEquals(VoiceIntent.Media(MediaCommand.PAUSE), VoiceCommandRouter.route("стоп"))
        assertEquals(VoiceIntent.Media(MediaCommand.PAUSE), VoiceCommandRouter.route("pause"))
        assertEquals(VoiceIntent.Media(MediaCommand.PLAY), VoiceCommandRouter.route("продолжи"))
        assertEquals(VoiceIntent.Media(MediaCommand.PLAY), VoiceCommandRouter.route("играй"))
        assertEquals(VoiceIntent.Media(MediaCommand.PLAY), VoiceCommandRouter.route("включи музыку"))
        assertEquals(VoiceIntent.Media(MediaCommand.NEXT), VoiceCommandRouter.route("следующий трек"))
        assertEquals(VoiceIntent.Media(MediaCommand.NEXT), VoiceCommandRouter.route("дальше"))
        assertEquals(VoiceIntent.Media(MediaCommand.NEXT), VoiceCommandRouter.route("next"))
        assertEquals(VoiceIntent.Media(MediaCommand.PREVIOUS), VoiceCommandRouter.route("предыдущий трек"))
        assertEquals(VoiceIntent.Media(MediaCommand.PREVIOUS), VoiceCommandRouter.route("назад"))
        assertEquals(VoiceIntent.Media(MediaCommand.PREVIOUS), VoiceCommandRouter.route("previous"))
        assertEquals(VoiceIntent.Media(MediaCommand.VOLUME_UP), VoiceCommandRouter.route("громче"))
        assertEquals(VoiceIntent.Media(MediaCommand.VOLUME_UP), VoiceCommandRouter.route("увеличь громкость"))
        assertEquals(VoiceIntent.Media(MediaCommand.VOLUME_DOWN), VoiceCommandRouter.route("тише"))
        assertEquals(VoiceIntent.Media(MediaCommand.VOLUME_DOWN), VoiceCommandRouter.route("уменьши громкость"))
    }

    @Test
    fun `media play query and generic music`() {
        assertEquals(
            VoiceIntent.Media(MediaCommand.PLAY_QUERY, "Кино"),
            VoiceCommandRouter.route("включи Кино"),
        )
        assertEquals(
            VoiceIntent.Media(MediaCommand.PLAY_QUERY, "Сплин"),
            VoiceCommandRouter.route("поставь Сплин"),
        )
        assertEquals(
            VoiceIntent.Media(MediaCommand.PLAY_QUERY, "Imagine Dragons"),
            VoiceCommandRouter.route("play Imagine Dragons"),
        )
        assertEquals(
            VoiceIntent.Media(MediaCommand.PLAY_QUERY, "Яндекс Музыку"),
            VoiceCommandRouter.route("включи Яндекс Музыку"),
        )
        assertEquals(VoiceIntent.Media(MediaCommand.PLAY), VoiceCommandRouter.route("включи музыку пожалуйста"))
        assertEquals(VoiceIntent.Media(MediaCommand.PLAY), VoiceCommandRouter.route("play music"))
    }

    @Test
    fun `open app triggers and media disambiguation`() {
        assertEquals(VoiceIntent.OpenApp("Яндекс Карты"), VoiceCommandRouter.route("открой Яндекс Карты"))
        assertEquals(VoiceIntent.OpenApp("YouTube"), VoiceCommandRouter.route("запусти YouTube"))
        assertEquals(VoiceIntent.OpenApp("Ютуб"), VoiceCommandRouter.route("запусти приложение Ютуб"))
        assertEquals(VoiceIntent.OpenApp("Яндекс Музыка"), VoiceCommandRouter.route("включи приложение Яндекс Музыка"))
        assertEquals(VoiceIntent.OpenApp("Telegram"), VoiceCommandRouter.route("open Telegram"))
        assertEquals(VoiceIntent.OpenApp("2ГИС"), VoiceCommandRouter.route("launch 2ГИС"))
        assertEquals(VoiceIntent.Media(MediaCommand.PLAY_QUERY, "Кино"), VoiceCommandRouter.route("включи Кино"))
    }

    @Test
    fun `navigation saved places`() {
        assertEquals(VoiceIntent.Navigate("Дом", SavedPlace.HOME), VoiceCommandRouter.route("домой"))
        assertEquals(VoiceIntent.Navigate("Дом", SavedPlace.HOME), VoiceCommandRouter.route("Поехали домой"))
        assertEquals(VoiceIntent.Navigate("Дом", SavedPlace.HOME), VoiceCommandRouter.route("маршрут домой"))
        assertEquals(VoiceIntent.Navigate("Дом", SavedPlace.HOME), VoiceCommandRouter.route("навигатор до дома"))
        assertEquals(VoiceIntent.Navigate("Работа", SavedPlace.WORK), VoiceCommandRouter.route("на работу"))
        assertEquals(VoiceIntent.Navigate("Работа", SavedPlace.WORK), VoiceCommandRouter.route("Поехали на работу"))
        assertEquals(VoiceIntent.Navigate("Работа", SavedPlace.WORK), VoiceCommandRouter.route("маршрут на работу"))
        assertEquals(VoiceIntent.Navigate("Работа", SavedPlace.WORK), VoiceCommandRouter.route("go to work"))
        assertEquals(VoiceIntent.Navigate("Дом", SavedPlace.HOME), VoiceCommandRouter.route("go home"))
        assertEquals(VoiceIntent.Navigate("Работа", SavedPlace.WORK), VoiceCommandRouter.route("navigate to work"))
    }

    @Test
    fun `navigation free-form destinations`() {
        assertEquals(
            VoiceIntent.Navigate("ТРК Континент"),
            VoiceCommandRouter.route("Пожалуйста, поехали в ТРК Континент!"),
        )
        assertEquals(
            VoiceIntent.Navigate("Ленина 85"),
            VoiceCommandRouter.route("маршрут до Ленина 85"),
        )
        assertEquals(
            VoiceIntent.Navigate("Москву"),
            VoiceCommandRouter.route("построй маршрут в Москву"),
        )
        assertEquals(
            VoiceIntent.Navigate("аэропорта"),
            VoiceCommandRouter.route("проложи маршрут до аэропорта"),
        )
        assertEquals(
            VoiceIntent.Navigate("аэропорт"),
            VoiceCommandRouter.route("отвези меня в аэропорт"),
        )
        assertEquals(
            VoiceIntent.Navigate("кино"),
            VoiceCommandRouter.route("довези меня до кино"),
        )
        assertEquals(
            VoiceIntent.Navigate("Red Square"),
            VoiceCommandRouter.route("go to Red Square"),
        )
        assertEquals(
            VoiceIntent.Navigate("10 Downing Street"),
            VoiceCommandRouter.route("navigate to 10 Downing Street"),
        )
        assertEquals(
            VoiceIntent.Navigate("Ленина 85"),
            VoiceCommandRouter.route("Алиса, построй маршрут на Ленина 85"),
        )
    }

    @Test
    fun `conversational lead-in fillers are ignored`() {
        assertEquals(
            VoiceIntent.Navigate("Москву"),
            VoiceCommandRouter.route("А теперь Поехали в Москву"),
        )
        assertEquals(
            VoiceIntent.Navigate("Дом", SavedPlace.HOME),
            VoiceCommandRouter.route("Ну поехали домой"),
        )
        assertEquals(
            VoiceIntent.Weather(null, WeatherDay.TODAY, false),
            VoiceCommandRouter.route("Так, какая погода?"),
        )
        assertEquals(
            VoiceIntent.OpenApp("карты"),
            VoiceCommandRouter.route("Слушай, открой карты"),
        )
        assertEquals(
            VoiceIntent.Media(MediaCommand.PLAY),
            VoiceCommandRouter.route("И включи музыку"),
        )
        assertEquals(
            VoiceIntent.Reply("Привет!"),
            VoiceCommandRouter.route("Слушай, ответь Привет!"),
        )
    }

    @Test
    fun `weather precipitation phrases without weather noun`() {
        assertEquals(
            VoiceIntent.Weather("Москве", WeatherDay.TODAY, true),
            VoiceCommandRouter.route("дождь в Москве"),
        )
        assertEquals(
            VoiceIntent.Weather(null, WeatherDay.TODAY, true),
            VoiceCommandRouter.route("Будет ли гроза?"),
        )
        assertEquals(
            VoiceIntent.Weather(null, WeatherDay.TODAY, true),
            VoiceCommandRouter.route("туман"),
        )
        assertEquals(
            VoiceIntent.Weather(null, WeatherDay.TODAY, true),
            VoiceCommandRouter.route("будет ли туман"),
        )
        assertEquals(
            VoiceIntent.Weather(null, WeatherDay.TODAY, false),
            VoiceCommandRouter.route("Сколько градусов?"),
        )
    }

    @Test
    fun `navigation english take me and drive home work`() {
        assertEquals(
            VoiceIntent.Navigate("Дом", SavedPlace.HOME),
            VoiceCommandRouter.route("take me home"),
        )
        assertEquals(
            VoiceIntent.Navigate("Дом", SavedPlace.HOME),
            VoiceCommandRouter.route("drive home"),
        )
        assertEquals(
            VoiceIntent.Navigate("Работа", SavedPlace.WORK),
            VoiceCommandRouter.route("take me to work"),
        )
        assertEquals(
            VoiceIntent.Navigate("Работа", SavedPlace.WORK),
            VoiceCommandRouter.route("drive to work"),
        )
        assertEquals(
            VoiceIntent.Navigate("Red Square"),
            VoiceCommandRouter.route("take me to Red Square"),
        )
    }

    @Test
    fun `unmatched and empty navigation are unknown`() {
        assertEquals(VoiceIntent.Unknown("расскажи анекдот"), VoiceCommandRouter.route("расскажи анекдот"))
        assertEquals(VoiceIntent.Unknown("поехали"), VoiceCommandRouter.route("поехали"))
        assertEquals(VoiceIntent.Unknown(""), VoiceCommandRouter.route(""))
        assertTrue(VoiceCommandRouter.route("открой").let { it is VoiceIntent.Unknown || it is VoiceIntent.Media })
    }
}
