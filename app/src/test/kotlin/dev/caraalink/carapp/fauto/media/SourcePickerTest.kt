package dev.caraalink.carapp.fauto.media

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourcePickerTest {

    private fun candidate(
        key: String,
        pkg: String = "ru.yandex.music",
        connected: Boolean = false,
        playing: Boolean = false,
        hasMedia: Boolean = false,
        failed: Boolean = false,
    ) = SourceCandidate(
        key = key,
        packageName = pkg,
        connected = connected,
        playing = playing,
        hasMedia = hasMedia,
        failed = failed,
    )

    @Test
    fun `failed restricted connection does not hide same-app session`() {
        val connection = candidate("browser:ru.yandex.music", connected = true, hasMedia = true, failed = true)
        val session = candidate("session:ru.yandex.music:1", hasMedia = true)
        assertEquals(session.key, pickSource(listOf(connection, session), null))
    }

    @Test
    fun `playing session wins over failed connection with stale metadata`() {
        val connection = candidate("browser:ru.yandex.music", connected = true, hasMedia = true, failed = true)
        val session = candidate("session:ru.yandex.music:1", playing = true, hasMedia = true)
        assertEquals(session.key, pickSource(listOf(connection, session), connection.key))
    }

    @Test
    fun `only a failed connection picks nothing`() {
        val connection = candidate("browser:ru.yandex.music", connected = true, playing = true, hasMedia = true, failed = true)
        assertNull(pickSource(listOf(connection), connection.key))
    }

    @Test
    fun `failed connection is skipped even when another source plays`() {
        val connection = candidate("browser:ru.yandex.music", connected = true, hasMedia = true, failed = true)
        val podcast = candidate("session:com.example.podcast:2", pkg = "com.example.podcast", playing = true, hasMedia = true)
        assertEquals(podcast.key, pickSource(listOf(connection, podcast), connection.key))
    }

    @Test
    fun `failed connection previous key falls back to another usable source`() {
        val connection = candidate("browser:ru.yandex.music", connected = true, hasMedia = true, failed = true)
        val session = candidate("session:ru.yandex.music:1", hasMedia = true)
        assertEquals(session.key, pickSource(listOf(connection, session), connection.key))
    }

    @Test
    fun `usable connection is still preferred over same-package session while playing`() {
        val session = candidate("session:com.example.music:1", pkg = "com.example.music", playing = true, hasMedia = true)
        val connection = candidate("browser:com.example.music", pkg = "com.example.music", connected = true, playing = true, hasMedia = true)
        assertEquals(connection.key, pickSource(listOf(session, connection), null))
    }

    @Test
    fun `usable connection with media hides same-package session when nothing plays`() {
        val connection = candidate("browser:com.example.music", pkg = "com.example.music", connected = true, hasMedia = true)
        val session = candidate("session:com.example.music:1", pkg = "com.example.music", hasMedia = true)
        assertEquals(connection.key, pickSource(listOf(session, connection), null))
    }

    @Test
    fun `previous pick is kept when nothing plays`() {
        val first = candidate("session:a:1", pkg = "a", hasMedia = true)
        val second = candidate("session:b:2", pkg = "b", hasMedia = true)
        assertEquals(first.key, pickSource(listOf(first, second), first.key))
    }

    @Test
    fun `candidate from source state carries failed flag`() {
        val source = object : PlaybackSource {
            override val key = "browser:ru.yandex.music"
            override val packageName = "ru.yandex.music"
            override val isConnection = true
            override val state: StateFlow<SourceState> = MutableStateFlow(SourceState())
            override fun playPause() = Unit
            override fun pause() = Unit
            override fun next() = Unit
            override fun previous() = Unit
            override fun seekTo(positionMs: Long) = Unit
            override fun skipTo(entry: QueueEntry) = Unit
        }
        val candidate = SourceState().candidate(source, failed = true)
        assertTrue(candidate.failed)
        assertTrue(candidate.connected)
        assertEquals(source.key, candidate.key)
    }
}
