package com.staros.vr.input

import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Pure maths for camera hand tracking (no Android, so it is unit tested):
 * picture points to 3D, pinch, palm-up, the pointing ray, and camera picture colours.
 */
object HandMath {
    const val WRIST = 0
    const val THUMB_MCP = 2
    const val THUMB_TIP = 4
    const val INDEX_MCP = 5
    const val INDEX_TIP = 8
    const val MIDDLE_MCP = 9
    const val MIDDLE_TIP = 12
    const val RING_TIP = 16
    const val PINKY_MCP = 17
    const val PINKY_TIP = 20
    const val COUNT = 21

    /** Bones to draw: pairs of landmark indices. */
    val BONES = intArrayOf(
        0, 1, 1, 2, 2, 3, 3, 4,
        0, 5, 5, 6, 6, 7, 7, 8,
        5, 9, 9, 10, 10, 11, 11, 12,
        9, 13, 13, 14, 14, 15, 15, 16,
        13, 17, 0, 17, 17, 18, 18, 19, 19, 20,
    )

    /**
     * A point of the camera picture (0..1, y down), turned clockwise by [deg] so the picture is upright.
     * Writes into [out] (u, v).
     */
    fun upright(u: Float, v: Float, deg: Int, out: FloatArray) {
        when (((deg % 360) + 360) % 360) {
            90 -> { out[0] = 1f - v; out[1] = u }
            180 -> { out[0] = 1f - u; out[1] = 1f - v }
            270 -> { out[0] = v; out[1] = 1f - u }
            else -> { out[0] = u; out[1] = v }
        }
    }

    /**
     * How far the hand is from the camera (metres): the hand's real spread (MediaPipe's metric
     * "world" points) over its spread in the picture, both across the picture plane.
     * [img] = upright picture points (u, v pairs); [world] = metric points (x, y, z triples).
     */
    fun handDepth(img: FloatArray, world: FloatArray, hFov: Float, vFov: Float): Float {
        val th = 2f * tan(hFov / 2f); val tv = 2f * tan(vFov / 2f)
        var cu = 0f; var cv = 0f; var cx = 0f; var cy = 0f
        for (i in 0 until COUNT) { cu += img[i * 2]; cv += img[i * 2 + 1]; cx += world[i * 3]; cy += world[i * 3 + 1] }
        cu /= COUNT; cv /= COUNT; cx /= COUNT; cy /= COUNT
        var ang = 0f; var real = 0f
        for (i in 0 until COUNT) {
            val du = (img[i * 2] - cu) * th; val dv = (img[i * 2 + 1] - cv) * tv
            ang += sqrt(du * du + dv * dv)
            val dx = world[i * 3] - cx; val dy = world[i * 3 + 1] - cy
            real += sqrt(dx * dx + dy * dy)
        }
        if (ang < 1e-5f) return 0.5f
        return (real / ang).coerceIn(NEAREST_M, FARTHEST_M)
    }

    /** As [handDepth], not held to an arm's length: how far a hand really seems (someone else's across the room). */
    fun handDepthRaw(img: FloatArray, world: FloatArray, hFov: Float, vFov: Float): Float {
        val th = 2f * tan(hFov / 2f); val tv = 2f * tan(vFov / 2f)
        var cu = 0f; var cv = 0f; var cx = 0f; var cy = 0f
        for (i in 0 until COUNT) { cu += img[i * 2]; cv += img[i * 2 + 1]; cx += world[i * 3]; cy += world[i * 3 + 1] }
        cu /= COUNT; cv /= COUNT; cx /= COUNT; cy /= COUNT
        var ang = 0f; var real = 0f
        for (i in 0 until COUNT) {
            val du = (img[i * 2] - cu) * th; val dv = (img[i * 2 + 1] - cv) * tv
            ang += sqrt(du * du + dv * dv)
            val dx = world[i * 3] - cx; val dy = world[i * 3 + 1] - cy
            real += sqrt(dx * dx + dy * dy)
        }
        return if (ang < 1e-5f) Float.MAX_VALUE else real / ang
    }

