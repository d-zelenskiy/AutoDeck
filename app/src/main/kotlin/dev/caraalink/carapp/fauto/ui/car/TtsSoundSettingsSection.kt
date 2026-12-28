package dev.caraalink.carapp.fauto.ui.car

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.util.Log
import dev.caraalink.R
import dev.caraalink.carapp.fauto.Settings
import dev.caraalink.carapp.fauto.tts.PiperModelManager
import dev.caraalink.carapp.fauto.tts.PiperModelState
import dev.caraalink.carapp.fauto.tts.PiperModelStatus
import dev.caraalink.carapp.fauto.tts.PiperVoiceId
import dev.caraalink.carapp.fauto.tts.SystemTtsCatalog
import dev.caraalink.carapp.fauto.tts.TtsDuckMode
import dev.caraalink.carapp.fauto.tts.TtsEngineKind
import dev.caraalink.carapp.fauto.tts.TtsGenderFilter
import dev.caraalink.carapp.fauto.tts.TtsPreferences
import dev.caraalink.carapp.fauto.tts.TtsSystemEngineInfo
import dev.caraalink.carapp.fauto.tts.TtsVoiceOption
import dev.caraalink.carapp.fauto.tts.VoicePreviewPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

private const val TAG = "TtsSoundSettings"

private const val SYSTEM_PREVIEW_ID = "system"
private const val SYNTH_INDICATOR_MS = 350L
private const val SPEECH_RATE_MIN = 0.70f
private const val SPEECH_RATE_MAX = 1.40f
private const val SPEECH_RATE_STEP = 0.01f
private const val PITCH_MIN = 0.80f
private const val PITCH_MAX = 1.20f
private const val PITCH_STEP = 0.01f
private const val VOLUME_MIN = 0.30f
private const val VOLUME_MAX = 1.00f
private const val VOLUME_STEP = 0.05f

