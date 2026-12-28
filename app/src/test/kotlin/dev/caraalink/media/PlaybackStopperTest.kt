package dev.caraalink.media

import android.media.session.PlaybackState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStopperTest {

    @Test
    fun `playing and about-to-play states count as playing`() {
        assertTrue(PlaybackStopper.isPlaying(PlaybackState.STATE_PLAYING))
        assertTrue(PlaybackStopper.isPlaying(PlaybackState.STATE_BUFFERING))
        assertTrue(PlaybackStopper.isPlaying(PlaybackState.STATE_CONNECTING))
        assertTrue(PlaybackStopper.isPlaying(PlaybackState.STATE_FAST_FORWARDING))
        assertTrue(PlaybackStopper.isPlaying(PlaybackState.STATE_REWINDING))
    }

    @Test
    fun `paused stopped errored and unknown states are not playing`() {
        assertFalse(PlaybackStopper.isPlaying(PlaybackState.STATE_NONE))
        assertFalse(PlaybackStopper.isPlaying(PlaybackState.STATE_STOPPED))
        assertFalse(PlaybackStopper.isPlaying(PlaybackState.STATE_PAUSED))
        assertFalse(PlaybackStopper.isPlaying(PlaybackState.STATE_ERROR))
        assertFalse(PlaybackStopper.isPlaying(null))
    }

    @Test
    fun `pause is supported for pause and play-pause actions or unknown mask`() {
        assertTrue(PlaybackStopper.canPause(0L))
        assertTrue(PlaybackStopper.canPause(PlaybackState.ACTION_PAUSE))
        assertTrue(PlaybackStopper.canPause(PlaybackState.ACTION_PLAY_PAUSE))
        assertTrue(PlaybackStopper.canPause(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE))
        assertTrue(PlaybackStopper.canPause(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE))
    }

    @Test
    fun `sessions without any pause action are not considered pausable`() {
        assertFalse(PlaybackStopper.canPause(PlaybackState.ACTION_PLAY))
        assertFalse(PlaybackStopper.canPause(PlaybackState.ACTION_STOP))
        assertFalse(PlaybackStopper.canPause(PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SEEK_TO))
    }

    @Test
    fun `pause key fallback only when sessions unreadable or a playing session was left playing`() {
        assertTrue(PlaybackStopper.needsPauseKeyFallback(sessionsReadable = false, playingSessions = 0, pausedSessions = 0))
        assertTrue(PlaybackStopper.needsPauseKeyFallback(sessionsReadable = true, playingSessions = 2, pausedSessions = 1))
        assertTrue(PlaybackStopper.needsPauseKeyFallback(sessionsReadable = true, playingSessions = 1, pausedSessions = 0))
        assertFalse(PlaybackStopper.needsPauseKeyFallback(sessionsReadable = true, playingSessions = 2, pausedSessions = 2))
        assertFalse(PlaybackStopper.needsPauseKeyFallback(sessionsReadable = true, playingSessions = 0, pausedSessions = 0))
    }
}
