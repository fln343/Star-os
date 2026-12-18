package com.staros.vr.vr

/**
 * Where the head was a moment ago. A camera picture of your hand is some 30–60 ms old by the time it is read, and the
 * hand in it is placed in the world from the head pose of that moment, not of now: with the pose of now, turning your
 * head swings the drawn hand along with it (about 2 cm at an everyday 40° a second, 4 cm at a quick look).
 *
 * The drawing thread adds a pose each frame with the time it stands for; any thread asks for the pose at a time,
 * blended between the two frames around it. Times are [android.os.SystemClock.elapsedRealtimeNanos], the clock the
 * camera stamps its pictures with.
 */
class HeadHistory(private val size: Int = 64) {
    private val times = LongArray(size)
    private val rot = FloatArray(size * 4)
    private val pos = FloatArray(size * 3)
    private var count = 0
    /** Slot of the newest pose. */
    private var newest = -1

    /** The head was at [p] turned [q] at [timeNs]. A time not after the newest replaces the newest. */
    @Synchronized fun record(timeNs: Long, q: Quat, p: Vec3) {
        val slot = if (count > 0 && timeNs <= times[newest]) newest else (newest + 1) % size
        if (slot != newest) { newest = slot; if (count < size) count++ }
        times[slot] = timeNs
        rot[slot * 4] = q.x; rot[slot * 4 + 1] = q.y; rot[slot * 4 + 2] = q.z; rot[slot * 4 + 3] = q.w
        pos[slot * 3] = p.x; pos[slot * 3 + 1] = p.y; pos[slot * 3 + 2] = p.z
    }

    /**
     * The head at [timeNs] into [q] and [p]: blended between the poses around it; before the oldest, the oldest; after
     * the newest, the newest (never guessed ahead). False when nothing is recorded yet (q and p untouched).
     */
    @Synchronized fun at(timeNs: Long, q: Quat, p: Vec3): Boolean {
        if (count == 0) return false
        var later = newest
        if (timeNs >= times[newest]) { copy(newest, q, p); return true }
        // Walk back from the newest to the first pose at or before the time.
        for (k in 1 until count) {
            val earlier = (newest - k + size) % size
            if (times[earlier] <= timeNs) {
                val span = times[later] - times[earlier]
                val t = if (span <= 0L) 1f else ((timeNs - times[earlier]).toDouble() / span).toFloat()
                blend(earlier, later, t, q, p)
                return true
            }
            later = earlier
        }
        copy(later, q, p)
        return true
    }

    @Synchronized fun clear() { count = 0; newest = -1 }

    private fun copy(i: Int, q: Quat, p: Vec3) {
        q.x = rot[i * 4]; q.y = rot[i * 4 + 1]; q.z = rot[i * 4 + 2]; q.w = rot[i * 4 + 3]
        p.x = pos[i * 3]; p.y = pos[i * 3 + 1]; p.z = pos[i * 3 + 2]
    }

    /** Normalised blend of two close turns (the short way round) and a straight blend of the places. */
    private fun blend(a: Int, b: Int, t: Float, q: Quat, p: Vec3) {
        val ax = rot[a * 4]; val ay = rot[a * 4 + 1]; val az = rot[a * 4 + 2]; val aw = rot[a * 4 + 3]
        var bx = rot[b * 4]; var by = rot[b * 4 + 1]; var bz = rot[b * 4 + 2]; var bw = rot[b * 4 + 3]
        if (ax * bx + ay * by + az * bz + aw * bw < 0f) { bx = -bx; by = -by; bz = -bz; bw = -bw }
        val x = ax + (bx - ax) * t; val y = ay + (by - ay) * t; val z = az + (bz - az) * t; val w = aw + (bw - aw) * t
        val n = kotlin.math.sqrt(x * x + y * y + z * z + w * w).takeIf { it > 1e-6f } ?: 1f
        q.x = x / n; q.y = y / n; q.z = z / n; q.w = w / n
        p.x = pos[a * 3] + (pos[b * 3] - pos[a * 3]) * t
        p.y = pos[a * 3 + 1] + (pos[b * 3 + 1] - pos[a * 3 + 1]) * t
        p.z = pos[a * 3 + 2] + (pos[b * 3 + 2] - pos[a * 3 + 2]) * t
    }

    companion object {
        /** Keep real exposure timestamps intact. UNKNOWN has no guaranteed offset to the sensor clock. */
        fun captureTime(stampNs: Long, nowNs: Long, realtime: Boolean): Long =
            if (realtime && stampNs > 0L && stampNs <= nowNs) stampNs else nowNs - TYPICAL_PICTURE_AGE_NS

        /** A camera stamp further back than this is on another clock (some phones): use [TYPICAL_PICTURE_AGE_NS]. */
        const val MAX_PICTURE_AGE_NS = 300_000_000L
        /** How old a camera picture usually is when it reaches the app (exposure, read-out, processing). */
        const val TYPICAL_PICTURE_AGE_NS = 40_000_000L
        /** From the start of an exposure (the camera's stamp) to its middle, for a usual indoor exposure. */
        const val HALF_EXPOSURE_NS = 8_000_000L

        /**
         * When the hand in a picture was where the picture shows it: the camera's stamp [stampNs] (start of the
         * exposure) plus half an exposure, if that stamp is on the same clock as [nowNs]; otherwise a usual age.
         */
        fun pictureTime(stampNs: Long, nowNs: Long): Long {
            val age = nowNs - stampNs
            return if (stampNs > 0L && age in 0L..MAX_PICTURE_AGE_NS) minOf(stampNs + HALF_EXPOSURE_NS, nowNs)
            else nowNs - TYPICAL_PICTURE_AGE_NS
        }
    }
}
