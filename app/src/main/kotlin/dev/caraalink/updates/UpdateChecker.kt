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
        data class Failed(val message: String) : Result()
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

    fun isNewer(latest: String, current: String): Boolean {
        val a = versionKey(latest)
        val b = versionKey(current)
        return if (a != null && b != null) a > b else latest.trim() != current.trim()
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
            val connection = (URL(API_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "AutoDeck/${BuildConfig.VERSION_NAME}")
            }
            try {
                val code = connection.responseCode
                if (code !in 200..299) {
                    return@withContext Result.Failed("HTTP $code")
                }
                val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val release = parseRelease(body) ?: return@withContext Result.Failed("bad release data")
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