/**
 * The Classic-car SOUND page's assistant-voice cards: the «Голос ассистента» card (engine choice,
 * speech parameters, system voices or offline Piper voices with download management) and the
 * «Приглушение музыки при речи» card (duck mode + assistant volume).
 *
 * Hosted as two sibling cards in the SOUND category so they share one [VoicePreviewPlayer] and one
 * "only one preview at a time" state; changing any relevant setting stops the active preview.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TtsSoundSettingsSection(settings: Settings) {
    val chrome = LocalCarSettingsChrome.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val player = remember { VoicePreviewPlayer(context, scope) }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    val playingId by player.playing.collectAsState()
    val synthesizingId by player.synthesizing.collectAsState()
    val playerError by player.error.collectAsState()
    val models = remember { PiperModelManager.get(context) }
    val modelStates by models.states.collectAsState()

    var engine by remember { mutableStateOf(TtsEngineKind.fromPref(settings.ttsEngine)) }
    var gender by remember { mutableStateOf(TtsGenderFilter.fromPref(settings.ttsGender)) }
    var speechRate by remember { mutableStateOf(settings.ttsSpeechRate.coerceIn(SPEECH_RATE_MIN, SPEECH_RATE_MAX)) }
    var pitch by remember { mutableStateOf(settings.ttsPitch.coerceIn(PITCH_MIN, PITCH_MAX)) }
    var volume by remember { mutableStateOf(settings.ttsVolume.coerceIn(VOLUME_MIN, VOLUME_MAX)) }
    var duckMode by remember { mutableStateOf(TtsDuckMode.fromPref(settings.ttsDuckMode)) }
    var piperVoice by remember { mutableStateOf(PiperVoiceId.fromPref(settings.ttsPiperVoice)) }
    var selectedSystemEngine by remember { mutableStateOf<String?>(null) }
    var selectedVoiceName by remember { mutableStateOf(settings.ttsSystemVoice) }
    var showAllVoices by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<PiperVoiceId?>(null) }

    // ---------------------------------------------------------------- system engines & voices

    var enginesLoading by remember { mutableStateOf(false) }
    var enginesError by remember { mutableStateOf(false) }
    var engines by remember { mutableStateOf<List<TtsSystemEngineInfo>>(emptyList()) }
    var enginesReload by remember { mutableStateOf(0) }

    LaunchedEffect(engine, enginesReload) {
        if (engine != TtsEngineKind.SYSTEM) {
            enginesLoading = false
            return@LaunchedEffect
        }
        enginesLoading = true
        enginesError = false
        try {
            val list = SystemTtsCatalog.engines(context)
            enginesLoading = false
            engines = list
            if (list.isEmpty()) {
                enginesError = true
                selectedSystemEngine = null
            } else {
                enginesError = false
                val saved = settings.ttsSystemEngine
                val current = selectedSystemEngine
                val chosen = when {
                    list.size == 1 -> list[0].packageName
                    saved != null && list.any { it.packageName == saved } -> saved
                    current != null && list.any { it.packageName == current } -> current
                    else -> list[0].packageName
                }
                // Set the package before completing so the voices effect starts once with a real package.
                if (selectedSystemEngine != chosen) selectedSystemEngine = chosen
                if (settings.ttsSystemEngine != chosen) settings.ttsSystemEngine = chosen
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            enginesLoading = false
            Log.w(TAG, "Failed to load system TTS engines", t)
            engines = emptyList()
            enginesError = true
            selectedSystemEngine = null
        }
    }

    var voicesLoading by remember { mutableStateOf(false) }
    var voicesError by remember { mutableStateOf(false) }
    var voices by remember { mutableStateOf<List<TtsVoiceOption>>(emptyList()) }
    var voicesReload by remember { mutableStateOf(0) }

    LaunchedEffect(engine, selectedSystemEngine, voicesReload) {
        if (engine != TtsEngineKind.SYSTEM) {
            voicesLoading = false
            return@LaunchedEffect
        }
        val pkg = selectedSystemEngine
        if (pkg == null) {
            // Engines are still loading, failed, or none installed: there is no package to query yet.
            voicesLoading = false
            return@LaunchedEffect
        }
        voicesLoading = true
        voicesError = false
        try {
            val list = SystemTtsCatalog.voices(context, pkg)
            voicesLoading = false
            voices = list
            voicesError = false
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            voicesLoading = false
            Log.w(TAG, "Failed to load system TTS voices for $pkg", t)
            voices = emptyList()
            voicesError = true
        }
    }

    // Keeps the selected system voice consistent with the gender filter, both on first load and
    // whenever the filter changes. A saved matching voice wins; otherwise the first offline match,
    // then any match, and finally the pinned (mismatched) saved voice when no match exists.
    LaunchedEffect(engine, gender, selectedSystemEngine, voices, voicesLoading, voicesError) {
        if (engine != TtsEngineKind.SYSTEM) return@LaunchedEffect
        if (selectedSystemEngine == null || voicesLoading || voicesError) return@LaunchedEffect
        val saved = settings.ttsSystemVoice ?: selectedVoiceName
        val effective = chooseVoiceForGender(voices, saved, gender)
        if (effective != selectedVoiceName) selectedVoiceName = effective
        if (effective != null) {
            if (settings.ttsSystemVoice != effective) settings.ttsSystemVoice = effective
        } else if (voices.isNotEmpty() && saved != null && voices.none { it.name == saved }) {
            settings.ttsSystemVoice = null
        }
    }

    LaunchedEffect(gender, selectedSystemEngine) {
        showAllVoices = false
    }

    // ---------------------------------------------------------------- Piper auto-selection

    var lastReadyVoices by remember { mutableStateOf<Set<PiperVoiceId>>(emptySet()) }
    LaunchedEffect(engine, modelStates) {
        val ready = PiperVoiceId.entries.filter { modelStates[it]?.status == PiperModelStatus.READY }.toSet()
        val newlyReady = ready - lastReadyVoices
        lastReadyVoices = ready
        if (engine == TtsEngineKind.SHERPA && ready.isNotEmpty() && piperVoice !in ready) {
            val pick = newlyReady.minByOrNull { it.ordinal } ?: ready.minByOrNull { it.ordinal }
            if (pick != null) {
                piperVoice = pick
                settings.ttsPiperVoice = pick.pref
            }
        }
    }

    LaunchedEffect(engine, modelStates) {
        if (engine != TtsEngineKind.SHERPA) {
            confirmDelete = null
        } else {
            val pending = confirmDelete
            if (pending != null && modelStates[pending]?.status != PiperModelStatus.READY) {
                confirmDelete = null
            }
        }
    }

    // ---------------------------------------------------------------- preview state

    var synthId by remember { mutableStateOf<String?>(null) }
    var lastPreviewId by remember { mutableStateOf<String?>(null) }
    var previewGeneration by remember { mutableStateOf(0L) }
    // Player errors are reported as a message string; map them to the voice/slot that was last
    // requested so only that card shows the error line. The player clears error on toggle/stop/end.
    val previewErrorId = if (playerError != null) lastPreviewId else null

    fun currentPrefs(): TtsPreferences = TtsPreferences(
        engine = engine,
        systemEnginePackage = selectedSystemEngine,
        systemVoiceName = selectedVoiceName,
        gender = gender,
        speechRate = speechRate,
        pitch = pitch,
        assistantVolume = volume,
        duckMode = duckMode,
        piperVoice = piperVoice,
    )

    fun toggleSamplePreview(voice: PiperVoiceId) {
        previewGeneration++
        synthId = null
        // Clicking the already-playing sample toggles it off in the player; forget the target.
        lastPreviewId = if (player.playing.value == voice.pref && player.synthesizing.value == null) {
            null
        } else {
            voice.pref
        }
        player.toggleSample(voice, duckMode = duckMode, volume = volume)
    }

    fun toggleLivePreview(
        targetId: String,
        prefs: TtsPreferences,
        voiceLabel: String,
        language: String = "ru-RU",
    ) {
        if (player.playing.value == targetId) {
            previewGeneration++
            synthId = null
            lastPreviewId = null
            player.stop()
            return
        }
        lastPreviewId = targetId
        if (prefs.engine == TtsEngineKind.SYSTEM) {
            // System TTS does not report a synthesis phase; show a short visual grace only.
            synthId = targetId
            val gen = ++previewGeneration
            scope.launch {
                delay(SYNTH_INDICATOR_MS)
                if (previewGeneration == gen && synthId == targetId) synthId = null
            }
        } else {
            // Sherpa reports synthesis via player.synthesizing; no timer is needed.
            synthId = null
        }
        player.toggleLive(
            prefs = prefs,
            text = context.getString(R.string.tts_preview_phrase),
            voiceLabel = voiceLabel,
            language = language,
        )
    }

    fun piperDisplayName(voice: PiperVoiceId): String = context.getString(
        if (voice == PiperVoiceId.IRINA) R.string.tts_piper_irina else R.string.tts_piper_ruslan,
    )

    // Any setting change stops the active preview and resets the preview buttons.
    LaunchedEffect(
        engine, gender, selectedVoiceName, selectedSystemEngine,
        speechRate, pitch, volume, duckMode, piperVoice,
    ) {
        previewGeneration++
        synthId = null
        lastPreviewId = null
        player.stop()
    }

    // ---------------------------------------------------------------- cards

    CarSettingCard(title = stringResource(R.string.tts_card_voice_title)) {
        SupportingText(stringResource(R.string.tts_voice_notifications_hint), chrome)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingPill(
                label = stringResource(R.string.tts_engine_system),
                selected = engine == TtsEngineKind.SYSTEM,
                onClick = {
                    if (engine != TtsEngineKind.SYSTEM) {
                        engine = TtsEngineKind.SYSTEM
                        settings.ttsEngine = TtsEngineKind.SYSTEM.pref
                    }
                },
                allowWrap = true,
            )
            SettingPill(
                label = stringResource(R.string.tts_engine_neural),
                selected = engine == TtsEngineKind.SHERPA,
                onClick = {
                    if (engine != TtsEngineKind.SHERPA) {
                        engine = TtsEngineKind.SHERPA
                        settings.ttsEngine = TtsEngineKind.SHERPA.pref
                    }
                },
                allowWrap = true,
            )
        }

        Text(
            stringResource(R.string.tts_speech_params),
            color = chrome.text,
            fontSize = 20.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        CarSlider(
            label = stringResource(R.string.tts_speech_rate),
            value = speechRate,
            range = SPEECH_RATE_MIN..SPEECH_RATE_MAX,
            step = SPEECH_RATE_STEP,
            valueText = formatMultiplier(speechRate),
            onValueChange = { speechRate = it },
            onValueChangeFinished = { settings.ttsSpeechRate = speechRate },
        )
        CarSlider(
            label = stringResource(R.string.tts_pitch),
            value = pitch,
            range = PITCH_MIN..PITCH_MAX,
            step = PITCH_STEP,
            valueText = formatMultiplier(pitch),
            onValueChange = { pitch = it },
            onValueChangeFinished = { settings.ttsPitch = pitch },
        )

        when (engine) {
            TtsEngineKind.SYSTEM -> SystemVoiceSection(
                chrome = chrome,
                enginesLoading = enginesLoading,
                enginesError = enginesError,
                engines = engines,
                selectedEngine = selectedSystemEngine,
                onSelectEngine = { pkg ->
                    if (pkg != selectedSystemEngine) {
                        selectedSystemEngine = pkg
                        settings.ttsSystemEngine = pkg
                    }
                },
                onRetryEngines = { enginesReload++ },
                gender = gender,
                onSelectGender = { filter ->
                    if (filter != gender) {
                        gender = filter
                        settings.ttsGender = filter.pref
                    }
                },
                voicesLoading = voicesLoading,
                voicesError = voicesError,
                voices = voices,
                selectedVoice = selectedVoiceName,
                onSelectVoice = { voice ->
                    if (voice.name != selectedVoiceName) {
                        selectedVoiceName = voice.name
                        settings.ttsSystemVoice = voice.name
                    }
                },
                onRetryVoices = { voicesReload++ },
                showAll = showAllVoices,
                onShowAllChange = { showAllVoices = it },
                playing = playingId == SYSTEM_PREVIEW_ID,
                synthesizing = synthId == SYSTEM_PREVIEW_ID || synthesizingId == SYSTEM_PREVIEW_ID,
                previewError = previewErrorId == SYSTEM_PREVIEW_ID,
                onPreview = {
                    val option = voices.firstOrNull { it.name == selectedVoiceName }
                    toggleLivePreview(
                        targetId = SYSTEM_PREVIEW_ID,
                        prefs = currentPrefs().copy(engine = TtsEngineKind.SYSTEM),
                        voiceLabel = option?.label.orEmpty(),
                        language = option?.locale ?: "ru-RU",
                    )
                },
            )
            TtsEngineKind.SHERPA -> PiperVoiceSection(
                chrome = chrome,
                modelStates = modelStates,
                selectedVoice = piperVoice,
                playingId = playingId,
                synthId = synthesizingId,
                previewErrorId = previewErrorId,
                confirmDelete = confirmDelete,
                onConfirmDelete = { confirmDelete = it },
                onListen = { voice ->
                    val state = modelStates[voice] ?: PiperModelState()
                    if (state.status == PiperModelStatus.READY) {
                        toggleLivePreview(
                            targetId = voice.pref,
                            prefs = currentPrefs().copy(engine = TtsEngineKind.SHERPA, piperVoice = voice),
                            voiceLabel = piperDisplayName(voice),
                        )
                    } else {
                        toggleSamplePreview(voice)
                    }
                },
                onDownload = { voice ->
                    confirmDelete = null
                    models.download(voice)
                },
                onCancel = { voice -> models.cancel(voice) },
                onSelect = { voice ->
                    if (voice != piperVoice) {
                        piperVoice = voice
                        settings.ttsPiperVoice = voice.pref
                    }
                },
                onDelete = { voice ->
                    confirmDelete = null
                    val isPreviewTarget = player.playing.value == voice.pref ||
                        player.synthesizing.value == voice.pref ||
                        lastPreviewId == voice.pref
                    if (isPreviewTarget) {
                        previewGeneration++
                        synthId = null
                        lastPreviewId = null
                        player.stop()
                    }
                    models.delete(voice)
                },
            )
        }
    }

    CarSettingCard(title = stringResource(R.string.tts_duck_card_title)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.tts_duck_choice),
                color = chrome.text,
                fontSize = 20.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TtsDuckMode.entries.forEach { mode ->
                    SettingPill(
                        label = duckModeLabel(mode),
                        selected = duckMode == mode,
                        onClick = {
                            if (duckMode != mode) {
                                duckMode = mode
                                settings.ttsDuckMode = mode.pref
                            }
                        },
                        allowWrap = true,
                    )
                }
            }
            SupportingText(duckModeHint(duckMode), chrome)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(chrome.divider))
        CarSlider(
            label = stringResource(R.string.tts_volume_label),
            value = volume,
            range = VOLUME_MIN..VOLUME_MAX,
            step = VOLUME_STEP,
            valueText = formatPercent(volume),
            supporting = stringResource(R.string.tts_volume_hint),
            onValueChange = { volume = it },
            onValueChangeFinished = { settings.ttsVolume = volume },
        )
    }
}

// ---------------------------------------------------------------- system voice UI

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SystemVoiceSection(
    chrome: CarSettingsChrome,
    enginesLoading: Boolean,
    enginesError: Boolean,
    engines: List<TtsSystemEngineInfo>,
    selectedEngine: String?,
    onSelectEngine: (String) -> Unit,
    onRetryEngines: () -> Unit,
    gender: TtsGenderFilter,
    onSelectGender: (TtsGenderFilter) -> Unit,
    voicesLoading: Boolean,
    voicesError: Boolean,
    voices: List<TtsVoiceOption>,
    selectedVoice: String?,
    onSelectVoice: (TtsVoiceOption) -> Unit,
    onRetryVoices: () -> Unit,
    showAll: Boolean,
    onShowAllChange: (Boolean) -> Unit,
    playing: Boolean,
    synthesizing: Boolean,
    previewError: Boolean,
    onPreview: () -> Unit,
) {
    val selectedOption = voices.firstOrNull { it.name == selectedVoice }
    val engineReady = !enginesLoading && !enginesError && engines.isNotEmpty()
    val previewEnabled = engineReady && !voicesLoading && !voicesError && selectedOption != null

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            enginesLoading -> LoadingRow(stringResource(R.string.tts_engines_loading), chrome)
            enginesError || engines.isEmpty() -> ErrorRetryBlock(
                message = stringResource(R.string.tts_engines_error),
                chrome = chrome,
                onRetry = onRetryEngines,
            )
            engines.size == 1 -> SupportingText(
                stringResource(R.string.tts_system_engine_single, engines[0].label),
                chrome,
            )
            else -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.tts_system_engine_label),
                    color = chrome.text,
                    fontSize = 20.sp,
                    lineHeight = 26.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    engines.forEach { info ->
                        SettingPill(
                            label = info.label,
                            selected = info.packageName == selectedEngine,
                            onClick = { onSelectEngine(info.packageName) },
                            allowWrap = true,
                        )
                    }
                }
            }
        }

        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.tts_gender_label),
                color = chrome.text,
                fontSize = 20.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TtsGenderFilter.entries.forEach { filter ->
                    SettingPill(
                        label = genderLabel(filter),
                        selected = gender == filter,
                        onClick = { onSelectGender(filter) },
                    )
                }
            }
        }

        if (engineReady) {
            when {
                voicesLoading -> LoadingRow(stringResource(R.string.tts_voices_loading), chrome)
                voicesError -> ErrorRetryBlock(
                    message = stringResource(R.string.tts_voices_error),
                    chrome = chrome,
                    onRetry = onRetryVoices,
                )
                else -> SystemVoiceList(
                    chrome = chrome,
                    voices = voices,
                    gender = gender,
                    selectedVoice = selectedVoice,
                    onSelectVoice = onSelectVoice,
                    showAll = showAll,
                    onShowAllChange = onShowAllChange,
                )
            }
        }

        PreviewAction(
            playing = playing,
            synthesizing = synthesizing,
            enabled = previewEnabled,
            listenLabel = stringResource(R.string.tts_preview_listen),
            listenDesc = stringResource(R.string.tts_preview_listen_voice, selectedOption?.label.orEmpty()),
            stopDesc = stringResource(R.string.tts_preview_stop_voice, selectedOption?.label.orEmpty()),
            onToggle = onPreview,
        )
        if (previewError) {
            ErrorText(stringResource(R.string.tts_preview_error))
        }
    }
}

@Composable
private fun SystemVoiceList(
    chrome: CarSettingsChrome,
    voices: List<TtsVoiceOption>,
    gender: TtsGenderFilter,
    selectedVoice: String?,
    onSelectVoice: (TtsVoiceOption) -> Unit,
    showAll: Boolean,
    onShowAllChange: (Boolean) -> Unit,
) {
    val selectedOption = voices.firstOrNull { it.name == selectedVoice }
    val summary = if (selectedOption != null) {
        stringResource(
            R.string.tts_selected_voice_summary,
            selectedOption.label,
            genderAdj(selectedOption.gender),
            if (selectedOption.networkRequired) stringResource(R.string.tts_voice_online_adj)
            else stringResource(R.string.tts_voice_offline_adj),
        )
    } else {
        stringResource(R.string.tts_no_voice_selected)
    }
    val matches = { voice: TtsVoiceOption -> gender == TtsGenderFilter.ANY || voice.gender == gender }
    val filtered = voices.filter(matches).sortedWith(compareBy<TtsVoiceOption> { it.networkRequired })
    val pinnedHidden = selectedOption != null && !matches(selectedOption)
    val ordered = buildList {
        if (selectedOption != null) add(selectedOption)
        addAll(filtered.filter { it.name != selectedOption?.name })
    }
    val visible = if (showAll) ordered else ordered.take(4)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SupportingText(summary, chrome)
        visible.forEach { voice ->
            VoiceRow(
                voice = voice,
                selected = voice.name == selectedVoice,
                pinnedBadge = pinnedHidden && voice.name == selectedVoice,
                onClick = { onSelectVoice(voice) },
            )
        }
        if (filtered.isEmpty()) {
            Text(
                stringResource(R.string.tts_voice_filter_empty),
                color = chrome.muted,
                fontSize = 16.sp,
                lineHeight = 22.sp,
            )
        }
        if (ordered.size > 4) {
            ActionPill(
                label = if (showAll) {
                    stringResource(R.string.tts_voice_show_less)
                } else {
                    stringResource(R.string.tts_voice_show_more, ordered.size - 4)
                },
                onClick = { onShowAllChange(!showAll) },
                tone = PillTone.Neutral,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceRow(
    voice: TtsVoiceOption,
    selected: Boolean,
    pinnedBadge: Boolean,
    onClick: () -> Unit,
) {
    val chrome = LocalCarSettingsChrome.current
    val shape = RoundedCornerShape(16.dp)
    val fill = if (selected) chrome.selectedFill ?: chrome.tileFill else chrome.tileFill
    val border = if (selected) Modifier.selectedBorder(chrome, shape) else Modifier.border(1.dp, chrome.tileBorder, shape)
    val supporting = if (pinnedBadge) {
        stringResource(R.string.tts_voice_selected_badge)
    } else {
        listOf(
            voice.locale,
            genderAdj(voice.gender),
            if (voice.networkRequired) stringResource(R.string.tts_voice_online) else stringResource(R.string.tts_voice_offline),
        ).joinToString(" · ")
    }
    val selectedState = stringResource(R.string.tts_piper_selected_chip)
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(fill)
            .then(border)
            .carFocusHighlight(shape)
            .semantics { if (selected) stateDescription = selectedState }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                voice.label,
                color = if (selected) chrome.selectedContent else chrome.text,
                fontSize = 18.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                supporting,
                color = chrome.muted,
                fontSize = 16.sp,
                lineHeight = 20.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (voice.networkRequired) {
                Spacer(Modifier.height(2.dp))
                WarnChip(stringResource(R.string.tts_voice_network_chip), chrome)
            }
        }
        if (selected) {
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.Rounded.Check,
                contentDescription = null,
                tint = chrome.accent,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

// ---------------------------------------------------------------- Piper voice UI

@Composable
private fun PiperVoiceSection(
    chrome: CarSettingsChrome,
    modelStates: Map<PiperVoiceId, PiperModelState>,
    selectedVoice: PiperVoiceId,
    playingId: String?,
    synthId: String?,
    previewErrorId: String?,
    confirmDelete: PiperVoiceId?,
    onConfirmDelete: (PiperVoiceId?) -> Unit,
    onListen: (PiperVoiceId) -> Unit,
    onDownload: (PiperVoiceId) -> Unit,
    onCancel: (PiperVoiceId) -> Unit,
    onSelect: (PiperVoiceId) -> Unit,
    onDelete: (PiperVoiceId) -> Unit,
) {
    val anyReady = PiperVoiceId.entries.any { modelStates[it]?.status == PiperModelStatus.READY }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.tts_piper_voices_label),
                color = chrome.text,
                fontSize = 20.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            SupportingText(stringResource(R.string.tts_piper_voices_hint), chrome)
        }
        if (!anyReady) {
            Text(
                stringResource(R.string.tts_piper_no_voice_warning),
                color = chrome.warnContent,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        PiperVoiceId.entries.forEach { voice ->
            val state = modelStates[voice] ?: PiperModelState()
            val selected = state.status == PiperModelStatus.READY && selectedVoice == voice
            PiperVoiceCard(
                chrome = chrome,
                voice = voice,
                state = state,
                selected = selected,
                playing = playingId == voice.pref,
                synthesizing = synthId == voice.pref,
                previewError = previewErrorId == voice.pref,
                confirmDelete = confirmDelete == voice,
                onConfirmDelete = onConfirmDelete,
                onListen = { onListen(voice) },
                onDownload = { onDownload(voice) },
                onCancel = { onCancel(voice) },
                onSelect = { onSelect(voice) },
                onDelete = { onDelete(voice) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PiperVoiceCard(
    chrome: CarSettingsChrome,
    voice: PiperVoiceId,
    state: PiperModelState,
    selected: Boolean,
    playing: Boolean,
    synthesizing: Boolean,
    previewError: Boolean,
    confirmDelete: Boolean,
    onConfirmDelete: (PiperVoiceId?) -> Unit,
    onListen: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    val female = voice == PiperVoiceId.IRINA
    val name = stringResource(if (female) R.string.tts_piper_irina else R.string.tts_piper_ruslan)
    val description = stringResource(if (female) R.string.tts_piper_irina_desc else R.string.tts_piper_ruslan_desc)
    val meta = stringResource(
        R.string.tts_piper_meta,
        stringResource(if (female) R.string.tts_gender_female else R.string.tts_gender_male),
    )
    val listenLabel = stringResource(R.string.tts_preview_listen)
    val listenDesc = stringResource(R.string.tts_preview_listen_voice, name)
    val stopDesc = stringResource(R.string.tts_preview_stop_voice, name)
    val selectDesc = stringResource(R.string.tts_action_select_voice, name)
    val deleteDesc = stringResource(R.string.tts_action_delete_voice, name)
    val downloadDesc = stringResource(R.string.tts_action_download_voice, name)
    val cancelDownloadDesc = stringResource(R.string.tts_action_cancel_download_voice, name)
    val retryDownloadDesc = stringResource(R.string.tts_action_retry_voice, name)
    val selectedState = stringResource(R.string.tts_piper_selected_chip)

    val shape = RoundedCornerShape(16.dp)
    val fill = if (selected) chrome.selectedFill ?: chrome.tileFill else chrome.cardFill
    val border = if (selected) Modifier.selectedBorder(chrome, shape) else Modifier.border(1.dp, chrome.tileBorder, shape)
    val cancelFocus = remember { FocusRequester() }

    LaunchedEffect(confirmDelete) {
        if (confirmDelete) runCatching { cancelFocus.requestFocus() }
    }

    Column(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(fill)
            .then(border)
            .semantics { if (selected) stateDescription = selectedState }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp)
                    .clip(CircleShape)
                    .background(chrome.tileFill)
                    .border(1.dp, chrome.tileBorder, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    name.take(1),
                    color = chrome.accent,
                    fontSize = 20.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    name,
                    color = chrome.text,
                    fontSize = 20.sp,
                    lineHeight = 26.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    meta,
                    color = chrome.muted,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selected) {
                Spacer(Modifier.width(8.dp))
                SelectedChip(stringResource(R.string.tts_piper_selected_chip), chrome)
            }
        }
        Text(
            description,
            color = chrome.muted,
            fontSize = 16.sp,
            lineHeight = 21.sp,
        )

        when (state.status) {
            PiperModelStatus.NOT_DOWNLOADED -> {
                SupportingText(stringResource(R.string.tts_piper_wifi_hint), chrome)
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PreviewAction(
                        playing = playing,
                        synthesizing = synthesizing,
                        enabled = true,
                        listenLabel = listenLabel,
                        listenDesc = listenDesc,
                        stopDesc = stopDesc,
                        onToggle = onListen,
                    )
                    ActionPill(
                        label = stringResource(R.string.tts_piper_download),
                        onClick = onDownload,
                        tone = PillTone.Accent,
                        leading = Icons.Rounded.Download,
                        contentDescription = downloadDesc,
                    )
                }
            }
            PiperModelStatus.DOWNLOADING -> {
                val percent = (state.progress * 100f).roundToInt().coerceIn(0, 100)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.tts_piper_downloading),
                        color = chrome.text,
                        fontSize = 18.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "$percent%",
                        color = chrome.text,
                        fontSize = 18.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                DeterminateProgress(state.progress, chrome)
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PreviewAction(
                        playing = playing,
                        synthesizing = synthesizing,
                        enabled = true,
                        listenLabel = listenLabel,
                        listenDesc = listenDesc,
                        stopDesc = stopDesc,
                        onToggle = onListen,
                    )
                    ActionPill(
                        label = stringResource(R.string.tts_piper_cancel),
                        onClick = onCancel,
                        tone = PillTone.Neutral,
                        contentDescription = cancelDownloadDesc,
                    )
                }
            }
            PiperModelStatus.EXTRACTING -> {
                Text(
                    stringResource(R.string.tts_piper_extracting),
                    color = chrome.text,
                    fontSize = 18.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Medium,
                )
                IndeterminateProgress(chrome, stringResource(R.string.tts_piper_extracting))
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PreviewAction(
                        playing = playing,
                        synthesizing = synthesizing,
                        enabled = true,
                        listenLabel = listenLabel,
                        listenDesc = listenDesc,
                        stopDesc = stopDesc,
                        onToggle = onListen,
                    )
                    ActionPill(
                        label = stringResource(R.string.tts_piper_cancel),
                        onClick = onCancel,
                        tone = PillTone.Neutral,
                        contentDescription = cancelDownloadDesc,
                    )
                }
            }
            PiperModelStatus.READY -> {
                if (confirmDelete) {
                    Text(
                        stringResource(R.string.tts_piper_delete_confirm_title, name),
                        color = chrome.text,
                        fontSize = 18.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ActionPill(
                            label = stringResource(R.string.tts_piper_delete_confirm_action),
                            onClick = onDelete,
                            tone = PillTone.Danger,
                            leading = Icons.Rounded.Delete,
                            contentDescription = deleteDesc,
                        )
                        ActionPill(
                            label = stringResource(R.string.tts_piper_cancel),
                            onClick = { onConfirmDelete(null) },
                            tone = PillTone.Neutral,
                            modifier = Modifier.focusRequester(cancelFocus),
                        )
                    }
                } else {
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PreviewAction(
                            playing = playing,
                            synthesizing = synthesizing,
                            enabled = true,
                            listenLabel = listenLabel,
                            listenDesc = listenDesc,
                            stopDesc = stopDesc,
                            onToggle = onListen,
                        )
                        if (!selected) {
                            ActionPill(
                                label = stringResource(R.string.tts_piper_select),
                                onClick = onSelect,
                                tone = PillTone.Accent,
                                leading = Icons.Rounded.Check,
                                contentDescription = selectDesc,
                            )
                        }
                        ActionPill(
                            label = stringResource(R.string.tts_piper_delete),
                            onClick = { onConfirmDelete(voice) },
                            tone = PillTone.Neutral,
                            leading = Icons.Rounded.Delete,
                            contentDescription = deleteDesc,
                        )
                    }
                }
            }
            PiperModelStatus.ERROR -> {
                ErrorText(state.error?.takeIf { it.isNotBlank() } ?: stringResource(R.string.tts_piper_error_fallback))
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PreviewAction(
                        playing = playing,
                        synthesizing = synthesizing,
                        enabled = true,
                        listenLabel = listenLabel,
                        listenDesc = listenDesc,
                        stopDesc = stopDesc,
                        onToggle = onListen,
                    )
                    ActionPill(
                        label = stringResource(R.string.tts_piper_retry),
                        onClick = onDownload,
                        tone = PillTone.Accent,
                        contentDescription = retryDownloadDesc,
                    )
                }
            }
        }
        if (previewError && !confirmDelete) {
            ErrorText(stringResource(R.string.tts_preview_error))
        }
    }
}

// ---------------------------------------------------------------- shared pieces

private enum class PillTone { Neutral, Accent, Selected, Danger }

private fun Modifier.selectedBorder(chrome: CarSettingsChrome, shape: Shape): Modifier {
    val brush = chrome.selectedBorder
    return if (brush != null) {
        border(chrome.selectedBorderWidth, brush, shape)
    } else {
        border(2.dp, chrome.accent, shape)
    }
}

@Composable
private fun ActionPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: PillTone = PillTone.Neutral,
    enabled: Boolean = true,
    loading: Boolean = false,
    leading: ImageVector? = null,
    contentDescription: String? = null,
    stateDesc: String? = null,
) {
    val chrome = LocalCarSettingsChrome.current
    val shape = RoundedCornerShape(16.dp)
    val look: Triple<Color, Modifier, Color> = when (tone) {
        PillTone.Neutral -> Triple(
            chrome.tileFill,
            Modifier.border(1.dp, chrome.tileBorder, shape),
            chrome.text,
        )
        PillTone.Accent -> Triple(
            chrome.accent,
            Modifier,
            chrome.switchOnThumb,
        )
        PillTone.Selected -> Triple(
            chrome.selectedFill ?: chrome.tileFill,
            Modifier.selectedBorder(chrome, shape),
            chrome.selectedContent,
        )
        PillTone.Danger -> Triple(
            MaterialTheme.colorScheme.error,
            Modifier,
            MaterialTheme.colorScheme.onError,
        )
    }
    val fill = look.first
    val border = look.second
    val fg = look.third
    val alpha = if (enabled) 1f else 0.38f
    val desc = contentDescription ?: label
    val stateValue = stateDesc?.takeIf { it.isNotEmpty() }
    Row(
        modifier
            .heightIn(min = 56.dp)
            .alpha(alpha)
            .clip(shape)
            .background(fill)
            .then(border)
            .carFocusHighlight(shape)
            .semantics {
                this.contentDescription = desc
                if (stateValue != null) this.stateDescription = stateValue
            }
            .clickable(enabled = enabled && !loading, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            loading -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = fg,
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(8.dp))
            }
            leading != null -> {
                Icon(
                    leading,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
            }
        }
        Text(
            label,
            color = fg,
            fontSize = 18.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PreviewAction(
    playing: Boolean,
    synthesizing: Boolean,
    enabled: Boolean,
    listenLabel: String,
    listenDesc: String,
    stopDesc: String,
    onToggle: () -> Unit,
) {
    val synthLabel = stringResource(R.string.tts_preview_synthesizing)
    when {
        synthesizing -> ActionPill(
            label = synthLabel,
            onClick = {},
            enabled = false,
            loading = true,
            tone = PillTone.Neutral,
            contentDescription = listenDesc,
            stateDesc = synthLabel,
        )
        playing -> ActionPill(
            label = stringResource(R.string.tts_preview_stop),
            onClick = onToggle,
            tone = PillTone.Selected,
            leading = Icons.Rounded.Stop,
            contentDescription = stopDesc,
            stateDesc = stringResource(R.string.tts_state_playing),
        )
        else -> ActionPill(
            label = listenLabel,
            onClick = onToggle,
            tone = PillTone.Neutral,
            enabled = enabled,
            leading = Icons.Rounded.PlayArrow,
            contentDescription = listenDesc,
        )
    }
}

@Composable
private fun LoadingRow(text: String, chrome: CarSettingsChrome) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            color = chrome.accent,
            strokeWidth = 2.dp,
        )
        Spacer(Modifier.width(10.dp))
        SupportingText(text, chrome)
    }
}

@Composable
private fun ErrorRetryBlock(message: String, chrome: CarSettingsChrome, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ErrorText(message)
        ActionPill(
            label = stringResource(R.string.tts_action_retry),
            onClick = onRetry,
            tone = PillTone.Neutral,
        )
    }
}

@Composable
private fun ErrorText(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.error,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Medium,
    )
}

@Composable
private fun WarnChip(text: String, chrome: CarSettingsChrome, modifier: Modifier = Modifier) {
    Text(
        text,
        color = chrome.warnContent,
        fontSize = 16.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Bold,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(chrome.warnFill)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun SelectedChip(text: String, chrome: CarSettingsChrome) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier
            .clip(shape)
            .background(chrome.tileFill)
            .border(1.dp, chrome.accent, shape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Rounded.Check,
            contentDescription = null,
            tint = chrome.accent,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text,
            color = chrome.accent,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun DeterminateProgress(progress: Float, chrome: CarSettingsChrome) {
    val shape = RoundedCornerShape(4.dp)
    val clamped = progress.coerceIn(0f, 1f)
    val percentText = "${(clamped * 100f).roundToInt()}%"
    Box(
        Modifier.fillMaxWidth().height(8.dp).clip(shape).background(chrome.tileFill)
            .semantics { stateDescription = percentText },
    ) {
        Box(
            Modifier.fillMaxWidth(clamped).fillMaxHeight().background(chrome.accent),
        )
    }
}

@Composable
private fun IndeterminateProgress(chrome: CarSettingsChrome, label: String) {
    val transition = rememberInfiniteTransition(label = "tts-progress")
    val x by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 1200, easing = LinearEasing)),
        label = "tts-progress-x",
    )
    val shape = RoundedCornerShape(4.dp)
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(8.dp).clip(shape).background(chrome.tileFill)
            .semantics { stateDescription = label },
    ) {
        val barWidth = maxWidth * 0.35f
        Box(
            Modifier
                .offset(x = (maxWidth - barWidth) * x)
                .width(barWidth)
                .fillMaxHeight()
                .background(chrome.accent),
        )
    }
}

/**
 * Custom Classic slider: 20sp Medium label, 18sp SemiBold value (min 64dp), 8dp rounded track with
 * chrome.accent active / chrome.tileFill inactive, 28dp accent thumb with a 3dp cardFill ring,
 * 56dp touch row, D-pad left/right stepping and slider semantics for screen readers.
 */
