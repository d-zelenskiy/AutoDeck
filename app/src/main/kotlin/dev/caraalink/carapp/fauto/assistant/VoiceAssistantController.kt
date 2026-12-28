package dev.caraalink.carapp.fauto.assistant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import dev.caraalink.R
import dev.caraalink.settings.AppLocale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** High-level phase of the built-in voice assistant panel. */
enum class AssistantPhase { IDLE, LISTENING, PROCESSING, ANSWERING, RESULT, CONTACTS, UNMATCHED, ERROR }

/** Why the assistant stopped: recognition errors and command execution failures. */
enum class AssistantErrorKind {
    NO_MATCH, NO_PERMISSION, NETWORK, UNAVAILABLE, NO_CONTACTS, NO_MESSAGE, NO_NAV,
    WEATHER_ERROR, MEDIA_ERROR, CALL_ERROR, REPLY_ERROR, TTS_ERROR, GENERIC,
}

/** Everything the in-car assistant panel renders. */
data class AssistantUiState(
    val visible: Boolean = false,
    val session: Int = 0,
    val phase: AssistantPhase = AssistantPhase.IDLE,
    val partial: String = "",
    val rmsDb: Float = 0f,
    val heard: String = "",
    val message: String? = null,
    val weather: WeatherReport? = null,
    val contacts: List<ContactEntry> = emptyList(),
    val errorKind: AssistantErrorKind? = null,
)

/** Car-side actions the controller asks the runtime to perform. */
interface VoiceAssistantHost {
    fun navigate(destination: String, savedPlace: SavedPlace?): Boolean
    fun media(command: MediaCommand, query: String?): Boolean

    /** Returns the opened app label, or null if nothing matched; handles app synonyms. */
    fun openApp(query: String): String?

    /** Sends a RemoteInput reply to the last incoming message. */
    fun reply(text: String): Boolean

    /** Places a call (ACTION_CALL) to the matched contact. */
    fun placeCall(contact: ContactEntry): Boolean

    /** True if TTS started; calls [onComplete] when done, on error or interrupted. */
    fun speakReply(text: String, onComplete: () -> Unit): Boolean
    fun stopSpeech()
    fun closeAssistantPanel()
    fun openAssistantOnPhone()
}

/**
 * State machine for the built-in (no external assistant app) voice assistant.
 *
 * Owns [AutoDeckSpeechManager], routes recognized text through [VoiceCommandRouter], executes
 * commands through [VoiceAssistantHost] and exposes a single [state] flow for the panel.
 * All public methods and state updates run on the main thread.
 */
