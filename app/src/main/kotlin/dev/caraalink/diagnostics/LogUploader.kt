package dev.caraalink.diagnostics

import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Uploads the latest log file to the public paste.c-net.org service.
 * User-triggered only. Never logs the returned URL; callers handle presentation.
 */
object LogUploader {
    private const val ENDPOINT = "https://paste.c-net.org/"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 60_000

    /**
     * POSTs the raw bytes of [file] to the paste service and returns the trimmed
     * public link on success. Fails when the file is missing/empty, the service
     * returns a non-2xx status, or the response is not a valid https URL.
     */
    fun upload(file: File): Result<String> = runCatching {
        require(file.exists() && file.isFile && file.length() > 0L) { "Log file is missing or empty" }
        val bytes = file.readBytes()
        val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Content-Type", "text/plain; charset=utf-8")
            setFixedLengthStreamingMode(bytes.size)
        }
        try {
            connection.outputStream.use { it.write(bytes) }
            val code = connection.responseCode
            if (code !in 200..299) error("Paste service returned HTTP $code")
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
            validateLink(body)
        } finally {
            connection.disconnect()
        }
    }

    private fun validateLink(value: String): String {
        require(value.startsWith("https://") && !value.any { it.isWhitespace() }) { "Unexpected paste response" }
        val url = URL(value)
        require(url.protocol == "https" && !url.host.isNullOrBlank()) { "Unexpected paste response" }
        return value
    }
}
