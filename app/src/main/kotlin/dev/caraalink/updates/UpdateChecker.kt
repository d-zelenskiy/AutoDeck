package dev.caraalink.updates

import dev.caraalink.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Updates come straight from this project's public GitHub releases feed.
 * Tags look like `v0.1.3` (semver) or `v27.12.26` (day.month.year, legacy).
 */
object UpdateChecker {
    const val REPO = "d-zelenskiy/AutoDeck"
    const val RELEASES_URL = "https://github.com/$REPO/releases"
    /**
     * Public Atom feed: unlike api.github.com it has no anonymous 60 req/hour/IP limit,
     * so update checks never fail with 403 when the shared IP is rate-limited.
     */
    const val FEED_URL = "https://github.com/$REPO/releases.atom"
    private const val LATEST_APK_URL = "https://github.com/$REPO/releases/latest/download/AutoDeck.apk"

    private val ENTRY_REGEX = Regex("""<entry>(.*?)</entry>""", RegexOption.DOT_MATCHES_ALL)
    private val LINK_REGEX = Regex("""<link[^>]*href="([^"]+)"[^>]*/?>""", RegexOption.DOT_MATCHES_ALL)
    private val CONTENT_REGEX = Regex("""<content[^>]*>(.*?)</content>""", RegexOption.DOT_MATCHES_ALL)
    /** Stable tags only: skips pre-releases such as `v0.1.3-alpha.7`. */
    private val STABLE_TAG_REGEX = Regex("""^[vV]?\d+(\.\d+)+$""")

    data class Release(
        val tag: String,
        val version: String,
        val notes: String,
        val apkUrl: String?,
        val pageUrl: String,
    )

    enum class Failure { RATE_LIMITED, NETWORK, SERVER, NO_RELEASE }

    sealed class Result {
        data class Available(val release: Release) : Result()
        data class UpToDate(val release: Release?) : Result()
        data class Failed(val reason: Failure, val detail: String? = null) : Result()
    }

    class HttpStatusException(val code: Int) : IOException("HTTP $code")

    /** `27.12.26` or `v27.12.26` -> 261227, so newer dates compare higher. */
    fun versionKey(version: String): Int? {
        val m = Regex("""(\d{1,2})\.(\d{1,2})\.(\d{2,4})""").find(version.trim()) ?: return null
        val day = m.groupValues[1].toIntOrNull() ?: return null
        val month = m.groupValues[2].toIntOrNull() ?: return null
        val year = m.groupValues[3].toIntOrNull()?.let { if (it < 100) it + 2000 else it } ?: return null
        if (day !in 1..31 || month !in 1..12) return null
        return year * 10000 + month * 100 + day
    }

    private fun versionParts(version: String): Pair<List<Int>, String?>? {
        val cleaned = version.trim().removePrefix("v").removePrefix("V")
        val noBuild = cleaned.substringBefore('+')
        val core = noBuild.substringBefore('-')
        if (core.isEmpty()) return null
        val parts = core.split('.').map { it.toIntOrNull() ?: return null }
        // A local "-dirty" working-tree suffix is not part of the version ordering.
        val pre = noBuild.substringAfter('-', "").ifEmpty { null }?.substringBefore("-dirty")?.ifEmpty { null }
        return parts to pre
    }

