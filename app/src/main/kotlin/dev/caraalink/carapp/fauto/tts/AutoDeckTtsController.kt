package dev.caraalink.carapp.fauto.tts

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import dev.caraalink.carapp.fauto.Settings
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates spoken announcements: debounces and groups bursts from the same sender, keeps only
 * the latest message, preprocesses text and routes it to the selected engine (system TTS or the
 * offline Sherpa neural engine, falling back to system when the chosen Piper voice is missing).
 */
class AutoDeckTtsController(context: Context, private val scope: CoroutineScope) {

    private val appContext: Context = context.applicationContext
    private val settings = Settings(appContext)
    private val focusManager = TtsAudioFocusManager(appContext)
    private val systemEngine = SystemTtsEngine(appContext, focusManager)
    private var sherpaEngine: SherpaNeuralTtsEngine? = null
    private var lastEngine: AutoDeckTtsEngine? = null

    private data class PendingAnnouncement(
        val senderKey: String,
        val sender: String,
        val text: String,
        val appLabel: String,
        val count: Int,
        val firstMs: Long,
        val batchStartMs: Long,
        val lastMs: Long,
    )

    private var pending: PendingAnnouncement? = null
    private var announceJob: Job? = null
    private var announceToken = 0

    /**
     * An automatic incoming message: cancels any pending speech/pending announcement, groups quick
     * messages from the same sender into one announcement with a count, and reads the latest text.
     */
    fun announce(sender: String, text: String, appLabel: String) {
        if (text.isBlank()) return
        val now = System.currentTimeMillis()
        val cleanSender = sender.trim()
        val cleanApp = appLabel.trim()
        val senderKey = cleanSender.lowercase(Locale.ROOT) + "|" +
            (if (cleanSender.isEmpty()) cleanApp.lowercase(Locale.ROOT) else "")

        val previous = pending
        val next = if (previous != null && previous.senderKey == senderKey) {
            // Same sender: keep accumulating the count even if the burst outlives the window.
            val windowStart = if (now - previous.firstMs > GROUP_MAX_WINDOW_MS) now else previous.firstMs
            previous.copy(
                sender = cleanSender,
                text = text,
                appLabel = cleanApp,
                count = previous.count + 1,
                firstMs = windowStart,
                lastMs = now,
            )
        } else {
            PendingAnnouncement(senderKey, cleanSender, text, cleanApp, 1, now, now, now)
        }
        pending = next

        announceJob?.cancel()
        val token = ++announceToken
        // Don't hold audio focus during the debounce: release it now and reacquire right before speaking.
        lastEngine?.stop(keepFocusForNext = false)
        // Cap the total wait from the first message so a continuous burst still gets spoken.
        val elapsed = now - next.batchStartMs
        val remainingTotal = (MAX_TOTAL_DELAY_MS - elapsed).coerceAtLeast(0L)
        val debounceMs = minOf(GROUP_DEBOUNCE_MS, remainingTotal)
        announceJob = scope.launch {
            if (debounceMs > 0) delay(debounceMs)
            if (token != announceToken) return@launch
            val current = pending ?: return@launch
            pending = null
            announceJob = null
            speakPrepared(current.text, current.sender, current.appLabel, current.count)
        }
    }

    /** Manually "read aloud": cancels pending automatic speech and speaks immediately. */
    fun speakText(text: String, sender: String = "", appLabel: String = "") {
        if (text.isBlank()) return
        cancelPending()
        speakPrepared(text, sender.trim(), appLabel.trim(), count = 1)
    }

    /**
     * Speaks a built-in assistant reply: raw text, no message preprocessing/intro/SSML.
     * Cancels any pending automatic announcement and replaces current speech (latest-only).
     * [onComplete] fires exactly once with `true` when the utterance finishes/stops/errors, or
     * immediately with `false` for blank text.
     */
    fun speakReply(text: String, language: String? = null, onComplete: (Boolean) -> Unit = {}) {
        if (text.isBlank()) {
            runCatching { onComplete(false) }
            return
        }
        cancelPending()
        val prefs = settings.ttsPreferences()
        val engine = selectEngine(prefs)
        val previous = lastEngine
        if (previous != null && previous !== engine) {
            // Different engine: release its focus hold before acquiring a new one.
            previous.stop(keepFocusForNext = false)
        }
        lastEngine = engine
        val request = TtsSpeakRequest(
            text = text,
            ssml = null,
            language = language ?: TtsTextPreprocessor.detectLanguage(text, ""),
            rate = prefs.speechRate,
            pitch = prefs.pitch,
            volume = prefs.assistantVolume,
            duckMode = prefs.duckMode,
            piperVoice = prefs.piperVoice,
        )
        val completed = AtomicBoolean(false)
        engine.speak(request) {
            if (completed.compareAndSet(false, true)) {
                runCatching { onComplete(true) }
            }
        }
    }

    private fun speakPrepared(raw: String, sender: String, appLabel: String, count: Int) {
        val prefs = settings.ttsPreferences()
        val spoken = TtsTextPreprocessor.preprocess(raw, sender, appLabel, count)
        val engine = selectEngine(prefs)
        val previous = lastEngine
        if (previous != null && previous !== engine) {
            // Different engine: drop the old engine's focus token before acquiring a new one.
            previous.stop(keepFocusForNext = false)
        }
        lastEngine = engine
        val request = TtsSpeakRequest(
            text = spoken.spoken(),
            ssml = if (engine.kind == TtsEngineKind.SYSTEM) {
                TtsTextPreprocessor.ssml(spoken.intro, spoken.body, prefs.speechRate, prefs.pitch)
            } else null,
            language = spoken.language,
            rate = prefs.speechRate,
            pitch = prefs.pitch,
            volume = prefs.assistantVolume,
            duckMode = prefs.duckMode,
            piperVoice = prefs.piperVoice,
        )
        engine.speak(request) { }
    }

    private fun selectEngine(prefs: TtsPreferences): AutoDeckTtsEngine {
        if (prefs.engine == TtsEngineKind.SHERPA) {
            val installed = runCatching {
                PiperModelManager.get(appContext).isInstalled(prefs.piperVoice)
            }.getOrDefault(false)
            if (installed) return sherpa()
        }
        return systemEngine
    }

    private fun sherpa(): SherpaNeuralTtsEngine =
        sherpaEngine ?: SherpaNeuralTtsEngine(
            appContext,
            scope,
            focusManager,
            PiperModelManager.get(appContext),
        ).also { sherpaEngine = it }

    /** Stops speech and cancels any pending automatic announcement. */
    fun stop() {
        cancelPending()
        lastEngine?.stop(keepFocusForNext = false)
        systemEngine.stop(keepFocusForNext = false)
        sherpaEngine?.stop(keepFocusForNext = false)
        focusManager.releaseAll()
    }

    /** Releases engines and audio focus; the controller can't be used afterwards. */
    fun release() {
        cancelPending()
        systemEngine.release()
        sherpaEngine?.release()
        sherpaEngine = null
        lastEngine = null
        focusManager.releaseAll()
    }

    private fun cancelPending() {
        announceToken++
        announceJob?.cancel()
        announceJob = null
        pending = null
    }

    companion object {
        /** Quiet time after the last message before the announcement starts. */
        private const val GROUP_DEBOUNCE_MS = 1000L
        /** Maximum span over which consecutive messages from one sender are grouped. */
        private const val GROUP_MAX_WINDOW_MS = 3000L
        /** Hard cap on the wait from the first message so continuous bursts still get spoken. */
        private const val MAX_TOTAL_DELAY_MS = 5000L
    }
}