    /** A hand further from the camera than this is not yours (your arm cannot reach there): it is ignored. */
    const val NOT_YOURS_M = 0.95f

    /** A hand is never nearer the camera than this, or further than an arm's length (metres). */
    const val NEAREST_M = 0.15f
    const val FARTHEST_M = 0.85f

    /** Camera-space point (x right, y up, looking along -z) of an upright picture point at [depth]. */
    fun unproject(u: Float, v: Float, depth: Float, hFov: Float, vFov: Float): Vec3 =
        Vec3((u - 0.5f) * 2f * tan(hFov / 2f) * depth, -(v - 0.5f) * 2f * tan(vFov / 2f) * depth, -depth)

    /**
     * All 21 points in camera space: picture position, at the hand's depth plus each point's own
     * metric depth offset (MediaPipe: larger z = further from the camera).
     */
    fun handPoints(img: FloatArray, world: FloatArray, hFov: Float, vFov: Float, out: Array<Vec3>,
                   depth: Float = handDepth(img, world, hFov, vFov)) {
        val d = depth
        var cz = 0f
        for (i in 0 until COUNT) cz += world[i * 3 + 2]
        cz /= COUNT
        val width = 2f * tan(hFov / 2f)
        val height = 2f * tan(vFov / 2f)
        for (i in 0 until COUNT) {
            val z = (d + world[i * 3 + 2] - cz).coerceAtLeast(0.08f)
            out[i].x = (img[i * 2] - 0.5f) * width * z
            out[i].y = (0.5f - img[i * 2 + 1]) * height * z
            out[i].z = -z
        }
    }

    /**
     * The hand landmarker names the hand as it is in the picture. The back camera's picture is not mirrored,
     * so "Right" is the person's right hand (checked on real photos in RealHandsTest: swapping the names
     * turned every palm the wrong way, so a palm held down read as palm up and the pointer went off).
     */
    fun isRightHand(mediaPipeLabel: String) = mediaPipeLabel.equals("Right", ignoreCase = true)

    /**
     * How far a hand is, smoothed. The camera's guess (from the hand's size in the picture) shakes a few percent
     * from picture to picture; the hand's direction does not. Smoothing the distance alone keeps the pointer quick
     * and steady, and pushing or pulling a window calm. Works in log space, so near and far hands feel the same.
     */
    class DepthFilter(private val minCutoff: Float = .54f, private val beta: Float = 0.6f) {
        private var estimate = 0f
        private var previous = 0f
        private var delta = 0f
        private var lastNs = 0L
        private var moving = 0f
        private var startup = 0
        fun filter(depth: Float, timeNs: Long): Float {
            val d = depth.coerceIn(NEAREST_M,FARTHEST_M)
            val value = kotlin.math.ln(d)
            if (lastNs == 0L || timeNs-lastNs !in 1L..GAP_NS) {
                moving = 0f
                startup = 1
                estimate = value
                delta = 0f
            } else {
                val dt = ((timeNs-lastNs)/1e9f).coerceIn(.005f,.12f)
                val change = value-previous
                val residual = value-estimate
                // Two consistent depth observations, rather than a single large residual,
                // open the filter. Alternating foreshortening noise stays at rest gain.
                val coherent = change*delta > 0f && change*residual > 0f
                val run = kotlin.math.abs(change+delta)
                val displacement = kotlin.math.abs(residual)
                val rate = if ((coherent && run>.050f) || (displacement>.058f &&
                    (previous-estimate)*residual>0f && kotlin.math.abs(previous-estimate)>.034f))
                    ((displacement-.029f)/.062f).coerceIn(0f,1f) else 0f
                moving = maxOf(rate,moving*kotlin.math.exp(-dt/.045f))
                val freq = minCutoff + beta * 9f * moving
                val warm = if (startup < 6) 1f/(++startup) else 0f
                val k = maxOf(warm, 1f-kotlin.math.exp(-6.2831853f*freq*dt))
                estimate += residual*k
                delta = change
            }
            previous = value
            lastNs = timeNs
            return kotlin.math.exp(estimate)
        }
        fun reset() { lastNs = 0L }
        companion object { const val GAP_NS = 400_000_000L }
    }

