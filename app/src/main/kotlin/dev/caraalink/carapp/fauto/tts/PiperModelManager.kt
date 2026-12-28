package dev.caraalink.carapp.fauto.tts

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** Lifecycle of one downloadable Piper voice. */
enum class PiperModelStatus {
    NOT_DOWNLOADED,
    DOWNLOADING,
    EXTRACTING,
    READY,
    ERROR,
}

/** Snapshot of a Piper voice's download/install state. */
data class PiperModelState(
    val status: PiperModelStatus = PiperModelStatus.NOT_DOWNLOADED,
    val progress: Float = 0f,
    val error: String? = null,
)

/** Static description of a bundled-offline Piper voice and where to fetch it from. */
data class PiperVoiceInfo(
    val id: PiperVoiceId,
    val nameRu: String,
    val nameEn: String,
    val female: Boolean,
    val approxBytes: Long,
    val url: String,
)

/** Catalog of the Piper voices available for offline download. */
object PiperVoices {
    private const val RELEASE_BASE =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models"

    val IRINA = PiperVoiceInfo(
        id = PiperVoiceId.IRINA,
        nameRu = "Ирина",
        nameEn = "Irina",
        female = true,
        approxBytes = 67_000_000L,
        url = "$RELEASE_BASE/vits-piper-ru_RU-irina-medium.tar.bz2",
    )

    val RUSLAN = PiperVoiceInfo(
        id = PiperVoiceId.RUSLAN,
        nameRu = "Руслан",
        nameEn = "Ruslan",
        female = false,
        approxBytes = 67_000_000L,
        url = "$RELEASE_BASE/vits-piper-ru_RU-ruslan-medium.tar.bz2",
    )

    val all: List<PiperVoiceInfo> = listOf(IRINA, RUSLAN)

    fun of(voice: PiperVoiceId): PiperVoiceInfo = when (voice) {
        PiperVoiceId.IRINA -> IRINA
        PiperVoiceId.RUSLAN -> RUSLAN
    }
}

/** Resolved on-device files of an installed Piper voice. */
data class PiperModelFiles(
    val model: File,
    val tokens: File,
    val dataDir: File,
)

/**
 * Downloads, extracts, tracks and deletes the offline Piper voices used by [SherpaNeuralTtsEngine].
 *
 * Installed layout: `filesDir/tts_models/<voice>/ru_RU-<voice>-medium.onnx`, `tokens.txt`, `espeak-ng-data/`.
 *
 * Per-voice operations are serialized with a mutex and every attempt has its own token and
 * attempt-specific temp paths (`download-<token>.tar.bz2`, `.extract-<token>`), so a cancelled or
 * deleted attempt can never clobber or recreate files belonging to a newer attempt.
 */
class PiperModelManager private constructor(appContext: Context) {
    private val context: Context = appContext.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val lock = Any()
    private var attemptSeq = 0L
    private val attempts = mutableMapOf<PiperVoiceId, Long>()
    private val jobs = mutableMapOf<PiperVoiceId, Job>()
    private val voiceLocks = ConcurrentHashMap<PiperVoiceId, Mutex>()
    private val activeConnections = ConcurrentHashMap<PiperVoiceId, HttpURLConnection>()

    private val _states = MutableStateFlow(initialStates())
    val states: StateFlow<Map<PiperVoiceId, PiperModelState>> = _states.asStateFlow()

    private val perVoiceFlows = ConcurrentHashMap<PiperVoiceId, StateFlow<PiperModelState>>()

    /** Convenience per-voice view of [states]. */
    fun state(voice: PiperVoiceId): StateFlow<PiperModelState> =
        perVoiceFlows.getOrPut(voice) {
            states.map { it[voice] ?: PiperModelState() }
                .stateIn(scope, SharingStarted.Eagerly, _states.value[voice] ?: PiperModelState())
        }

    private fun lockFor(voice: PiperVoiceId): Mutex =
        voiceLocks.getOrPut(voice) { Mutex() }