    private fun compareParts(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    private fun comparePrerelease(a: String, b: String): Int {
        val x = a.split('.')
        val y = b.split('.')
        for (i in 0 until maxOf(x.size, y.size)) {
            val p = x.getOrNull(i) ?: return -1
            val q = y.getOrNull(i) ?: return 1
            val pn = p.toIntOrNull()
            val qn = q.toIntOrNull()
            val c = when {
                pn != null && qn != null -> pn.compareTo(qn)
                pn != null -> -1
                qn != null -> 1
                else -> p.compareTo(q)
            }
            if (c != 0) return c
        }
        return 0
    }

    fun isNewer(latest: String, current: String): Boolean {
        val pa = versionParts(latest)
        val pb = versionParts(current)
        if (pa != null && pb != null) {
            val core = compareParts(pa.first, pb.first)
            if (core != 0) return core > 0
            return when {
                pa.second == null && pb.second == null -> false
                pa.second == null -> true
                pb.second == null -> false
                else -> comparePrerelease(pa.second!!, pb.second!!) > 0
            }
        }
        val a = versionKey(latest)
        val b = versionKey(current)
        if (a != null && b != null) return a > b
        return false
    }

    private fun unescapeXml(text: String): String = buildString(text.length) {
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch != '&') {
                append(ch)
                i++
                continue
            }
            val end = text.indexOf(';', i + 1)
            if (end < 0 || end - i > 10) {
                append(ch)
                i++
                continue
            }
            val entity = text.substring(i + 1, end)
            val decoded = when {
                entity == "lt" -> '<'
                entity == "gt" -> '>'
                entity == "amp" -> '&'
                entity == "quot" -> '"'
                entity == "apos" -> '\''
                entity.startsWith("#x") || entity.startsWith("#X") ->
                    entity.substring(2).toIntOrNull(16)?.let { codePointToString(it) }
                entity.startsWith("#") ->
                    entity.substring(1).toIntOrNull()?.let { codePointToString(it) }
                else -> null
            }
            if (decoded != null) {
                append(decoded)
                i = end + 1
            } else {
                append(ch)
                i++
            }
        }
    }

    private fun codePointToString(codePoint: Int): String? =
        runCatching { String(Character.toChars(codePoint)) }.getOrNull()

    private fun stripHtml(html: String): String = html
        .replace(Regex("(?i)<br\\s*/?>"), "\n")
        .replace(Regex("(?i)</p>"), "\n")
        .replace(Regex("<[^>]+>"), "")
        .replace(Regex("[ \\t]+"), " ")
        .replace(Regex("\\n\\s*\\n+"), "\n")
        .trim()

    fun parseFeedReleases(xml: String): List<Release> =
        ENTRY_REGEX.findAll(xml).mapNotNull { parseFeedEntry(it.groupValues[1]) }.toList()

    private fun parseFeedEntry(entry: String): Release? {
        val pageUrl = LINK_REGEX.findAll(entry).map { it.groupValues[1] }
            .firstOrNull { it.contains("/releases/tag/") } ?: return null
        val tag = pageUrl.substringAfterLast("/releases/tag/").trim().trim('/')
        if (tag.isEmpty()) return null
        val content = CONTENT_REGEX.find(entry)?.groupValues?.get(1).orEmpty()
        val notes = stripHtml(unescapeXml(unescapeXml(content)))
        val version = tag.removePrefix("v").removePrefix("V").trim()
        val asset = if (isPrereleaseTag(tag)) "AutoDeck-alpha.apk" else "AutoDeck.apk"
        val apkUrl = "https://github.com/$REPO/releases/download/$tag/$asset"
        return Release(tag, version, notes, apkUrl, pageUrl)
    }

    private fun pickLatest(releases: List<Release>): Release? =
        releases.reduceOrNull { best, r -> if (isNewer(r.version, best.version)) r else best }

    private fun sameCore(a: String, b: String): Boolean {
        val pa = versionParts(a) ?: return false
        val pb = versionParts(b) ?: return false
        return compareParts(pa.first, pb.first) == 0
    }

    /**
     * Latest release from GitHub's public Atom feed. Stable builds only see stable releases;
     * alpha builds also see alpha pre-releases so testers keep getting updates.
     */
    fun parseFeed(xml: String, includePrereleases: Boolean = false): Release? {
        val eligible = parseFeedReleases(xml).filter {
            STABLE_TAG_REGEX.matches(it.tag) || (includePrereleases && isPrereleaseTag(it.tag))
        }
        return pickLatest(eligible)
    }

    /** True for pre-release versions/tags such as `0.2.0-alpha.9` or `v0.2.0-beta.2-dirty`. */
    fun isPrereleaseTag(tag: String): Boolean = versionParts(tag)?.second != null

    /** True for an alpha/beta build installed from a pre-release tag (version name carries the suffix). */
    fun isPrereleaseBuild(version: String = BuildConfig.VERSION_NAME): Boolean =
        isPrereleaseTag(version.trim())

    suspend fun check(
        current: String = BuildConfig.VERSION_NAME,
        debugBuild: Boolean = BuildConfig.DEBUG,
    ): Result = withContext(Dispatchers.IO) {
        try {
            val connection = (URL(FEED_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("Accept", "application/atom+xml, application/xml;q=0.9, */*;q=0.8")
                setRequestProperty("User-Agent", "AutoDeck/${BuildConfig.VERSION_NAME}")
            }
            try {
                val code = connection.responseCode
                if (code !in 200..299) {
                    val reason = when {
                        code == 403 || code == 429 -> Failure.RATE_LIMITED
                        code >= 500 -> Failure.SERVER
                        else -> Failure.NETWORK
                    }
                    return@withContext Result.Failed(reason, "HTTP $code")
                }
                val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                return@withContext evaluateFeed(body, current, debugBuild)
            } finally {
                connection.disconnect()
            }
        } catch (e: IOException) {
            Result.Failed(Failure.NETWORK, e.javaClass.simpleName)
        } catch (e: Exception) {
            Result.Failed(Failure.NETWORK, e.javaClass.simpleName)
        }
    }

    /**
     * Picks the best eligible release from [body] and compares it with [current].
     * Debug builds made locally have no pre-release suffix in versionName (e.g. `0.2.0`), so they
     * would otherwise look like stable builds and never see alpha updates. For those builds we
     * include pre-releases and compare as `0.2.0-alpha.0`, while never offering the stable release
     * with the same core version (a released `0.2.0` is the same version as the local build and
     * would otherwise shadow the newer `0.2.0-alpha.N` tags).
     */
    internal fun evaluateFeed(body: String, current: String, debugBuild: Boolean): Result {
        val includePrereleases = if (debugBuild) true else isPrereleaseBuild(current)
        val localDebug = debugBuild && !current.contains('-')
        val effectiveCurrent = if (localDebug) "$current-alpha.0" else current
        val releases = parseFeedReleases(body)
        val eligible = releases.filter {
            STABLE_TAG_REGEX.matches(it.tag) || (includePrereleases && isPrereleaseTag(it.tag))
        }.let { list ->
            if (!localDebug) list else list.filterNot { r ->
                !isPrereleaseTag(r.tag) && sameCore(r.version, current)
            }
        }
        val release = pickLatest(eligible)
        if (release == null) {
            return if (releases.isEmpty()) {
                Result.Failed(Failure.NO_RELEASE)
            } else {
                Result.UpToDate(null)
            }
        }
        return if (isNewer(release.version, effectiveCurrent)) Result.Available(release) else Result.UpToDate(release)
    }

    /** Downloads [url] to [dest] (replacing it), following GitHub's asset redirects. */
    suspend fun download(
        url: String,
        dest: File,
        isPrerelease: Boolean = url.contains("AutoDeck-alpha.apk"),
    ): File = withContext(Dispatchers.IO) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, dest.name + ".part")
        // The stable latest URL must never be a fallback for a pre-release build: it would install
        // an older stable APK over a newer alpha.
        val candidates = if (isPrerelease) listOf(url) else listOf(url, LATEST_APK_URL).distinct()
        var lastError: Exception? = null
        for (candidate in candidates) {
            var current = URL(candidate)
            for (attempt in 0 until 6) {
                val connection = (current.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    setRequestProperty("User-Agent", "AutoDeck/${BuildConfig.VERSION_NAME}")
                }
                try {
                    val code = connection.responseCode
                    if (code in 300..399) {
                        val location = connection.getHeaderField("Location")
                        connection.disconnect()
                        if (location.isNullOrBlank()) throw IOException("HTTP $code")
                        current = URL(current, location)
                        continue
                    }
                    if (code !in 200..299) throw HttpStatusException(code)
                    tmp.outputStream().use { out ->
                        connection.inputStream.use { input -> input.copyTo(out, 64 * 1024) }
                    }
                    connection.disconnect()
                    if (tmp.length() <= 0L) throw IOException("empty file")
                    if (dest.exists()) dest.delete()
                    if (!tmp.renameTo(dest)) {
                        tmp.copyTo(dest, overwrite = true)
                        tmp.delete()
                    }
                    return@withContext dest
                } catch (e: HttpStatusException) {
                    connection.disconnect()
                    lastError = e
                    if (e.code == 404) break // try the next candidate URL
                    tmp.delete()
                    throw e
                } catch (e: Exception) {
                    lastError = e
                    connection.disconnect()
                    if (e is IOException) break
                }
            }
            tmp.delete()
        }
        throw lastError ?: IOException("download failed")
    }
}
