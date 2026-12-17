package com.staros.vr.vr

import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Draws the head where it will be when the picture reaches the eyes, not where the sensor last saw it.
 * The turn speed comes from the last orientation samples (no extra sensor), smoothed a little, and
 * ignored when it is only sensor jitter. Samples are added on the sensor thread and read on the render
 * thread; each reading takes one immutable snapshot.
 *
 * @param aheadS how far past "now" to look, seconds (about the screen's own delay). 0 turns it off.
 */
class HeadPredictor(@Volatile var aheadS: Float = DEFAULT_AHEAD_S) {

    private class State(val q: Quat, val sampleNanos: Long, val clockNanos: Long,
                        val wx: Float, val wy: Float, val wz: Float)

    @Volatile private var state: State? = null

    /** A new sensor orientation. [sampleNanos] is the sensor's own time, [clockNanos] the time it arrived. */
    fun add(q: Quat, sampleNanos: Long, clockNanos: Long = sampleNanos) {
        val prev = state
        var wx = 0f; var wy = 0f; var wz = 0f
        if (prev != null) {
            val dt = (sampleNanos - prev.sampleNanos) / 1e9f
            if (dt > 0f && dt <= MAX_GAP_S) {
                // Body-frame turn between the two samples: prev * d = q.
                var d = prev.q.conjugate() * q
                if (d.w < 0f) d = Quat(-d.x, -d.y, -d.z, -d.w)
                val s = sqrt(d.x * d.x + d.y * d.y + d.z * d.z)
                val angle = 2f * acos(d.w.coerceIn(-1f, 1f))
                val k = if (s < 1e-7f) 0f else angle / (s * dt)
                val a = 1f - exp(-dt / SMOOTH_S)
                wx = prev.wx + (d.x * k - prev.wx) * a
                wy = prev.wy + (d.y * k - prev.wy) * a
                wz = prev.wz + (d.z * k - prev.wz) * a
            }
        }
        state = State(q, sampleNanos, clockNanos, wx, wy, wz)
    }

    /** The moment the last [predict] stands for (same clock as `clockNanos`): later than the newest sample by the guess. */
    @Volatile var targetNanos = 0L
        private set

    /** The orientation expected at [nowNanos] plus [aheadS], on the same clock as `clockNanos`. */
    fun predict(nowNanos: Long): Quat {
        val st = state ?: return Quat().also { targetNanos = nowNanos }
        targetNanos = st.clockNanos
        val ahead = aheadS
        if (ahead <= 0f) return st.q
        val since = (nowNanos - st.clockNanos) / 1e9f
        if (since > STALE_S) return st.q
        val h = (since.coerceAtLeast(0f) + ahead).coerceAtMost(MAX_AHEAD_S)
        val rate = sqrt(st.wx * st.wx + st.wy * st.wy + st.wz * st.wz)
        // Below a slow drift it is jitter: fade the guess in, so starting a turn does not jump.
        val keep = ((rate - STILL_RAD_S) / STILL_RAD_S).coerceIn(0f, 1f)
        if (keep == 0f) return st.q
        targetNanos = st.clockNanos + (h * keep * 1e9f).toLong()
        val angle = rate * h * keep
        val s = sin(angle / 2f) / rate
        return (st.q * Quat(st.wx * s, st.wy * s, st.wz * s, cos(angle / 2f))).normalized()
    }

    companion object {
        /** Roughly how long a phone screen takes to show a drawn frame. */
        const val DEFAULT_AHEAD_S = 0.03f
        /** Never guess further than this: a long guess swings past where the head stops. */
        const val MAX_AHEAD_S = 0.06f
        /** How quickly the turn speed follows the samples. */
        const val SMOOTH_S = 0.02f
        /** Turns slower than this (about 3° a second) are treated as standing still. */
        const val STILL_RAD_S = 0.06f
        private const val MAX_GAP_S = 0.1f
        private const val STALE_S = 0.1f
    }
}