    private fun initialStates(): Map<PiperVoiceId, PiperModelState> =
        PiperVoiceId.entries.associateWith { voice ->
            if (filesFor(voice) != null) {
                PiperModelState(PiperModelStatus.READY, 1f)
            } else {
                PiperModelState()
            }
        }

    fun modelDirectory(voice: PiperVoiceId): File =
        File(File(context.filesDir, MODELS_DIR), voice.pref)

    private fun modelFileName(voice: PiperVoiceId): String = "ru_RU-${voice.pref}-medium.onnx"

    private fun requiredNames(voice: PiperVoiceId): Set<String> =
        setOf(modelFileName(voice), "tokens.txt", "espeak-ng-data")

    private fun archiveName(token: Long): String = "download-$token.tar.bz2"

    private fun extractDirName(token: Long): String = ".extract-$token"

    private fun isTempName(name: String): Boolean =
        name == LEGACY_ARCHIVE_NAME ||
            name == LEGACY_EXTRACT_DIR_NAME ||
            (name.startsWith("download-") && name.endsWith(".tar.bz2")) ||
            name.startsWith(".extract-")

    /** Non-null when model, tokens and espeak-ng-data are all present on disk. */
    fun modelFiles(voice: PiperVoiceId): PiperModelFiles? = filesFor(voice)

    private fun filesFor(voice: PiperVoiceId): PiperModelFiles? {
        val dir = modelDirectory(voice)
        val model = File(dir, modelFileName(voice))
        val tokens = File(dir, "tokens.txt")
        val dataDir = File(dir, "espeak-ng-data")
        return if (model.isFile && tokens.isFile && dataDir.isDirectory) {
            PiperModelFiles(model, tokens, dataDir)
        } else {
            null
        }
    }

    fun isInstalled(voice: PiperVoiceId): Boolean = filesFor(voice) != null

    /** Starts downloading/extracting [voice]. Ignored while a download for it is already running. */
    fun download(voice: PiperVoiceId) {
        var staleJob: Job? = null
        var newJob: Job? = null
        var newToken = 0L
        synchronized(lock) {
            val status = _states.value[voice]?.status
            if (status == PiperModelStatus.DOWNLOADING || status == PiperModelStatus.EXTRACTING) return
            if (status == PiperModelStatus.READY && filesFor(voice) != null) return
            val token = ++attemptSeq
            attempts[voice] = token
            setStateLocked(voice, PiperModelState(PiperModelStatus.DOWNLOADING, 0f))
            staleJob = jobs.remove(voice)
            // Lazy start so the job reference is published before runDownload can finish/remove it.
            val job = scope.launch(start = CoroutineStart.LAZY) { runDownload(voice, token) }
            jobs[voice] = job
            newJob = job
            newToken = token
        }
        staleJob?.let { old ->
            // Any previous attempt is stale (token invalidated above); stop it before starting.
            old.cancel()
            disconnectActive(voice)
        }
        val launchJob = newJob
        val stillCurrent = synchronized(lock) { attempts[voice] == newToken }
        if (stillCurrent && launchJob != null) {
            launchJob.start()
        } else {
            launchJob?.cancel()
        }
    }

    /** Cancels an in-flight download/extraction; the voice returns to [PiperModelStatus.NOT_DOWNLOADED]. */
    fun cancel(voice: PiperVoiceId) {
        var job: Job? = null
        var cleanupToken: Long? = null
        var wasActive = false
        synchronized(lock) {
            val status = _states.value[voice]?.status
            wasActive = status == PiperModelStatus.DOWNLOADING ||
                status == PiperModelStatus.EXTRACTING
            val existingJob = jobs[voice]
            if (!wasActive && (existingJob == null || existingJob.isCompleted)) {
                // Nothing in flight (e.g. already cancelled or READY/ERROR): leave state and any
                // pending token-guarded cleanup untouched.
                return
            }
            val token = ++attemptSeq
            attempts[voice] = token
            job = jobs.remove(voice)
            if (wasActive) {
                setStateLocked(voice, PiperModelState(PiperModelStatus.NOT_DOWNLOADED))
                cleanupToken = token
            }
        }
        val oldJob = job
        if (oldJob != null || wasActive) {
            oldJob?.cancel()
            disconnectActive(voice)
        }
        val token = cleanupToken
        val cancelled = oldJob
        if (wasActive && token != null) {
            scope.launch {
                cancelled?.join()
                if (!isCurrentAttempt(voice, token)) return@launch
                lockFor(voice).withLock {
                    if (!isCurrentAttempt(voice, token)) return@withLock
                    cleanupAttemptArtifacts(voice, token, includeFinal = true)
                }
            }
        }
    }

