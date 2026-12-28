package dev.caraalink.carapp.fauto.tts

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import dev.caraalink.carapp.fauto.Settings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Heuristic voice-gender detection for system TTS voice names. System TTS APIs don't expose a
 * gender field, so common naming conventions are matched instead; unknown names fall back to ANY.
 */
object TtsVoiceGender {

    private val FEMALE_HINTS = listOf(
        // Google TTS voice codes.
        "dfc", "ruf", "rue", "tpf", "tpc", "gbf", "gbg", "sfg",
        // Explicit words.
        "female", "woman", "girl", "жен",
        // Common voice names (RHVoice, Samsung, eSpeak, Apple-style names).
        "elena", "irina", "tatiana", "tatyana", "anna", "alena", "marina", "svetlana",
        "olga", "natalia", "katya", "katy", "kate", "samantha", "victoria", "karen",
        "moira", "tessa", "fiona", "serena", "lili", "milena", "yelena", "dasha",
        "катерина", "ирина", "елена", "татьяна", "анна", "марина", "ольга",
    )

    private val MALE_HINTS = listOf(
        // Google TTS voice codes.
        "rud", "tpd", "gbm",
        // Explicit words.
        "male", "man", "boy", "муж",
        // Common voice names (RHVoice, Samsung, eSpeak, Apple-style names).
        "aleksandr", "alexander", "dmitri", "dmitry", "pavel", "andrey", "andrei",
        "maxim", "ivan", "sergey", "sergei", "vladimir", "yuriy", "yuri", "artem",
        "denis", "nikolai", "mikhail", "alex", "daniel", "fred", "rishi", "oliver", "thomas",
        "александр", "дмитрий", "павел", "андрей", "максим", "иван", "сергей",
        "владимир", "юрий", "артем", "артём", "николай", "михаил",
    )

    fun genderOf(enginePackage: String?, voiceName: String): TtsGenderFilter {
        val name = voiceName.lowercase(Locale.ROOT)
        // Check female first: "female" contains "male", "woman" contains "man".
        if (FEMALE_HINTS.any { name.contains(it) }) return TtsGenderFilter.FEMALE
        if (MALE_HINTS.any { name.contains(it) }) return TtsGenderFilter.MALE
        return TtsGenderFilter.ANY
    }
}

/**
 * Android's system TextToSpeech wrapped as an [AutoDeckTtsEngine].
 *
 * Plays the latest request only (older speech is stopped, never queued), requests audio focus
 * immediately before speaking through [focusManager], uses the manager's shared [AudioAttributes]
 * for both focus and output, and selects a voice/preference matching the message language.
 */
