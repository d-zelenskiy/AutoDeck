package dev.caraalink.carapp.fauto.assistant

import java.util.Locale

/**
 * Pure parser from a spoken/typed utterance to a [VoiceIntent]. No Android types, so all
 * routing rules can be unit tested on the JVM.
 *
 * Priority: Reply -> Call -> Weather -> Media -> OpenApp -> Navigation -> Unknown.
 */
object VoiceCommandRouter {
    private val PUNCT = Regex("[^\\p{L}\\p{N}]+")
    private val SPACES = Regex("\\s+")
    private val TOKEN = Regex("[\\p{L}\\p{N}]+(?:[-'][\\p{L}\\p{N}]+)*")

    private val FILLERS = setOf(
        "пожалуйста", "давай", "алиса", "алис", "ассистент", "assistant",
        "alice", "hey", "окей", "ок", "ok", "please",
        // Standalone conversational lead-ins: "А теперь поехали в Москву",
        // "Ну поехали домой", "Так, какая погода?", "И включи музыку".
        "а", "ну", "так", "теперь", "тогда", "слушай", "смотри", "и",
    )

    private data class Tok(val orig: String, val norm: String)

    /** Lowercase, ё→е, punctuation collapsed to spaces, filler words and extra spaces removed. */
    fun normalize(text: String): String {
        val folded = text
            .lowercase(Locale.ROOT)
            .replace('ё', 'е')
            .replace(PUNCT, " ")
            .trim()
            .replace(SPACES, " ")
        if (folded.isEmpty()) return folded
        return folded.split(' ').filter { it !in FILLERS }.joinToString(" ")
    }

    private fun normalizeWord(word: String): String =
        word.lowercase(Locale.ROOT).replace('ё', 'е')

    private fun tokens(raw: String): List<Tok> = TOKEN.findAll(raw).map {
        Tok(it.value, normalizeWord(it.value))
    }.filter { it.norm.isNotEmpty() }.toList()

    private fun List<Tok>.filtered(): List<Tok> = filter { it.norm !in FILLERS }

    private fun List<Tok>.words(): List<String> = map { it.norm }

    private fun List<Tok>.text(): String = joinToString(" ") { it.orig }.trim()

    private fun startsWith(tokens: List<Tok>, vararg phrase: String): Boolean {
        if (tokens.size < phrase.size) return false
        return phrase.indices.all { tokens[it].norm == phrase[it] }
    }

    private fun joinTokens(list: List<Tok>): String = list.text()

    fun route(raw: String): VoiceIntent {
        if (raw.isBlank()) return VoiceIntent.Unknown(raw)

        parseReply(raw)?.let { return it }

        val toks = tokens(raw).filtered()
        if (toks.isEmpty()) return VoiceIntent.Unknown(raw)
        val words = toks.words()

        parseCall(toks)?.let { return it }
        parseWeather(toks, words, raw)?.let { return it }
        parseMedia(toks, words)?.let { return it }
        parseOpenApp(toks)?.let { return it }
        parseNavigate(toks, words)?.let { return it }

        return VoiceIntent.Unknown(raw)
    }

    // ---------------------------------------------------------------- Reply

    private val REPLY_PREFIX = Regex(
        "^\\s*(?:(?:пожалуйста|давай|алиса|hey|ok|окей|assistant|а|ну|так|теперь|тогда|слушай|смотри|и|еще|ещё)[\\s,]+)*" +
            "(?:(?:напиши|написать)\\s+в\\s+ответ|(?:ответь|ответить)|(?:напиши|написать)|(?:reply|respond|say))" +
            "(?:[\\s:,.-]+|$)(.*)$",
        RegexOption.IGNORE_CASE,
    )

    private fun parseReply(raw: String): VoiceIntent.Reply? {
        val m = REPLY_PREFIX.matchEntire(raw.trim()) ?: return null
        val text = m.groupValues[1].trim()
        return if (text.isEmpty()) null else VoiceIntent.Reply(text)
    }

    // ---------------------------------------------------------------- Call

    private val CALL_TRIGGERS = listOf(
        "позвони", "позвонить", "набери", "набрать", "вызов", "позови", "call", "dial",
    )