    /** Cancels any running download and removes the installed files of [voice]. */
    fun delete(voice: PiperVoiceId) {
        var job: Job? = null
        val token: Long
        synchronized(lock) {
            token = ++attemptSeq
            attempts[voice] = token
            job = jobs.remove(voice)
            setStateLocked(voice, PiperModelState(PiperModelStatus.NOT_DOWNLOADED))
        }
        val oldJob = job
        oldJob?.cancel()
        disconnectActive(voice)

        // Fast path: nothing is running and no other cleanup holds the voice lock.
        if (oldJob == null || oldJob.isCompleted) {
            val voiceLock = lockFor(voice)
            if (voiceLock.tryLock()) {
                try {
                    if (isCurrentAttempt(voice, token)) {
                        runCatching { modelDirectory(voice).deleteRecursively() }
                        return
                    }
                } finally {
                    voiceLock.unlock()
                }
            }
        }

        // Slow path: wait for the old job to stop, then delete only if no newer attempt started.
        scope.launch {
            oldJob?.join()
            if (!isCurrentAttempt(voice, token)) return@launch
            lockFor(voice).withLock {
                if (!isCurrentAttempt(voice, token)) return@withLock
                runCatching { modelDirectory(voice).deleteRecursively() }
            }
        }
    }

    private fun setStateLocked(voice: PiperVoiceId, state: PiperModelState) {
        _states.update { it + (voice to state) }
    }

    private fun setState(voice: PiperVoiceId, token: Long, state: PiperModelState) {
        synchronized(lock) {
            if (attempts[voice] != token) return
            setStateLocked(voice, state)
        }
    }

    private fun isCurrentAttempt(voice: PiperVoiceId, token: Long): Boolean =
        synchronized(lock) { attempts[voice] == token }

    private suspend fun ensureActiveAndCurrent(voice: PiperVoiceId, token: Long) {
        currentCoroutineContext().ensureActive()
        if (!isCurrentAttempt(voice, token)) {
            throw CancellationException("Stale Piper download attempt for ${voice.pref}")
        }
    }

