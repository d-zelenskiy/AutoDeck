package dev.caraalink.carapp.fauto.tts

import dev.caraalink.carapp.fauto.Settings

/** Which TTS implementation reads messages aloud. */
enum class TtsEngineKind(val pref: String) {
    SYSTEM("system"),
    SHERPA("sherpa");

    companion object {
        fun fromPref(value: String?): TtsEngineKind = entries.firstOrNull { it.pref == value } ?: SYSTEM
    }
}

/** How other audio (music, navigation) is handled while the assistant speaks. */
enum class TtsDuckMode(val pref: String) {
    /** Ask Android to duck other audio. */
    DUCK("duck"),
    /** Ask Android to pause other audio. */
    PAUSE("pause"),
    /** Duck via audio focus and also lower the music stream volume in software. */
    SOFTWARE_VOLUME("software");

    companion object {
        fun fromPref(value: String?): TtsDuckMode = entries.firstOrNull { it.pref == value } ?: DUCK
    }
}

/** Voice gender preference for system TTS voices. */
enum class TtsGenderFilter(val pref: String) {
    ANY("any"),
    FEMALE("female"),
    MALE("male");

    companion object {
        fun fromPref(value: String?): TtsGenderFilter = entries.firstOrNull { it.pref == value } ?: ANY
    }
}

/** Bundled offline Piper voices (used by the Sherpa neural engine). */
enum class PiperVoiceId(val pref: String) {
    IRINA("irina"),
    RUSLAN("ruslan");

    companion object {
        fun fromPref(value: String?): PiperVoiceId = entries.firstOrNull { it.pref == value } ?: IRINA
    }
}

/** Snapshot of all TTS-related user preferences. */
data class TtsPreferences(
    val engine: TtsEngineKind = TtsEngineKind.SYSTEM,
    val systemEnginePackage: String? = null,
    val systemVoiceName: String? = null,
    val gender: TtsGenderFilter = TtsGenderFilter.ANY,
    val speechRate: Float = 1.03f,
    val pitch: Float = 1.02f,
    val assistantVolume: Float = 0.9f,
    val duckMode: TtsDuckMode = TtsDuckMode.DUCK,
    val piperVoice: PiperVoiceId = PiperVoiceId.IRINA,
)

/** One installed system TTS engine. */
data class TtsSystemEngineInfo(val packageName: String, val label: String)

/** One voice offered by a system TTS engine. */
data class TtsVoiceOption(
    val name: String,
    val locale: String,
    val label: String,
    val networkRequired: Boolean,
    val gender: TtsGenderFilter,
)

/** A single utterance request passed to an [AutoDeckTtsEngine]. */
data class TtsSpeakRequest(
    val text: String,
    val ssml: String? = null,
    val language: String,
    val rate: Float,
    val pitch: Float,
    val volume: Float,
    val duckMode: TtsDuckMode,
    val piperVoice: PiperVoiceId = PiperVoiceId.IRINA,
)

/** Common interface of the system and neural TTS engines. */
interface AutoDeckTtsEngine {
    val kind: TtsEngineKind
    fun speak(request: TtsSpeakRequest, onComplete: () -> Unit)
    fun stop(keepFocusForNext: Boolean = false)
    fun release()
}

/** Text prepared for speaking: an intro line (who wrote in which app) and the message body. */
data class SpokenMessage(val intro: String, val body: String, val language: String) {
    /** The complete plain text (used by engines without SSML support). */
    fun spoken(): String {
        val i = intro.trim()
        val b = body.trim()
        return when {
            i.isEmpty() -> b
            b.isEmpty() -> i
            else -> "$i $b"
        }
    }
}

/** Reads the persisted TTS settings as a [TtsPreferences] snapshot. */
fun Settings.ttsPreferences(): TtsPreferences = TtsPreferences(
    engine = TtsEngineKind.fromPref(ttsEngine),
    systemEnginePackage = ttsSystemEngine?.takeIf { it.isNotBlank() },
    systemVoiceName = ttsSystemVoice?.takeIf { it.isNotBlank() },
    gender = TtsGenderFilter.fromPref(ttsGender),
    speechRate = ttsSpeechRate.coerceIn(0.5f, 2.0f),
    pitch = ttsPitch.coerceIn(0.5f, 2.0f),
    assistantVolume = ttsVolume.coerceIn(0.0f, 1.0f),
    duckMode = TtsDuckMode.fromPref(ttsDuckMode),
    piperVoice = PiperVoiceId.fromPref(ttsPiperVoice),
)
