package com.staros.vr.input

import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * The drawn hand's shape, steady between camera pictures (drawing only: presses use the camera's points).
 *
 * The camera's points shake each on their own, and now and then one picture is simply wrong. Smoothed one by one in
 * the world, that bent fingers sideways, swung the forearm and let a wrong picture through at once (it looked like a
 * fast move). Here the palm turns as one piece (fitted to the wrist and all four knuckles), the joints are smoothed
 * as seen from the palm, how quickly they follow comes from a move seen over several pictures, and a leap no hand
 * makes waits for the next picture to agree.
 */
class HandSteady {
    private val seen = Array(HandMath.COUNT) { Vec3() }      // newest picture, from the palm
    private val was = Array(HandMath.COUNT) { Vec3() }       // the picture before
    private val speed = Array(HandMath.COUNT) { Pace(SPEED_K) }     // m/s
    private val local = Array(HandMath.COUNT) { Vec3() }     // as drawn, from the palm
    private val doubted = BooleanArray(HandMath.COUNT)
    private var turnSeen = Quat()
    private var turn = Quat()
    private val spin = Pace(SPIN_K)                                // rad/s
    private var turnDoubted = false
    private var lastNs = 0L
    private var started = false

    fun reset() { started = false; lastNs = 0L }

    /**
     * [pts]: the camera's points; [timeNs]: when their picture was taken (the same until a new one comes). The drawn
     * points, relative to the hand's middle [centre], go into [out].
     */
    fun update(pts: Array<Vec3>, centre: Vec3, timeNs: Long, dt: Float, out: Array<Vec3>) {
        if (!started || timeNs != lastNs) picture(pts, centre, timeNs)
        // Quick while it really moves, or once it is left clearly behind (more than any shaking).
        val away = 2f * acos(abs((turn.conjugate() * turnSeen).w).coerceIn(0f, 1f))
        val kt = 1f - exp(-dt / tau(TURN_S, TURN_FAST_S, maxOf(spin.real() / FAST_TURN, (away - FAR_RAD) / FAR_RAD)))
        turn = turn.slerp(turnSeen, kt).normalized()
        for (i in 0 until HandMath.COUNT) {
            val l = local[i]; val s = seen[i]
            val off = sqrt((s.x - l.x) * (s.x - l.x) + (s.y - l.y) * (s.y - l.y) + (s.z - l.z) * (s.z - l.z))
            val k = 1f - exp(-dt / tau(SHAPE_S, SHAPE_FAST_S, maxOf(speed[i].real() / FAST_SHAPE, (off - FAR_M) / FAR_M)))
            l.x += (s.x - l.x) * k; l.y += (s.y - l.y) * k; l.z += (s.z - l.z) * k
            out[i].set(turn.rotate(l))
        }
    }

    private fun picture(pts: Array<Vec3>, centre: Vec3, timeNs: Long) {
        val gap = (timeNs - lastNs) / 1e9f
        val fresh = !started || gap <= 0f || gap > GAP_S
        lastNs = timeNs
        var q = palmTurn(pts) ?: if (started) turnSeen else Quat()
        if (!fresh) {
            var d = q * turnSeen.conjugate()
            if (d.w < 0f) d = Quat(-d.x, -d.y, -d.z, -d.w)
            val angle = 2f * acos(d.w.coerceIn(-1f, 1f))
            // The palm half turned round from one picture to the next: drawn only if the next picture says so too.
            if (angle > LEAP_RAD && !turnDoubted) { turnDoubted = true; q = turnSeen; spin.add(0f, 0f, 0f) }
            else {
                turnDoubted = false
                val k = angle / gap / sqrt(d.x * d.x + d.y * d.y + d.z * d.z).coerceAtLeast(1e-6f)
                spin.add(d.x * k, d.y * k, d.z * k)
            }
        }
        turnSeen = q
        val back = q.conjugate()
        for (i in 0 until HandMath.COUNT) {
            // While the palm's turn is doubted, so is everything seen from it.
            if (!fresh && turnDoubted) { speed[i].add(0f, 0f, 0f); continue }
            val p = back.rotate(pts[i] - centre)
            if (fresh) {
                seen[i].set(p); was[i].set(p); local[i].set(p); doubted[i] = false
                speed[i].reset()
                continue
            }
            val dx = p.x - was[i].x; val dy = p.y - was[i].y; val dz = p.z - was[i].z
            was[i].set(p)
            val leap = sqrt(dx * dx + dy * dy + dz * dz)
            if (leap > LEAP_M && !doubted[i]) { doubted[i] = true; speed[i].add(0f, 0f, 0f); continue }
            doubted[i] = false
            seen[i].set(p)
            speed[i].add(dx / gap, dy / gap, dz / gap)
        }
        if (fresh) { turn = q; turnDoubted = false; spin.reset(); started = true }
    }