class SystemTtsEngine(
    context: Context,
    private val focusManager: TtsAudioFocusManager = TtsAudioFocusManager(context),
    private val settings: Settings = Settings(context),
) : AutoDeckTtsEngine {

    override val kind: TtsEngineKind = TtsEngineKind.SYSTEM

    private val appContext: Context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    private var tts: TextToSpeech? = null
    private var ttsPackage: String? = null
    private var ready = false
    private var initGeneration = 0
    private var earlyInitStatus: Int? = null

    private var pending: PendingRequest? = null
    private var current: ActiveRequest? = null
    private var focusToken: TtsAudioFocusManager.TtsFocusToken? = null
    private var nextUtterance = 0
    private var utteranceTimeoutRunnable: Runnable? = null

    private class Callback(val onComplete: () -> Unit) {
        private val done = AtomicBoolean(false)
        fun complete() {
            if (done.compareAndSet(false, true)) runCatching { onComplete() }
        }
    }

    private class PendingRequest(
        val request: TtsSpeakRequest,
        val callback: Callback,
        val prefs: TtsPreferences,
    )

    private class ActiveRequest(
        val id: String,
        val callback: Callback,
        val focusTimeoutMs: Long,
    )

    private val utteranceListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            // Extend the focus safety timeout to cover the whole utterance and refresh the watchdog.
            val active = synchronized(lock) {
                if (current?.id == utteranceId) current else null
            } ?: return
            val token = synchronized(lock) { focusToken }
            if (token != null && !token.released) {
                runCatching { focusManager.armTimeout(token, active.focusTimeoutMs) }
            }
            scheduleUtteranceTimeout(active.id, watchdogTimeoutMs(active.focusTimeoutMs))
        }

        override fun onDone(utteranceId: String?) {
            finishUtterance(utteranceId, releaseFocus = true)
        }

        override fun onError(utteranceId: String?) {
            finishUtterance(utteranceId, releaseFocus = true)
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            finishUtterance(utteranceId, releaseFocus = true)
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            finishUtterance(utteranceId, releaseFocus = true)
        }
    }

    override fun speak(request: TtsSpeakRequest, onComplete: () -> Unit) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { speak(request, onComplete) }
            return
        }
        val callback = Callback(onComplete)
        val oldActive: ActiveRequest?
        val oldPending: PendingRequest?
        val prefs = settings.ttsPreferences()

        synchronized(lock) {
            oldActive = current
            current = null
            oldPending = pending
            pending = null
        }
        cancelUtteranceTimeout()
        // Cancel whatever was being said/queued; the focus lease is kept only when the replacement
        // speaks immediately (speakNow), not while an engine cold-initializes.
        oldPending?.callback?.complete()
        if (oldActive != null) {
            runCatching { tts?.stop() }
            oldActive.callback.complete()
        }

        val desiredPackage = prefs.systemEnginePackage
        var engine: TextToSpeech? = null
        var startInitNeeded = false
        synchronized(lock) {
            val existing = tts
            if (existing == null || ttsPackage != desiredPackage) {
                pending = PendingRequest(request, callback, prefs)
                startInitNeeded = true
            } else if (!ready) {
                // Still initializing this engine: replace the pending request and wait for init.
                pending = PendingRequest(request, callback, prefs)
            } else {
                engine = existing
            }
        }
        if (startInitNeeded) {
            // Never hold audio focus while a cold TTS engine initializes.
            releaseFocus()
            startInit(desiredPackage)
        } else {
            val readyEngine = engine
            if (readyEngine != null) {
                speakNow(readyEngine, request, callback, prefs)
            } else {
                // Waiting for an in-progress init: drop any kept focus token.
                releaseFocus()
            }
        }
    }

    private fun startInit(enginePackage: String?) {
        val gen: Int
        val old: TextToSpeech?
        synchronized(lock) {
            gen = ++initGeneration
            earlyInitStatus = null
            old = tts
            tts = null
            ttsPackage = null
            ready = false
        }
        old?.let { runCatching { it.shutdown() } }
        val listener = TextToSpeech.OnInitListener { status -> onInit(gen, status) }
        val created = runCatching {
            if (enginePackage != null) TextToSpeech(appContext, listener, enginePackage)
            else TextToSpeech(appContext, listener)
        }.getOrNull()
        if (created == null) {
            onInit(gen, TextToSpeech.ERROR)
            return
        }
        var stale = false
        var early: Int? = null
        synchronized(lock) {
            if (gen != initGeneration) {
                stale = true
            } else {
                tts = created
                ttsPackage = enginePackage
                early = earlyInitStatus
                earlyInitStatus = null
            }
        }
        if (stale) {
            runCatching { created.shutdown() }
            return
        }
        val earlyStatus = early
        if (earlyStatus != null) onInit(gen, earlyStatus)
    }

    private fun onInit(gen: Int, status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            val failed: PendingRequest?
            val failedEngine: TextToSpeech?
            synchronized(lock) {
                if (gen != initGeneration) return
                ready = false
                failed = pending
                pending = null
                failedEngine = tts
                tts = null
                ttsPackage = null
                initGeneration++
            }
            runCatching { failedEngine?.shutdown() }
            Log.w(TAG, "TextToSpeech init failed (status=$status)")
            failed?.callback?.complete()
            releaseFocus()
            return
        }
        val engine: TextToSpeech?
        val request: PendingRequest?
        synchronized(lock) {
            if (gen != initGeneration) return
            val current = tts
            if (current == null) {
                // The constructor callback arrived before the field was assigned; replay once set.
                earlyInitStatus = TextToSpeech.SUCCESS
                return
            }
            engine = current
            ready = true
            request = pending
            pending = null
        }
        val activeEngine = engine ?: return
        runCatching { activeEngine.setAudioAttributes(focusManager.audioAttributes) }
        runCatching { activeEngine.setOnUtteranceProgressListener(utteranceListener) }
        val pendingRequest = request
        if (pendingRequest != null) {
            speakNow(activeEngine, pendingRequest.request, pendingRequest.callback, pendingRequest.prefs)
        }
    }

    private fun speakNow(
        engine: TextToSpeech,
        request: TtsSpeakRequest,
        callback: Callback,
        prefs: TtsPreferences,
    ) {
        val id = "autodeck-${++nextUtterance}"
        val focusTimeoutMs = estimateFocusTimeout(request)
        val active = ActiveRequest(id, callback, focusTimeoutMs)
        var accepted = false
        synchronized(lock) {
            if (tts === engine && ready) {
                current = active
                accepted = true
            }
        }
        if (!accepted) {
            callback.complete()
            releaseFocus()
            return
        }
        // Safety net: if the engine silently drops all progress callbacks, finish this request.
        // Long messages get a watchdog proportional to their estimated duration (short ones ~20s).
        scheduleUtteranceTimeout(id, watchdogTimeoutMs(focusTimeoutMs))
        try {
            engine.setAudioAttributes(focusManager.audioAttributes)
            // Select the voice first: switching voices can reset rate/pitch, so those are applied
            // afterwards, immediately before speak().
            applyVoice(engine, request.language, prefs)
            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, id)
                putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, request.volume.coerceIn(0.3f, 1.0f))
            }
            engine.setOnUtteranceProgressListener(utteranceListener)
            // Only Google TTS reliably supports SSML; other engines get plain text.
            val text = if (supportsSsml(engine, prefs)) request.ssml ?: request.text else request.text
            // Request focus only immediately before the actual speak; reuse a held token when the
            // duck mode is unchanged and re-acquire if it expired/released while preparing.
            val token = ensureFocus(request.duckMode)
            if (!token.released) runCatching { focusManager.armTimeout(token, focusTimeoutMs) }
            engine.setSpeechRate(request.rate.coerceIn(0.5f, 2.0f))
            engine.setPitch(request.pitch.coerceIn(0.5f, 2.0f))
            val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, id)
            if (result != TextToSpeech.SUCCESS) {
                throw IllegalStateException("speak() returned $result")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "speak failed: $t")
            val failed = synchronized(lock) {
                if (current?.id == id) {
                    current = null
                    active
                } else null
            }
            if (failed != null) {
                cancelUtteranceTimeout()
                failed.callback.complete()
                releaseFocus()
            }
        }
    }

    /** Selects a matching voice (preferred name, gender, offline) or falls back to the language. */
    private fun applyVoice(engine: TextToSpeech, language: String, prefs: TtsPreferences) {
        val tag = language.trim().takeIf { it.isNotEmpty() } ?: Locale.getDefault().toLanguageTag()
        val locale = Locale.forLanguageTag(tag).let { if (it.language.isBlank()) Locale.getDefault() else it }
        val voices = runCatching { engine.voices }.getOrNull()?.filterNotNull().orEmpty()
        val lang = locale.language.lowercase(Locale.ROOT)
        val matching = voices.filter { it.locale.language.lowercase(Locale.ROOT) == lang }

        val preferred = prefs.systemVoiceName?.let { name ->
            matching.firstOrNull { it.name == name }
        }
        val gender = prefs.gender
        val preferredMatchesGender = preferred != null && (
            gender == TtsGenderFilter.ANY ||
                TtsVoiceGender.genderOf(prefs.systemEnginePackage, preferred.name) == gender
            )
        val byGender = if (gender == TtsGenderFilter.ANY) matching
        else matching.filter { TtsVoiceGender.genderOf(prefs.systemEnginePackage, it.name) == gender }

        val candidate = (if (preferredMatchesGender) preferred else null)
            ?: byGender.sortedWith(
                compareBy<Voice> { it.isNetworkConnectionRequired }
                    .thenByDescending { it.locale.country.equals(locale.country, ignoreCase = true) }
                    .thenByDescending { runCatching { it.quality }.getOrDefault(Voice.QUALITY_NORMAL) }
                    .thenBy { it.name }
            ).firstOrNull()
            ?: matching.sortedBy { it.isNetworkConnectionRequired }.firstOrNull()

        if (candidate != null) {
            val ok = runCatching { engine.setVoice(candidate) }.getOrDefault(TextToSpeech.ERROR)
            if (ok == TextToSpeech.SUCCESS) return
        }
        runCatching { engine.setLanguage(locale) }
    }

    private fun finishUtterance(utteranceId: String?, releaseFocus: Boolean) {
        val finished = synchronized(lock) {
            if (utteranceId == null || current?.id != utteranceId) return
            val active = current
            current = null
            active
        }
        finished?.callback?.complete()
        if (finished != null) cancelUtteranceTimeout()
        if (releaseFocus) releaseFocus()
        else synchronized(lock) { focusToken }?.let { token ->
            if (!token.released) runCatching { focusManager.armTimeout(token) }
        }
    }

    override fun stop(keepFocusForNext: Boolean) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { stop(keepFocusForNext) }
            return
        }
        val oldActive: ActiveRequest?
        val oldPending: PendingRequest?
        synchronized(lock) {
            oldActive = current
            current = null
            oldPending = pending
            pending = null
        }
        cancelUtteranceTimeout()
        oldPending?.callback?.complete()
        runCatching { tts?.stop() }
        oldActive?.callback?.complete()
        if (keepFocusForNext) {
            val token = synchronized(lock) { focusToken }
            if (token != null && !token.released) runCatching { focusManager.armTimeout(token) }
        } else {
            releaseFocus()
        }
    }

    override fun release() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { release() }
            return
        }
        stop(false)
        val engine: TextToSpeech?
        val leftPending: PendingRequest?
        val leftActive: ActiveRequest?
        synchronized(lock) {
            initGeneration++
            earlyInitStatus = null
            engine = tts
            tts = null
            ttsPackage = null
            ready = false
            leftPending = pending
            pending = null
            leftActive = current
            current = null
        }
        cancelUtteranceTimeout()
        leftPending?.callback?.complete()
        leftActive?.callback?.complete()
        runCatching { engine?.shutdown() }
        releaseFocus()
        focusManager.releaseAll()
    }

    private fun ensureFocus(mode: TtsDuckMode): TtsAudioFocusManager.TtsFocusToken {
        val reusable: TtsAudioFocusManager.TtsFocusToken?
        val stale: TtsAudioFocusManager.TtsFocusToken?
        synchronized(lock) {
            val held = focusToken
            if (held != null && !held.released && held.mode == mode) {
                reusable = held
                stale = null
            } else {
                reusable = null
                stale = held
                focusToken = null
            }
        }
        if (reusable != null) {
            runCatching { focusManager.armTimeout(reusable) }
            return reusable
        }
        if (stale != null) focusManager.release(stale)
        val fresh = focusManager.acquire(mode)
        synchronized(lock) { focusToken = fresh }
        return fresh
    }

    private fun scheduleUtteranceTimeout(id: String, timeoutMs: Long) {
        cancelUtteranceTimeout()
        val runnable = Runnable {
            val stuck = synchronized(lock) {
                if (current?.id != id) {
                    null
                } else {
                    val active = current
                    current = null
                    utteranceTimeoutRunnable = null
                    active
                }
            }
            if (stuck != null) {
                Log.w(TAG, "utterance timed out without callbacks: $id")
                runCatching { tts?.stop() }
                stuck.callback.complete()
                releaseFocus()
            }
        }
        synchronized(lock) { utteranceTimeoutRunnable = runnable }
        main.postDelayed(runnable, timeoutMs)
    }

    private fun cancelUtteranceTimeout() {
        val runnable = synchronized(lock) {
            val old = utteranceTimeoutRunnable
            utteranceTimeoutRunnable = null
            old
        }
        if (runnable != null) main.removeCallbacks(runnable)
    }

    private fun supportsSsml(engine: TextToSpeech, prefs: TtsPreferences): Boolean {
        val currentPackage = synchronized(lock) { ttsPackage }
        val effectivePackage = prefs.systemEnginePackage
            ?: currentPackage
            ?: runCatching { engine.defaultEngine }.getOrNull()
        return effectivePackage == GOOGLE_TTS_PACKAGE
    }

    private fun estimateFocusTimeout(request: TtsSpeakRequest): Long {
        val chars = request.text.trim().length.toLong()
        val estimate = chars * 90L + 10_000L
        return estimate.coerceIn(TtsAudioFocusManager.SAFETY_TIMEOUT_MS, MAX_FOCUS_TIMEOUT_MS)
    }

    /** Watchdog never cuts off a long utterance before its estimated end; short ones stay ~20s. */
    private fun watchdogTimeoutMs(focusTimeoutMs: Long): Long =
        maxOf(UTTERANCE_TIMEOUT_MS, focusTimeoutMs + WATCHDOG_GRACE_MS)

    private fun releaseFocus() {
        val token = synchronized(lock) {
            val t = focusToken
            focusToken = null
            t
        }
        if (token != null) focusManager.release(token)
    }

    companion object {
        private const val TAG = "AutoDeckSystemTts"
        private const val UTTERANCE_TIMEOUT_MS = 20_000L
        private const val GOOGLE_TTS_PACKAGE = "com.google.android.tts"
        private const val MAX_FOCUS_TIMEOUT_MS = 300_000L
        private const val WATCHDOG_GRACE_MS = 5_000L
    }
}