    private fun parseCall(toks: List<Tok>): VoiceIntent.Call? {
        val first = toks.first().norm
        if (first !in CALL_TRIGGERS) return null
        var rest = toks.drop(1)
        val restWords = rest.words()
        if (restWords.size >= 2 && restWords[0] == "по" && restWords[1] == "номеру") {
            rest = rest.drop(2)
        }
        if (rest.size == 1 && rest[0].norm == "номеру") rest = emptyList()
        val query = joinTokens(rest)
        return if (query.isBlank()) null else VoiceIntent.Call(query)
    }

    // ---------------------------------------------------------------- Weather

    private val PRECIP_STEMS = listOf(
        "дожд", "снег", "осадк", "гололед", "град", "ливн", "метел", "вьюг", "гроз", "туман",
        "rain", "snow", "sleet", "hail", "storm", "precip",
    )

    private fun isPrecipWord(word: String): Boolean {
        // "градусов/градуса/градус" are temperature words, not hail ("град").
        if (word.startsWith("градус")) return false
        return PRECIP_STEMS.any { word.startsWith(it) }
    }

    private fun isWeatherNoun(word: String): Boolean =
        word.startsWith("погод") || word == "weather" || word.startsWith("температур") || word == "градус" || word == "градусов"

    private fun parseWeather(toks: List<Tok>, words: List<String>, raw: String): VoiceIntent.Weather? {
        val hasWeatherNoun = words.any { isWeatherNoun(it) }
        val precip = words.any { isPrecipWord(it) }
        val asksPrecip = precip
        val degreesPhrase = words.any { it == "градусов" || it == "градуса" } &&
            (words.any { it == "сколько" || it == "температура" } || words.size <= 3)
        if (!hasWeatherNoun && !asksPrecip && !degreesPhrase) return null

        // Look for a day marker anywhere in the utterance ("будет ли дождь завтра?",
        // "погода на завтра в Москве", "weather tomorrow in London"). Uses normalize(raw)
        // so punctuation/wake words/tokenization cannot hide the day word.
        val dayWords = normalize(raw).split(' ')
        val day = if (dayWords.any { it == "завтра" || it == "tomorrow" }) {
            WeatherDay.TOMORROW
        } else {
            WeatherDay.TODAY
        }
        val city = extractCity(toks, words)
        val askPrecipitation = precip
        return VoiceIntent.Weather(
            city = city,
            day = day,
            askPrecipitation = askPrecipitation,
        )
    }

    private val DAY_WORDS = setOf("сегодня", "завтра", "today", "tomorrow")

    private fun String.isDayWord(): Boolean = this in DAY_WORDS

    private fun extractCity(toks: List<Tok>, words: List<String>): String? {
        val prepIndex = words.indexOfFirst { it == "в" || it == "во" || it == "in" }
        if (prepIndex < 0) return null
        val after = toks.drop(prepIndex + 1)
            .filter { !it.norm.isDayWord() && !isPrecipWord(it.norm) && !isWeatherNoun(it.norm) }
            .dropLastWhile { it.norm in setOf("на", "в", "во", "до", "к", "по", "за", "in", "on", "for") }
        if (after.isEmpty()) return null
        return joinTokens(after).takeIf { it.isNotBlank() }
    }

    // ---------------------------------------------------------------- Media

    private val PAUSE_EXACT = setOf(
        "пауза", "паузу", "стоп", "pause", "stop", "поставь на паузу", "поставь паузу", "на паузу",
        "пауза музыка", "pause music", "останови", "остановить",
    )
    private val PLAY_EXACT = setOf(
        "продолжи", "продолжить", "играй", "играть", "play", "resume",
        "включи музыку", "включи музыка", "поставь музыку", "play music", "включи плеер",
        "включи трек", "включи песню",
    )
    private val NEXT_EXACT = setOf(
        "следующий трек", "следующий", "следующая", "следующую", "дальше", "next", "next track",
        "переключи трек", "переключи на следующий", "скип", "skip",
    )
    private val PREVIOUS_EXACT = setOf(
        "предыдущий трек", "предыдущий", "предыдущая", "предыдущую", "назад", "previous",
        "previous track", "переключи на предыдущий", "верни трек",
    )
    private val VOLUME_UP_EXACT = setOf(
        "громче", "погромче", "увеличь громкость", "прибавь громкость", "добавь звук",
        "увеличь звук", "louder", "volume up", "turn it up",
    )
    private val VOLUME_DOWN_EXACT = setOf(
        "тише", "потише", "уменьши громкость", "убавь громкость", "уменьши звук",
        "убавь звук", "quieter", "volume down", "turn it down",
    )