    /**
     * How fast something really moves, over several pictures. A move keeps its direction, shaking goes back and forth:
     * the speed counts only as far as the last pictures agree on where it is going.
     */
    private class Pace(private val k: Float) {
        private var x = 0f; private var y = 0f; private var z = 0f; private var energy = 0f
        fun add(vx: Float, vy: Float, vz: Float) {
            x += (vx - x) * k; y += (vy - y) * k; z += (vz - z) * k
            energy += (vx * vx + vy * vy + vz * vz - energy) * k
        }
        fun real(): Float {
            val v2 = x * x + y * y + z * z
            val agree = ((v2 / energy.coerceAtLeast(1e-9f) - 0.35f) / 0.4f).coerceIn(0f, 1f)
            return sqrt(v2) * agree
        }
        fun reset() { x = 0f; y = 0f; z = 0f; energy = 0f }
    }

    private fun tau(still: Float, fast: Float, share: Float): Float {
        val s = share.coerceIn(0f, 1f)
        return still + (fast - still) * s * s * (3f - 2f * s)
    }

    companion object {
        /** How quickly the fingers follow (seconds): still .. moving at [FAST_SHAPE] m/s, seen from the palm. */
        const val SHAPE_S = 0.08f
        const val SHAPE_FAST_S = 0.03f
        const val FAST_SHAPE = 0.2f
        /** The same for the whole hand's turn, and the turn (rad/s) counted as fast. */
        const val TURN_S = 0.05f
        const val TURN_FAST_S = 0.025f
        const val FAST_TURN = 1.4f
        /** Share of the newest picture in the speed: a finger's, the hand's turn. */
        const val SPEED_K = 0.4f
        const val SPIN_K = 0.6f
        /** Left behind by more than this (metres, rad), it hurries; by twice this, all it can. */
        const val FAR_M = 0.03f
        const val FAR_RAD = 0.25f
        /** More than this from one picture to the next is doubted once. */
        const val LEAP_M = 0.05f
        const val LEAP_RAD = 1.0f
        /** Not seen for longer than this: start from the picture as it is. */
        const val GAP_S = 0.25f

        /** The palm's turn, from the wrist and all four knuckles; null when it is seen too edge-on to tell. */
        fun palmTurn(p: Array<Vec3>): Quat? {
            val a = p[HandMath.INDEX_MCP]; val b = p[HandMath.MIDDLE_MCP]; val c = p[13]; val d = p[HandMath.PINKY_MCP]
            val w = p[HandMath.WRIST]
            val along = (a + b + c + d) * 0.25f - w
            val len = along.length()
            if (!(len > 0.02f)) return null
            val y = along * (1f / len)
            var x = (d - a) + (c - b) * 0.34f
            x -= y * x.dot(y)
            val wide = x.length()
            if (!(wide > 0.012f)) return null
            x *= 1f / wide
            val z = x.cross(y)
            if (abs(z.length() - 1f) > 0.01f) return null
            return Quat.fromRowMajor3(floatArrayOf(x.x, y.x, z.x, x.y, y.y, z.y, x.z, y.z, z.z)).normalized()
        }
    }
}
