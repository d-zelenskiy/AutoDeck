package dev.caraalink.carapp.fauto.assistant

/** Saved places the voice assistant can navigate to without a free-form destination. */
enum class SavedPlace { HOME, WORK }

/** Which day a weather question asks about. */
enum class WeatherDay { TODAY, TOMORROW }

/** Transport/media commands understood by the voice assistant. */
enum class MediaCommand {
    PLAY,
    PAUSE,
    PLAY_PAUSE,
    NEXT,
    PREVIOUS,
    VOLUME_UP,
    VOLUME_DOWN,
    PLAY_QUERY,
}

/** Result of parsing one spoken/typed utterance from the in-car voice assistant. */
sealed interface VoiceIntent {
    data class Navigate(val destination: String, val savedPlace: SavedPlace? = null) : VoiceIntent
    data class Weather(
        val city: String?,
        val day: WeatherDay = WeatherDay.TODAY,
        val askPrecipitation: Boolean = false,
    ) : VoiceIntent

    data class Call(val contactQuery: String) : VoiceIntent
    data class Media(val command: MediaCommand, val query: String? = null) : VoiceIntent
    data class Reply(val text: String) : VoiceIntent
    data class OpenApp(val query: String) : VoiceIntent
    data class Unknown(val raw: String) : VoiceIntent
}