    /** Pinch with a gap between "closed" and "open" so it does not flicker. */
    class Pinch(private val closeM: Float = 0.028f, private val openM: Float = 0.045f) {
        var closed = false
            private set

        /**
         * [indexReach]: how far the index reaches (HandMath.fingerReach). Pointing with a straight index is not a
         * pinch, even when the camera guesses the hidden thumb's tip close to it: to start, the index must bend to
         * meet the thumb, unless the tips are right on each other. Once pinched, it lets go only when they part.
         */
        fun update(thumbIndexGapM: Float, indexReach: Float = 0f): Boolean {
            closed = if (closed) thumbIndexGapM < openM
            else thumbIndexGapM < SURE_M || (thumbIndexGapM < closeM && indexReach < INDEX_STRAIGHT)
            return closed
        }
        fun reset() { closed = false }

        companion object {
            /** Tips this close are a pinch whatever the index looks like (metres). */
            const val SURE_M = 0.015f
            /** A straight index reaches 1.75..1.84 palm lengths from the wrist (real photos); bent to pinch, less. */
            const val INDEX_STRAIGHT = 1.65f
        }
    }

    /**
     * How far each long finger reaches out (index, middle, ring, little): fingertip to wrist over the palm's
     * length, from MediaPipe's metric points ([world] = x, y, z triples), so it does not depend on how far the
     * hand is. About 1.5..2.2 when straight, 0.6..1.0 when curled into the palm. Writes four values into [out].
     */
    fun fingerReach(world: FloatArray, out: FloatArray) {
        val palm = dist(world, WRIST, MIDDLE_MCP)
        if (palm < 1e-4f) { out.fill(2f); return }
        for (k in 0..3) out[k] = dist(world, INDEX_TIP + 4 * k, WRIST) / palm
    }

