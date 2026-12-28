package dev.caraalink.carapp.fauto.host

import java.util.Locale

/** A simple command the in-car voice panel understands without the phone assistant's help. */
internal enum class VoiceCommand { HOME, WORK, PLAY_PAUSE, NEXT, PREVIOUS }

/**
 * Maps short Russian/English voice commands to the car's own actions. Kept free of Android types
 * so the matching rules can be unit tested on the JVM.
 */
internal object VoiceCommands {
    private val HOME = setOf(
        "домой", "дом", "home", "go home", "take me home", "поехали домой", "на главную", "главный экран",
    )
    private val WORK = setOf(
        "на работу", "работа", "work", "go to work", "to work", "поехали на работу",
    )
    private val PLAY_PAUSE = setOf(
        "пауза", "pause", "играй", "play", "продолжи", "поставь на паузу", "включи музыку", "play music", "pause music",
    )
    private val NEXT = setOf(
        "следующий", "следующая", "дальше", "next", "next track", "следующий трек",
    )
    private val PREVIOUS = setOf(
        "предыдущий", "предыдущая", "previous", "previous track", "предыдущий трек",
    )
    private val OPEN_PREFIXES = listOf("открой ", "запусти ", "включи ", "open ", "launch ", "start ")

    /** Lowercase, ё→е, punctuation collapsed to spaces. */
    fun normalize(text: String): String = text
        .lowercase(Locale.ROOT)
        .replace('ё', 'е')
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
        .replace(Regex("\\s+"), " ")

    fun parse(text: String): VoiceCommand? {
        val s = normalize(text)
            .removePrefix("пожалуйста ")
            .removeSuffix(" пожалуйста")
        return when (s) {
            in HOME -> VoiceCommand.HOME
            in WORK -> VoiceCommand.WORK
            in PLAY_PAUSE -> VoiceCommand.PLAY_PAUSE
            in NEXT -> VoiceCommand.NEXT
            in PREVIOUS -> VoiceCommand.PREVIOUS
            else -> null
        }
    }

    /** The app name in "открой <name>" / "open <name>", if the utterance has that shape. */
    fun openTarget(text: String): String? {
        val s = normalize(text)
        for (prefix in OPEN_PREFIXES) {
            if (s.startsWith(prefix)) return s.removePrefix(prefix).trim().takeIf { it.isNotEmpty() }
        }
        return null
    }
}