@Composable
private fun CarSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    valueText: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    val chrome = LocalCarSettingsChrome.current
    val span = (range.endInclusive - range.start).coerceAtLeast(0.0001f)
    val coerced = value.coerceIn(range.start, range.endInclusive)
    val fraction = ((coerced - range.start) / span).coerceIn(0f, 1f)
    val intervals = ((span / step).roundToInt()).coerceAtLeast(1)
    val snap: (Float) -> Float = remember(range, step) {
        { raw: Float ->
            (range.start + ((raw - range.start) / step).roundToInt() * step)
                .coerceIn(range.start, range.endInclusive)
        }
    }
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestOnFinish by rememberUpdatedState(onValueChangeFinished)
    val focusShape = RoundedCornerShape(16.dp)
    val trackShape = RoundedCornerShape(4.dp)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                color = chrome.text,
                fontSize = 20.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                valueText,
                color = chrome.text,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(min = 64.dp).padding(start = 8.dp),
            )
        }
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .clip(focusShape)
                .carFocusHighlight(focusShape)
                .semantics {
                    this.contentDescription = label
                    this.stateDescription = valueText
                    this.progressBarRangeInfo = ProgressBarRangeInfo(
                        current = coerced,
                        range = range.start..range.endInclusive,
                        steps = intervals - 1,
                    )
                    setProgress { target ->
                        latestOnChange(snap(target))
                        latestOnFinish()
                        true
                    }
                }
                .onKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown) {
                        when (event.key) {
                            Key.DirectionLeft -> {
                                latestOnChange(snap(coerced - step))
                                latestOnFinish()
                                true
                            }
                            Key.DirectionRight -> {
                                latestOnChange(snap(coerced + step))
                                latestOnFinish()
                                true
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                }
                .focusable(enabled = enabled)
                .pointerInput(range, step, enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { offset ->
                        val width = size.width.coerceAtLeast(1).toFloat()
                        latestOnChange(snap(range.start + (offset.x / width) * span))
                        latestOnFinish()
                    }
                }
                .pointerInput(range, step, enabled) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            val width = size.width.coerceAtLeast(1).toFloat()
                            latestOnChange(snap(range.start + (offset.x / width) * span))
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val width = size.width.coerceAtLeast(1).toFloat()
                            latestOnChange(snap(range.start + (change.position.x / width) * span))
                        },
                        onDragEnd = { latestOnFinish() },
                        onDragCancel = { latestOnFinish() },
                    )
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                Modifier.fillMaxWidth().height(8.dp).clip(trackShape).background(chrome.tileFill),
            ) {
                Box(
                    Modifier.fillMaxWidth(fraction).fillMaxHeight().background(chrome.accent),
                )
            }
            val thumbSize = 28.dp
            Box(
                Modifier
                    .offset(x = (maxWidth - thumbSize) * fraction)
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(chrome.cardFill)
                    .padding(3.dp)
                    .clip(CircleShape)
                    .background(chrome.accent),
            )
        }
        if (supporting != null) {
            SupportingText(supporting, chrome)
        }
    }
}

