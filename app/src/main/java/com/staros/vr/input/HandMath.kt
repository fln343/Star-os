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
        for (i in 0 until COUNT) {
            val p = unproject(img[i * 2], img[i * 2 + 1], (d + world[i * 3 + 2] - cz).coerceAtLeast(0.08f), hFov, vFov)
            out[i].set(p)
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
    /**
     * Is the camera picture really upright? A raised hand's fingers point up from the wrist, so the
     * wrist-to-middle-knuckle direction, over many hands, shows how the picture is turned. Phones that
     * report their camera's turn wrongly (or a camera the phone turns itself) showed the hands upside
     * down: moving right went left, like a selfie camera. This finds it and says how to turn it back.
     */
    class UprightVotes(private val decay: Float = 0.97f) {
        private val v = FloatArray(4)

        /**
         * One hand: wrist to middle knuckle in the picture as it is turned now (u right, v down), and where
         * the wrist is ([wristU], [wristV], 0..1). Returns the extra clockwise turn to add now (90, 180 or
         * 270), or 0 to keep it.
         */
        fun add(dx: Float, dy: Float, wristU: Float, wristV: Float): Int {
            if (dx * dx + dy * dy < MIN_LEN * MIN_LEN) return 0
            // 0 = fingers up, 1 = pointing right, 2 = down, 3 = left.
            val q = ((kotlin.math.round(kotlin.math.atan2(dx, -dy) / (Math.PI.toFloat() / 2f)).toInt()) % 4 + 4) % 4
            // Your arm comes into the picture from below. Fingers pointing down or sideways are a turned
            // picture only when the arm comes in from the far edge too (reaching for the floor is not).
            val armFromFarEdge = when (q) {
                2 -> wristV < FAR_EDGE
                1 -> wristU < FAR_EDGE
                3 -> wristU > 1f - FAR_EDGE
                else -> true
            }
            if (!armFromFarEdge) return 0
            for (i in 0 until 4) v[i] *= decay
            v[q] += 1f
            val total = v.sum()
            if (total < MIN_TOTAL) return 0
            val top = (0 until 4).maxByOrNull { v[it] }!!
            if (top == 0) return 0
            val share = v[top] / total
            if (share < (if (top == 2) DOWN_SHARE else SIDE_SHARE)) return 0
            reset()
            return (360 - top * 90) % 360
        }

        fun reset() { v.fill(0f) }

        companion object {
            const val MIN_LEN = 0.04f
            const val MIN_TOTAL = 18f
            const val DOWN_SHARE = 0.75f
            const val SIDE_SHARE = 0.85f
            /** The wrist within this share of the picture from the edge the fingers point away from. */
            const val FAR_EDGE = 0.4f
        }
    }

    class DepthFilter(minCutoff: Float = 1.0f, beta: Float = 0.6f) {
        private val f = OneEuro(minCutoff, beta)
        private var lastNs = 0L
        fun filter(depth: Float, timeNs: Long): Float {
            val d = depth.coerceIn(NEAREST_M, FARTHEST_M)
            // A hand seen again after a while starts fresh (it may be somewhere else now).
            if (lastNs != 0L && (timeNs - lastNs > GAP_NS || timeNs < lastNs)) f.reset()
            val dt = if (lastNs == 0L) 0f else ((timeNs - lastNs) / 1e9f).coerceIn(0.001f, 0.5f)
            lastNs = timeNs
            return kotlin.math.exp(f.filter(kotlin.math.ln(d), dt))
        }
        fun reset() { f.reset(); lastNs = 0L }
        companion object { const val GAP_NS = 400_000_000L }
    }

    /** Pinch with a gap between "closed" and "open" so it does not flicker. */
    class Pinch(private val closeM: Float = 0.028f, private val openM: Float = 0.045f) {
        var closed = false
            private set
        fun update(thumbIndexGapM: Float): Boolean {
            closed = if (closed) thumbIndexGapM < openM else thumbIndexGapM < closeM
            return closed
        }
        fun reset() { closed = false }
    }

    /**
     * How far each long finger reaches out (index, middle, ring, little): fingertip to wrist over the palm's
     * length, from MediaPipe's metric points ([world] = x, y, z triples), so it does not depend on how far the
     * hand is. About 1.5..2.2 when straight, 0.6..1.0 when curled into the palm. Writes four values into [out].
     */
    fun fingerReach(world: FloatArray, out: FloatArray) {
        val palm = dist(world, WRIST, MIDDLE_MCP)
        if (palm < 1e-4f) { out.fill(2f); return }
        val tips = intArrayOf(INDEX_TIP, MIDDLE_TIP, RING_TIP, PINKY_TIP)
        for (k in 0..3) out[k] = dist(world, tips[k], WRIST) / palm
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
                  out: IntArray, step: Int = 1) {
        val ow = w / step; val oh = h / step
        var o = 0
        for (r in 0 until oh) {
            val yr = r * step
            val yBase = yr * yRow
            val uvBase = (yr shr 1) * uvRow
            for (c in 0 until ow) {
                val xc = c * step
                val yy = (y[yBase + xc].toInt() and 0xFF)
                val ui = uvBase + (xc shr 1) * uvPixel
                val uu = (u[ui].toInt() and 0xFF) - 128
                val vv = (v[ui].toInt() and 0xFF) - 128
                var rr = yy + ((91881 * vv) shr 16)
                var gg = yy - ((22544 * uu + 46793 * vv) shr 16)
                var bb = yy + ((116129 * uu) shr 16)
                if (rr < 0) rr = 0 else if (rr > 255) rr = 255
                if (gg < 0) gg = 0 else if (gg > 255) gg = 255
                if (bb < 0) bb = 0 else if (bb > 255) bb = 255
                out[o++] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
            }
        }
    }
}
