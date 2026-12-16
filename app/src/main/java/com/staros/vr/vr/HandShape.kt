package com.staros.vr.vr

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Our own smooth hand, shaped like a real one: a rounded tube for each finger (thicker at the base), a soft rounded
 * palm, and the forearm going back from the wrist and fading out, built every frame from the 21 tracked points
 * (metres, MediaPipe order). Drawn see-through grey (the shadow look) or solid (the real-hand look).
 *
 * The topology never changes, so [INDICES] is made once and only the vertices are rewritten:
 * [STRIDE] floats each = position (3), normal (3), fade (1: 1 = solid, 0 = gone).
 * Nothing is allocated while building: it runs on the GL thread every frame for both hands.
 */
object HandShape {
    const val STRIDE = 7
    /** Around each tube. */
    private const val SIDES = 16
    /** Rings in a rounded end (a half ball). */
    private const val CAP = 3
    private const val FINGER_NODES = 4
    private const val FINGER_RINGS = CAP + FINGER_NODES + CAP
    /** Rings of the forearm, from inside the palm back to where it has faded out. */
    private const val WRIST_RINGS = 6
    /** The palm's outline from the hand's points, then smoothed to twice as many (no straight-edged slab). */
    private const val OUTLINE_BASE = 8
    private const val OUTLINE = OUTLINE_BASE * 2
    /** Rings across the palm's rounded rim (bottom face to top face). */
    private const val RIM = 7
    /** Rings inside each face of the palm, so it curves gently (the back of a hand, a palm), not a flat plate. */
    private const val INNER = 2
    private val INNER_SCALE = floatArrayOf(0.64f, 0.3f)

    private val FINGERS = arrayOf(intArrayOf(1, 2, 3, 4), intArrayOf(5, 6, 7, 8), intArrayOf(9, 10, 11, 12),
        intArrayOf(13, 14, 15, 16), intArrayOf(17, 18, 19, 20))
    /** Finger radius at each joint (metres) for a hand of [REF_SIZE]: thumb fullest, pinky thinnest. */
    private val RADII = arrayOf(
        // The thumb: full at its root (the ball of the thumb), as a real one.
        floatArrayOf(0.0190f, 0.0135f, 0.0110f, 0.0094f),
        floatArrayOf(0.0112f, 0.0100f, 0.0089f, 0.0080f),
        floatArrayOf(0.0115f, 0.0102f, 0.0091f, 0.0081f),
        floatArrayOf(0.0107f, 0.0095f, 0.0085f, 0.0077f),
        floatArrayOf(0.0096f, 0.0085f, 0.0076f, 0.0069f),
    )
    /** Wrist to middle knuckle of an average adult hand. */
    private const val REF_SIZE = 0.095f
    private const val PALM_HALF = 0.0145f
    /** How far up the first finger bone the palm reaches (its share), as the skin does between the fingers. */
    private const val KNUCKLE_UP = 0.22f
    /** The middle of the palm stands this much fuller than its edge. */
    private const val PALM_DOME = 1.3f
    /**
     * The palm's thickness round its outline (times [PALM_HALF]): fullest at the wrist and the ball of the thumb,
     * thinner at the thumb web and toward the little finger.
     */
    private val PALM_THICK = floatArrayOf(1.15f, 1.2f, 1.1f, 0.72f, 0.85f, 0.85f, 0.82f, 0.78f)
    /** The forearm at each ring: how far back from the wrist (along), half its width and thickness, and how solid. */
    private val ARM_ALONG = floatArrayOf(-0.25f, 0.0f, 0.035f, 0.07f, 0.11f, 0.15f)
    private val ARM_HALF_WIDTH = floatArrayOf(0.028f, 0.025f, 0.025f, 0.027f, 0.029f, 0.030f)
    private val ARM_HALF_THICK = floatArrayOf(0.018f, 0.016f, 0.017f, 0.019f, 0.021f, 0.022f)
    private val ARM_FADE = floatArrayOf(1f, 1f, 1f, 0.8f, 0.35f, 0f)

