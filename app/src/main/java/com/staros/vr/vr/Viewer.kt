package com.staros.vr.vr

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan

/** Optics of the headset holder. All lengths in millimetres. */
data class ViewerProfile(
    val id: String,
    val lensSeparationMm: Float,
    val screenToLensMm: Float,
    /** Lens centre height relative to the screen centre, + is up. */
    val verticalOffsetMm: Float,
    val k1: Float,
    val k2: Float,
    /** Largest half-angle the lens shows, degrees. */
    val maxFovDeg: Float,
) {
    companion object {
        val VR_BOX = ViewerProfile("vrbox", 62f, 40f, 0f, 0.26f, 0.12f, 50f)
        val CARDBOARD_V2 = ViewerProfile("cardboard2", 64f, 39.3f, -3f, 0.34f, 0.55f, 56f)
        val PRESETS = listOf(VR_BOX, CARDBOARD_V2)

        fun preset(id: String) = PRESETS.firstOrNull { it.id == id }
    }
}

/** Physical screen of the phone in landscape. */
data class ScreenGeometry(val widthPx: Int, val heightPx: Int, val widthMm: Float, val heightMm: Float)

/** Tangent extents of one eye's view (all positive). */
data class EyeFov(val left: Float, val right: Float, val down: Float, val up: Float)

/**
 * Lens maths. A point on the screen at tangent-angle s (relative to the lens centre) is seen by the
 * eye at tangent-angle e = s * (1 + k1 r^2 + k2 r^4), r = |s|: the lens magnifies more at the edge,
 * so we draw the eye image barrel-shaped on the screen to cancel it.
 */
object Optics {
    fun distortFactor(p: ViewerProfile, r2: Float) = 1f + p.k1 * r2 + p.k2 * r2 * r2

    /** Lens centre on the screen in mm (x from the left edge, y from the bottom edge). */
    fun lensCentreMm(p: ViewerProfile, s: ScreenGeometry, eye: Int): Pair<Float, Float> {
        val half = p.lensSeparationMm / 2f
        val x = if (eye == 0) s.widthMm / 2f - half else s.widthMm / 2f + half
        val y = s.heightMm / 2f + p.verticalOffsetMm
        return x to y
    }

    /** Screen tangent -> eye tangent. */
    fun screenToEye(p: ViewerProfile, sx: Float, sy: Float): Pair<Float, Float> {
        val f = distortFactor(p, sx * sx + sy * sy)
        return sx * f to sy * f
    }

    fun eyeFov(p: ViewerProfile, s: ScreenGeometry, eye: Int): EyeFov {
        val (cx, cy) = lensCentreMm(p, s, eye)
        val d = p.screenToLensMm
        val x0 = if (eye == 0) 0f else s.widthMm / 2f
        val x1 = if (eye == 0) s.widthMm / 2f else s.widthMm
        val maxT = tan(p.maxFovDeg * VrMath.DEG)
        fun eyeT(sx: Float, sy: Float): Float {
            val (ex, ey) = screenToEye(p, sx, sy)
            return max(kotlin.math.abs(ex), kotlin.math.abs(ey))
        }
        val left = min(maxT, eyeT((x0 - cx) / d, 0f))
        val right = min(maxT, eyeT((x1 - cx) / d, 0f))
        val down = min(maxT, eyeT(0f, (0f - cy) / d))
        val up = min(maxT, eyeT(0f, (s.heightMm - cy) / d))
        return EyeFov(max(left, 0.05f), max(right, 0.05f), max(down, 0.05f), max(up, 0.05f))
    }

    /**
     * Distortion mesh for one eye: [n]x[n] vertices covering that eye's half of the screen.
     * Each vertex is (ndcX, ndcY, u, v); u,v outside 0..1 means "outside the lens" (drawn black).
     */
    fun mesh(p: ViewerProfile, s: ScreenGeometry, eye: Int, fov: EyeFov, n: Int = 40): FloatArray {
        val (cx, cy) = lensCentreMm(p, s, eye)
        val d = p.screenToLensMm
        val out = FloatArray(n * n * 4)
        var k = 0
        for (j in 0 until n) for (i in 0 until n) {
            val fu = i / (n - 1f)
            val fv = j / (n - 1f)
            val xMm = (if (eye == 0) 0f else s.widthMm / 2f) + fu * s.widthMm / 2f
            val yMm = fv * s.heightMm
            val (ex, ey) = screenToEye(p, (xMm - cx) / d, (yMm - cy) / d)
            out[k++] = xMm / s.widthMm * 2f - 1f
            out[k++] = yMm / s.heightMm * 2f - 1f
            out[k++] = (ex + fov.left) / (fov.left + fov.right)
            out[k++] = (ey + fov.down) / (fov.down + fov.up)
        }
        return out
    }

    fun meshIndices(n: Int = 40): ShortArray {
        val idx = ShortArray((n - 1) * (n - 1) * 6)
        var k = 0
        for (j in 0 until n - 1) for (i in 0 until n - 1) {
            val a = (j * n + i).toShort()
            val b = (j * n + i + 1).toShort()
            val c = ((j + 1) * n + i).toShort()
            val e = ((j + 1) * n + i + 1).toShort()
            idx[k++] = a; idx[k++] = b; idx[k++] = c
            idx[k++] = b; idx[k++] = e; idx[k++] = c
        }
        return idx
    }

    /** Eye render-target size in pixels for a render scale. */
    fun eyeTextureSize(s: ScreenGeometry, scale: Float): Pair<Int, Int> {
        val w = (s.widthPx / 2f * scale).toInt().coerceIn(256, 2048)
        val h = (s.heightPx * scale).toInt().coerceIn(256, 2048)
        return w to h
    }

    fun diagonalInches(s: ScreenGeometry) = sqrt(s.widthMm * s.widthMm + s.heightMm * s.heightMm) / 25.4f
}
