package dev.caraalink.aa

/**
 * Feeds PCM to a non-blocking sink while retaining a partial tail instead of dropping the
 * remainder of a frame mid-way. If the sink is momentarily full, at most one frame's tail
 * is held; new frames are dropped whole while that tail still cannot be written, so the
 * buffer stays bounded and playback cannot stall the caller thread.
 */
internal class PcmWriter {
    private var pending: ByteArray? = null
    private var pendingOffset = 0

    fun reset() {
        pending = null
        pendingOffset = 0
    }

    /** @return true when [pcm] was fully written or queued as the pending tail. */
    fun write(pcm: ByteArray, sink: (buffer: ByteArray, offset: Int, size: Int) -> Int): Boolean {
        val tail = pending
        if (tail != null) {
            val n = sink(tail, pendingOffset, tail.size - pendingOffset)
            if (n < 0) {
                reset()
            } else if (n == 0) {
                return false
            } else {
                pendingOffset += n
                if (pendingOffset < tail.size) return false
                reset()
            }
        }
        val written = sink(pcm, 0, pcm.size)
        if (written < 0) {
            reset()
            return false
        }
        if (written < pcm.size) {
            pending = pcm.copyOfRange(written, pcm.size)
            pendingOffset = 0
        }
        return true
    }
}
