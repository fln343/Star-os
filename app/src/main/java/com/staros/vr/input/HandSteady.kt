package com.staros.vr.input

import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The drawn hand, always gliding (drawing only: presses use the camera's points).
 *
 * The camera sends a picture 15 to 30 times a second, now and then a wrong one, and loses a hand for a moment. Drawn as
 * they come, or simply averaged, each picture gives the hand a push the eye sees as a jerk, and a hand found again
 * snaps to its new shape. Here the hand's place, its turn (the palm as one piece, fitted to the wrist and all four
 * knuckles) and each joint as seen from the palm move like things with weight: they speed up and slow down toward what
 * the camera saw and never jump. A picture that does not look like a hand is followed only slowly, and a hand must be
 * seen a few times before it shows, so a passing mistake does not flash up.
 */
class HandSteady {
    private val seen = Array(HandMath.COUNT) { Vec3() }      // newest picture, from the palm
    private val local = Array(HandMath.COUNT) { Vec3() }     // as drawn, from the palm
    private val drift = Array(HandMath.COUNT) { Vec3() }     // how fast it is going (m/s)
    private var turnSeen = Quat()
    private var turn = Quat()
    private val spin = Vec3()                                // rad/s
    private val place = Vec3()
    private val going = Vec3()                               // m/s
    private var lastNs = 0L
    private var arrivedNs = 0L
    private var sinceNs = 0L
    /** Seconds from one picture to the next on this phone. */
    private var pace = 0.05f
    private var started = false
    private var held = 0
    private var partlyHeld = 0
    /** The same for its turn, which a palm squeezed flat hardly tells. */
    private var turnDoubt = 1f
    private var leaving = false
    private var pictures = 0
    private var needed = 0f
    /** How much the newest picture is followed: 1 as usual, more = slower. */
    private var doubt = 1f
    /** How solid the hand is drawn, 0..1. */
    var alpha = 0f
        private set

    fun reset() { started = false; lastNs = 0L; held = 0; partlyHeld = 0; pictures = 0; alpha = 0f; doubt = 1f; turnDoubt = 1f; leaving = false }

    /** Its side was put right: the other hand's shape fades in where this one was, instead of flipping over in view. */
    fun renamed() { alpha = 0f }

    /**
     * [pts]: the camera's points; [ahead]: how far the hand has moved on since; [timeNs]: when their picture was taken
     * (the same until a new one comes); [other]: the middle of the other hand, if it is seen. The hand to draw at [nowNs] goes into [out].
     */
    fun update(pts: Array<Vec3>, ahead: Vec3, timeNs: Long, nowNs: Long, dt: Float, out: Array<Vec3>, trusted: Boolean = true,
               other: Vec3? = null, partly: Float = 0f) {
        var cx = 0f; var cy = 0f; var cz = 0f
        for (j in PALM) { val p = pts[j]; cx += p.x * 0.2f; cy += p.y * 0.2f; cz += p.z * 0.2f }
        val gap = (nowNs - arrivedNs) / 1e9f
        if (!started || timeNs != lastNs) {
            if (started && gap < 0.4f) pace += (gap - pace) * 0.15f
            arrivedNs = nowNs
            if (++pictures == 1) sinceNs = nowNs
            // On top of the other hand: most likely that one, read twice. It must last to be believed.
            if (pictures <= TWICE_AFTER && other != null && (cx - other.x) * (cx - other.x) + (cy - other.y) * (cy - other.y) +
                (cz - other.z) * (cz - other.z) < TWICE_M * TWICE_M) needed = TWICE_AFTER
            else if (pictures == 1) needed = SHOW_AFTER
            // A picture read as the other hand is bent the wrong way too: the hand moves, its shape waits.
            if (started && !trusted && held < HOLD_PICTURES) held++
            // Partly out of the picture, the rest of it is the camera's guess.
            else if (started && partly > PARTLY && partlyHeld < HOLD_PICTURES) partlyHeld++
            else { held = 0; if (partly <= PARTLY) partlyHeld = 0; picture(pts, cx, cy, cz) }
            // Lost a while and found quite otherwise: the old one goes and the new one comes, no wild sweep between.
            if (started && lastNs != 0L && gap > maxOf(LOST_S, pace * LOST_PICTURES) && unlike(cx, cy, cz)) leaving = true
            lastNs = timeNs
        }
        if (leaving && alpha <= 0f) { leaving = false; started = false; pictures = 1; needed = SHOW_AFTER; sinceNs = nowNs }
        // Counted from when the picture came: a phone that takes long over each must not make the hand blink.
        val unseen = (nowNs - arrivedNs) / 1e9f
        val tx = cx + ahead.x; val ty = cy + ahead.y; val tz = cz + ahead.z
        // Nothing of it shows: it need not glide.
        if (!started || alpha <= 0f) {
            started = true; turn = turnSeen; spin.x = 0f; spin.y = 0f; spin.z = 0f
            place.x = tx; place.y = ty; place.z = tz; going.x = 0f; going.y = 0f; going.z = 0f
            for (i in 0 until HandMath.COUNT) { local[i].set(seen[i]); drift[i].x = 0f; drift[i].y = 0f; drift[i].z = 0f }
        } else if (!leaving) {
            // Pictures that come seldom step further: gone over in more time.
            val slow = (pace / PACE_S).coerceIn(1f, 2f)
            glide(place, going, tx, ty, tz, PLACE_S * slow, PLACE_MAX, dt)
            turnTo(slow, dt)
            for (i in 0 until HandMath.COUNT) { val s = seen[i]; glide(local[i], drift[i], s.x, s.y, s.z, SHAPE_S * doubt * slow, SHAPE_MAX / doubt, dt) }
        }
        // Shown once it has been seen a few times running; gone soon after it is lost. Always by degrees.
        val want = if (!believed() || leaving) 0f else (1f - (unseen - maxOf(LOST_S, pace * LOST_PICTURES)) / FADE_S).coerceIn(0f, 1f)
        val step = dt / FADE_S
        alpha += (want - alpha).coerceIn(-step, step)
        for (i in 0 until HandMath.COUNT) { val r = turn.rotate(local[i]); val o = out[i]; o.x = place.x + r.x; o.y = place.y + r.y; o.z = place.z + r.z }
    }

