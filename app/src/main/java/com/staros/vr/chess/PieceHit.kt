package com.staros.vr.chess

import com.staros.vr.vr.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Where a ray meets a piece standing on the board (board units: one square = 1). The piece is a stack of
 * short cylinders, each as wide as the drawn piece is at that height, so a look that passes over a
 * king's shoulder reaches the pawn behind it, as the eye sees it.
 */
object PieceHit {
    const val BANDS = 8
    /** A little extra all round, so a shaky look still lands. */
    private const val MARGIN = 0.03f
    private const val THINNEST = 0.08f

    private val cache = arrayOfNulls<FloatArray>(8)

    /** Each band's radius, bottom to top. */
    fun radii(type: Int): FloatArray = synchronized(cache) {
        cache[type] ?: measure(type).also { cache[type] = it }
    }

    /** How far along the ray it enters the piece of [type] standing at (cx, cz), or null. */
    fun enter(o: Vec3, d: Vec3, cx: Float, cz: Float, type: Int): Float? {
        val h = ChessMeshes.height(type)
        val r = radii(type)
        var best: Float? = null
        for (b in 0 until BANDS) {
            val t = cylinder(o, d, cx, cz, r[b], b * h / BANDS, (b + 1) * h / BANDS) ?: continue
            if (best == null || t < best) best = t
        }
        return best
    }

    /** The widest the mesh gets in each band: every triangle edge, sampled along its length. */
    private fun measure(type: Int): FloatArray {
        val v = ChessMeshes.piece(type)
        val h = ChessMeshes.height(type)
        val s = ChessMeshes.STRIDE
        val r = FloatArray(BANDS)
        fun put(x: Float, y: Float, z: Float) {
            val b = (y / h * BANDS).toInt().coerceIn(0, BANDS - 1)
            r[b] = max(r[b], sqrt(x * x + z * z))
        }
        var i = 0
        while (i + 3 * s <= v.size) {
            for (e in 0 until 3) {
                val a = i + e * s; val b = i + ((e + 1) % 3) * s
                for (k in 0..STEPS) {
                    val t = k / STEPS.toFloat()
                    put(v[a] + (v[b] - v[a]) * t, v[a + 1] + (v[b + 1] - v[a + 1]) * t, v[a + 2] + (v[b + 2] - v[a + 2]) * t)
                }
            }
            i += 3 * s
        }
        for (b in 0 until BANDS) r[b] = max(r[b], THINNEST) + MARGIN
        return r
    }

    private const val STEPS = 12

    /** Where the ray enters an upright cylinder between heights y0 and y1: its side or either end. */
    private fun cylinder(o: Vec3, d: Vec3, cx: Float, cz: Float, r: Float, y0: Float, y1: Float): Float? {
        val ox = o.x - cx; val oz = o.z - cz
        var best = Float.MAX_VALUE
        val a = d.x * d.x + d.z * d.z
        if (a > 1e-9f) {
            val b = 2 * (ox * d.x + oz * d.z)
            val c = ox * ox + oz * oz - r * r
            val disc = b * b - 4 * a * c
            if (disc >= 0) {
                val t = (-b - sqrt(disc)) / (2 * a)
                if (t > 0f) { val y = o.y + d.y * t; if (y in y0..y1) best = t }
            }
        }
        if (abs(d.y) > 1e-6f) {
            for (yc in floatArrayOf(y0, y1)) {
                val t = (yc - o.y) / d.y
                if (t <= 0f || t >= best) continue
                val x = ox + d.x * t; val z = oz + d.z * t
                if (x * x + z * z <= r * r) best = t
            }
        }
        return if (best < Float.MAX_VALUE) best else null
    }
}