/**
 * Discovers installed system TTS engines and their voices for the settings screen. All calls are
 * suspend, safely bounded by short timeouts and shut the temporary TextToSpeech instance down.
 */
object SystemTtsCatalog {

    private const val INIT_TIMEOUT_MS = 5000L
    private const val VOICES_TIMEOUT_MS = 4000L
    private const val MAX_LOAD_ATTEMPTS = 2
    private const val RETRY_DELAY_MS = 300L

    @Volatile
    private var cachedEngines: List<TtsSystemEngineInfo>? = null
    private val voiceCache = ConcurrentHashMap<String, List<TtsVoiceOption>>()

    /** Installed TTS engine packages with their display labels. */
    suspend fun engines(context: Context): List<TtsSystemEngineInfo> {
        cachedEngines?.let { return it }
        val appContext = context.applicationContext
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val pm = appContext.packageManager
                val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
                val services = pm.queryIntentServices(intent, 0).orEmpty()
                val found = LinkedHashMap<String, TtsSystemEngineInfo>()
                for (ri in services) {
                    val si = ri.serviceInfo ?: continue
                    val pkg = si.packageName ?: continue
                    if (pkg in found) continue
                    val label = runCatching { ri.loadLabel(pm).toString() }
                        .getOrNull()?.takeIf { it.isNotBlank() } ?: pkg
                    found[pkg] = TtsSystemEngineInfo(pkg, label)
                }
                found.values.toList()
            }.getOrDefault(emptyList())
        }
        if (result.isNotEmpty()) cachedEngines = result
        return result
    }

    /** Voices of [enginePackage] (null = default engine), limited to ru/en/default languages. */
    suspend fun voices(context: Context, enginePackage: String?): List<TtsVoiceOption> {
        val defaultLanguage = appLanguage(context)
        val key = "${enginePackage.orEmpty()}|$defaultLanguage"
        voiceCache[key]?.let { return it }
        val appContext = context.applicationContext
        val result = withContext(Dispatchers.Main) {
            val loaded = loadVoices(appContext, enginePackage)
            val supportedLanguages = setOf(defaultLanguage, "ru", "en").filter { it.isNotBlank() }.toSet()
            val relevant = loaded.filter { it.locale.language.lowercase(Locale.ROOT) in supportedLanguages }
            // If no voice matches the supported languages, still show everything rather than nothing.
            val chosen = if (relevant.isNotEmpty()) relevant else loaded
            chosen.map { v ->
                val tag = v.locale.toLanguageTag()
                TtsVoiceOption(
                    name = v.name,
                    locale = tag,
                    label = "${v.name} · $tag",
                    networkRequired = v.isNetworkConnectionRequired,
                    gender = TtsVoiceGender.genderOf(enginePackage, v.name),
                )
            }.sortedWith(
                compareBy<TtsVoiceOption> {
                    if (it.locale.substringBefore('-').lowercase(Locale.ROOT) == defaultLanguage) 0 else 1
                }
                    .thenBy { it.networkRequired }
                    .thenBy { it.locale }
                    .thenBy { it.label }
            )
        }
        if (result.isNotEmpty()) voiceCache[key] = result
        return result
    }

    /** The app/activity UI language (not the system locale), falling back to En if unknown. */
    private fun appLanguage(context: Context): String {
        val fromConfig = runCatching {
            val locales = context.resources.configuration.locales
            if (!locales.isEmpty) locales[0].language else null
        }.getOrNull()
        val language = fromConfig?.takeIf { it.isNotBlank() } ?: Locale.getDefault().language
        return language.lowercase(Locale.ROOT).takeIf { it.isNotBlank() && it != "und" } ?: "en"
    }

    private suspend fun loadVoices(context: Context, enginePackage: String?): List<Voice> {
        for (attempt in 0 until MAX_LOAD_ATTEMPTS) {
            if (attempt > 0) delay(RETRY_DELAY_MS)
            val voices = loadVoicesOnce(context, enginePackage)
            if (voices.isNotEmpty()) return voices
        }
        return emptyList()
    }

    /** One cold-start attempt: the temporary TextToSpeech is always shut down in [finally]. */
    private suspend fun loadVoicesOnce(context: Context, enginePackage: String?): List<Voice> {
        val ready = CompletableDeferred<Int>()
        val listener = TextToSpeech.OnInitListener { status -> ready.complete(status) }
        val tts = runCatching {
            if (enginePackage != null) TextToSpeech(context, listener, enginePackage)
            else TextToSpeech(context, listener)
        }.getOrNull() ?: return emptyList()
        try {
            val status = withTimeoutOrNull(INIT_TIMEOUT_MS) { ready.await() } ?: return emptyList()
            if (status != TextToSpeech.SUCCESS) return emptyList()
            return withTimeoutOrNull(VOICES_TIMEOUT_MS) {
                runCatching {
                    tts.voices?.filterNotNull().orEmpty().distinctBy { it.name }
                }.getOrDefault(emptyList())
            } ?: emptyList()
        } finally {
            runCatching { tts.shutdown() }
        }
    }
}