    private const val FINGER_VERTS = FINGER_RINGS * SIDES
    private const val WRIST_BASE = 5 * FINGER_VERTS
    private const val PALM_BASE = WRIST_BASE + WRIST_RINGS * SIDES
    const val VERTS = PALM_BASE + OUTLINE * RIM + 2 * INNER * OUTLINE + 2

    private val COS = FloatArray(SIDES) { cos(2 * PI * it / SIDES).toFloat() }
    private val SIN = FloatArray(SIDES) { sin(2 * PI * it / SIDES).toFloat() }

    /** Triangles (counter-clockwise seen from outside), the same every frame. */
    val INDICES: ShortArray = buildIndices()

    private fun buildIndices(): ShortArray {
        val list = ArrayList<Int>()
        fun band(a: Int, b: Int, step: Int) {
            val c = b + step
            val d = a + step
            list += a; list += b; list += c
            list += a; list += c; list += d
        }
        fun tube(base: Int, rings: Int) {
            for (r in 0 until rings - 1) for (j in 0 until SIDES) {
                band(base + r * SIDES + j, base + r * SIDES + (j + 1) % SIDES, SIDES)
            }
        }
        for (f in 0 until 5) tube(f * FINGER_VERTS, FINGER_RINGS)
        tube(WRIST_BASE, WRIST_RINGS)
        // Palm rim: rings run from the bottom face (-normal) to the top face (+normal); the outline goes around.
        for (k in 0 until RIM - 1) for (i in 0 until OUTLINE) {
            band(PALM_BASE + k * OUTLINE + i, PALM_BASE + k * OUTLINE + (i + 1) % OUTLINE, OUTLINE)
        }
        // Each face: from the rim's edge in through the inner rings to the middle.
        val innerBase = PALM_BASE + OUTLINE * RIM
        val top = innerBase + 2 * INNER * OUTLINE
        val bottom = top + 1
        for (side in 0..1) {
            var outer = if (side == 0) PALM_BASE + (RIM - 1) * OUTLINE else PALM_BASE
            for (j in 0 until INNER) {
                val inner = innerBase + (side * INNER + j) * OUTLINE
                for (i in 0 until OUTLINE) {
                    val i1 = (i + 1) % OUTLINE
                    if (side == 0) {
                        list += inner + i; list += outer + i; list += outer + i1
                        list += inner + i; list += outer + i1; list += inner + i1
                    } else {
                        list += inner + i; list += outer + i1; list += outer + i
                        list += inner + i; list += inner + i1; list += outer + i1
                    }
                }
                outer = inner
            }
            val mid = if (side == 0) top else bottom
            for (i in 0 until OUTLINE) {
                val i1 = (i + 1) % OUTLINE
                if (side == 0) { list += mid; list += outer + i; list += outer + i1 }
                else { list += mid; list += outer + i1; list += outer + i }
            }
        }
        return ShortArray(list.size) { list[it].toShort() }
    }

    // Scratch (GL thread only).
    private val pt = FloatArray(21 * 3)
    private val node = FloatArray(FINGER_NODES * 3)
    private val tan = FloatArray(FINGER_NODES * 3)
    private val rad = FloatArray(FINGER_NODES)
    private val base = FloatArray(OUTLINE_BASE * 3)
    private val outline = FloatArray(OUTLINE * 3)
    private val outward = FloatArray(OUTLINE * 3)
    private val nrm = FloatArray(3)
    private val side = FloatArray(3)
    private val u = FloatArray(3)
    private val w = FloatArray(3)
    private val t3 = FloatArray(3)

