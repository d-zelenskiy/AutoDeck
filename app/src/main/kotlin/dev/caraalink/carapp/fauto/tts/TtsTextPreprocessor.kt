package dev.caraalink.carapp.fauto.tts

import java.util.Locale

/**
 * Pure-Kotlin text preparation for spoken messages: cleans up links, attachment captions,
 * chat abbreviations and emoji, builds a short intro line and generates SSML for system TTS.
 *
 * No Android types are used here so the whole class is unit-testable on the JVM.
 */
object TtsTextPreprocessor {

    const val RU = "ru-RU"
    const val EN = "en-US"

    private val URL_REGEX = Regex("""(?i)\b(?:https?://|www\.)[^\s<>"']+""")
    private val WHITESPACE = Regex("""[\s\u00A0\u202F]+""")
    private val SPACE_BEFORE_PUNCT = Regex("""[\s\u00A0\u202F]+([.,!?;:])""")
    private val REPEATED_PUNCT = Regex("""([!?])[!?]+""")
    private val REPEATED_DOTS = Regex("""\.{3,}""")
    private val LEADING_JUNK = Regex("""^[\s\u00A0\u202F.,!?;:\-—–•·]+""")

    private val CYRILLIC = Regex("""[\u0400-\u04FF]""")
    private val LATIN = Regex("""[A-Za-z]""")

    private val ALLOWED_PUNCT = ".,!?;:—-\"'()"

    private enum class AttachmentKind(val ru: String, val en: String) {
        PHOTO("фото", "a photo"),
        VOICE("голосовое сообщение", "a voice message"),
        STICKER("стикер", "a sticker"),
        VIDEO("видео", "a video"),
        DOCUMENT("документ", "a document"),
        LOCATION("геолокацию", "a location"),
        CONTACT("контакт", "a contact"),
        POLL("опрос", "a poll"),
    }

    private val CAPTIONS: Map<String, AttachmentKind> = buildMap {
        fun add(kind: AttachmentKind, vararg labels: String) = labels.forEach { put(it, kind) }
        add(AttachmentKind.PHOTO, "фотография", "фото", "фотка", "фотку", "снимок", "изображение", "картинка", "photo", "photograph", "picture", "image", "media omitted")
        add(AttachmentKind.VOICE, "голосовое сообщение", "голосовое", "аудиосообщение", "войс", "voice message", "audio message", "voice")
        add(AttachmentKind.STICKER, "стикер", "sticker")
        add(AttachmentKind.VIDEO, "видео", "видеосообщение", "кружок", "video", "video message", "round video")
        add(AttachmentKind.DOCUMENT, "документ", "файл", "document", "file")
        add(AttachmentKind.LOCATION, "геолокация", "местоположение", "location")
        add(AttachmentKind.CONTACT, "контакт", "contact")
        add(AttachmentKind.POLL, "опрос", "poll")
    }

    /** Longest captions first so "голосовое сообщение" wins over "голосовое". */
    private val CAPTION_ALTERNATION = CAPTIONS.keys.sortedByDescending { it.length }
        .joinToString("|") { Regex.escape(it) }
    private val BRACKET_CAPTION = Regex("""(?iu)[\[\(<{]\s*($CAPTION_ALTERNATION)\s*[\]\)>}]""")

    private val EMOJI_RU: Map<String, String> = mapOf(
        "👍" to "хорошо", "👌" to "хорошо", "✅" to "хорошо", "☑" to "хорошо",
        "❤" to "сердце", "😍" to "сердце", "🥰" to "сердце",
        "😂" to "смешно", "🤣" to "смешно", "😅" to "смешно",
        "🙏" to "спасибо", "🔥" to "класс", "😢" to "грустно", "😭" to "грустно",
        "👋" to "привет", "🎉" to "ура",
    )

    private val EMOJI_EN: Map<String, String> = mapOf(
        "👍" to "good", "👌" to "good", "✅" to "good", "☑" to "good",
        "❤" to "love", "😍" to "love", "🥰" to "love",
        "😂" to "haha", "🤣" to "haha", "😅" to "haha",
        "🙏" to "thanks", "🔥" to "great", "😢" to "sad", "😭" to "sad",
        "👋" to "hello", "🎉" to "yay",
    )

