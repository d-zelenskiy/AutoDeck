package dev.caraalink.carapp.fauto.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class TtsTextPreprocessorTest {

    private val ruLocale = Locale("ru", "RU")
    private val enLocale = Locale.US

    @Test
    fun urlReplacedInRussianAndEnglish() {
        val ru = TtsTextPreprocessor.preprocess("Смотри https://example.com/page?a=1 там", "Мама", "Telegram", 1, ruLocale)
        assertEquals("ru-RU", ru.language)
        assertTrue(ru.body.contains("ссылка"))
        assertFalse(ru.body.contains("http"))

        val en = TtsTextPreprocessor.preprocess("Look at https://example.com/page now", "Mom", "WhatsApp", 1, enLocale)
        assertEquals("en-US", en.language)
        assertTrue(en.body.contains("link"))
        assertFalse(en.body.contains("http"))
    }

    @Test
    fun russianAttachmentsBecomeNaturalPhrases() {
        val photo = TtsTextPreprocessor.preprocess("Фотография", "Мама", "Telegram", 1, ruLocale)
        assertEquals("Отправлено фото", photo.body)

        val voice = TtsTextPreprocessor.preprocess("Голосовое сообщение", "Папа", "Telegram", 1, ruLocale)
        assertEquals("Отправлено голосовое сообщение", voice.body)

        val sticker = TtsTextPreprocessor.preprocess("Стикер", "Аня", "Telegram", 1, ruLocale)
        assertEquals("Отправлено стикер", sticker.body)

        val video = TtsTextPreprocessor.preprocess("Видео", "Мама", "Telegram", 1, ruLocale)
        assertEquals("Отправлено видео", video.body)

        val document = TtsTextPreprocessor.preprocess("Документ", "Мама", "Telegram", 1, ruLocale)
        assertEquals("Отправлено документ", document.body)
    }

    @Test
    fun englishAttachmentsBecomeNaturalPhrases() {
        val photo = TtsTextPreprocessor.preprocess("Photo", "Mom", "WhatsApp", 1, enLocale)
        assertEquals("en-US", photo.language)
        assertEquals("Sent a photo", photo.body)

        val voice = TtsTextPreprocessor.preprocess("Voice message", "Mom", "WhatsApp", 1, enLocale)
        assertEquals("Sent a voice message", voice.body)

        val sticker = TtsTextPreprocessor.preprocess("Sticker", "Mom", "WhatsApp", 1, enLocale)
        assertEquals("Sent a sticker", sticker.body)
    }

    @Test
    fun bracketedAttachmentIsReplacedInsideMessage() {
        val msg = TtsTextPreprocessor.preprocess("Смотри [Фото]", "Мама", "Telegram", 1, ruLocale)
        assertEquals("Смотри. Отправлено фото", msg.body)
    }

    @Test
    fun duplicatedLeadingSenderIsRemovedFromBody() {
        val colon = TtsTextPreprocessor.preprocess(
            "Мама: приложуха чсов обновилась, могу скинуть тебе код смс?",
            "Мама",
            "VK",
            1,
            ruLocale,
        )
        assertEquals("приложуха чсов обновилась, могу скинуть тебе код смс?", colon.body)
        assertFalse(colon.body.contains("Мама"))
        assertTrue(colon.intro.contains("Мама"))
        assertEquals(1, Regex("Мама").findAll(colon.spoken()).count())

        // A bare space is not a duplicate marker: ordinary text starting with the sender's name stays.
        val space = TtsTextPreprocessor.preprocess("Мама приложуха чсов обновилась", "Мама", "VK", 1, ruLocale)
        assertEquals("Мама приложуха чсов обновилась", space.body)

        val period = TtsTextPreprocessor.preprocess("Мама. привет", "Мама", "VK", 1, ruLocale)
        assertEquals("привет", period.body)
        assertEquals(1, Regex("Мама").findAll(period.spoken()).count())

        val comma = TtsTextPreprocessor.preprocess("Мама, привет", "Мама", "VK", 1, ruLocale)
        assertEquals("привет", comma.body)

        val dash = TtsTextPreprocessor.preprocess("Мама - привет", "Мама", "VK", 1, ruLocale)
        assertEquals("привет", dash.body)

        val leadingDash = TtsTextPreprocessor.preprocess("— Мама: привет", "Мама", "VK", 1, ruLocale)
        assertEquals("привет", leadingDash.body)

        val leadingBullet = TtsTextPreprocessor.preprocess("• Мама: привет", "Мама", "VK", 1, ruLocale)
        assertEquals("привет", leadingBullet.body)

        val nbsp = TtsTextPreprocessor.preprocess("Мама\u00A0: привет", "Мама", "VK", 1, ruLocale)
        assertEquals("привет", nbsp.body)

        val repeated = TtsTextPreprocessor.preprocess("Мама. Мама: привет", "Мама", "VK", 1, ruLocale)
        assertEquals("привет", repeated.body)
        assertFalse(repeated.body.contains("Мама"))
        assertEquals(1, Regex("Мама").findAll(repeated.spoken()).count())
    }

    @Test
    fun nonDuplicateMessageIsLeftUnchanged() {
        val msg = TtsTextPreprocessor.preprocess("Привет, как дела?", "Мама", "VK", 1, ruLocale)
        assertEquals("Привет, как дела?", msg.body)
        assertFalse(msg.body.contains("Мама"))

        val middle = TtsTextPreprocessor.preprocess("Скажи Мама привет", "Мама", "VK", 1, ruLocale)
        assertEquals("Скажи Мама привет", middle.body)

        val will = TtsTextPreprocessor.preprocess("Will you be there?", "Will", "Telegram", 1, enLocale)
        assertEquals("en-US", will.language)
        assertEquals("Will you be there?", will.body)
    }

    @Test
    fun duplicatedLeadingAppLabelWithPunctuationIsRemoved() {
        val colon = TtsTextPreprocessor.preprocess("VK: Привет", "Мама", "VK", 1, ruLocale)
        assertEquals("Привет", colon.body)
        assertFalse(colon.body.contains("VK"))
        assertEquals(1, Regex("VK").findAll(colon.spoken()).count())

        val comma = TtsTextPreprocessor.preprocess("VK, Привет", "Мама", "VK", 1, ruLocale)
        assertEquals("Привет", comma.body)

        // Without a colon/comma the app label is not a duplicate prefix.
        val noPunct = TtsTextPreprocessor.preprocess("VK Привет", "Мама", "VK", 1, ruLocale)
        assertEquals("VK Привет", noPunct.body)
    }

    @Test
    fun attachmentWithSenderPrefixStillWorks() {
        val bracket = TtsTextPreprocessor.preprocess("Мама: [Фото]", "Мама", "VK", 1, ruLocale)
        assertEquals("Отправлено фото", bracket.body)

        val plain = TtsTextPreprocessor.preprocess("Мама: Фотография", "Мама", "VK", 1, ruLocale)
        assertEquals("Отправлено фото", plain.body)
    }

    @Test
    fun abbreviationsAndEmojiAreExpanded() {
        val thanks = TtsTextPreprocessor.preprocess("спс 👍", "Аня", "Telegram", 1, ruLocale)
        assertEquals("спасибо хорошо", thanks.body)

        val ok = TtsTextPreprocessor.preprocess("ок", "Аня", "Telegram", 1, ruLocale)
        assertEquals("окей", ok.body)

        val sec = TtsTextPreprocessor.preprocess("сек", "Аня", "Telegram", 1, ruLocale)
        assertEquals("секунду", sec.body)

        val heart = TtsTextPreprocessor.preprocess("❤️", "Аня", "Telegram", 1, ruLocale)
        assertEquals("сердце", heart.body)

        val english = TtsTextPreprocessor.preprocess("thx 👍", "Mom", "WhatsApp", 1, enLocale)
        assertEquals("thanks good", english.body)
    }

    @Test
    fun emojiOnlyMessageDoesNotFallBackToRawText() {
        val msg = TtsTextPreprocessor.preprocess("😀😀", "Аня", "Telegram", 1, ruLocale)
        assertEquals("", msg.body)
        assertFalse(msg.body.contains("😀"))
        assertEquals(msg.intro, msg.spoken())
        assertEquals(
            "<speak><prosody>Intro</prosody></speak>",
            TtsTextPreprocessor.ssml("Intro", "", 1.0f, 1.0f),
        )
        assertEquals("<speak></speak>", TtsTextPreprocessor.ssml("", "", 1.0f, 1.0f))
    }

    @Test
    fun rootLocaleFallsBackToEnglish() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ROOT)
            assertEquals("en-US", TtsTextPreprocessor.detectLanguage("12345", ""))
            assertEquals("en-US", TtsTextPreprocessor.preprocess("12345", "", "", 1, Locale.ROOT).language)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun remainingEmojiAndSymbolsAreStripped() {
        val msg = TtsTextPreprocessor.preprocess("Привет   мир!!!   😀", "Аня", "Telegram", 1, ruLocale)
        assertTrue(msg.body.startsWith("Привет мир!"))
        assertFalse(msg.body.contains("😀"))
        assertFalse(msg.body.contains("   "))
    }

    @Test
    fun languageDetectionUsesBodyThenSender() {
        assertEquals("ru-RU", TtsTextPreprocessor.detectLanguage("Привет мир", "Mom"))
        assertEquals("en-US", TtsTextPreprocessor.detectLanguage("Hello world", "Мама"))
        assertEquals("en-US", TtsTextPreprocessor.detectLanguage("12345", "Alice"))
        assertEquals("ru-RU", TtsTextPreprocessor.detectLanguage("12345", "Мама"))
        // A URL inside a Russian message should not flip it to English.
        assertEquals("ru-RU", TtsTextPreprocessor.detectLanguage("Смотри https://example.com", "Мама"))
    }

    @Test
    fun languageDetectionFallsBackToDefaultLocale() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            assertEquals("fr-FR", TtsTextPreprocessor.detectLanguage("12345", ""))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun groupedMessagesUseCorrectPluralsAndIncludeSenderAndApp() {
        val two = TtsTextPreprocessor.preprocess("Привет", "Мама", "Telegram", count = 2, locale = ruLocale)
        assertEquals("У вас 2 новых сообщения от Мама из Telegram. Последнее:", two.intro)
        assertEquals("Привет", two.body)

        val five = TtsTextPreprocessor.preprocess("Привет", "Мама", "Telegram", count = 5, locale = ruLocale)
        assertEquals("У вас 5 новых сообщений от Мама из Telegram. Последнее:", five.intro)

        val twentyOne = TtsTextPreprocessor.preprocess("Привет", "Мама", "Telegram", count = 21, locale = ruLocale)
        assertEquals("У вас 21 новое сообщение от Мама из Telegram. Последнее:", twentyOne.intro)

        val senderOnly = TtsTextPreprocessor.preprocess("Привет", "Мама", "", count = 3, locale = ruLocale)
        assertEquals("У вас 3 новых сообщения от Мама. Последнее:", senderOnly.intro)

        val appOnly = TtsTextPreprocessor.preprocess("Привет", "", "VK", count = 3, locale = ruLocale)
        assertEquals("У вас 3 новых сообщения из VK. Последнее:", appOnly.intro)

        val english = TtsTextPreprocessor.preprocess("Hello", "Mom", "WhatsApp", count = 3, locale = enLocale)
        assertEquals("You have 3 new messages from Mom in WhatsApp. Latest:", english.intro)
        assertEquals("Hello", english.body)

        val englishSenderOnly = TtsTextPreprocessor.preprocess("Hello", "Mom", "", count = 3, locale = enLocale)
        assertEquals("You have 3 new messages from Mom. Latest:", englishSenderOnly.intro)

        val englishAppOnly = TtsTextPreprocessor.preprocess("Hello", "", "WhatsApp", count = 3, locale = enLocale)
        assertEquals("You have 3 new messages in WhatsApp. Latest:", englishAppOnly.intro)
    }

    @Test
    fun singleIntroIsVariedAndMentionsSenderAndApp() {
        val intros = (1..24).map { i ->
            TtsTextPreprocessor.preprocess("Привет", "Друг$i", "Telegram", count = 1, locale = ruLocale).intro
        }
        assertTrue("Expected varied intros", intros.toSet().size >= 2)
        for ((index, intro) in intros.withIndex()) {
            assertTrue(intro.endsWith(":"))
            assertTrue(intro.contains("Telegram"))
            assertTrue(intro.contains("Друг${index + 1}"))
            // Deterministic for identical inputs.
            assertEquals(
                intro,
                TtsTextPreprocessor.preprocess("Привет", "Друг${index + 1}", "Telegram", count = 1, locale = ruLocale).intro,
            )
        }

        val blankApp = TtsTextPreprocessor.preprocess("Привет", "Аня", "", count = 1, locale = ruLocale)
        assertTrue(blankApp.intro.contains("Аня"))
        assertTrue(blankApp.intro.endsWith(":"))

        val single = TtsTextPreprocessor.preprocess("Привет", "Мама", "VK", count = 1, locale = ruLocale)
        val spoken = single.spoken()
        assertTrue(spoken.contains("VK"))
        assertTrue(spoken.contains("Мама"))
        assertTrue(spoken.contains("Привет"))
    }

    @Test
    fun englishIntroMentionsSenderAndApp() {
        val msg = TtsTextPreprocessor.preprocess("Hello", "Mom", "WhatsApp", count = 1, locale = enLocale)
        assertEquals("en-US", msg.language)
        assertTrue(msg.intro.contains("Mom"))
        assertTrue(msg.intro.contains("WhatsApp"))
        assertTrue(msg.intro.endsWith(":"))
        assertEquals("Hello", msg.body)
        assertEquals(
            msg.intro,
            TtsTextPreprocessor.preprocess("Hello", "Mom", "WhatsApp", count = 1, locale = enLocale).intro,
        )
        val spoken = msg.spoken()
        assertTrue(spoken.contains("WhatsApp"))
        assertTrue(spoken.contains("Mom"))
        assertTrue(spoken.contains("Hello"))
    }

    @Test
    fun ssmlEscapesSpecialCharacters() {
        assertEquals("a &lt; b &amp; &quot;c&quot; &apos;d&apos;", TtsTextPreprocessor.escapeSsml("a < b & \"c\" 'd'"))
        val ssml = TtsTextPreprocessor.ssml("A & B", "x < y", 1.0f, 1.0f)
        assertEquals(
            "<speak><prosody>A &amp; B</prosody>" +
                "<break time=\"250ms\"/>" +
                "<prosody>x &lt; y</prosody></speak>",
            ssml,
        )
        val withRatePitch = TtsTextPreprocessor.ssml("Intro", "Body", 1.03f, 1.02f)
        assertFalse(withRatePitch.contains("rate="))
        assertFalse(withRatePitch.contains("pitch="))
        assertTrue(withRatePitch.contains("<break time=\"250ms\"/>"))
    }

    @Test
    fun spokenCombinesIntroAndBody() {
        val msg = SpokenMessage("Сообщение от Аня:", "Привет", "ru-RU")
        assertEquals("Сообщение от Аня: Привет", msg.spoken())
    }
}