    /** Writes [VERTS] vertices for the hand [p] into [out]. */
    fun build(p: Array<Vec3>, out: FloatArray) {
        for (i in 0 until 21) { pt[i * 3] = p[i].x; pt[i * 3 + 1] = p[i].y; pt[i * 3 + 2] = p[i].z }
        val size = (dist(0, 9) / REF_SIZE).let { if (it.isNaN()) 1f else it.coerceIn(0.7f, 1.4f) }

        // Palm plane: its normal, and the across-the-knuckles direction (toward the index) lying in it.
        palmNormal()
        for (a in 0..2) side[a] = pt[5 * 3 + a] - pt[17 * 3 + a]
        removeAlong(side, nrm)
        if (!normalize(side, 0)) anyPerpendicular(nrm, side)
        val width = dist(5, 17).let { if (it < 0.02f) 0.075f * size else it }

        // Palm outline, going around: wrist (pinky side, thumb side), thumb base, the thumb web, the four knuckles.
        for (a in 0..2) {
            base[a] = pt[a] - side[a] * (0.40f * width)
            base[3 + a] = pt[a] + side[a] * (0.30f * width)
            base[6 + a] = pt[3 + a]
            val mid = (pt[2 * 3 + a] + pt[5 * 3 + a]) * 0.5f
            base[9 + a] = mid + (pt[3 + a] - mid) * 0.3f
        }
        // The knuckles, a little up the fingers: the palm's skin runs over the finger roots (no bumps where they join).
        for ((k, j) in intArrayOf(5, 9, 13, 17).withIndex()) for (a in 0..2)
            base[(4 + k) * 3 + a] = pt[j * 3 + a] + (pt[(j + 1) * 3 + a] - pt[j * 3 + a]) * KNUCKLE_UP
        // A point between each two, on a smooth curve through them (Catmull-Rom): a rounded palm, not a slab.
        for (i in 0 until OUTLINE_BASE) {
            val i0 = (i + OUTLINE_BASE - 1) % OUTLINE_BASE; val i2 = (i + 1) % OUTLINE_BASE; val i3 = (i + 2) % OUTLINE_BASE
            for (a in 0..2) {
                outline[(2 * i) * 3 + a] = base[i * 3 + a]
                outline[(2 * i + 1) * 3 + a] = (-base[i0 * 3 + a] + 9f * base[i * 3 + a] + 9f * base[i2 * 3 + a] - base[i3 * 3 + a]) / 16f
            }
        }
        // Flatten it onto one plane through its middle so the palm is a clean slab.
        var cx = 0f; var cy = 0f; var cz = 0f
        for (i in 0 until OUTLINE) { cx += outline[i * 3]; cy += outline[i * 3 + 1]; cz += outline[i * 3 + 2] }
        cx /= OUTLINE; cy /= OUTLINE; cz /= OUTLINE
        for (i in 0 until OUTLINE) {
            val d = (outline[i * 3] - cx) * nrm[0] + (outline[i * 3 + 1] - cy) * nrm[1] + (outline[i * 3 + 2] - cz) * nrm[2]
            for (a in 0..2) outline[i * 3 + a] -= nrm[a] * d
        }
        // Wind the outline counter-clockwise about the normal (flip the normal if it runs the other way:
        // a left hand, or a hand seen from its back).
        var turn = 0f
        for (i in 0 until OUTLINE) {
            val j = (i + 1) % OUTLINE
            val ax = outline[i * 3] - cx; val ay = outline[i * 3 + 1] - cy; val az = outline[i * 3 + 2] - cz
            val bx = outline[j * 3] - cx; val by = outline[j * 3 + 1] - cy; val bz = outline[j * 3 + 2] - cz
            turn += (ay * bz - az * by) * nrm[0] + (az * bx - ax * bz) * nrm[1] + (ax * by - ay * bx) * nrm[2]
        }
        if (turn < 0f) for (a in 0..2) nrm[a] = -nrm[a]

        for (f in 0 until 5) finger(f, size, out)
        wrist(size, out)
        palm(size, cx, cy, cz, out)
    }