    private val RU_ABBREVIATIONS: List<Pair<String, String>> = listOf(
        "спс" to "спасибо",
        "пжлст" to "пожалуйста",
        "пж" to "пожалуйста",
        "плиз" to "пожалуйста",
        "сек" to "секунду",
        "нзч" to "не за что",
        "крч" to "короче",
        "щас" to "сейчас",
        "тож" to "тоже",
        "скок" to "сколько",
        "поч" to "почему",
        "ок" to "окей",
    )

    private val EN_ABBREVIATIONS: List<Pair<String, String>> = listOf(
        "thx" to "thanks",
        "tnx" to "thanks",
        "ty" to "thanks",
        "pls" to "please",
        "plz" to "please",
        "u" to "you",
        "b4" to "before",
        "idk" to "I don't know",
        "np" to "no problem",
        "omg" to "oh my god",
        "ok" to "okay",
    )

    // ------------------------------------------------------------------ language

    /**
     * Detects the message language: Cyrillic-dominant -> ru-RU, Latin-dominant (or a Latin-only
     * sender) -> en-US, otherwise the device locale.
     */
    fun detectLanguage(text: String, sender: String): String =
        detectLanguage(text, sender, Locale.getDefault())

    private fun detectLanguage(text: String, sender: String, fallback: Locale): String {
        // URLs are mostly Latin and shouldn't flip a Russian message to English.
        val withoutLinks = URL_REGEX.replace(text, " ")
        val cyr = CYRILLIC.findAll(withoutLinks).count()
        val lat = LATIN.findAll(withoutLinks).count()
        if (cyr > lat) return RU
        if (lat > cyr) return EN
        // No clear winner in the body: ask the sender name.
        val senderCyr = CYRILLIC.findAll(sender).count()
        val senderLat = LATIN.findAll(sender).count()
        if (senderCyr > senderLat) return RU
        if (senderLat > senderCyr) return EN
        return defaultLanguage(fallback)
    }

    private fun defaultLanguage(locale: Locale): String {
        val language = locale.language.lowercase(Locale.ROOT)
        return when {
            language == "ru" -> RU
            language == "en" -> EN
            language.isNotBlank() && language != "und" -> locale.toLanguageTag()
            else -> EN
        }
    }

    // ------------------------------------------------------------------ preprocess

    /**
     * Preprocesses a raw notification text into a [SpokenMessage] (intro + body + language).
     *
     * @param raw original message text
     * @param sender sender name (may be empty)
     * @param appLabel messaging app name (may be empty)
     * @param count how many messages from the same sender are grouped into this announcement
     */
    fun preprocess(
        raw: String,
        sender: String,
        appLabel: String = "",
        count: Int = 1,
        locale: Locale = Locale.getDefault(),
    ): SpokenMessage {
        val cleanSender = sender.trim()
        val language = detectLanguage(raw, cleanSender, locale)
        val ru = language.lowercase(Locale.ROOT).startsWith("ru")
        val body = buildBody(raw, cleanSender, appLabel.trim(), ru)
        val intro = buildIntro(cleanSender, appLabel.trim(), count, language, ru, raw)
        return SpokenMessage(intro, body, language)
    }

    private fun buildBody(raw: String, sender: String, appLabel: String, ru: Boolean): String {
        var text = raw.replace('\n', ' ').replace('\t', ' ').trimSpoken()
        // Strip leading punctuation/dashes/bullets before duplicate detection so "— Мама: ..."
        // and "• Мама: ..." still dedupe.
        text = LEADING_JUNK.replace(text, "")
        text = stripLeadingDuplicates(text, sender, appLabel)
        val caption = detectAttachment(text)
        if (caption != null) {
            val (kind, remainder) = caption
            val phrase = attachmentPhrase(kind, ru)
            if (remainder.isBlank()) return phrase
            val rest = cleanupText(remainder, ru)
            return if (rest.isBlank()) phrase else "$rest. $phrase"
        }

        // Replace links with a spoken word.
        val linkWord = if (ru) "ссылка" else "link"
        text = URL_REGEX.replace(text) { " $linkWord " }

        // Normalize emoji variation selectors / joiners and map popular emoji to words.
        text = text.replace("\uFE0F", "").replace("\u200D", "")
        val emoji = if (ru) EMOJI_RU else EMOJI_EN
        emoji.entries.sortedByDescending { it.key.length }.forEach { (glyph, word) ->
            if (text.contains(glyph)) text = text.replace(glyph, " $word ")
        }

        text = expandAbbreviations(text, ru)
        text = cleanupText(text, ru)
        // If nothing speakable remains (emoji/symbol-only message), return an empty body rather
        // than leaking the raw uncleaned text back into speech.
        return text
    }