    private suspend fun runDownload(voice: PiperVoiceId, token: Long) {
        val info = PiperVoices.of(voice)
        val dir = modelDirectory(voice)
        val archive = File(dir, archiveName(token))
        val extractDir = File(dir, extractDirName(token))
        try {
            lockFor(voice).withLock {
                try {
                    if (!isCurrentAttempt(voice, token)) return@withLock
                    setState(voice, token, PiperModelState(PiperModelStatus.DOWNLOADING, 0f))
                    if (!dir.exists() && !dir.mkdirs()) error("Cannot create ${dir.absolutePath}")
                    ensureActiveAndCurrent(voice, token)

                    // Remove stale artifacts (old temp names/files and partial final files) while
                    // holding the per-voice lock and checking that this attempt is still current.
                    cleanupStaleForNewDownloadLocked(voice, token)
                    ensureActiveAndCurrent(voice, token)

                    downloadArchive(voice, token, info, archive)
                    ensureActiveAndCurrent(voice, token)

                    setState(voice, token, PiperModelState(PiperModelStatus.EXTRACTING, 0f))
                    val jobContext = currentCoroutineContext()
                    val isCancelled = {
                        !jobContext.isActive || !isCurrentAttempt(voice, token)
                    }
                    extractArchive(voice, token, archive, extractDir, isCancelled)
                    ensureActiveAndCurrent(voice, token)

                    installRequiredFiles(voice, token, extractDir, dir, isCancelled)
                    ensureActiveAndCurrent(voice, token)

                    // Clean all temp artifacts before READY so the final layout is exact.
                    runCatching { archive.delete() }
                    runCatching { extractDir.deleteRecursively() }
                    cleanupStaleTempFiles(dir)
                    ensureActiveAndCurrent(voice, token)

                    val files = filesFor(voice) ?: error("Piper voice files missing after extraction")
                    Log.i(TAG, "Installed Piper voice ${voice.pref}: ${files.model.name}")
                    setState(voice, token, PiperModelState(PiperModelStatus.READY, 1f))
                } catch (ce: CancellationException) {
                    cleanupAttemptTemp(archive, extractDir)
                    // If no cancel/delete/new attempt superseded us, clean partial final files too.
                    if (isCurrentAttempt(voice, token)) {
                        runCatching { cleanupRequiredFiles(voice) }
                    }
                    setState(voice, token, PiperModelState(PiperModelStatus.NOT_DOWNLOADED))
                    throw ce
                } catch (t: Throwable) {
                    cleanupAttemptTemp(archive, extractDir)
                    if (!isCurrentAttempt(voice, token)) {
                        // Cancelled/deleted/superseded; never overwrite the newer state or its files.
                        return@withLock
                    }
                    Log.w(TAG, "Piper voice ${voice.pref} download failed", t)
                    runCatching { cleanupRequiredFiles(voice) }
                    val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                    setState(voice, token, PiperModelState(PiperModelStatus.ERROR, 0f, message))
                }
            }
        } catch (ce: CancellationException) {
            // Cancellation while waiting for the per-voice lock, or rethrown by the inner block.
            cleanupAttemptTemp(archive, extractDir)
            setState(voice, token, PiperModelState(PiperModelStatus.NOT_DOWNLOADED))
            throw ce
        } finally {
            cleanupAttemptTemp(archive, extractDir)
            synchronized(lock) {
                if (attempts[voice] == token) jobs.remove(voice)
            }
        }
    }