    private val MEDIA_GENERIC_QUERY = setOf(
        "музыку", "музыка", "музыки", "music", "трек", "треки", "песню", "песня", "плеер",
        "что нибудь", "что-нибудь", "any music", "something",
    )

    private val PLAY_PREFIXES = listOf(
        listOf("включи"), listOf("включить"), listOf("поставь"), listOf("поставить"), listOf("play"),
    )

    private fun parseMedia(toks: List<Tok>, words: List<String>): VoiceIntent.Media? {
        val phrase = joinTokens(toks).let { normalize(it) }
        when (phrase) {
            in PAUSE_EXACT -> return VoiceIntent.Media(MediaCommand.PAUSE)
            in PLAY_EXACT -> return VoiceIntent.Media(MediaCommand.PLAY)
            in NEXT_EXACT -> return VoiceIntent.Media(MediaCommand.NEXT)
            in PREVIOUS_EXACT -> return VoiceIntent.Media(MediaCommand.PREVIOUS)
            in VOLUME_UP_EXACT -> return VoiceIntent.Media(MediaCommand.VOLUME_UP)
            in VOLUME_DOWN_EXACT -> return VoiceIntent.Media(MediaCommand.VOLUME_DOWN)
        }
        // "включи приложение X" belongs to OpenApp, not media search.
        if (startsWith(toks, "включи", "приложение") || startsWith(toks, "включить", "приложение") ||
            startsWith(toks, "запусти", "приложение") || startsWith(toks, "запустить", "приложение")
        ) {
            return null
        }
        for (prefix in PLAY_PREFIXES) {
            if (!startsWith(toks, *prefix.toTypedArray())) continue
            val rest = toks.drop(prefix.size)
            if (rest.isEmpty()) {
                // bare "включи" / "поставь" / "play" is a play command
                return if (prefix[0] == "поставь" || prefix[0] == "поставить") null
                else VoiceIntent.Media(MediaCommand.PLAY)
            }
            val query = joinTokens(rest)
            val normQuery = normalize(query)
            return if (normQuery in MEDIA_GENERIC_QUERY) {
                VoiceIntent.Media(MediaCommand.PLAY)
            } else {
                VoiceIntent.Media(MediaCommand.PLAY_QUERY, query)
            }
        }
        return null
    }

    // ---------------------------------------------------------------- OpenApp

    private val OPEN_APP_TRIGGERS = listOf(
        "открой", "открыть", "запусти", "запустить", "open", "launch", "start",
    )

    private fun parseOpenApp(toks: List<Tok>): VoiceIntent.OpenApp? {
        val words = toks.words()
        val first = words.firstOrNull() ?: return null
        if (first == "включи" || first == "включить") {
            if (words.getOrNull(1) == "приложение" || words.getOrNull(1) == "приложении") {
                val rest = toks.drop(2)
                val q = joinTokens(rest)
                return if (q.isBlank()) null else VoiceIntent.OpenApp(q)
            }
            return null // "включи <track>" handled by media
        }
        if (first !in OPEN_APP_TRIGGERS) return null
        val rest = if (words.getOrNull(1) == "приложение" || words.getOrNull(1) == "приложении") {
            toks.drop(2)
        } else {
            toks.drop(1)
        }
        val q = joinTokens(rest)
        return if (q.isBlank()) null else VoiceIntent.OpenApp(q)
    }

    // ---------------------------------------------------------------- Navigation

    private val NAV_PREPOSITIONS = setOf("в", "во", "на", "до", "к", "to", "the")
    private val HOME_WORDS = setOf("домой", "дом", "дома", "home")
    private val WORK_WORDS = setOf("работу", "работа", "работе", "работы", "work")
    private val NAV_TRIGGERS = listOf(
        listOf("поехали"),
        listOf("построй", "маршрут"),
        listOf("построить", "маршрут"),
        listOf("проложи", "маршрут"),
        listOf("проложить", "маршрут"),
        listOf("построй", "путь"),
        listOf("маршрут"),
        listOf("доехать", "до"),
        listOf("доехать"),
        listOf("довези"),
        listOf("довезти"),
        listOf("отвези"),
        listOf("отвезти"),
        listOf("навигатор"),
        listOf("go", "to"),
        listOf("go"),
        listOf("navigate", "to"),
        listOf("navigate"),
        listOf("route", "to"),
        listOf("route"),
        listOf("take", "me", "to"),
        listOf("take", "me"),
        listOf("drive", "to"),
        listOf("drive"),
    ).sortedByDescending { it.size }