    private fun dist(w: FloatArray, a: Int, b: Int): Float {
        val dx = w[a * 3] - w[b * 3]; val dy = w[a * 3 + 1] - w[b * 3 + 1]; val dz = w[a * 3 + 2] - w[b * 3 + 2]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /**
     * A closed hand (grabbing), with a gap between closing and opening so it does not flicker:
     * closed when all four fingers are curled in, open again when they reach out.
     * Measured on photos of real hands: a fist 0.68..1.0, a pointing hand's other fingers 0.65..0.93,
     * an open hand 1.4..2.2.
     */
    class Grip(private val closeAt: Float = 1.15f, private val openAt: Float = 1.35f) {
        var closed = false
            private set
        fun update(reach: FloatArray): Boolean {
            closed = if (closed) reach.average() < openAt else reach.all { it < closeAt }
            return closed
        }
        fun reset() { closed = false }
    }

    /** Middle, ring and little fingers curled in: a pinch made from a closing hand is a grab, not a click. */
    fun othersCurled(reach: FloatArray) = reach[1] < 1.2f && reach[2] < 1.2f && reach[3] < 1.2f

    /** Mean brightness (0..255) of a Y plane, from a sparse grid of about 600 points. */
    fun meanLuma(y: ByteArray, w: Int, h: Int, row: Int): Int = meanLuma(java.nio.ByteBuffer.wrap(y), w, h, row)

    /** Same, read in place from the camera's buffer (its position is left as it was). */
    fun meanLuma(y: java.nio.ByteBuffer, w: Int, h: Int, row: Int): Int =
        IntArray(2).also { lumaStats(y, w, h, row, it) }[0]

    /**
     * Brightness and detail of a Y plane from a sparse grid of about 600 points: [out] = (mean, spread),
     * spread being the standard deviation. A room has a spread of 30 or more; a lens behind a cover
     * (even one that lets some light through) about 4. The buffer's position is left as it was.
     */
    fun lumaStats(y: java.nio.ByteBuffer, w: Int, h: Int, row: Int, out: IntArray) {
        out[0] = 0; out[1] = 0
        if (w <= 0 || h <= 0) return
        val base = y.position(); val end = y.limit()
        var sum = 0L; var sq = 0L; var n = 0
        val sx = maxOf(1, w / 32); val sy = maxOf(1, h / 20)
        var yy = sy / 2
        while (yy < h) {
            var xx = sx / 2
            while (xx < w) {
                val i = base + yy * row + xx
                if (i < end) { val v = y.get(i).toInt() and 0xFF; sum += v; sq += v * v; n++ }
                xx += sx
            }
            yy += sy
        }
        if (n == 0) return
        val mean = sum.toDouble() / n
        out[0] = mean.toInt()
        out[1] = kotlin.math.sqrt((sq.toDouble() / n - mean * mean).coerceAtLeast(0.0)).toInt()
    }

    /**
     * The camera sees almost nothing: dark (covered by the headset's front, or a dark room), or no
     * detail at all (a cover over the lens that lets light through). -1 = not measured yet.
     */
    fun cameraBlocked(brightness: Int, spread: Int = -1) =
        brightness in 0 until DARK_LUMA || (brightness >= 0 && spread in 0 until BLANK_SPREAD)
    const val DARK_LUMA = 14
    const val BLANK_SPREAD = 6

    /** Middle of the palm (where a closed hand holds things). */
    fun palmCentre(p: Array<Vec3>) = (p[WRIST] + p[INDEX_MCP] + p[MIDDLE_MCP] + p[PINKY_MCP]) * 0.25f

    /** Which way the palm faces (unit vector), from the wrist and the index and little-finger knuckles. */
    fun palmNormal(wrist: Vec3, indexMcp: Vec3, pinkyMcp: Vec3, right: Boolean): Vec3 {
        val n = (indexMcp - wrist).cross(pinkyMcp - wrist).normalized()
        return if (right) n else -n
    }

    /** An open hand: fingertips well away from the wrist compared with the palm's size. */
    fun isOpen(p: Array<Vec3>): Boolean {
        val palm = (p[MIDDLE_MCP] - p[WRIST]).length()
        if (palm < 1e-4f) return false
        val tips = intArrayOf(INDEX_TIP, MIDDLE_TIP, RING_TIP, PINKY_TIP)
        return tips.count { (p[it] - p[WRIST]).length() > palm * 1.55f } >= 3
    }

    /** Estimated shoulder (world), from the head position and the way the body faces (head yaw). */
    fun shoulder(head: Vec3, yaw: Float, right: Boolean): Vec3 =
        head + Quat.axisAngle(0f, 1f, 0f, yaw).rotate(Vec3(if (right) 0.17f else -0.17f, -0.2f, 0.03f))

    /**
     * Which way a hand points: from the eyes through the hand ([at]), so the dot sits under your fingers as you see
     * them. The camera sees exactly which way the hand is (only its guess of how far can be off), and it sits right in
     * front of the eyes, so a wrong distance barely moves the dot. From the shoulder, it moved it far from the hand.
     */
    fun pointerDir(eye: Vec3, at: Vec3): Vec3 = (at - eye).normalized()

    /**
     * Keeps a pinch from moving the pointer. Closing the fingers drags the point between them a little just before the
     * pinch is seen, so a press would land beside what was aimed at (and a click would turn into a small drag). From
     * the press on, the pointer keeps the aim from just before the fingers closed and follows the hand's moves from
     * there; let go, and it follows the hand as it is again.
     */
    class SteadyPress(private val lookBackNs: Long = 120_000_000L) {
        private val times = LongArray(SIZE)
        private val dirs = Array(SIZE) { Vec3() }
        private var count = 0
        private var next = 0
        private val offset = Vec3()
        private var wasPressed = false

        /**
         * [dir] = where the hand points now (unit), at [timeNs]; writes the pointer's direction into [out]. A press
         * takes the aim from [lookBack] before it (a push: from when the hand was still before it).
         */
        fun update(dir: Vec3, pressed: Boolean, timeNs: Long, out: Vec3, lookBack: Long = lookBackNs) {
            if (pressed && !wasPressed) offset.set((before(timeNs - lookBack) ?: dir) - dir)
            if (!pressed) { offset.x = 0f; offset.y = 0f; offset.z = 0f }
            wasPressed = pressed
            times[next] = timeNs; dirs[next].set(dir)
            next = (next + 1) % SIZE
            if (count < SIZE) count++
            out.set((dir + offset).normalized())
        }

        /** The newest direction from [timeNs] or earlier (the oldest kept, if all are newer); null if none yet. */
        private fun before(timeNs: Long): Vec3? {
            var best: Vec3? = null
            var oldest: Vec3? = null
            for (k in 1..count) {
                val i = (next - k + SIZE) % SIZE
                oldest = dirs[i]
                if (times[i] <= timeNs) { best = dirs[i]; break }
            }
            return best ?: oldest
        }

        fun reset() { count = 0; next = 0; wasPressed = false; offset.x = 0f; offset.y = 0f; offset.z = 0f }

        private companion object { const val SIZE = 16 }
    }

    /**
     * Pressing by pushing the pointing hand forward a few centimetres, like pressing a real button, and pulling it
     * back to let go (held forward, it stays pressed, for dragging). A push is quick ([WINDOW_NS]), at least
     * [PUSH_M] (or [PUSH_SHARE] of the distance), and keeps pointing at the same thing ([MAX_TURN_DEG]): a slow
     * drift, the camera's shaky distance guess, or reaching out towards something else is not a press. The
     * distance is the camera's raw guess per picture; the middle of the last three is used, so one wild guess
     * is not a push either.
     */
    class PushPress {
        private val times = LongArray(SIZE)
        private val depths = FloatArray(SIZE)
        private val dirs = Array(SIZE) { Vec3() }
        private var count = 0
        private var next = 0
        private val raw = FloatArray(3)
        private var rawCount = 0
        private var deepest = 0f
        var pressed = false
            private set
        /** When the push began (the hand still before it), so the aim can be taken from then. */
        var startNs = 0L
            private set

        /** One camera picture: the hand's distance guess [depth] (metres), where it points [dir] (unit), at [timeNs]. */
        fun update(depth: Float, dir: Vec3, timeNs: Long): Boolean {
            raw[rawCount % 3] = depth; rawCount++
            // Do not seed the minimum or press with an unfiltered camera sample.
            // A spike in either of the first two estimates can look like a full push.
            if (rawCount < 3) return false
            val d = median3(raw[0], raw[1], raw[2])
            times[next] = timeNs; depths[next] = d; dirs[next].set(dir)
            next = (next + 1) % SIZE
            if (count < SIZE) count++
            if (pressed) {
                if (d > deepest) deepest = d
                if (d < deepest - maxOf(RELEASE_M, RELEASE_SHARE * deepest)) pressed = false
                return pressed
            }
            // The hand at its nearest in the last moment: where a push would have started from.
            var restAt = -1
            for (k in 1..count) {
                val i = (next - k + SIZE) % SIZE
                if (timeNs - times[i] > WINDOW_NS) break
                if (restAt < 0 || depths[i] < depths[restAt]) restAt = i
            }
            if (restAt < 0) return false
            val d0 = depths[restAt]
            val turned = Math.toDegrees(kotlin.math.acos(dirs[restAt].dot(dir).coerceIn(-1f, 1f)).toDouble())
            if (d - d0 >= maxOf(PUSH_M, PUSH_SHARE * d0) && turned < MAX_TURN_DEG) {
                pressed = true; deepest = d; startNs = times[restAt]
            }
            return pressed
        }

        /** The hand was lost, or a pinch took over. */
        fun reset() { count = 0; next = 0; rawCount = 0; pressed = false }

        private fun median3(a: Float, b: Float, c: Float) = maxOf(minOf(a, b), minOf(maxOf(a, b), c))

        companion object {
            private const val SIZE = 32
            const val WINDOW_NS = 400_000_000L
            const val PUSH_M = 0.035f
            const val PUSH_SHARE = 0.07f
            const val RELEASE_M = 0.02f
            const val RELEASE_SHARE = 0.045f
            const val MAX_TURN_DEG = 6.0
        }
    }

    /**
     * A hand drawn a little ahead, where it is going. The camera's picture is some tens of milliseconds old by the time
     * the hand is found and drawn, so a moving hand trailed behind the real one; this moves it on by its speed times
     * that age (never more than [MAX_LEAD_S] ahead). It goes still as soon as the hand does, and a jump (a mistaken
     * find) is not taken for a speed.
     */
    class Lead {
        private val v = Vec3()
        private val last = Vec3()
        private val raw = Vec3()
        private val trend = Vec3()
        private val accel = Vec3()
        private var interval = 0f
        private var lastNs = -1L

        /** All velocities are measured on the camera clock. No GL updates are fed back here. */
        fun observe(centre: Vec3, timeNs: Long) {
            if (timeNs <= lastNs) return
            val dt = (timeNs-lastNs)/1e9f
            if (lastNs >= 0L && dt in .005f.. .145f) {
                val x = (centre.x-last.x)/dt
                val y = (centre.y-last.y)/dt
                val z = (centre.z-last.z)/dt
                val speed = sqrt(x*x+y*y+z*z)
                if (speed <= MAX_SPEED) {
                    val old = v.length()
                    val noise = (speed < .20f || speed*dt < .0048f) && old < .20f
                    val reversing = x*v.x + y*v.y + z*v.z <= 0f
                    val gain = when {
                        noise -> .19f
                        speed < .085f -> .95f
                        reversing -> .94f
                        else -> .88f
                    }
                    v.x += gain*(x-v.x)
                    v.y += gain*(y-v.y)
                    v.z += gain*(z-v.z)
                    // Use acceleration only when successive changes agree. One bad depth,
                    // an abrupt stop or a flick reversal must not launch a ballistic arc.
                    val scale = if (interval > 0f && dt < .10f && interval < .10f) 2f/(dt+interval) else 0f
                    val ax = (x-raw.x)*scale
                    val ay = (y-raw.y)*scale
                    val az = (z-raw.z)*scale
                    val mag = sqrt(ax*ax+ay*ay+az*az)
                    val agree = ax*trend.x+ay*trend.y+az*trend.z
                    val k = when {
                        noise || mag > 36f || mag < 1.4f || maxOf(speed,old)<.28f -> 0f
                        agree <= 0f || trend.length()<1.4f -> 0f
                        else -> minOf(.83f, 19f/mag) *
                            (agree / maxOf(.001f,mag*trend.length())).coerceIn(0f,1f)
                    }
                    accel.x = ax*k
                    accel.y = ay*k
                    accel.z = az*k*.55f
                    trend.x = ax; trend.y = ay; trend.z = az
                    raw.x = x; raw.y = y; raw.z = z
                    interval = dt
                } else reset()
            } else reset()
            last.set(centre)
            lastNs = timeNs
        }

        /** Render-only extrapolation with both a time and distance bound. After that
         * horizon the pose freezes, with no additional travel on subsequent renders. */
        fun offset(nowNs: Long, out: Vec3) {
            val t = ((nowNs-lastNs)/1e9f).coerceIn(0f, MAX_LEAD_S)
            val age = t*((v.length()-.030f)/.105f).coerceIn(0f,1f)
            val correction = minOf(.00265f, .5f*t*(t+interval))
            out.x = v.x*age + accel.x*correction
            out.y = v.y*age + accel.y*correction
            out.z = v.z*age + accel.z*correction
            val travel = out.length()
            // The next turn cannot be predicted reliably from a sparse camera clock.
            // A smaller travel budget there limits overshoot at abrupt reversals.
            val budget = MAX_OFFSET_M - .008f*((interval-.04f)/.034f).coerceIn(0f,1f)
            if (travel > budget) {
                val gain = budget/travel
                out.x *= gain; out.y *= gain; out.z *= gain
            }
        }

        fun reset() {
            v.x = 0f; v.y = 0f; v.z = 0f
            accel.set(v); trend.set(v); raw.set(v)
            lastNs = -1L
            interval = 0f
        }

            /** How fast the hand is going now (m/s). */
        fun speed() = v.length()

        companion object {
            const val MAX_LEAD_S = 0.08f
            const val MAX_OFFSET_M = 0.09f
            /** Faster than this (m/s) between two pictures is a mistaken find. */
            const val MAX_SPEED = 4f
        }
    }

    /**
     * Touching a screen with your fingertip, as you would a real one. [past] = how far the fingertip is past the
     * screen's surface along the line from your eyes (metres; + = through it, − = still in front of it). It touches
     * when the fingertip reaches the surface and lets go once you draw it back clearly: the camera's guess of the
     * distance shakes by a centimetre or two, and a touch must not flicker on and off. Only a pointing finger starts one.
     */
    class Touch {
        var down = false
            private set
        /** A tap just pressed here: no touch until the fingertip is drawn back (it must not press twice). */
        private var blocked = false

        fun update(past: Float, pointing: Boolean): Boolean {
            if (blocked) { if (past < -UP_M) blocked = false; down = false; return false }
            down = if (down) past > -UP_M else pointing && past >= DOWN_M
            return down
        }

        /** A tap pressed already: the fingertip reaching the surface next does not press again. */
        fun block() { blocked = true; down = false }

        /** How much the fingertip lights up: nothing far off, a little as it nears the screen, fully while touching. */
        fun glow(past: Float): Float = if (down) 1f else ((past + NEAR_M) / NEAR_M).coerceIn(0f, 1f) * 0.55f

        fun reset() { down = false; blocked = false }

        companion object {
            /** It touches on reaching the surface ... */
            const val DOWN_M = 0f
            /** ... and lets go when drawn back this far in front of it. */
            const val UP_M = 0.03f
            /** Within this of a screen the fingertip is at it: it aims straight there and starts to light up. */
            const val NEAR_M = 0.15f
            /** Screens nearer than this are touched (further ones are pointed at and pinched). */
            const val REACH_M = 0.9f
            /** A finger reaching this far (HandMath.fingerReach) is pointing. */
            const val POINTING = 1.45f
        }
    }

    /**
     * A tap by straightening the pointing finger: the index goes from bent to straight quickly ([WINDOW_NS]) while the
     * other three fingers stay curled (a pointing hand). Opening the whole hand, or slowly relaxing it, is not a tap.
     * Bend it again for the next tap. [indexReach]: HandMath.fingerReach's index value.
     */
    class IndexFlick {
        private var armed = false
        private var bentNs = 0L

        /** One camera picture; true once, at the tap. */
        fun update(indexReach: Float, othersCurled: Boolean, timeNs: Long): Boolean {
            if (indexReach < BENT) { armed = true; bentNs = timeNs; return false }
            if (armed && indexReach > STRAIGHT) {
                armed = false
                return othersCurled && timeNs - bentNs <= WINDOW_NS
            }
            return false
        }

        fun reset() { armed = false }

        companion object {
            /** Bent (a fist's index is about 0.9, a straight one 1.75..1.84 palm lengths from the wrist). */
            const val BENT = 1.35f
            const val STRAIGHT = 1.62f
            /** From bent to straight within this: a flick (a slow relax of the hand takes longer). */
            const val WINDOW_NS = 200_000_000L
        }
    }

    /** The aiming point: between the thumb and index knuckles, which barely move when pinching. */
    fun aimPoint(p: Array<Vec3>) = (p[THUMB_MCP] + p[INDEX_MCP]) * 0.5f

    /**
     * How the hand is turned: its x runs across the knuckles (pinky to index), its y along the palm toward the
     * fingers, its z out of the palm. Only the change between two of these matters (turning a held thing).
     * Null when the points give no frame.
     */
    fun handTurn(p: Array<Vec3>): com.staros.vr.vr.Quat? {
        val w = p[WRIST]; val i = p[INDEX_MCP]; val k = p[PINKY_MCP]
        val y = (i + k) * 0.5f - w
        val yl = y.length()
        if (yl < 1e-4f) return null
        val yn = y * (1f / yl)
        val a = i - k
        val x = a - yn * a.dot(yn)
        val xl = x.length()
        if (xl < 1e-4f) return null
        val xn = x * (1f / xl)
        val zn = xn.cross(yn)
        // Rotation whose columns are the hand's axes.
        return com.staros.vr.vr.Quat.fromRowMajor3(floatArrayOf(xn.x, yn.x, zn.x, xn.y, yn.y, zn.y, xn.z, yn.z, zn.z)).normalized()
    }

    /** Pinch point: between thumb tip and index tip. */
    fun pinchPoint(p: Array<Vec3>) = (p[THUMB_TIP] + p[INDEX_TIP]) * 0.5f

    /**
     * Camera YUV_420_888 picture to ARGB pixels (full-range BT.601, as phone cameras give).
     * [step] = 2 halves the size (each output pixel reads one input pixel).
     */
    fun yuvToArgb(y: ByteArray, u: ByteArray, v: ByteArray, w: Int, h: Int, yRow: Int, uvRow: Int, uvPixel: Int,
                  out: IntArray, step: Int = 1, gain: Float = 1f, rotation: Int = 0) {
        // A dim picture (a dark room, or ARCore's faster shutter while walking is on) lifted so the hand shows:
        // brightness and colour both scaled (in 1/256 steps), clipped at white.
        val g = (gain.coerceIn(1f, MAX_GAIN) * 256f).toInt()
        val ow = w / step; val oh = h / step
        // Rotate during the only colour pass so detection and tracking see upright fingers.
        val stride = when (rotation) { 90 -> oh; 180 -> -1; 270 -> -oh; else -> 1 }
        for (r in 0 until oh) {
            var o = when (rotation) {
                90 -> oh - 1 - r
                180 -> (oh - r) * ow - 1
                270 -> (ow - 1) * oh + r
                else -> r * ow
            }
            val yr = r * step
            val yBase = yr * yRow
            val uvBase = (yr shr 1) * uvRow
            for (c in 0 until ow) {
                val xc = c * step
                val yy = ((y[yBase + xc].toInt() and 0xFF) * g) shr 8
                val ui = uvBase + (xc shr 1) * uvPixel
                val uu = (((u[ui].toInt() and 0xFF) - 128) * g) shr 8
                val vv = (((v[ui].toInt() and 0xFF) - 128) * g) shr 8
                var rr = yy + ((91881 * vv) shr 16)
                var gg = yy - ((22544 * uu + 46793 * vv) shr 16)
                var bb = yy + ((116129 * uu) shr 16)
                if (rr < 0) rr = 0 else if (rr > 255) rr = 255
                if (gg < 0) gg = 0 else if (gg > 255) gg = 255
                if (bb < 0) bb = 0 else if (bb > 255) bb = 255
                out[o] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
                o += stride
            }
        }
    }

    /** The most a dim picture is lifted. */
    const val MAX_GAIN = 2.6f
    /** A picture darker than this (mean brightness 0..255) is lifted toward it. */
    const val DIM_LUMA = 95

    /** How much to lift a picture of mean brightness [luma] (unknown or bright enough: 1). */
    fun liftFor(luma: Int): Float = if (luma <= 0 || luma >= DIM_LUMA) 1f else (DIM_LUMA.toFloat() / maxOf(luma, 8)).coerceAtMost(MAX_GAIN)
}