    /** (index knuckle - wrist) × (pinky knuckle - wrist), or straight ahead if the points give no plane. */
    private fun palmNormal() {
        val ax = pt[15] - pt[0]; val ay = pt[16] - pt[1]; val az = pt[17] - pt[2]
        val bx = pt[51] - pt[0]; val by = pt[52] - pt[1]; val bz = pt[53] - pt[2]
        nrm[0] = ay * bz - az * by; nrm[1] = az * bx - ax * bz; nrm[2] = ax * by - ay * bx
        if (!normalize(nrm, 0)) { nrm[0] = 0f; nrm[1] = 0f; nrm[2] = 1f }
    }

    private fun finger(f: Int, size: Float, out: FloatArray) {
        val ids = FINGERS[f]
        for (k in 0 until FINGER_NODES) {
            for (a in 0..2) node[k * 3 + a] = pt[ids[k] * 3 + a]
            rad[k] = RADII[f][k] * size
        }
        tangents()
        // The rounded tip ends right at the tracked fingertip.
        val last = (FINGER_NODES - 1) * 3
        val back = minOf(rad[FINGER_NODES - 1], dist3(node, last, last - 3) * 0.5f)
        for (a in 0..2) node[last + a] -= tan[last + a] * back

        // First ring frame: the palm normal, kept square to the finger, then carried along it without twisting.
        for (a in 0..2) { u[a] = nrm[a]; t3[a] = tan[a] }
        square()
        var v = f * FINGER_VERTS
        // Base half ball (inside the palm), from its pole to the full ring.
        for (c in 0 until CAP) {
            val phi = (PI / 2 * (CAP - c) / CAP).toFloat()
            v = ring(out, v, 0, -sin(phi), cos(phi))
        }
        for (k in 0 until FINGER_NODES) {
            if (k > 0) {
                for (a in 0..2) t3[a] = tan[k * 3 + a]
                square()
            }
            v = ring(out, v, k, 0f, 1f)
        }
        for (c in 1..CAP) {
            val phi = (PI / 2 * c / CAP).toFloat()
            v = ring(out, v, FINGER_NODES - 1, sin(phi), cos(phi))
        }
    }

    /** Keeps [u] square to [t3] (the frame carried along a tube). */
    private fun square() {
        removeAlong(u, t3)
        if (!normalize(u, 0)) anyPerpendicular(t3, u)
    }

    /**
     * One ring of a finger round node [k]: moved [along] radii along the finger, [across] radii wide; its normals
     * lean along the finger by the same amount (a ball's surface). Uses the frame in [u] and [t3].
     */
    private fun ring(out: FloatArray, start: Int, k: Int, along: Float, across: Float): Int {
        cross(t3, u, w)
        val r = rad[k]
        var v = start
        for (j in 0 until SIDES) {
            val c = COS[j]; val s = SIN[j]
            val o = v * STRIDE
            for (a in 0..2) {
                val radial = u[a] * c + w[a] * s
                out[o + a] = node[k * 3 + a] + t3[a] * (r * along) + radial * (r * across)
                out[o + 3 + a] = radial * across + t3[a] * along
            }
            normalizeOr(out, o + 3)
            out[o + 6] = 1f
            v++
        }
        return v
    }