    private fun unlike(x: Float, y: Float, z: Float): Boolean {
        if ((x - place.x) * (x - place.x) + (y - place.y) * (y - place.y) + (z - place.z) * (z - place.z) > AWAY_M * AWAY_M) return true
        val away = 2f * acos(abs((turn.conjugate() * turnSeen).w).coerceIn(0f, 1f))
        return away > UNLIKE_RAD || (0 until HandMath.COUNT).any { (seen[it] - local[it]).length() > UNLIKE_M }
    }

    /** Seen often enough, or (a slow phone) long enough, to be a hand. */
    private fun believed() = pictures >= needed ||
        needed == SHOW_AFTER && pictures >= SHOW_LEAST && arrivedNs - sinceNs > SHOW_S * 1e9f

    private fun picture(pts: Array<Vec3>, cx: Float, cy: Float, cz: Float) {
        val q = palmTurn(pts) ?: if (started) turnSeen else Quat()
        val back = q.conjugate(); val c = Vec3(cx, cy, cz)
        val p = Array(HandMath.COUNT) { back.rotate(pts[it] - c) }
        turnSeen = q
        // How much of its usual width the palm shows.
        val wide = (pts[HandMath.INDEX_MCP] - pts[HandMath.PINKY_MCP]).length() / (PALM_WIDE * bones(pts)).coerceAtLeast(1e-4f)
        val flat = ((FLAT_FROM - wide) / (FLAT_FROM - FLAT_FULL)).coerceIn(0f, 1f)
        bonePalm(p, maxOf(flat, RIGID))
        for (i in p.indices) seen[i].set(p[i])
        doubt = 1f + (DOUBT_MOST - 1f) * ((oddness(pts) - ODD_FROM) / (ODD_FULL - ODD_FROM)).coerceIn(0f, 1f)
        turnDoubt = maxOf(1f + (doubt - 1f) * TURN_DOUBT, 1f + (FLAT_DOUBT - 1f) * flat)
    }

    /**
     * The palm is bone: squeezed flat by the camera, it is given back its width ([share] 0..1), each finger going over
     * from its knuckle to its tip, which stays where it was seen.
     */
    private fun bonePalm(p: Array<Vec3>, share: Float) {
        val size = bones(p) / 0.8f
        for (k in 0 until 4) {
            val j = 5 + k * 4; val dx = (ACROSS[k] * size - p[j].x) * share; val dz = -p[j].z * share
            for (n in 0 until 3) { p[j + n].x += dx * (1f - n / 3f); p[j + n].z += dz * (1f - n / 3f) }
        }
    }

    /**
     * Toward a goal like a weight on a well damped spring: about [time] behind a steady move, never past the goal, its
     * speed always continuous and at most [most].
     */
    private fun glide(p: Vec3, v: Vec3, x: Float, y: Float, z: Float, time: Float, most: Float, dt: Float) {
        val w = 2f / time; val e = exp(-w * dt)
        var dx = p.x - x; var dy = p.y - y; var dz = p.z - z
        val far = sqrt(dx * dx + dy * dy + dz * dz); val reach = most * time
        val k = if (far > reach) reach / far else 1f
        val gx = p.x - dx * k; val gy = p.y - dy * k; val gz = p.z - dz * k
        dx *= k; dy *= k; dz *= k
        val ax = v.x + w * dx; val ay = v.y + w * dy; val az = v.z + w * dz
        p.x = gx + (dx + ax * dt) * e; p.y = gy + (dy + ay * dt) * e; p.z = gz + (dz + az * dt) * e
        v.x = (v.x - w * ax * dt) * e; v.y = (v.y - w * ay * dt) * e; v.z = (v.z - w * az * dt) * e
    }

    private val left = Vec3()

