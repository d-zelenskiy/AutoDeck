package dev.caraalink.carapp.fauto.tts

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.caraalink.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Plays voice previews for the TTS settings screen:
 *  - [toggleSample]: bundled Opus preview of a Piper voice (no model download required).
 *  - [toggleLive]: speaks a test phrase through the real engine configured by [TtsPreferences].
 *
 * [playing] holds the id of the currently playing preview: `"system"`, `"irina"` or `"ruslan"`.
 * [error] holds the last real preview failure message (MediaPlayer create/playback error, missing
 * Piper model, engine synthesis/playback failure); it is cleared on a new toggle, stop, successful
 * completion, or release.
 * [synthesizing] holds the preview id while a live neural (Sherpa) preview is synthesizing and
 * before audio playback starts (the engine reports playback start). System TTS has no equivalent
 * start callback in this codebase, so it does not set this flow.
 *
 * Public methods are main-thread safe (they marshal to the main looper when needed).
 */
class VoicePreviewPlayer(
    context: Context,
    private val scope: CoroutineScope,
) {
    private val appContext: Context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val focusManager = TtsAudioFocusManager(appContext)
    private val models = PiperModelManager.get(appContext)

    private val _playing = MutableStateFlow<String?>(null)
    val playing: StateFlow<String?> = _playing.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _synthesizing = MutableStateFlow<String?>(null)
    val synthesizing: StateFlow<String?> = _synthesizing.asStateFlow()

    private var samplePlayer: MediaPlayer? = null
    private var sampleToken: TtsAudioFocusManager.TtsFocusToken? = null

    private var systemEngine: SystemTtsEngine? = null
    private var sherpaEngine: SherpaNeuralTtsEngine? = null

    private var liveActive = false
    private var liveGeneration = 0L
    private var liveKey: String? = null
    private var released = false

    /**
     * Plays/stops the bundled sample of [voice]. [duckMode] comes from the current TTS settings;
     * [volume] is the assistant volume from the current TTS settings (0..1).
     */
    fun toggleSample(
        voice: PiperVoiceId,
        duckMode: TtsDuckMode = TtsDuckMode.DUCK,
        volume: Float = 1f,
    ) {
        runOnMain {
            if (released) return@runOnMain
            val id = voice.pref
            if (_playing.value == id && samplePlayer != null) {
                stopInternal()
                return@runOnMain
            }
            stopInternal()
            _error.value = null
            startSample(voice, duckMode, volume)
        }
    }

    /**
     * Speaks [text] using the engine/voice configured in [prefs]; calling again with the same
     * configuration, language and text stops playback. [voiceLabel] is only used for logging.
     * [language] is passed through to [TtsSpeakRequest.language] (defaults to `"ru-RU"` for
     * source compatibility with older callers).
     */
    fun toggleLive(
        prefs: TtsPreferences,
        text: String,
        voiceLabel: String = "",
        language: String = "ru-RU",
    ) {
        runOnMain {
            if (released) return@runOnMain
            val phrase = text.trim()
            if (phrase.isEmpty()) {
                stopInternal()
                return@runOnMain
            }
            val id = if (prefs.engine == TtsEngineKind.SHERPA) prefs.piperVoice.pref else ID_SYSTEM
            val key = "$id|$language|$prefs|$phrase"
            if (_playing.value == id && liveKey == key && liveActive) {
                stopInternal()
                return@runOnMain
            }
            stopInternal()
            _error.value = null
            startLive(prefs, phrase, voiceLabel, language)
        }
    }

    /** Stops whichever preview (sample or live speech) is playing and releases its focus lease. */
    fun stop() {
        runOnMain { stopInternal() }
    }

    /** Stops playback and frees players/engines/focus. The player must not be used afterwards. */
    fun release() {
        runOnMain {
            if (released) return@runOnMain
            stopInternal()
            released = true
            systemEngine?.let { runCatching { it.release() } }
            systemEngine = null
            sherpaEngine?.let { runCatching { it.release() } }
            sherpaEngine = null
            runCatching { focusManager.releaseAll() }
            _playing.value = null
            _synthesizing.value = null
            _error.value = null
        }
    }

    private fun startSample(voice: PiperVoiceId, duckMode: TtsDuckMode, volume: Float) {
        val resId = when (voice) {
            PiperVoiceId.IRINA -> R.raw.sample_irina
            PiperVoiceId.RUSLAN -> R.raw.sample_ruslan
        }
        val token = runCatching { focusManager.acquire(duckMode) }.getOrNull()
        val player = runCatching {
            MediaPlayer.create(appContext, resId, focusManager.audioAttributes, 0)
        }.getOrNull()
        if (player == null) {
            val message = "Cannot create MediaPlayer for ${voice.pref} sample"
            Log.w(TAG, message)
            releaseToken(token)
            _playing.value = null
            _synthesizing.value = null
            _error.value = message
            return
        }
        val safeVolume = volume.coerceIn(0f, 1f)
        runCatching { player.setVolume(safeVolume, safeVolume) }.onFailure { t ->
            Log.w(TAG, "Cannot set volume for ${voice.pref} sample", t)
        }
        // A sample is only a few seconds; the manager's default safety timeout covers it.
        sampleToken = token
        samplePlayer = player
        _playing.value = voice.pref
        _synthesizing.value = null
        player.setOnCompletionListener { mp ->
            if (samplePlayer === mp) finishSample()
        }
        player.setOnErrorListener { mp, what, extra ->
            Log.w(TAG, "Sample playback error ($what/$extra) for ${voice.pref}")
            if (samplePlayer === mp) {
                finishSample(error = "Sample playback error ($what/$extra) for ${voice.pref}")
                true
            } else {
                false
            }
        }
        val started = runCatching { player.start() }
        if (started.isFailure) {
            val t = started.exceptionOrNull()
            Log.w(TAG, "Cannot start sample playback for ${voice.pref}", t)
            finishSample(error = "Sample start failed: ${t?.message ?: t?.javaClass?.simpleName ?: "unknown"}")
        }
    }

    private fun finishSample(error: String? = null) {
        val player = samplePlayer
        samplePlayer = null
        val token = sampleToken
        sampleToken = null
        _playing.value = null
        _synthesizing.value = null
        if (error != null) {
            _error.value = error
        } else {
            _error.value = null
        }
        player?.let { mp ->
            runCatching { mp.setOnCompletionListener(null) }
            runCatching { mp.setOnErrorListener(null) }
            runCatching { mp.stop() }
            runCatching { mp.release() }
        }
        releaseToken(token)
    }

    private fun startLive(
        prefs: TtsPreferences,
        text: String,
        voiceLabel: String,
        language: String,
    ) {
        val isSherpa = prefs.engine == TtsEngineKind.SHERPA
        val id = if (isSherpa) prefs.piperVoice.pref else ID_SYSTEM
        if (isSherpa && !models.isInstalled(prefs.piperVoice)) {
            val message = "Piper voice ${prefs.piperVoice.pref} is not downloaded"
            Log.i(TAG, "$message; nothing to preview live")
            liveActive = false
            liveKey = null
            _playing.value = null
            _synthesizing.value = null
            _error.value = message
            return
        }
        val generation = ++liveGeneration
        liveActive = true
        liveKey = "$id|$language|$prefs|$text"
        _playing.value = id
        // Only Sherpa reports the synthesis -> playback transition; system TTS stays null.
        _synthesizing.value = if (isSherpa) id else null
        Log.d(TAG, "Live preview for $id (${voiceLabel.ifBlank { prefs.engine.pref }})")

        val request = TtsSpeakRequest(
            text = text,
            language = language,
            rate = prefs.speechRate,
            pitch = prefs.pitch,
            volume = prefs.assistantVolume,
            duckMode = prefs.duckMode,
            piperVoice = prefs.piperVoice,
        )
        val onComplete: () -> Unit = {
            mainHandler.post {
                if (generation == liveGeneration && liveActive) finishLive()
            }
        }
        val onFailure: (Throwable) -> Unit = { t ->
            mainHandler.post {
                if (generation == liveGeneration && liveActive) {
                    Log.w(TAG, "Preview synthesis/playback failed for $id", t)
                    finishLive(error = "${t.javaClass.simpleName}: ${t.message ?: "speech failed"}")
                }
            }
        }
        val onStarted: () -> Unit = {
            mainHandler.post {
                if (generation == liveGeneration && liveActive) {
                    _synthesizing.value = null
                    _playing.value = id
                }
            }
        }
        try {
            when (prefs.engine) {
                TtsEngineKind.SYSTEM -> systemEngine().speak(request, onComplete)
                TtsEngineKind.SHERPA -> sherpaEngine().speak(request, onComplete, onFailure, onStarted)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Preview speak failed", t)
            if (generation == liveGeneration) {
                finishLive(error = "${t.javaClass.simpleName}: ${t.message ?: "speak failed"}")
            }
        }
    }

    private fun finishLive(error: String? = null) {
        liveActive = false
        liveKey = null
        _playing.value = null
        _synthesizing.value = null
        if (error != null) {
            _error.value = error
        } else {
            _error.value = null
        }
    }

    private fun stopInternal() {
        liveGeneration++
        liveActive = false
        liveKey = null
        if (samplePlayer != null || sampleToken != null) finishSample()
        // Stop both engines that exist so no stale utterance or focus lease lingers.
        systemEngine?.let { runCatching { it.stop(keepFocusForNext = false) } }
        sherpaEngine?.let { runCatching { it.stop(keepFocusForNext = false) } }
        _playing.value = null
        _synthesizing.value = null
        _error.value = null
    }

    private fun systemEngine(): SystemTtsEngine =
        systemEngine ?: SystemTtsEngine(appContext, focusManager).also { systemEngine = it }

    private fun sherpaEngine(): SherpaNeuralTtsEngine =
        sherpaEngine ?: SherpaNeuralTtsEngine(appContext, scope, focusManager, models).also {
            sherpaEngine = it
        }

    private fun releaseToken(token: TtsAudioFocusManager.TtsFocusToken?) {
        if (token == null) return
        runCatching { focusManager.release(token) }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    companion object {
        private const val TAG = "VoicePreviewPlayer"
        private const val ID_SYSTEM = "system"
    }
}