    /** The forearm going back from the palm, flatter than tall and a little wider further back, fading to nothing. */
    private fun wrist(size: Float, out: FloatArray) {
        for (a in 0..2) t3[a] = pt[a] - pt[9 * 3 + a]
        if (!normalize(t3, 0)) {
            for (a in 0..2) t3[a] = -side[a]
            removeAlong(t3, nrm)
            if (!normalize(t3, 0)) anyPerpendicular(nrm, t3)
        }
        for (a in 0..2) u[a] = side[a]
        square()
        cross(t3, u, w)
        val palm = dist(0, 9)
        var v = WRIST_BASE
        for (r in 0 until WRIST_RINGS) {
            val along = if (r == 0) ARM_ALONG[0] * palm else ARM_ALONG[r] * size
            val rw = ARM_HALF_WIDTH[r] * size
            val rt = ARM_HALF_THICK[r] * size
            for (j in 0 until SIDES) {
                val c = COS[j]; val s = SIN[j]
                val o = v * STRIDE
                for (a in 0..2) {
                    out[o + a] = pt[a] + t3[a] * along + u[a] * (rw * c) + w[a] * (rt * s)
                    out[o + 3 + a] = u[a] * (c / rw) + w[a] * (s / rt)
                }
                normalizeOr(out, o + 3)
                out[o + 6] = ARM_FADE[r]
                v++
            }
        }
    }

    /** The palm: rounded all round its rim, its faces filled from the middle. */
    private fun palm(size: Float, cx: Float, cy: Float, cz: Float, out: FloatArray) {
        val h = PALM_HALF * size
        // Outward direction at each outline point, in the palm plane: the average of its two edges' outsides.
        for (i in 0 until OUTLINE) {
            val prev = (i + OUTLINE - 1) % OUTLINE
            val next = (i + 1) % OUTLINE
            var ox = 0f; var oy = 0f; var oz = 0f
            for (e in 0..1) {
                val a0 = if (e == 0) prev else i
                val b0 = if (e == 0) i else next
                val ex = outline[b0 * 3] - outline[a0 * 3]
                val ey = outline[b0 * 3 + 1] - outline[a0 * 3 + 1]
                val ez = outline[b0 * 3 + 2] - outline[a0 * 3 + 2]
                // edge × normal points out of a counter-clockwise outline.
                val nx = ey * nrm[2] - ez * nrm[1]
                val ny = ez * nrm[0] - ex * nrm[2]
                val nz = ex * nrm[1] - ey * nrm[0]
                val l = sqrt(nx * nx + ny * ny + nz * nz)
                if (l > 1e-9f) { ox += nx / l; oy += ny / l; oz += nz / l }
            }
            outward[i * 3] = ox; outward[i * 3 + 1] = oy; outward[i * 3 + 2] = oz
            if (!normalize(outward, i * 3)) {
                outward[i * 3] = outline[i * 3] - cx; outward[i * 3 + 1] = outline[i * 3 + 1] - cy; outward[i * 3 + 2] = outline[i * 3 + 2] - cz
                if (!normalize(outward, i * 3)) for (a in 0..2) outward[i * 3 + a] = side[a]
            }
        }
        var v = PALM_BASE
        for (k in 0 until RIM) {
            val phi = (-PI / 2 + PI * k / (RIM - 1)).toFloat()
            val c = cos(phi); val s = sin(phi)
            for (i in 0 until OUTLINE) {
                val o = v * STRIDE
                // Thickness here: the base points' own, halfway between them for the points in between.
                val t = if (i % 2 == 0) PALM_THICK[i / 2] else (PALM_THICK[i / 2] + PALM_THICK[(i / 2 + 1) % OUTLINE_BASE]) * 0.5f
                val hh = h * t
                for (a in 0..2) {
                    out[o + a] = outline[i * 3 + a] + outward[i * 3 + a] * (hh * c) + nrm[a] * (hh * s)
                    out[o + 3 + a] = outward[i * 3 + a] * c + nrm[a] * s
                }
                normalizeOr(out, o + 3)
                out[o + 6] = 1f
                v++
            }
        }
        // Inside each face: rings toward the middle, a little domed, their normals leaning out with the curve.
        for (side in 0..1) {
            val sg = if (side == 0) 1f else -1f
            for (j in 0 until INNER) {
                val sc = INNER_SCALE[j]
                for (i in 0 until OUTLINE) {
                    val o = v * STRIDE
                    val t = if (i % 2 == 0) PALM_THICK[i / 2] else (PALM_THICK[i / 2] + PALM_THICK[(i / 2 + 1) % OUTLINE_BASE]) * 0.5f
                    val thick = h * (PALM_DOME + (t - PALM_DOME) * sc * sc)
                    for (a in 0..2) {
                        val m = when (a) { 0 -> cx; 1 -> cy; else -> cz }
                        out[o + a] = m + (outline[i * 3 + a] - m) * sc + nrm[a] * (thick * sg)
                        out[o + 3 + a] = nrm[a] * sg + outward[i * 3 + a] * (0.5f * sc)
                    }
                    normalizeOr(out, o + 3)
                    out[o + 6] = 1f
                    v++
                }
            }
        }
        for (sign in 0..1) {
            val sg = if (sign == 0) 1f else -1f
            val o = v * STRIDE
            // A little domed in the middle, like the back of a hand and a palm.
            val dome = h * PALM_DOME * sg
            out[o] = cx + nrm[0] * dome; out[o + 1] = cy + nrm[1] * dome; out[o + 2] = cz + nrm[2] * dome
            out[o + 3] = nrm[0] * sg; out[o + 4] = nrm[1] * sg; out[o + 5] = nrm[2] * sg
            out[o + 6] = 1f
            v++
        }
    }