    private suspend fun downloadArchive(
        voice: PiperVoiceId,
        token: Long,
        info: PiperVoiceInfo,
        target: File,
    ) {
        ensureActiveAndCurrent(voice, token)
        val connection = runInterruptible(Dispatchers.IO) { openFollowingRedirects(info.url) }
        try {
            ensureActiveAndCurrent(voice, token)
            activeConnections[voice] = connection
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: info.approxBytes
            var downloaded = 0L
            var lastReported = -1
            connection.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        ensureActiveAndCurrent(voice, token)
                        val read = runInterruptible(Dispatchers.IO) { input.read(buffer) }
                        if (read < 0) break
                        ensureActiveAndCurrent(voice, token)
                        output.write(buffer, 0, read)
                        downloaded += read
                        val percent = ((downloaded * 100) / total.coerceAtLeast(1)).toInt().coerceIn(0, 99)
                        if (percent != lastReported) {
                            lastReported = percent
                            setState(
                                voice,
                                token,
                                PiperModelState(PiperModelStatus.DOWNLOADING, percent / 100f),
                            )
                        }
                    }
                    output.flush()
                }
            }
            ensureActiveAndCurrent(voice, token)
            setState(voice, token, PiperModelState(PiperModelStatus.DOWNLOADING, 1f))
        } finally {
            activeConnections.remove(voice, connection)
            runCatching { connection.disconnect() }
        }
    }

    private fun disconnectActive(voice: PiperVoiceId) {
        val connection = activeConnections.remove(voice) ?: return
        runCatching { connection.disconnect() }
    }

    private fun openFollowingRedirects(urlString: String): HttpURLConnection {
        var current = URL(urlString)
        var redirects = 0
        while (true) {
            val connection = current.openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("User-Agent", "AutoDeck")
            val code = connection.responseCode
            if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                code == HttpURLConnection.HTTP_MOVED_TEMP ||
                code == HttpURLConnection.HTTP_SEE_OTHER ||
                code == 307 ||
                code == 308
            ) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) throw IOException("HTTP $code without Location header")
                if (++redirects > MAX_REDIRECTS) throw IOException("Too many redirects")
                current = URI(current.toString()).resolve(location).toURL()
                continue
            }
            if (code !in 200..299) {
                connection.disconnect()
                throw IOException("HTTP $code downloading Piper voice")
            }
            return connection
        }
    }

    private fun extractArchive(
        voice: PiperVoiceId,
        token: Long,
        archive: File,
        extractDir: File,
        isCancelled: () -> Boolean,
    ) {
        if (isCancelled()) throw CancellationException("Cancelled")
        if (extractDir.exists()) extractDir.deleteRecursively()
        if (!extractDir.mkdirs()) throw IOException("Cannot create ${extractDir.absolutePath}")
        val basePath = extractDir.canonicalFile
        val archiveBytes = archive.length().coerceAtLeast(1L)
        // Uncompressed tar is roughly ~1.8x the bz2 archive for Piper voices; only used for UI progress.
        val estimatedTotal = (archiveBytes * 18 / 10).coerceAtLeast(1L)
        var extracted = 0L
        var lastReported = -1

        BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archive))).use { bzip ->
            TarArchiveInputStream(bzip).use { tar ->
                while (true) {
                    if (Thread.currentThread().isInterrupted || isCancelled()) {
                        throw CancellationException("Cancelled")
                    }
                    val entry = tar.nextEntry ?: break
                    val name = entry.name
                    if (name.isBlank()) continue
                    val outFile = File(extractDir, name)
                    val canonical = outFile.canonicalFile
                    if (canonical != basePath &&
                        !canonical.path.startsWith(basePath.path + File.separator)
                    ) {
                        throw IOException("Unsafe archive entry: $name")
                    }
                    if (entry.isDirectory) {
                        canonical.mkdirs()
                        continue
                    }
                    if (!entry.isFile) continue
                    canonical.parentFile?.mkdirs()
                    FileOutputStream(canonical).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (Thread.currentThread().isInterrupted || isCancelled()) {
                                throw CancellationException("Cancelled")
                            }
                            val read = tar.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            extracted += read
                        }
                    }
                    val percent = ((extracted * 100) / estimatedTotal).toInt().coerceIn(0, 99)
                    if (percent != lastReported) {
                        lastReported = percent
                        setState(
                            voice,
                            token,
                            PiperModelState(PiperModelStatus.EXTRACTING, percent / 100f),
                        )
                    }
                }
            }
        }
        if (isCancelled()) throw CancellationException("Cancelled")
    }

    /**
     * Flattens the archive's top-level `vits-piper-.../` folder into [finalDir], moving only the
     * files the runtime needs: the onnx model, tokens.txt and espeak-ng-data/.
     */
    private fun installRequiredFiles(
        voice: PiperVoiceId,
        token: Long,
        extractDir: File,
        finalDir: File,
        isCancelled: () -> Boolean,
    ) {
        if (isCancelled()) throw CancellationException("Cancelled")
        if (!isCurrentAttempt(voice, token)) throw CancellationException("Stale Piper download attempt")
        val topDirs = extractDir.listFiles().orEmpty().filter { it.isDirectory }
        val modelName = modelFileName(voice)
        val source = topDirs.firstOrNull { File(it, modelName).isFile }
            ?: topDirs.singleOrNull()
            ?: extractDir
        val sourceModel = File(source, modelName)
        if (!sourceModel.isFile) {
            // Fall back to locating the model anywhere in the extracted tree.
            var found: File? = null
            for (file in extractDir.walkTopDown()) {
                if (isCancelled()) throw CancellationException("Cancelled")
                if (file.isFile && file.name == modelName) {
                    found = file
                    break
                }
            }
            val foundFile = found ?: error("Model $modelName not found in archive")
            val root = foundFile.parentFile ?: extractDir
            moveRequiredFiles(voice, token, root, finalDir, isCancelled)
            return
        }
        moveRequiredFiles(voice, token, source, finalDir, isCancelled)
    }

    private fun moveRequiredFiles(
        voice: PiperVoiceId,
        token: Long,
        source: File,
        finalDir: File,
        isCancelled: () -> Boolean,
    ) {
        val names = listOf(modelFileName(voice), "tokens.txt", "espeak-ng-data")
        for (name in names) {
            if (isCancelled() || !isCurrentAttempt(voice, token)) {
                throw CancellationException("Cancelled")
            }
            val src = File(source, name)
            if (!src.exists()) error("Archive is missing $name")
            val dest = File(finalDir, name)
            if (dest.exists()) dest.deleteRecursively()
            if (isCancelled() || !isCurrentAttempt(voice, token)) {
                throw CancellationException("Cancelled")
            }
            if (!src.renameTo(dest)) {
                if (src.isDirectory) {
                    copyDirectoryCancellable(src, dest, isCancelled)
                } else {
                    copyFileCancellable(src, dest, isCancelled)
                }
                if (isCancelled() || !isCurrentAttempt(voice, token)) {
                    runCatching { dest.deleteRecursively() }
                    throw CancellationException("Cancelled")
                }
                src.deleteRecursively()
            }
            if (isCancelled() || !isCurrentAttempt(voice, token)) {
                throw CancellationException("Cancelled")
            }
        }
    }

    private fun copyDirectoryCancellable(src: File, dest: File, isCancelled: () -> Boolean) {
        if (isCancelled()) throw CancellationException("Cancelled")
        if (!dest.mkdirs() && !dest.isDirectory) {
            throw IOException("Cannot create ${dest.absolutePath}")
        }
        for (child in src.listFiles().orEmpty()) {
            if (isCancelled()) throw CancellationException("Cancelled")
            val target = File(dest, child.name)
            if (child.isDirectory) {
                copyDirectoryCancellable(child, target, isCancelled)
            } else if (child.isFile) {
                copyFileCancellable(child, target, isCancelled)
            }
        }
    }

    private fun copyFileCancellable(src: File, dest: File, isCancelled: () -> Boolean) {
        dest.parentFile?.mkdirs()
        FileInputStream(src).use { input ->
            FileOutputStream(dest).use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    if (isCancelled()) throw CancellationException("Cancelled")
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                }
            }
        }
    }

    private fun cleanupStaleForNewDownloadLocked(voice: PiperVoiceId, token: Long) {
        val dir = modelDirectory(voice)
        val required = requiredNames(voice)
        val entries = dir.listFiles().orEmpty()
        for (entry in entries) {
            if (!isCurrentAttempt(voice, token)) return
            if (isTempName(entry.name) || entry.name in required) {
                runCatching { entry.deleteRecursively() }
            }
        }
        if (!isCurrentAttempt(voice, token)) return
    }

    private fun cleanupStaleTempFiles(dir: File) {
        dir.listFiles().orEmpty().forEach { entry ->
            if (isTempName(entry.name)) runCatching { entry.deleteRecursively() }
        }
    }

    private fun cleanupAttemptTemp(archive: File, extractDir: File) {
        // Attempt-specific paths: deleting them can never race a newer attempt's temp files.
        runCatching { archive.delete() }
        runCatching { extractDir.deleteRecursively() }
    }

    private fun cleanupAttemptArtifacts(voice: PiperVoiceId, token: Long, includeFinal: Boolean) {
        val dir = modelDirectory(voice)
        val required = requiredNames(voice)
        dir.listFiles().orEmpty().forEach { entry ->
            if (!isCurrentAttempt(voice, token)) return
            if (isTempName(entry.name) || (includeFinal && entry.name in required)) {
                runCatching { entry.deleteRecursively() }
            }
        }
    }

    private fun cleanupRequiredFiles(voice: PiperVoiceId) {
        val dir = modelDirectory(voice)
        requiredNames(voice).forEach { name ->
            runCatching { File(dir, name).deleteRecursively() }
        }
    }

    companion object {
        private const val TAG = "PiperModelManager"
        private const val MODELS_DIR = "tts_models"
        private const val LEGACY_ARCHIVE_NAME = "download.tar.bz2"
        private const val LEGACY_EXTRACT_DIR_NAME = ".extract"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val MAX_REDIRECTS = 5

        @Volatile
        private var instance: PiperModelManager? = null

        fun get(context: Context): PiperModelManager =
            instance ?: synchronized(this) {
                instance ?: PiperModelManager(context.applicationContext).also { instance = it }
            }
    }
}
