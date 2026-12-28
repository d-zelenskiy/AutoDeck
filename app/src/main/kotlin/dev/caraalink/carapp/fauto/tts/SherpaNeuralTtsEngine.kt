package dev.caraalink.carapp.fauto.tts

import android.content.Context
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext

/**
 * Offline neural TTS backed by sherpa-onnx VITS Piper voices ([PiperModelManager]).
 *
 * Focus lease ownership: [speak] acquires (or reuses) the audio-focus token via [TtsAudioFocusManager]
 * before synthesis, re-arms/refreshes it for the full synthesis + playback duration, releases it on
 * normal completion/error, keeps it when [stop] is called with `keepFocusForNext = true` (the
 * manager's safety timeout guards a dangling lease), and releases it on [stop] with
 * `keepFocusForNext = false` or [release].
 *
 * The engine owns its coroutine scope so speech jobs and native model cleanup survive cancellation
 * of the caller-provided [scope] (for example Compose's `rememberCoroutineScope()`).
 */
class SherpaNeuralTtsEngine(
    context: Context,
    scope: CoroutineScope,
    private val focusManager: TtsAudioFocusManager,
    private val models: PiperModelManager = PiperModelManager.get(context),
) : AutoDeckTtsEngine {

    // Engine-owned scope: independent of caller scope cancellation, so release() can always join
    // the active speech job and free the native OfflineTts model.
    private val engineJob = SupervisorJob()
    private val engineScope = CoroutineScope(engineJob + Dispatchers.IO)

    // Kept for constructor compatibility; the engine deliberately uses engineScope instead.
    @Suppress("unused")
    private val callerScope: CoroutineScope = scope

    override val kind: TtsEngineKind = TtsEngineKind.SHERPA

    private val stateLock = Any()
    private val ttsMutex = Mutex()

    // Native engine cache: only one voice is kept loaded at a time (each model is tens of MB).
    private var cachedTts: OfflineTts? = null
    private var cachedVoice: PiperVoiceId? = null

    private var nextRequestId = 0L
    private var activeRequestId = 0L
    private var activeJob: Job? = null
    private var activeTrack: AudioTrack? = null
    private var activeOnComplete: (() -> Unit)? = null
    private var activeOnFailure: ((Throwable) -> Unit)? = null
    private var activeOnStarted: (() -> Unit)? = null

    private var focusToken: TtsAudioFocusManager.TtsFocusToken? = null
    private var focusMode: TtsDuckMode? = null
    private var released = false

    override fun speak(request: TtsSpeakRequest, onComplete: () -> Unit) {
        speakWithCallbacks(request, onComplete, onFailure = null, onStarted = null)
    }

    /**
     * Extended entry point used by [VoicePreviewPlayer] to observe synthesis/playback start and
     * real failures. The [AutoDeckTtsEngine.speak] contract is unchanged.
     */
    fun speak(
        request: TtsSpeakRequest,
        onComplete: () -> Unit,
        onFailure: ((Throwable) -> Unit)?,
        onStarted: (() -> Unit)?,
    ) {
        speakWithCallbacks(request, onComplete, onFailure, onStarted)
    }

    private fun speakWithCallbacks(
        request: TtsSpeakRequest,
        onComplete: () -> Unit,
        onFailure: ((Throwable) -> Unit)?,
        onStarted: (() -> Unit)?,
    ) {
        var prevJob: Job? = null
        var prevComplete: (() -> Unit)? = null
        var prevTrack: AudioTrack? = null
        var requestId = 0L
        var starting = false
        synchronized(stateLock) {
            if (released) {
                // Engine was released; complete immediately so the caller never hangs.
                starting = false
            } else {
                prevJob = activeJob
                prevComplete = activeOnComplete
                prevTrack = activeTrack
                activeJob = null
                activeOnComplete = null
                activeOnFailure = null
                activeOnStarted = null
                activeTrack = null

                requestId = ++nextRequestId
                activeRequestId = requestId
                activeOnComplete = onComplete
                activeOnFailure = onFailure
                activeOnStarted = onStarted

                // Acquire (or reuse a kept lease) before synthesis/playback. Model loading on the
                // first utterance can take a while, so give synthesis a generous focus budget; it
                // is re-armed with the real synthesis + playback duration before playback starts.
                val token = acquireOrReuseFocusLocked(request.duckMode)
                if (token != null && !token.released) {
                    runCatching { focusManager.armTimeout(token, SYNTHESIS_FOCUS_TIMEOUT_MS) }
                }
                starting = true
            }
        }
        if (!starting) {
            onComplete()
            return
        }

        // Interrupt the previous utterance promptly; its focus lease is reused for this request.
        prevTrack?.let { t ->
            runCatching { t.pause() }
            runCatching { t.stop() }
        }
        prevJob?.cancel()
        // Any previous failure callback is intentionally dropped: superseded is not a failure.
        prevComplete?.invoke()

        val job = engineScope.launch {
            runSpeech(requestId, request)
        }
        synchronized(stateLock) {
            if (activeRequestId == requestId && !released) {
                activeJob = job
            } else {
                job.cancel()
            }
        }
    }

    override fun stop(keepFocusForNext: Boolean) {
        var job: Job? = null
        var complete: (() -> Unit)? = null
        var track: AudioTrack? = null
        var tokenToRelease: TtsAudioFocusManager.TtsFocusToken? = null
        synchronized(stateLock) {
            activeRequestId = ++nextRequestId
            job = activeJob
            activeJob = null
            complete = activeOnComplete
            activeOnComplete = null
            activeOnFailure = null
            activeOnStarted = null
            track = activeTrack
            activeTrack = null
            if (!keepFocusForNext) {
                tokenToRelease = focusToken
                focusToken = null
                focusMode = null
            }
        }
        track?.let { t ->
            runCatching { t.pause() }
            runCatching { t.stop() }
        }
        job?.cancel()
        releaseFocusToken(tokenToRelease)
        if (keepFocusForNext) {
            // Re-arm the manager's safety timeout for the kept lease.
            val kept = synchronized(stateLock) { focusToken }
            if (kept != null && !kept.released) {
                runCatching { focusManager.armTimeout(kept) }
            }
        }
        complete?.invoke()
    }

    override fun release() {
        var job: Job? = null
        var complete: (() -> Unit)? = null
        var track: AudioTrack? = null
        var tokenToRelease: TtsAudioFocusManager.TtsFocusToken? = null
        synchronized(stateLock) {
            if (released) return
            released = true
            activeRequestId = ++nextRequestId
            job = activeJob
            activeJob = null
            complete = activeOnComplete
            activeOnComplete = null
            activeOnFailure = null
            activeOnStarted = null
            track = activeTrack
            activeTrack = null
            tokenToRelease = focusToken
            focusToken = null
            focusMode = null
        }
        track?.let { t ->
            runCatching { t.pause() }
            runCatching { t.stop() }
        }
        job?.cancel()
        releaseFocusToken(tokenToRelease)
        complete?.invoke()

        // Cleanup runs on the engine-owned scope, not the caller scope (which may be cancelled
        // right after release). Wait for any in-flight speech job and serialize through ttsMutex
        // so the native model is never freed while generate() is running.
        engineScope.launch {
            try {
                job?.join()
                ttsMutex.withLock { releaseCachedTtsLocked() }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "Native model cleanup failed", t)
            } finally {
                engineJob.cancel()
            }
        }
    }

    private suspend fun runSpeech(requestId: Long, request: TtsSpeakRequest) {
        var track: AudioTrack? = null
        var failure: Throwable? = null
        try {
            coroutineContext.ensureActive()
            if (!isActiveRequest(requestId)) return
            val text = request.text.trim()
            if (text.isEmpty()) {
                failure = IllegalArgumentException("Empty TTS text")
                return
            }
            val files = models.modelFiles(request.piperVoice)
            if (files == null) {
                val message = "Piper voice ${request.piperVoice.pref} is not installed"
                Log.w(TAG, message)
                failure = IllegalStateException(message)
                return
            }

            val synthesisStartMs = SystemClock.elapsedRealtime()
            val generated = ttsMutex.withLock {
                coroutineContext.ensureActive()
                if (!isActiveRequest(requestId)) return@withLock null
                val tts = obtainTtsLocked(request.piperVoice, files)
                val speed = request.rate.coerceIn(MIN_SPEED, MAX_SPEED)
                tts.generate(text, /* sid = */ 0, speed)
            } ?: return
            if (!isActiveRequest(requestId)) return

            val samples = generated.samples
            val sampleRate = generated.sampleRate
            if (samples.isEmpty()) {
                failure = IllegalStateException("Sherpa generated no audio samples")
                return
            }
            val volume = request.volume.coerceIn(0f, 1f)
            if (volume != 1f) {
                for (i in samples.indices) samples[i] *= volume
            }
            coroutineContext.ensureActive()
            if (!isActiveRequest(requestId)) return

            val safeSampleRate = sampleRate.coerceAtLeast(1)
            val estimatedPlaybackMs = samples.size * 1000L / safeSampleRate + DRAIN_GRACE_MS
            val synthesisElapsedMs = (SystemClock.elapsedRealtime() - synthesisStartMs).coerceAtLeast(0L)

            // Focus may have expired during a long synthesis (model load + generate); reacquire or
            // refresh the timeout to cover the actual synthesis time plus playback estimate.
            val focusTimeoutMs = maxOf(
                TtsAudioFocusManager.SAFETY_TIMEOUT_MS,
                synthesisElapsedMs + estimatedPlaybackMs + 5000L,
            )
            refreshFocusForPlayback(requestId, request.duckMode, focusTimeoutMs)

            val channelMask = AudioFormat.CHANNEL_OUT_MONO
            val encoding = AudioFormat.ENCODING_PCM_FLOAT
            val minBuffer = AudioTrack.getMinBufferSize(safeSampleRate, channelMask, encoding)
            val bufferSize = maxOf(minBuffer * 2, samples.size * 4, MIN_BUFFER_BYTES)
            val newTrack = AudioTrack.Builder()
                // Exactly the manager's shared attributes object (USAGE_ASSISTANT/SPEECH).
                .setAudioAttributes(focusManager.audioAttributes)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(encoding)
                        .setSampleRate(safeSampleRate)
                        .setChannelMask(channelMask)
                        .build()
                )
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track = newTrack
            synchronized(stateLock) {
                if (activeRequestId == requestId && !released) activeTrack = newTrack
            }
            if (!isActiveRequest(requestId)) return

            newTrack.play()
            notifyStarted(requestId)

            var offset = 0
            var aborted = false
            while (offset < samples.size) {
                if (!coroutineContext.isActive || !isActiveRequest(requestId)) {
                    aborted = true
                    break
                }
                val count = minOf(WRITE_CHUNK_FLOATS, samples.size - offset)
                val written = newTrack.write(samples, offset, count, AudioTrack.WRITE_BLOCKING)
                if (written <= 0) {
                    throw IllegalStateException(
                        "AudioTrack.write returned $written at offset=$offset/${samples.size}",
                    )
                }
                offset += written
            }

            if (!aborted && offset > 0 && isActiveRequest(requestId)) {
                // Wait for the audio queued in the track to finish playing.
                val totalFrames = offset
                val durationMs = totalFrames * 1000L / safeSampleRate
                val deadline = SystemClock.elapsedRealtime() + durationMs + DRAIN_GRACE_MS
                while (coroutineContext.isActive && isActiveRequest(requestId)) {
                    if (newTrack.playState != AudioTrack.PLAYSTATE_PLAYING) break
                    if (newTrack.playbackHeadPosition >= totalFrames) break
                    if (SystemClock.elapsedRealtime() >= deadline) break
                    delay(20)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            failure = t
            Log.w(TAG, "Sherpa synthesis/playback failed for ${request.piperVoice.pref}", t)
        } finally {
            track?.let { t ->
                runCatching { if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.stop() }
                runCatching { t.pause() }
                runCatching { t.flush() }
                runCatching { t.release() }
            }
            finishRequest(requestId, failure)
        }
    }

    private fun notifyStarted(requestId: Long) {
        val callback = synchronized(stateLock) {
            if (activeRequestId == requestId && !released) {
                val cb = activeOnStarted
                activeOnStarted = null
                cb
            } else {
                null
            }
        }
        if (callback != null) runCatching { callback() }
    }

    /** Must be called while holding [ttsMutex]. */
    private fun obtainTtsLocked(voice: PiperVoiceId, files: PiperModelFiles): OfflineTts {
        val existing = cachedTts
        if (existing != null && cachedVoice == voice) return existing
        releaseCachedTtsLocked()
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = files.model.absolutePath,
                    tokens = files.tokens.absolutePath,
                    dataDir = files.dataDir.absolutePath,
                ),
                numThreads = 2,
                debug = false,
                provider = "cpu",
            ),
            maxNumSentences = 1,
            silenceScale = 0.2f,
        )
        val tts = OfflineTts(assetManager = null, config = config)
        cachedTts = tts
        cachedVoice = voice
        return tts
    }

    /** Must be called while holding [ttsMutex]. */
    private fun releaseCachedTtsLocked() {
        val old = cachedTts
        cachedTts = null
        cachedVoice = null
        old?.let {
            runCatching { it.release() }.onFailure { t ->
                Log.w(TAG, "OfflineTts.release failed", t)
            }
        }
    }

    private fun finishRequest(requestId: Long, failure: Throwable?) {
        var complete: (() -> Unit)? = null
        var onFailure: ((Throwable) -> Unit)? = null
        var tokenToRelease: TtsAudioFocusManager.TtsFocusToken? = null
        var notify = false
        synchronized(stateLock) {
            if (activeRequestId == requestId && !released) {
                activeRequestId = ++nextRequestId
                activeJob = null
                activeTrack = null
                activeOnStarted = null
                complete = activeOnComplete
                activeOnComplete = null
                onFailure = activeOnFailure
                activeOnFailure = null
                tokenToRelease = focusToken
                focusToken = null
                focusMode = null
                notify = true
            }
        }
        releaseFocusToken(tokenToRelease)
        if (!notify) return
        val failureCb = onFailure
        failure?.let { error ->
            failureCb?.let { cb ->
                runCatching { cb.invoke(error) }
            }
        }
        complete?.invoke()
    }

    private fun isActiveRequest(requestId: Long): Boolean =
        synchronized(stateLock) { activeRequestId == requestId && !released }

    /**
     * Re-checks the focus token right before playback. If it expired during synthesis or was
     * cleared by the manager's safety timeout, acquires a fresh token and arms the timeout for
     * synthesisElapsed + estimated playback.
     */
    private fun refreshFocusForPlayback(requestId: Long, mode: TtsDuckMode, timeoutMs: Long) {
        var stale: TtsAudioFocusManager.TtsFocusToken? = null
        synchronized(stateLock) {
            if (activeRequestId != requestId || released) return
            val held = focusToken
            if (held != null && !held.released && focusMode == mode) {
                runCatching { focusManager.armTimeout(held, timeoutMs) }
                return
            }
            stale = focusToken
            focusToken = null
            focusMode = null
        }
        releaseFocusToken(stale)
        val fresh = runCatching { focusManager.acquire(mode) }.getOrNull() ?: return
        var accepted = false
        synchronized(stateLock) {
            if (activeRequestId == requestId && !released && focusToken == null) {
                focusToken = fresh
                focusMode = mode
                runCatching { focusManager.armTimeout(fresh, timeoutMs) }
                accepted = true
            }
        }
        if (!accepted) releaseFocusToken(fresh)
    }

    /** Must be called while holding [stateLock]. Reuses a kept lease for the same duck mode. */
    private fun acquireOrReuseFocusLocked(mode: TtsDuckMode): TtsAudioFocusManager.TtsFocusToken? {
        val held = focusToken
        if (held != null && !held.released && focusMode == mode) {
            runCatching { focusManager.armTimeout(held) }
            return held
        }
        val old = focusToken
        focusToken = null
        focusMode = null
        releaseFocusToken(old)
        val token: TtsAudioFocusManager.TtsFocusToken? = runCatching { focusManager.acquire(mode) }.getOrNull()
        if (token != null) {
            focusToken = token
            focusMode = mode
        }
        return token
    }

    private fun releaseFocusToken(token: TtsAudioFocusManager.TtsFocusToken?) {
        if (token == null) return
        runCatching { focusManager.release(token) }
    }

    companion object {
        private const val TAG = "SherpaNeuralTtsEngine"
        private const val MIN_SPEED = 0.7f
        private const val MAX_SPEED = 1.4f
        private const val WRITE_CHUNK_FLOATS = 4096
        private const val MIN_BUFFER_BYTES = 4096
        private const val DRAIN_GRACE_MS = 4000L
        private const val SYNTHESIS_FOCUS_TIMEOUT_MS = 60_000L
    }
}