    /** Direction along the finger at each node (averaged at the middle joints, the bone itself at the ends). */
    private fun tangents() {
        val n = FINGER_NODES
        for (k in 0 until n) {
            val a = if (k == 0) 0 else k - 1
            val b = if (k == n - 1) n - 1 else k + 1
            for (i in 0..2) tan[k * 3 + i] = node[b * 3 + i] - node[a * 3 + i]
            if (normalize(tan, k * 3)) continue
            if (k > 0) for (i in 0..2) tan[k * 3 + i] = tan[(k - 1) * 3 + i]
            else {
                // Joints on top of each other (or a finger bent back on itself): point away from the wrist, or up.
                for (i in 0..2) tan[i] = node[i] - pt[i]
                if (!normalize(tan, 0)) { tan[0] = 0f; tan[1] = 1f; tan[2] = 0f }
            }
        }
    }

    private fun dist(i: Int, j: Int): Float = dist3(pt, i * 3, j * 3)

    private fun dist3(a: FloatArray, i: Int, j: Int): Float {
        val x = a[i] - a[j]; val y = a[i + 1] - a[j + 1]; val z = a[i + 2] - a[j + 2]
        return sqrt(x * x + y * y + z * z)
    }

    private fun cross(a: FloatArray, b: FloatArray, r: FloatArray) {
        r[0] = a[1] * b[2] - a[2] * b[1]; r[1] = a[2] * b[0] - a[0] * b[2]; r[2] = a[0] * b[1] - a[1] * b[0]
    }

    private fun removeAlong(v: FloatArray, d: FloatArray) {
        val k = v[0] * d[0] + v[1] * d[1] + v[2] * d[2]
        for (a in 0..2) v[a] -= d[a] * k
    }

    private fun anyPerpendicular(d: FloatArray, r: FloatArray) {
        if (abs(d[0]) < 0.9f) { r[0] = 1f; r[1] = 0f; r[2] = 0f } else { r[0] = 0f; r[1] = 1f; r[2] = 0f }
        removeAlong(r, d)
        if (!normalize(r, 0)) { r[0] = 0f; r[1] = 0f; r[2] = 1f }
    }

    private fun normalize(v: FloatArray, o: Int): Boolean {
        val l = sqrt(v[o] * v[o] + v[o + 1] * v[o + 1] + v[o + 2] * v[o + 2])
        if (l < 1e-7f || l.isNaN()) return false
        v[o] /= l; v[o + 1] /= l; v[o + 2] /= l
        return true
    }

    private fun normalizeOr(v: FloatArray, o: Int) {
        if (!normalize(v, o)) { v[o] = 0f; v[o + 1] = 0f; v[o + 2] = 1f }
    }
}
