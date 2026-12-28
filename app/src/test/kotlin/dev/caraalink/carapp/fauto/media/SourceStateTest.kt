package dev.caraalink.carapp.fauto.media

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Test

class SourceStateTest {

    private fun playback(playing: Boolean) = PlaybackInfo(
        packageName = "com.example.music",
        title = "Track",
        artist = "Artist",
        album = "Album",
        art = null,
        playing = playing,
        positionMs = 0,
        durationMs = 0,
        sampledAtMs = 0,
    )

    private class FakeSource(
        override val key: String,
        override val packageName: String,
        override val isConnection: Boolean = false,
        initial: SourceState = SourceState(),
    ) : PlaybackSource {
        override val state: StateFlow<SourceState> = MutableStateFlow(initial)
        var pauses = 0
        override fun playPause() = Unit
        override fun pause() { pauses++ }
        override fun next() = Unit
        override fun previous() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun skipTo(entry: QueueEntry) = Unit
    }

    @Test
    fun `playing or pending-play sources are paused when the car screen ends`() {
        val playing = FakeSource("a", "p1", initial = SourceState(info = playback(playing = true)))
        val pending = FakeSource("b", "p2", initial = SourceState(showPause = true))
        assertEquals(listOf(playing, pending), pauseTargets(listOf(playing, pending)))
    }

    @Test
    fun `idle or already paused sources are left alone`() {
        val idle = FakeSource("a", "p1")
        val paused = FakeSource("b", "p2", initial = SourceState(info = playback(playing = false)))
        assertEquals(emptyList<PlaybackSource>(), pauseTargets(listOf(idle, paused)))
    }

    @Test
    fun `duplicate source keys are paused only once`() {
        val first = FakeSource("dup", "p1", initial = SourceState(info = playback(playing = true)))
        val second = FakeSource("dup", "p1", initial = SourceState(info = playback(playing = true)))
        val third = FakeSource("other", "p2", initial = SourceState(info = playback(playing = true)))
        assertEquals(listOf(first, third), pauseTargets(listOf(first, second, third)))
    }
}
