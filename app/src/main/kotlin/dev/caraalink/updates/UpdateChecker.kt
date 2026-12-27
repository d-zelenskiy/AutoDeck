package dev.caraalink.updates

import dev.caraalink.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Updates come straight from this project's GitHub releases. Tags look like `v27.12.26`
 * (day.month.year), the same date-style version as VERSION_NAME.
 */
object UpdateChecker {
    const val REPO = "d-zelenskiy/AutoDeck"
    const val API_URL = "https://api.github.com/repos/$REPO/releases/latest"
    const val RELEASES_URL = "https://github.com/$REPO/releases/latest"
    /**
     * Public Atom feed: unlike api.github.com it has no anonymous 60 req/hour/IP limit,
     * so update checks never fail with 403 when the shared IP is rate-limited.
     */
    const val FEED_URL = "https://github.com/$REPO/releases.atom"

    data class Release(
        val tag: String,
        val version: String,
        val notes: String,
        val apkUrl: String?,
        val pageUrl: String,
    )

    sealed class Result {
        data class Available(val release: Release) : Result()
        data class UpToDate(val release: Release?) : Result()
        data class Failed(val message: String, val rateLimited: Boolean = false) : Result()
    }

    /** `27.12.26` or `v27.12.26` -> 261227, so newer dates compare higher. */
    fun versionKey(version: String): Int? {
        val m = Regex("""(\d{1,2})\.(\d{1,2})\.(\d{2,4})""").find(version.trim()) ?: return null
        val day = m.groupValues[1].toIntOrNull() ?: return null
        val month = m.groupValues[2].toIntOrNull() ?: return null
        val year = m.groupValues[3].toIntOrNull()?.let { if (it < 100) it + 2000 else it } ?: return null
        if (day !in 1..31 || month !in 1..12) return null
        return year * 10000 + month * 100 + day
    }

    private fun semverParts(version: String): List<Int>? {
        val cleaned = version.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+')
        if (cleaned.isEmpty()) return null
        return cleaned.split('.').map { it.toIntOrNull() ?: return null }
    }

    private fun compareParts(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    fun isNewer(latest: String, current: String): Boolean {
        val a = versionKey(latest)
        val b = versionKey(current)
        if (a != null && b != null) return a > b
        val pa = semverParts(latest)
        val pb = semverParts(current)
        if (pa != null && pb != null) return compareParts(pa, pb) > 0
        return latest.trim() != current.trim()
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
        .replace(Regex("<[^>]+>"), " ")
        .replace(Regex("[ \\t]+"), " ")
        .replace(Regex("\\n\\s*\\n+"), "\n")
        .trim()

    /** Parses the first (newest) entry of GitHub's public releases Atom feed. */
    fun parseFeed(xml: String): Release? {
        val entry = Regex("""<entry>(.*?)</entry>""", RegexOption.DOT_MATCHES_ALL)
            .find(xml)?.groupValues?.get(1) ?: return null
        val links = Regex("""<link[^>]*href="([^"]+)"[^>]*/?>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(entry).map { it.groupValues[1] }.toList()
        val pageUrl = links.firstOrNull { it.contains("/releases/tag/") } ?: return null
        val tag = pageUrl.substringAfterLast("/releases/tag/").trim().trim('/')
        if (tag.isEmpty()) return null
        val title = unescapeXml(
            Regex("""<title>(.*?)</title>""", RegexOption.DOT_MATCHES_ALL)
                .find(entry)?.groupValues?.get(1)?.trim().orEmpty(),
        )
        val content = Regex("""<content[^>]*>(.*?)</content>""", RegexOption.DOT_MATCHES_ALL)
            .find(entry)?.groupValues?.get(1).orEmpty()
        val notes = stripHtml(unescapeXml(unescapeXml(content))).ifBlank { title }
        val version = tag.removePrefix("v").removePrefix("V").trim()
        val apkUrl = "https://github.com/$REPO/releases/download/$tag/AutoDeck.apk"
        return Release(tag, version, notes, apkUrl, pageUrl)
    }

    fun parseRelease(json: String): Release? {
        val root = JSONObject(json)
        val tag = root.optString("tag_name").trim()
        if (tag.isEmpty()) return null
        val version = tag.removePrefix("v").removePrefix("V").trim()
        val notes = root.optString("body").ifBlank { root.optString("name") }.trim()
        val pageUrl = root.optString("html_url").ifBlank { "https://github.com/$REPO/releases/tag/$tag" }
        val assets = root.optJSONArray("assets")
        var apkUrl: String? = null
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                val url = asset.optString("browser_download_url")
                if (name.endsWith(".apk", ignoreCase = true) && url.startsWith("https://")) {
                    apkUrl = url
                    if (name.contains("AutoDeck", ignoreCase = true)) break
                }
            }
        }
        return Release(tag, version, notes, apkUrl, pageUrl)
    }

    suspend fun check(current: String = BuildConfig.VERSION_NAME): Result = withContext(Dispatchers.IO) {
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
                    return@withContext Result.Failed("HTTP $code", rateLimited = code == 403 || code == 429)
                }
                val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val release = parseFeed(body) ?: return@withContext Result.Failed("bad release data")
                if (isNewer(release.version, current)) Result.Available(release) else Result.UpToDate(release)
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            Result.Failed(e.javaClass.simpleName)
        }
    }

    /** Downloads [url] to [dest] (replacing it), following GitHub's asset redirects. */
    suspend fun download(url: String, dest: File): File = withContext(Dispatchers.IO) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, dest.name + ".part")
        var current = URL(url)
        var lastError: Exception? = null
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
                    current = URL(URL(current.toString()), location)
                    continue
                }
                if (code !in 200..299) throw IOException("HTTP $code")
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
            } catch (e: Exception) {
                lastError = e
                connection.disconnect()
                if (e is IOException && e.message?.startsWith("HTTP ") == true) break
            }
        }
        tmp.delete()
        throw lastError ?: IOException("download failed")
    }
}