// ---------------------------------------------------------------- labels & formatting

private fun chooseVoiceForGender(
    list: List<TtsVoiceOption>,
    saved: String?,
    gender: TtsGenderFilter,
): String? {
    val matches = { voice: TtsVoiceOption -> gender == TtsGenderFilter.ANY || voice.gender == gender }
    val savedVoice = saved?.let { name -> list.firstOrNull { it.name == name } }
    if (savedVoice != null && matches(savedVoice)) return savedVoice.name
    val candidates = list.filter(matches).sortedWith(compareBy<TtsVoiceOption> { it.networkRequired })
    val pick = candidates.firstOrNull { !it.networkRequired } ?: candidates.firstOrNull()
    if (pick != null) return pick.name
    return savedVoice?.name
}

@Composable
private fun genderLabel(filter: TtsGenderFilter): String = when (filter) {
    TtsGenderFilter.ANY -> stringResource(R.string.tts_gender_any)
    TtsGenderFilter.FEMALE -> stringResource(R.string.tts_gender_female)
    TtsGenderFilter.MALE -> stringResource(R.string.tts_gender_male)
}

@Composable
private fun genderAdj(filter: TtsGenderFilter): String = when (filter) {
    TtsGenderFilter.ANY -> stringResource(R.string.tts_gender_any_adj)
    TtsGenderFilter.FEMALE -> stringResource(R.string.tts_gender_female_adj)
    TtsGenderFilter.MALE -> stringResource(R.string.tts_gender_male_adj)
}

@Composable
private fun duckModeLabel(mode: TtsDuckMode): String = when (mode) {
    TtsDuckMode.DUCK -> stringResource(R.string.tts_duck_mode_duck)
    TtsDuckMode.PAUSE -> stringResource(R.string.tts_duck_mode_pause)
    TtsDuckMode.SOFTWARE_VOLUME -> stringResource(R.string.tts_duck_mode_software)
}

@Composable
private fun duckModeHint(mode: TtsDuckMode): String = when (mode) {
    TtsDuckMode.DUCK -> stringResource(R.string.tts_duck_hint_duck)
    TtsDuckMode.PAUSE -> stringResource(R.string.tts_duck_hint_pause)
    TtsDuckMode.SOFTWARE_VOLUME -> stringResource(R.string.tts_duck_hint_software)
}

private fun formatMultiplier(value: Float): String =
    String.format(Locale.getDefault(), "%.2f×", value)

private fun formatPercent(value: Float): String =
    "${(value * 100f).roundToInt().coerceIn(0, 100)}%"