    private fun savedPlace(words: List<String>): SavedPlace? {
        if (words.isEmpty()) return null
        val n = words
        // "на работу" / "на работу" after a trigger
        if (n.size >= 2 && n[n.size - 2] == "на" && n.last() == "работу") return SavedPlace.WORK
        if (n.size >= 2 && n[n.size - 2] == "to" && n.last() == "work") return SavedPlace.WORK
        if (n.size >= 2 && (n[n.size - 2] == "до" || n[n.size - 2] == "к") && n.last() in setOf("дома", "дому", "дом")) {
            return SavedPlace.HOME
        }
        val last = n.last()
        if (n.size >= 2 && (n[n.size - 2] in setOf("до", "к", "на", "to")) && last in HOME_WORDS) {
            return SavedPlace.HOME
        }
        if (n.size >= 2 && (n[n.size - 2] in setOf("до", "к", "на", "to")) && last in WORK_WORDS) {
            return SavedPlace.WORK
        }
        if (last in HOME_WORDS) {
            // "дом" alone or after nav trigger is Home, but "Торговый дом" should not be.
            if (n.size == 1 || n.first() in NAV_SET) return SavedPlace.HOME
        }
        if (last in WORK_WORDS) {
            if (n.size == 1 || n.first() in NAV_SET) return SavedPlace.WORK
        }
        if (n.size >= 2) {
            val ph = n.joinToString(" ")
            if (ph == "to work") return SavedPlace.WORK
        }
        return null
    }

    private val NAV_SET: Set<String> = NAV_TRIGGERS.flatMap { it }.toSet() + setOf(
        "на", "в", "во", "до", "к", "to", "the", "мне", "меня", "me",
    )

    private fun parseNavigate(toks: List<Tok>, words: List<String>): VoiceIntent.Navigate? {
        if (words.isEmpty()) return null

        // Direct saved places without a trigger.
        if (words.size == 1 && words[0] in HOME_WORDS) return VoiceIntent.Navigate("Дом", SavedPlace.HOME)
        if (words.size == 1 && words[0] in WORK_WORDS) return VoiceIntent.Navigate("Работа", SavedPlace.WORK)
        if (words.size == 2 && words[0] == "на" && words[1] == "работу") {
            return VoiceIntent.Navigate("Работа", SavedPlace.WORK)
        }
        if (words.size == 2 && words[0] == "to" && words[1] == "work") {
            return VoiceIntent.Navigate("Работа", SavedPlace.WORK)
        }

        for (trigger in NAV_TRIGGERS) {
            if (!startsWith(toks, *trigger.toTypedArray())) continue
            var rest = toks.drop(trigger.size)

            // "поехали домой" / "маршрут на работу" / "навигатор домой"
            val restWordsAll = rest.words()
            if (restWordsAll.isNotEmpty()) {
                savedPlace(restWordsAll)?.let { place ->
                    val trimmed = restWordsAll.dropWhile {
                        it in NAV_PREPOSITIONS || it == "мне" || it == "меня" || it == "me"
                    }
                    val isSimpleSaved = trimmed.size == 1 && (trimmed[0] in HOME_WORDS || trimmed[0] in WORK_WORDS)
                    if (isSimpleSaved) {
                        val label = if (place == SavedPlace.HOME) "Дом" else "Работа"
                        return VoiceIntent.Navigate(label, place)
                    }
                }
            }

            // Drop leading politeness/pronouns/prepositions ("меня", "мне", "в", "на", "до", "to", "the").
            rest = rest.dropWhile {
                it.norm in NAV_PREPOSITIONS || it.norm == "меня" || it.norm == "мне" || it.norm == "me"
            }
            val destination = joinTokens(rest)
            if (destination.isBlank()) return null
            return VoiceIntent.Navigate(destination, savedPlace(rest.words()))
        }
        return null
    }
}