class VoiceAssistantController(
    context: Context,
    private val scope: CoroutineScope,
    private val host: VoiceAssistantHost,
) {
    private val appContext: Context = context.applicationContext ?: context
    private val main = Handler(Looper.getMainLooper())
    private val speechManager = AutoDeckSpeechManager(appContext, scope)
    private val weatherService = WeatherAssistantService(appContext)

    private val _state = MutableStateFlow(AssistantUiState())
    val state: StateFlow<AssistantUiState> = _state.asStateFlow()

    /** Bumped on every new session, dismiss and release: stale callbacks/jobs bail out. */
    private var generation = 0
    private var executionJob: Job? = null
    private var closeJob: Job? = null
    private var speechTimeoutJob: Job? = null

    init {
        speechManager.onPartial = { text ->
            onMain {
                val cur = _state.value
                if (cur.visible && cur.phase == AssistantPhase.LISTENING) {
                    _state.value = cur.copy(partial = text)
                }
            }
        }
        speechManager.onRms = { rms ->
            onMain {
                val cur = _state.value
                if (cur.visible && cur.phase == AssistantPhase.LISTENING) {
                    _state.value = cur.copy(rmsDb = rms)
                }
            }
        }
        speechManager.onResult = { transcript -> onMain { handleTranscript(transcript) } }
        speechManager.onError = { error -> onMain { handleSpeechError(error) } }
    }

    // ------------------------------------------------------------------ public API

    /** Starts a fresh listening session (also used by the voice button while the panel is open). */
    fun startSession() {
        onMain {
            generation++
            cancelJobs()
            runCatching { speechManager.cancel() }
            runCatching { host.stopSpeech() }
            _state.value = AssistantUiState(
                visible = true,
                session = _state.value.session + 1,
                phase = AssistantPhase.LISTENING,
            )
            val language = speechLanguage()
            runCatching { speechManager.startListening(language) }
        }
    }

    /** Recognition language follows the app setting, else the device locale (ru default). */
    private fun speechLanguage(): String = when (AppLocale.language(appContext)) {
        "en" -> "en-US"
        "ru" -> "ru-RU"
        else -> {
            val locale = runCatching { appContext.resources.configuration.locales[0] }
                .getOrNull() ?: Locale.getDefault()
            if (locale.language == "en") "en-US" else "ru-RU"
        }
    }

    fun retry() = startSession()

    /** Closes the panel at the user's request. */
    fun close() {
        onMain {
            dismissNow()
            runCatching { host.closeAssistantPanel() }
        }
    }

    /** Hides the panel and stops listening/speaking without telling the runtime to close it. */
    fun dismiss() {
        onMain { dismissNow() }
    }

    fun selectContact(contact: ContactEntry) {
        onMain {
            if (!_state.value.visible || _state.value.phase != AssistantPhase.CONTACTS) return@onMain
            callContact(contact, generation)
        }
    }

    /** "Open on phone": hide the in-car panel and let the runtime launch the phone assistant. */
    fun openOnPhone() {
        onMain {
            dismissNow()
            runCatching { host.openAssistantOnPhone() }
        }
    }

    /** Frees the speech manager; the controller cannot be reused afterwards. */
    fun release() {
        onMain {
            dismissNow()
            runCatching { speechManager.release() }
        }
    }

    // ------------------------------------------------------------------ state helpers

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private fun alive(gen: Int): Boolean = gen == generation && _state.value.visible

    private fun cancelTimers() {
        closeJob?.cancel()
        closeJob = null
        speechTimeoutJob?.cancel()
        speechTimeoutJob = null
    }

    private fun cancelJobs() {
        executionJob?.cancel()
        executionJob = null
        cancelTimers()
    }

    private fun dismissNow() {
        generation++
        cancelJobs()
        runCatching { speechManager.cancel() }
        runCatching { speechManager.reset() }
        runCatching { host.stopSpeech() }
        _state.value = AssistantUiState(visible = false, session = _state.value.session)
    }

    // ------------------------------------------------------------------ speech callbacks

    private fun handleTranscript(transcript: String) {
        val cur = _state.value
        if (!cur.visible || cur.phase != AssistantPhase.LISTENING) return
        val text = transcript.trim()
        val gen = generation
        cancelJobs()
        _state.value = cur.copy(
            phase = AssistantPhase.PROCESSING,
            partial = "",
            rmsDb = 0f,
            heard = text,
            message = appContext.getString(R.string.assistant_voice_thinking),
            weather = null,
            contacts = emptyList(),
            errorKind = null,
        )
        runCatching { speechManager.setProcessing(text) }
        executionJob = scope.launch(Dispatchers.Main.immediate) {
            try {
                executeCommand(text, gen)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                fail(appContext.getString(R.string.assistant_voice_unavailable), AssistantErrorKind.GENERIC, gen)
            }
        }
    }

    private fun handleSpeechError(error: SpeechError) {
        val cur = _state.value
        if (!cur.visible || cur.phase != AssistantPhase.LISTENING) return
        val pair = when (error) {
            SpeechError.NO_MATCH -> AssistantErrorKind.NO_MATCH to R.string.assistant_voice_no_match
            SpeechError.NO_PERMISSION -> AssistantErrorKind.NO_PERMISSION to R.string.assistant_voice_no_permission
            SpeechError.NETWORK -> AssistantErrorKind.NETWORK to R.string.assistant_voice_network
            SpeechError.UNAVAILABLE -> AssistantErrorKind.UNAVAILABLE to R.string.assistant_voice_unavailable
        }
        val message = appContext.getString(pair.second)
        _state.value = cur.copy(
            phase = AssistantPhase.ERROR,
            partial = "",
            rmsDb = 0f,
            message = message,
            weather = null,
            contacts = emptyList(),
            errorKind = pair.first,
        )
        runCatching { speechManager.setError(error, message) }
    }

    // ------------------------------------------------------------------ command execution

    private suspend fun executeCommand(raw: String, gen: Int) {
        when (val intent = VoiceCommandRouter.route(raw)) {
            is VoiceIntent.Navigate -> {
                val destination = when (intent.savedPlace) {
                    SavedPlace.HOME -> appContext.getString(R.string.nav_place_home)
                    SavedPlace.WORK -> appContext.getString(R.string.nav_place_work)
                    null -> intent.destination.trim()
                }
                if (destination.isBlank()) {
                    fail(appContext.getString(R.string.assistant_reply_nav_failed), AssistantErrorKind.NO_NAV, gen)
                    return
                }
                val ok = runCatching { host.navigate(destination, intent.savedPlace) }.getOrDefault(false)
                if (!alive(gen)) return
                if (ok) {
                    speakResult(appContext.getString(R.string.assistant_reply_navigating, destination), gen = gen)
                } else {
                    fail(appContext.getString(R.string.assistant_reply_nav_failed), AssistantErrorKind.NO_NAV, gen)
                }
            }

            is VoiceIntent.Weather -> {
                val result = try {
                    withContext(Dispatchers.IO) {
                        weatherService.forecast(intent.city, intent.day, intent.askPrecipitation)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    WeatherResult.Error(t.message.orEmpty())
                }
                if (!alive(gen)) return
                when (result) {
                    is WeatherResult.Success ->
                        speakResult(result.report.speech, weather = result.report, gen = gen)
                    WeatherResult.NoNetwork ->
                        fail(appContext.getString(R.string.assistant_reply_weather_no_network), AssistantErrorKind.NETWORK, gen)
                    is WeatherResult.CityNotFound ->
                        fail(appContext.getString(R.string.assistant_reply_weather_city_not_found, result.city), AssistantErrorKind.WEATHER_ERROR, gen)
                    is WeatherResult.Error ->
                        fail(appContext.getString(R.string.assistant_reply_weather_error), AssistantErrorKind.WEATHER_ERROR, gen)
                }
            }

            is VoiceIntent.Call -> {
                if (looksLikePhoneNumber(intent.contactQuery)) {
                    val raw = intent.contactQuery.trim()
                    callContact(
                        ContactEntry(id = -1L, name = raw, number = normalizedNumberForCall(raw)),
                        gen,
                    )
                    return
                }
                if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_CONTACTS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    fail(appContext.getString(R.string.assistant_reply_call_contacts_permission), AssistantErrorKind.NO_PERMISSION, gen)
                    return
                }
                val contacts = try {
                    withContext(Dispatchers.IO) { loadContacts() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SecurityException) {
                    if (!alive(gen)) return
                    fail(appContext.getString(R.string.assistant_reply_call_contacts_permission), AssistantErrorKind.NO_PERMISSION, gen)
                    return
                } catch (t: Throwable) {
                    emptyList()
                }
                if (!alive(gen)) return
                val matches = ContactMatcher.match(intent.contactQuery, contacts)
                when {
                    matches.isEmpty() ->
                        fail(appContext.getString(R.string.assistant_reply_call_not_found), AssistantErrorKind.NO_CONTACTS, gen)
                    matches.size == 1 -> callContact(matches[0], gen)
                    else -> {
                        _state.value = _state.value.copy(
                            phase = AssistantPhase.CONTACTS,
                            partial = "",
                            rmsDb = 0f,
                            message = appContext.getString(R.string.assistant_voice_contacts_title),
                            weather = null,
                            contacts = matches,
                            errorKind = null,
                        )
                        val heard = _state.value.heard
                        if (heard.isNotBlank()) runCatching { speechManager.setResult(heard) }
                    }
                }
            }

            is VoiceIntent.Media -> {
                val ok = runCatching { host.media(intent.command, intent.query) }.getOrDefault(false)
                if (!alive(gen)) return
                if (!ok) {
                    fail(appContext.getString(R.string.assistant_reply_music_failed), AssistantErrorKind.MEDIA_ERROR, gen)
                    return
                }
                val reply = when (intent.command) {
                    MediaCommand.PLAY -> appContext.getString(R.string.assistant_reply_music_play)
                    MediaCommand.PAUSE -> appContext.getString(R.string.assistant_reply_music_pause)
                    MediaCommand.PLAY_PAUSE -> appContext.getString(R.string.assistant_reply_music_toggle)
                    MediaCommand.NEXT -> appContext.getString(R.string.assistant_reply_music_next)
                    MediaCommand.PREVIOUS -> appContext.getString(R.string.assistant_reply_music_previous)
                    MediaCommand.VOLUME_UP -> appContext.getString(R.string.assistant_reply_music_volume_up)
                    MediaCommand.VOLUME_DOWN -> appContext.getString(R.string.assistant_reply_music_volume_down)
                    MediaCommand.PLAY_QUERY ->
                        appContext.getString(R.string.assistant_reply_music_query, intent.query?.trim().orEmpty())
                }
                speakResult(reply, gen = gen)
            }

            is VoiceIntent.Reply -> {
                val ok = runCatching { host.reply(intent.text) }.getOrDefault(false)
                if (!alive(gen)) return
                if (ok) {
                    speakResult(appContext.getString(R.string.assistant_reply_sent), gen = gen)
                } else {
                    fail(appContext.getString(R.string.assistant_reply_no_message), AssistantErrorKind.NO_MESSAGE, gen)
                }
            }

            is VoiceIntent.OpenApp -> {
                val label = runCatching { host.openApp(intent.query) }.getOrNull()
                if (!alive(gen)) return
                if (label != null) {
                    speakResult(appContext.getString(R.string.assistant_reply_opening_app, label), gen = gen)
                } else {
                    fail(appContext.getString(R.string.assistant_reply_app_not_found, intent.query), AssistantErrorKind.GENERIC, gen)
                }
            }

            is VoiceIntent.Unknown -> {
                val message = appContext.getString(R.string.assistant_reply_unmatched)
                _state.value = _state.value.copy(
                    phase = AssistantPhase.UNMATCHED,
                    partial = "",
                    rmsDb = 0f,
                    message = message,
                    weather = null,
                    contacts = emptyList(),
                    errorKind = AssistantErrorKind.NO_MATCH,
                )
                runCatching { speechManager.setError(SpeechError.NO_MATCH, message) }
                runCatching { host.speakReply(message) {} }
            }
        }
    }

    private fun loadContacts(): List<ContactEntry> {
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
        )
        val result = ArrayList<ContactEntry>()
        appContext.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            null,
            null,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC",
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numberIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            val idIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
            while (result.size < MAX_CONTACTS && cursor.moveToNext()) {
                val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty().trim() else ""
                val number = if (numberIdx >= 0) cursor.getString(numberIdx).orEmpty().trim() else ""
                if (name.isEmpty() || number.isEmpty()) continue
                val id = if (idIdx >= 0) cursor.getLong(idIdx) else name.hashCode().toLong()
                result += ContactEntry(id, name, number)
            }
        }
        return result
    }

    /** True for a spoken phone number: only digits, +, spaces, hyphens and parentheses, 3+ digits. */
    private fun looksLikePhoneNumber(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        var digits = 0
        for (ch in trimmed) {
            when {
                ch.isDigit() -> digits++
                ch == '+' || ch == ' ' || ch == '-' || ch == '(' || ch == ')' -> Unit
                else -> return false
            }
        }
        return digits >= 3
    }

    /** Digits plus a leading '+' only. */
    private fun normalizedNumberForCall(raw: String): String {
        val out = StringBuilder()
        val trimmed = raw.trim()
        for ((index, ch) in trimmed.withIndex()) {
            if (ch.isDigit()) out.append(ch) else if (ch == '+' && index == 0) out.append(ch)
        }
        return out.toString()
    }

    private fun callContact(contact: ContactEntry, gen: Int) {
        if (!alive(gen)) return
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.CALL_PHONE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            fail(appContext.getString(R.string.assistant_reply_call_phone_permission), AssistantErrorKind.NO_PERMISSION, gen)
            return
        }
        val ok = runCatching { host.placeCall(contact) }.getOrDefault(false)
        if (!alive(gen)) return
        if (ok) {
            speakResult(appContext.getString(R.string.assistant_reply_calling, contact.name), gen = gen)
        } else {
            fail(appContext.getString(R.string.assistant_reply_call_failed), AssistantErrorKind.CALL_ERROR, gen)
        }
    }

    // ------------------------------------------------------------------ answering / errors

    /**
     * Shows [text] in ANSWERING, speaks it through host TTS, then transitions to RESULT and
     * auto-closes after a short pause. All transitions are generation-guarded.
     */
    private fun speakResult(
        text: String,
        weather: WeatherReport? = null,
        gen: Int,
        autoClose: Boolean = true,
    ) {
        if (!alive(gen)) return
        cancelTimers()
        val cur = _state.value
        val heard = cur.heard
        _state.value = cur.copy(
            phase = AssistantPhase.ANSWERING,
            partial = "",
            rmsDb = 0f,
            message = text,
            weather = weather,
            contacts = emptyList(),
            errorKind = null,
        )
        if (heard.isNotBlank()) runCatching { speechManager.setProcessing(heard) }

        var completed = false
        var resultShown = false

        fun showResult() {
            val s = _state.value
            if (!s.visible || s.phase != AssistantPhase.ANSWERING) return
            resultShown = true
            _state.value = s.copy(
                phase = AssistantPhase.RESULT,
                partial = "",
                rmsDb = 0f,
                message = text,
                weather = weather,
                contacts = emptyList(),
                errorKind = null,
            )
            if (heard.isNotBlank()) runCatching { speechManager.setResult(heard) }
        }

        fun scheduleAutoClose(delayMs: Long) {
            if (!autoClose) return
            closeJob?.cancel()
            closeJob = scope.launch(Dispatchers.Main.immediate) {
                delay(delayMs)
                if (gen == generation && _state.value.visible && _state.value.phase == AssistantPhase.RESULT) {
                    closeJob = null
                    dismissNow()
                    runCatching { host.closeAssistantPanel() }
                }
            }
        }

        fun onAnswerDone() {
            if (completed) return
            completed = true
            speechTimeoutJob?.cancel()
            speechTimeoutJob = null
            if (!alive(gen) || resultShown) return
            showResult()
            if (resultShown) scheduleAutoClose(RESULT_AUTO_CLOSE_MS)
        }

        val started = runCatching {
            host.speakReply(text) { onMain { onAnswerDone() } }
        }.getOrDefault(false)
        if (!alive(gen)) return
        if (!started) {
            completed = true
            if (!resultShown) {
                showResult()
                if (resultShown) scheduleAutoClose(NO_TTS_AUTO_CLOSE_MS)
            }
        } else if (!completed) {
            speechTimeoutJob?.cancel()
            speechTimeoutJob = scope.launch(Dispatchers.Main.immediate) {
                delay(TTS_FALLBACK_TIMEOUT_MS)
                if (gen == generation && !completed) {
                    completed = true
                    if (!resultShown && alive(gen)) {
                        showResult()
                        if (resultShown) scheduleAutoClose(RESULT_AUTO_CLOSE_MS)
                    }
                }
            }
        }
    }

    /** Shows an error, speaks it and waits for the user (retry/close) — no auto-close. */
    private fun fail(message: String, kind: AssistantErrorKind, gen: Int) {
        if (!alive(gen)) return
        cancelTimers()
        val cur = _state.value
        _state.value = cur.copy(
            phase = AssistantPhase.ERROR,
            partial = "",
            rmsDb = 0f,
            message = message,
            weather = null,
            contacts = emptyList(),
            errorKind = kind,
        )
        val speechError = when (kind) {
            AssistantErrorKind.NO_MATCH -> SpeechError.NO_MATCH
            AssistantErrorKind.NO_PERMISSION -> SpeechError.NO_PERMISSION
            AssistantErrorKind.NETWORK -> SpeechError.NETWORK
            AssistantErrorKind.UNAVAILABLE -> SpeechError.UNAVAILABLE
            else -> null
        }
        runCatching {
            if (speechError != null) {
                speechManager.setError(speechError, message)
            } else if (cur.heard.isNotBlank()) {
                speechManager.setResult(cur.heard)
            }
        }
        runCatching { host.speakReply(message) {} }
    }

    private companion object {
        const val MAX_CONTACTS = 500
        const val RESULT_AUTO_CLOSE_MS = 2_500L
        const val NO_TTS_AUTO_CLOSE_MS = 3_000L
        const val TTS_FALLBACK_TIMEOUT_MS = 12_000L
    }
}
