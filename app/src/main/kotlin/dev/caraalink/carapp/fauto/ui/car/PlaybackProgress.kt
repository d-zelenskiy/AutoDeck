package dev.caraalink.carapp.fauto.ui.car

import android.os.SystemClock
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/**
 * Pure playback-position maths shared by the car shell's progress bars and the media screen.
 * Extrapolates from the last sample while playing, defensively ignoring clock skew (negative
 * elapsed), clamping to the track bounds.
 */
internal object PlaybackProgressMath {
    const val TICK_MS = 250L

    fun positionMs(positionMs: Long, durationMs: Long, playing: Boolean, sampledAtMs: Long, nowMs: Long): Long {
        val base = positionMs.coerceAtLeast(0L)
        val elapsed = if (playing) (nowMs - sampledAtMs).coerceAtLeast(0L) else 0L
        val raw = if (base > Long.MAX_VALUE - elapsed) Long.MAX_VALUE else base + elapsed
        return if (durationMs > 0L) raw.coerceIn(0L, durationMs) else raw
    }

    fun fraction(positionMs: Long, durationMs: Long, playing: Boolean, sampledAtMs: Long, nowMs: Long): Float {
        if (durationMs <= 0L) return 0f
        return (positionMs(positionMs, durationMs, playing, sampledAtMs, nowMs).toFloat() / durationMs).coerceIn(0f, 1f)
    }
}

/**
 * Extrapolated playback position that ticks every ~250 ms only while playing. A new sample
 * refreshes the clock immediately without cancelling the ticker, so irregular session updates
 * don't restart the loop. Returns 0 when there is nothing to show.
 */
@Composable
internal fun rememberPlaybackPositionMs(positionMs: Long, durationMs: Long, playing: Boolean, sampledAtMs: Long): Long {
    // Unknown duration: nothing is shown on a progress bar, so don't tick/recompose for it.
    val ticking = playing && durationMs > 0L
    var nowMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(ticking) {
        nowMs = SystemClock.elapsedRealtime()
        if (ticking) {
            while (true) {
                delay(PlaybackProgressMath.TICK_MS)
                nowMs = SystemClock.elapsedRealtime()
            }
        }
    }
    LaunchedEffect(sampledAtMs, ticking) { nowMs = SystemClock.elapsedRealtime() }
    return PlaybackProgressMath.positionMs(positionMs, durationMs, playing, sampledAtMs, nowMs)
}

/** Smoothly animated 0..1 playback fraction for progress bars; no ticker while paused or null. */
@Composable
internal fun rememberAnimatedPlaybackFraction(positionMs: Long, durationMs: Long, playing: Boolean, sampledAtMs: Long): Float {
    val position = rememberPlaybackPositionMs(positionMs, durationMs, playing, sampledAtMs)
    val target = if (durationMs > 0L) (position.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val animated by animateFloatAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = PlaybackProgressMath.TICK_MS.toInt(), easing = LinearEasing),
        label = "playbackProgress",
    )
    return animated
}

@Composable
internal fun rememberAnimatedPlaybackFraction(np: NowPlaying?): Float =
    rememberAnimatedPlaybackFraction(
        positionMs = np?.positionMs ?: 0L,
        durationMs = np?.durationMs ?: 0L,
        playing = np?.playing == true,
        sampledAtMs = np?.updatedAtMs ?: 0L,
    )