    private fun Char.isSpokenSpace(): Boolean = isWhitespace() || this == '\u00A0' || this == '\u202F'
    private fun String.trimSpoken(): String = trim { it.isSpokenSpace() }

    /**
     * Removes duplicated leading sender (and app label before a colon/comma) that some apps
     * include in the notification text in addition to the notification title.
     * Only leading occurrences are removed; sender-like words in the middle are preserved.
     */
    private fun stripLeadingDuplicates(text: String, sender: String, appLabel: String): String {
        var result = text
        while (true) {
            val next = stripLeadingSender(stripLeadingAppLabel(result, appLabel), sender)
            if (next == result) return result
            result = next
        }
    }

    private fun stripLeadingSender(text: String, sender: String): String {
        if (sender.isEmpty()) return text
        // "Мама: ...", "Мама, ...", "Мама. ...", "Мама - ...", "Мама — ..." (explicit duplicate
        // markers only: a bare space would strip ordinary text that starts with the sender's name).
        val pattern = Regex(
            "(?iu)^${Regex.escape(sender)}(?![\\p{L}\\p{M}\\p{N}])" +
                "(?:[\\s\\u00A0\\u202F]*[:,.][\\s\\u00A0\\u202F]*|[\\s\\u00A0\\u202F]+[-—–][\\s\\u00A0\\u202F]+)",
        )
        var result = text.trimSpoken()
        while (true) {
            val match = pattern.find(result) ?: return result
            result = result.substring(match.range.last + 1).trimSpoken()
        }
    }

    private fun stripLeadingAppLabel(text: String, appLabel: String): String {
        if (appLabel.isEmpty()) return text
        // Only strip an app label immediately followed by a colon/comma so "VK VK ..." and
        // ordinary text starting with the app name are left alone.
        val pattern = Regex(
            "(?iu)^${Regex.escape(appLabel)}(?![\\p{L}\\p{M}\\p{N}])[\\s\\u00A0\\u202F]*[:,][\\s\\u00A0\\u202F]*",
        )
        var result = text.trimSpoken()
        while (true) {
            val match = pattern.find(result) ?: return result
            result = result.substring(match.range.last + 1).trimSpoken()
        }
    }

    /** Returns the attachment kind plus any text that was not part of the caption. */
    private fun detectAttachment(text: String): Pair<AttachmentKind, String>? {
        val cleaned = text.lowercase(Locale.ROOT)
            .filter { it.isLetterOrDigit() || it.isSpokenSpace() }
            .replace(WHITESPACE, " ")
            .trim()
        CAPTIONS[cleaned]?.let { return it to "" }

        // A caption wrapped in brackets, possibly with some actual message around it.
        val match = BRACKET_CAPTION.find(text) ?: return null
        val kind = CAPTIONS[match.groupValues[1].lowercase(Locale.ROOT)] ?: return null
        val remainder = (text.substring(0, match.range.first) + " " + text.substring(match.range.last + 1)).trim()
        return kind to remainder
    }

    private fun attachmentPhrase(kind: AttachmentKind, ru: Boolean): String =
        if (ru) "Отправлено ${kind.ru}" else "Sent ${kind.en}"

    private fun expandAbbreviations(text: String, ru: Boolean): String {
        var result = text
        val list = if (ru) RU_ABBREVIATIONS else EN_ABBREVIATIONS
        for ((abbr, full) in list) {
            val pattern = Regex(
                "(?iu)(?<![\\p{L}\\p{N}])${Regex.escape(abbr)}(?![\\p{L}\\p{N}])",
            )
            result = pattern.replace(result, full)
        }
        return result
    }

    private fun cleanupText(text: String, ru: Boolean): String {
        var result = text.filter { it.isLetterOrDigit() || it.isSpokenSpace() || it in ALLOWED_PUNCT }
        result = REPEATED_DOTS.replace(result, "...")
        result = REPEATED_PUNCT.replace(result) { it.groupValues[1] }
        result = SPACE_BEFORE_PUNCT.replace(result, "\$1")
        result = WHITESPACE.replace(result, " ").trim()
        result = LEADING_JUNK.replace(result, "")
        // Drop trailing dangling punctuation that adds nothing when spoken.
        result = result.trimEnd('.', ',', ';', ':', '-', '—', ' ')
        return result.trim()
    }

