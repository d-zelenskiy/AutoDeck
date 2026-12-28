package dev.caraalink.carapp.fauto.assistant

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SpeechError { NO_MATCH, NO_PERMISSION, NETWORK, UNAVAILABLE }

sealed interface SpeechManagerState {
    data object Idle : SpeechManagerState
    data class Listening(val partial: String = "", val rmsDb: Float = 0f) : SpeechManagerState
    data class Processing(val transcript: String) : SpeechManagerState
    data class Result(val transcript: String) : SpeechManagerState
    data class Error(val error: SpeechError, val message: String = "") : SpeechManagerState
}

/**
 * Wraps the platform [SpeechRecognizer] for the built-in assistant.
 *
 * All public methods marshal onto the main looper; state is exposed as a [StateFlow] and
 * callbacks are always invoked on the main thread. Audio focus is held only while listening
 * and released exactly once per session.
 *
 * Recognizer backend selection prefers on-device recognition on API 33+, otherwise the
 * default recognizer. If a backend fails with a retryable error (network, server, language
 * or generic unavailable), the manager silently walks a small fallback chain of installed
 * [RecognitionService] components (and the default network recognizer after an on-device
 * attempt) before surfacing an error to the UI.
 */
class AutoDeckSpeechManager(
    context: Context,
    @Suppress("unused") private val scope: CoroutineScope,
) {
    private val appContext: Context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow<SpeechManagerState>(SpeechManagerState.Idle)
    val state: StateFlow<SpeechManagerState> = _state.asStateFlow()

    var onPartial: ((String) -> Unit)? = null
    var onRms: ((Float) -> Unit)? = null
    var onResult: ((String) -> Unit)? = null
    var onError: ((SpeechError) -> Unit)? = null

    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { }

    private val exclusiveFocusRequest: AudioFocusRequest =
        buildFocusRequest(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)

    private val transientFocusRequest: AudioFocusRequest =
        buildFocusRequest(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)

    private fun buildFocusRequest(gainType: Int): AudioFocusRequest =
        AudioFocusRequest.Builder(gainType)
            .setAudioAttributes(audioAttributes)
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener(focusChangeListener)
            .build()

    /** Main-thread only: currently held focus request (null when not granted/held). */
    private var heldFocusRequest: AudioFocusRequest? = null

    /** Main-thread only: recognizer for the current attempt. */
    private var recognizer: SpeechRecognizer? = null

    /** Main-thread only: 0 when no session is active; incremented for every new session. */
    private var activeSession: Int = 0
    private var sessionCounter: Int = 0

    /** Main-thread only: 0 when no attempt is active; bumped per backend attempt. */
    private var activeAttempt: Int = 0
    private var attemptCounter: Int = 0

    private var currentPartial: String = ""
    private var languageTag: String = DEFAULT_LANGUAGE
    private var backends: List<BackendSpec> = emptyList()
    private var backendIndex: Int = 0
    private var lastError: SpeechError = SpeechError.UNAVAILABLE

    private val timeoutRunnable = Runnable {
        if (activeSession == 0) return@Runnable
        endSession()
        emitError(SpeechError.UNAVAILABLE)
    }

    fun startListening(languageTag: String = "ru-RU") {
        runOnMain { beginListening(languageTag) }
    }

    fun cancel() {
        runOnMain {
            endSession()
            _state.value = SpeechManagerState.Idle
        }
    }

    fun setProcessing(transcript: String) {
        runOnMain { _state.value = SpeechManagerState.Processing(transcript) }
    }

    fun setResult(transcript: String) {
        runOnMain { _state.value = SpeechManagerState.Result(transcript) }
    }

    fun setError(error: SpeechError, message: String = "") {
        runOnMain { _state.value = SpeechManagerState.Error(error, message) }
    }

    fun reset() {
        runOnMain { _state.value = SpeechManagerState.Idle }
    }

    fun release() {
        runOnMain {
            endSession()
            _state.value = SpeechManagerState.Idle
            onPartial = null
            onRms = null
            onResult = null
            onError = null
        }
    }

    // ---------------------------------------------------------------- Session control

    private fun beginListening(languageTag: String) {
        // Stop any previous recognizer/listening before starting a new session.
        endSession()

        if (appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            emitError(SpeechError.NO_PERMISSION)
            return
        }
        val recognitionAvailable = runCatching {
            SpeechRecognizer.isRecognitionAvailable(appContext)
        }.getOrDefault(false)
        if (!recognitionAvailable && !isOnDeviceAvailable()) {
            emitError(SpeechError.UNAVAILABLE)
            return
        }

        val session = ++sessionCounter
        activeSession = session
        activeAttempt = 0
        currentPartial = ""
        this.languageTag = languageTag
        backends = buildBackends()
        backendIndex = 0
        lastError = SpeechError.UNAVAILABLE
        _state.value = SpeechManagerState.Listening(partial = "", rmsDb = 0f)

        // One total safety timeout from the start of the session (not reset per fallback).
        mainHandler.removeCallbacks(timeoutRunnable)
        mainHandler.postDelayed(timeoutRunnable, LISTEN_TIMEOUT_MS)

        startNextAttempt(session)
    }

    /**
     * Starts the next backend in [backends] for [session]. Creation/start failures and
     * retryable recognizer errors move to the next backend without emitting a UI error;
     * only exhausted backends finalize with [lastError]. Keeps session, audio focus and the
     * total timeout intact across attempts.
     */
    private fun startNextAttempt(session: Int) {
        while (activeSession == session && backendIndex < backends.size) {
            val spec = backends[backendIndex++]
            destroyRecognizerOnly()

            val created = createRecognizer(spec)
            if (created == null) continue

            val attempt = ++attemptCounter
            activeAttempt = attempt
            recognizer = created
            currentPartial = ""
            _state.value = SpeechManagerState.Listening(partial = "", rmsDb = 0f)

            val listener = SessionListener(session, attempt)
            if (!runCatching { created.setRecognitionListener(listener) }.isSuccess) {
                destroyRecognizerOnly()
                continue
            }

            requestFocus()

            val intent = buildRecognizerIntent(languageTag, spec.preferOffline)
            val startError = runCatching { created.startListening(intent) }.exceptionOrNull()

            // A synchronous error callback may have already advanced the fallback chain
            // or ended the session; in that case leave state alone and let it continue.
            if (activeSession != session || activeAttempt != attempt) return

            if (startError != null) {
                destroyRecognizerOnly()
                continue
            }
            return
        }

        if (activeSession == session) {
            finishError(session, lastError)
        }
    }

    /** Best-effort ordered backend chain, capped to [MAX_BACKEND_ATTEMPTS] attempts. */
    private fun buildBackends(): List<BackendSpec> {
        val result = mutableListOf<BackendSpec>()
        val seen = mutableSetOf<String>()

        fun add(spec: BackendSpec) {
            if (seen.add(spec.key)) result += spec
        }

        if (isOnDeviceAvailable()) {
            add(BackendSpec(key = KEY_ON_DEVICE, onDevice = true, preferOffline = true))
            add(BackendSpec(key = KEY_DEFAULT, preferOffline = false))
        } else {
            add(BackendSpec(key = KEY_DEFAULT, preferOffline = false))
        }

        val defaultComponent = defaultRecognitionComponent()
        val services = runCatching {
            appContext.packageManager.queryIntentServices(
                Intent(RecognitionService.SERVICE_INTERFACE),
                0,
            )
        }.getOrDefault(emptyList())

        for (resolveInfo in services) {
            val serviceInfo = resolveInfo.serviceInfo ?: continue
            val component = runCatching {
                ComponentName(serviceInfo.packageName, serviceInfo.name)
            }.getOrNull() ?: continue
            if (defaultComponent != null && sameComponent(component, defaultComponent)) continue
            add(
                BackendSpec(
                    key = "component:${component.flattenToShortString()}",
                    component = component,
                    preferOffline = true,
                )
            )
        }

        return result.take(MAX_BACKEND_ATTEMPTS)
    }

    private fun isOnDeviceAvailable(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext) }
                .getOrDefault(false)

    private fun createRecognizer(spec: BackendSpec): SpeechRecognizer? {
        val component = spec.component
        return runCatching {
            when {
                spec.onDevice -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
                    } else {
                        null
                    }
                }

                component != null ->
                    SpeechRecognizer.createSpeechRecognizer(appContext, component)

                else -> SpeechRecognizer.createSpeechRecognizer(appContext)
            }
        }.getOrNull()
    }

    private fun defaultRecognitionComponent(): ComponentName? {
        val raw = runCatching {
            Settings.Secure.getString(
                appContext.contentResolver,
                SECURE_VOICE_RECOGNITION_SERVICE,
            )
        }.getOrNull()
        if (raw.isNullOrBlank()) return null
        return runCatching { ComponentName.unflattenFromString(raw) }.getOrNull()
    }

    private fun sameComponent(a: ComponentName, b: ComponentName): Boolean {
        if (a.packageName != b.packageName) return false
        val aName = if (a.className.startsWith(".")) a.packageName + a.className else a.className
        val bName = if (b.className.startsWith(".")) b.packageName + b.className else b.className
        return aName == bName
    }

    /** Destroys only the current recognizer and invalidates its listener; keeps session/focus. */
    private fun destroyRecognizerOnly() {
        activeAttempt = 0
        val current = recognizer
        recognizer = null
        if (current != null) {
            runCatching { current.cancel() }
            runCatching { current.destroy() }
        }
    }

    /** Ends the active session, destroys the recognizer, releases focus and clears the timeout. */
    private fun endSession() {
        activeSession = 0
        activeAttempt = 0
        mainHandler.removeCallbacks(timeoutRunnable)
        destroyRecognizerOnly()
        abandonFocus()
        currentPartial = ""
    }

    private fun finishWithTranscript(transcript: String) {
        endSession()
        _state.value = SpeechManagerState.Processing(transcript)
        onResult?.invoke(transcript)
    }

    private fun finishError(session: Int, error: SpeechError) {
        if (session != activeSession) return
        endSession()
        emitError(error)
    }

    private fun emitError(error: SpeechError, message: String = "") {
        _state.value = SpeechManagerState.Error(error, message)
        onError?.invoke(error)
    }

    private fun buildRecognizerIntent(languageTag: String, preferOffline: Boolean): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
        }

    // ---------------------------------------------------------------- Audio focus

    private fun requestFocus() {
        val am = audioManager ?: return
        if (heldFocusRequest != null) return

        val exclusive = runCatching { am.requestAudioFocus(exclusiveFocusRequest) }
            .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        if (exclusive == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            heldFocusRequest = exclusiveFocusRequest
            return
        }

        val transient = runCatching { am.requestAudioFocus(transientFocusRequest) }
            .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        if (transient == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            heldFocusRequest = transientFocusRequest
        }
        // Denied focus is not fatal: keep listening anyway.
    }

    private fun abandonFocus() {
        val held = heldFocusRequest ?: return
        heldFocusRequest = null
        runCatching { audioManager?.abandonAudioFocusRequest(held) }
    }

    // ---------------------------------------------------------------- Recognizer callbacks

    private fun handleRecognizerError(session: Int, attempt: Int, error: Int) {
        if (session != activeSession || attempt != activeAttempt) return
        val mapped = mapError(error)
        lastError = mapped

        when (mapped) {
            // Permission and no-match are final; do not walk the backend chain.
            SpeechError.NO_MATCH,
            SpeechError.NO_PERMISSION -> finishError(session, mapped)

            SpeechError.NETWORK,
            SpeechError.UNAVAILABLE -> {
                destroyRecognizerOnly()
                if (backendIndex < backends.size) {
                    currentPartial = ""
                    _state.value = SpeechManagerState.Listening(partial = "", rmsDb = 0f)
                    startNextAttempt(session)
                } else {
                    finishError(session, mapped)
                }
            }
        }
    }

    private inner class SessionListener(
        private val session: Int,
        private val attempt: Int,
    ) : RecognitionListener {
        private fun accept(block: () -> Unit) {
            val action = {
                if (session == activeSession && attempt == activeAttempt) block()
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                action()
            } else {
                mainHandler.post { action() }
            }
        }

        override fun onReadyForSpeech(params: Bundle?) = accept {
            val listening = _state.value as? SpeechManagerState.Listening
            currentPartial = listening?.partial ?: currentPartial
            _state.value = SpeechManagerState.Listening(
                partial = currentPartial,
                rmsDb = listening?.rmsDb ?: 0f,
            )
        }

        override fun onBeginningOfSpeech() = accept {
            val listening = _state.value as? SpeechManagerState.Listening
            currentPartial = listening?.partial ?: currentPartial
            _state.value = SpeechManagerState.Listening(
                partial = currentPartial,
                rmsDb = listening?.rmsDb ?: 0f,
            )
        }

        override fun onRmsChanged(rmsdB: Float) = accept {
            val partial = (_state.value as? SpeechManagerState.Listening)?.partial ?: currentPartial
            currentPartial = partial
            _state.value = SpeechManagerState.Listening(partial = partial, rmsDb = rmsdB)
            onRms?.invoke(rmsdB)
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = accept {
            val listening = _state.value as? SpeechManagerState.Listening
            if (listening != null) {
                currentPartial = listening.partial
                _state.value = SpeechManagerState.Listening(partial = listening.partial, rmsDb = 0f)
            }
        }

        override fun onError(error: Int) = accept {
            handleRecognizerError(session, attempt, error)
        }

        override fun onResults(results: Bundle?) = accept {
            val first = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.takeIf { it.isNotBlank() }
            val transcript = (first ?: currentPartial).trim()
            if (transcript.isEmpty()) {
                endSession()
                emitError(SpeechError.NO_MATCH)
            } else {
                finishWithTranscript(transcript)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) = accept {
            val partial = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull() ?: return@accept
            val text = partial.trim()
            currentPartial = text
            val rms = (_state.value as? SpeechManagerState.Listening)?.rmsDb ?: 0f
            _state.value = SpeechManagerState.Listening(partial = text, rmsDb = rms)
            onPartial?.invoke(text)
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun mapError(error: Int): SpeechError = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH,
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> SpeechError.NO_MATCH

        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechError.NO_PERMISSION

        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        SpeechRecognizer.ERROR_SERVER,
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> SpeechError.NETWORK

        // Audio, client, busy, language not supported/unavailable, unknown -> UNAVAILABLE.
        else -> SpeechError.UNAVAILABLE
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private data class BackendSpec(
        val key: String,
        val onDevice: Boolean = false,
        val component: ComponentName? = null,
        val preferOffline: Boolean = false,
    )

    private companion object {
        const val LISTEN_TIMEOUT_MS = 15_000L
        const val MAX_BACKEND_ATTEMPTS = 3
        const val DEFAULT_LANGUAGE = "ru-RU"
        const val KEY_ON_DEVICE = "ondevice"
        const val KEY_DEFAULT = "default"
        const val SECURE_VOICE_RECOGNITION_SERVICE = "voice_recognition_service"
    }
}