    /** The same for the turn: what is left to turn, as an axis times an angle, glides to nothing. */
    private fun turnTo(slow: Float, dt: Float) {
        var d = turn * turnSeen.conjugate()
        if (d.w < 0f) d = Quat(-d.x, -d.y, -d.z, -d.w)
        val s = sqrt(d.x * d.x + d.y * d.y + d.z * d.z)
        val k = if (s < 1e-6f) 2f else 2f * acos(d.w.coerceIn(-1f, 1f)) / s
        left.x = d.x * k; left.y = d.y * k; left.z = d.z * k
        glide(left, spin, 0f, 0f, 0f, TURN_S * turnDoubt * slow, TURN_MAX / turnDoubt, dt)
        val a = left.length()
        val h = if (a < 1e-6f) 0.5f else sin(a / 2f) / a
        turn = (Quat(left.x * h, left.y * h, left.z * h, sqrt((1f - a.let { sin(it / 2f) }.let { it * it }).coerceAtLeast(0f))) * turnSeen).normalized()
    }

    companion object {
        /** About how far behind the camera the hand's place, turn and fingers glide (seconds) ... */
        const val PLACE_S = 0.055f
        const val TURN_S = 0.06f
        const val SHAPE_S = 0.055f
        /** ... and the fastest they go (m/s, rad/s, m/s as seen from the palm). */
        const val PLACE_MAX = 2.5f
        const val TURN_MAX = 18f
        const val SHAPE_MAX = 1.4f
        /** A hand is drawn from its sixth picture on ... */
        const val SHOW_AFTER = 6f
        /** Found within this of the other hand (metres): from this many. */
        const val TWICE_M = 0.12f
        const val TWICE_AFTER = 12f
        /** ... or its third, once it has been there this long. */
        const val SHOW_LEAST = 3f
        const val SHOW_S = 0.3f
        const val LOST_S = 0.3f
        /** ... or this many pictures of a slow phone. */
        const val PACE_S = 0.07f
        const val LOST_PICTURES = 3f
        const val FADE_S = 0.12f
        /** Found again with a joint this far from where it was drawn (metres), or the palm turned this far: unlike. */
        /** More than this share of the palm's points out of the picture: its shape is a guess. */
        const val PARTLY = 0.3f
        const val AWAY_M = 0.15f
        const val UNLIKE_M = 0.05f
        const val UNLIKE_RAD = 0.9f
        /** Pictures of the wrong hand the shape waits through; after that the camera is believed. */
        const val HOLD_PICTURES = 20f
        /** How unlike a hand a picture is (see [oddness]) to be doubted, and to be doubted most: this much slower. */
        const val ODD_FROM = 0.15f
        const val ODD_FULL = 0.35f
        /** A turn is doubted less than the fingers: a real quick turn blurs the picture too. */
        const val TURN_DOUBT = 0.3f
        const val DOUBT_MOST = 4f

        /** The palm's width: usual share of all the bones; squeezed from this share of that on, and flat at this. */
        private const val PALM_WIDE = 0.075f
        const val FLAT_FROM = 0.95f
        const val FLAT_FULL = 0.6f
        /** How much slower a flat palm's turn is followed. */
        const val FLAT_DOUBT = 6f
        const val RIGID = 0.8f
        /** The knuckles across the palm from its middle (metres, for bones of 0.8 m), index to little. */
        private val ACROSS = floatArrayOf(-0.031f, -0.010f, 0.010f, 0.029f)
        private fun bones(p: Array<Vec3>): Float { var s = 0f; for (k in LENGTHS.indices) s += (p[ENDS[k * 2]] - p[ENDS[k * 2 + 1]]).length(); return s }

        private val PALM = intArrayOf(0, 5, 9, 13, 17)

        /**
         * How far a picture's hand is from any real one: a hand's bones keep their lengths, whatever it does, but when
         * the camera misreads it (edge-on, blurred) some are squeezed and others drawn out. Mean share off, 0 = none.
         */
        fun oddness(p: Array<Vec3>): Float {
            var sum = 0f; var want = 0f
            for (k in LENGTHS.indices) { sum += (p[ENDS[k * 2]] - p[ENDS[k * 2 + 1]]).length(); want += LENGTHS[k] }
            if (sum < 1e-4f) return 1f
            val size = sum / want; var off = 0f
            for (k in LENGTHS.indices) off += abs((p[ENDS[k * 2]] - p[ENDS[k * 2 + 1]]).length() / size - LENGTHS[k])
            return off / want
        }
        private val ENDS = intArrayOf(0, 1, 1, 2, 2, 3, 3, 4, 0, 5, 5, 6, 6, 7, 7, 8, 0, 9, 9, 10, 10, 11, 11, 12,
            13, 14, 14, 15, 15, 16, 0, 17, 17, 18, 18, 19, 19, 20, 5, 17)
        /** The reader's own usual lengths of those bones, millimetres. */
        private val LENGTHS = floatArrayOf(43f, 34f, 34f, 29f, 98f, 26f, 26f, 27f, 95f, 34f, 27f, 29f, 27f, 25f, 25f, 82f, 20f, 21f, 17f, 60f)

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