    // ------------------------------------------------------------------ intro

    private fun buildIntro(
        sender: String,
        appLabel: String,
        count: Int,
        language: String,
        ru: Boolean,
        body: String,
    ): String {
        val key = "${sender.lowercase(Locale.ROOT)}|${body.lowercase(Locale.ROOT)}|$count"
        val hash = key.hashCode()
        if (count > 1) {
            return if (ru) {
                val from = if (sender.isNotEmpty()) " от $sender" else ""
                val inApp = if (appLabel.isNotEmpty()) " из $appLabel" else ""
                "У вас $count ${ruMessageCount(count)}$from$inApp. Последнее:"
            } else {
                val from = if (sender.isNotEmpty()) " from $sender" else ""
                val inApp = if (appLabel.isNotEmpty()) " in $appLabel" else ""
                "You have $count new ${if (count == 1) "message" else "messages"}$from$inApp. Latest:"
            }
        }
        val templates: List<String> = when {
            ru && appLabel.isNotEmpty() && sender.isNotEmpty() -> listOf(
                "Из приложения $appLabel, от $sender:",
                "Пишет $sender в $appLabel:",
                "Сообщение из приложения $appLabel от $sender:",
                "Новое сообщение в $appLabel от $sender:",
            )
            ru && sender.isNotEmpty() -> listOf(
                "Сообщение от $sender:",
                "Пишет $sender:",
                "Новое сообщение от $sender:",
                "$sender пишет:",
            )
            ru && appLabel.isNotEmpty() -> listOf(
                "Новое сообщение в $appLabel:",
                "Сообщение из $appLabel:",
                "$appLabel:",
            )
            ru -> listOf("Новое сообщение:", "Сообщение:")
            !ru && appLabel.isNotEmpty() && sender.isNotEmpty() -> listOf(
                "$appLabel from $sender:",
                "$sender writes in $appLabel:",
                "Message from $sender in $appLabel:",
                "New message in $appLabel from $sender:",
            )
            !ru && sender.isNotEmpty() -> listOf(
                "Message from $sender:",
                "$sender writes:",
                "New message from $sender:",
                "From $sender:",
            )
            !ru && appLabel.isNotEmpty() -> listOf(
                "New message in $appLabel:",
                "Message from $appLabel:",
                "$appLabel:",
            )
            else -> listOf("New message:", "Message:")
        }
        val index = Math.floorMod(hash, templates.size)
        return templates[index]
    }

    private fun ruMessageCount(count: Int): String {
        val n10 = count % 10
        val n100 = count % 100
        return when {
            n10 == 1 && n100 != 11 -> "новое сообщение"
            n10 in 2..4 && n100 !in 12..14 -> "новых сообщения"
            else -> "новых сообщений"
        }
    }

    // ------------------------------------------------------------------ SSML

    /** Escapes text for inclusion in SSML. */
    fun escapeSsml(text: String): String = buildString(text.length) {
        for (ch in text) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    /**
     * Builds Android SSML: intro prosody, a short break, then body prosody.
     *
     * Deliberately no `rate`/`pitch` prosody attributes: bare multipliers like `rate="1.03"` are
     * ignored or rejected by Google TTS SSML, and they conflict with `TextToSpeech.setSpeechRate`
     * / `setPitch` (which the engine applies from [rate]/[pitch] right before speaking). The
     * prosody elements are kept only as harmless structural wrappers.
     */
    @Suppress("UNUSED_PARAMETER")
    fun ssml(intro: String, body: String, rate: Float, pitch: Float): String {
        val safeIntro = escapeSsml(intro)
        val safeBody = escapeSsml(body)
        return when {
            safeIntro.isEmpty() && safeBody.isEmpty() -> "<speak></speak>"
            safeBody.isEmpty() -> "<speak><prosody>$safeIntro</prosody></speak>"
            safeIntro.isEmpty() -> "<speak><prosody>$safeBody</prosody></speak>"
            else -> "<speak><prosody>$safeIntro</prosody>" +
                "<break time=\"250ms\"/>" +
                "<prosody>$safeBody</prosody></speak>"
        }
    }
}
