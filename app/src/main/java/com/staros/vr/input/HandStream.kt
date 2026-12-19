package com.staros.vr.input

/** Worker bookkeeping. One loss event per side per run of missing frames, including
 * gaps hidden by a slower display. No camera pictures or landmark history retained. */
internal class HandStream {
    private val seen = LongArray(2)
    private val missingFrom = LongArray(2)
    private val segment = LongArray(2)
    private var previous = 0
    private var trusted = 0
    var dropouts = 0L
        private set
    var recovered = 0L
        private set
    var lastRecoveryMs = -1f
        private set
    var missedResults = 0L
        private set

    fun record(hands: List<HandPose>, timeNs: Long) {
        var mask = 0
        var valid = 0
        for (hand in hands) {
            val side = if (hand.right) 1 else 0
            val bit = 1 shl side
            mask = mask or bit
            if (hand.reliable) valid = valid or bit
            hand.segment = segment[side]
        }
        for (side in 0..1) {
            val bit = 1 shl side
            if ((trusted and bit) != 0 && (valid and bit) == 0) segment[side]++
            if ((mask and bit) == 0) {
                if ((previous and bit) != 0) {
                    dropouts++
                    missingFrom[side] = timeNs
                }
                if (seen[side] != 0L && timeNs-seen[side] <= HandInput.LOST_NS) missedResults++
            } else {
                if (missingFrom[side] != 0L) {
                    if (timeNs-seen[side] <= HandInput.LOST_NS) {
                        recovered++
                        lastRecoveryMs = (timeNs-missingFrom[side])/1e6f
                    }
                    missingFrom[side] = 0L
                }
                seen[side] = timeNs
            }
        }
        previous = mask
        trusted = valid
    }
}

/**
 * Use monotonic camera stamps for ordering even on UNKNOWN clock sources. The
 * offset to elapsedRealtime is estimated from the least delayed delivery. A queue
 * stall must add age rather than turning an old picture into a brand new one.
 */
internal class CaptureClock {
    private var last = 0L
    private var lastArrival = 0L
    private var minOffset = Long.MAX_VALUE
    fun capture(stamp: Long, now: Long, realtime: Boolean, exposure: Long): Long {
        val typical = com.staros.vr.vr.HeadHistory.TYPICAL_PICTURE_AGE_NS
        if (stamp <= 0L) return now-typical
        if (stamp <= last) return 0L
        last = stamp
        if (realtime && stamp <= now) {
            val mid = if (exposure in 1L..100_000_000L) exposure/2 else 0L
            return minOf(stamp+mid,now)
        }
        val offset = now-stamp
        minOffset = if (now-lastArrival > 1_000_000_000L) offset else minOf(offset,minOffset)
        lastArrival = now
        val extra = (offset-minOffset).coerceAtLeast(0L)
        return if (extra > now-typical) 0L else now-typical-extra
    }
}

/** Avoid demoting a working delegate because of one transient inference error. */
internal class DelegateHealth {
    private var failures = 0
    fun completed() { failures = 0 }
    fun failed(gpu: Boolean) = gpu && ++failures >= 2
}

/** YUV_420_888 can omit the trailing row's padding. Reject truncated buffers before
 * copying them into reusable memory so stale pixels can never reach the model. */
internal fun validYuv(w: Int, h: Int, yRow: Int, uvRow: Int, uvPixel: Int,
                      y: Int, u: Int, v: Int): Boolean {
    if (w !in 2..16384 || h !in 2..16384 || yRow < w || uvPixel !in 1..4) return false
    val chromaWidth = (w-1)/2 * uvPixel + 1
    val chromaBytes = (h-1L)/2 * uvRow + chromaWidth
    return uvRow >= chromaWidth && y >= (h-1L)*yRow+w && minOf(u,v) >= chromaBytes
}
