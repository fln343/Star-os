package com.staros.vr.chess

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.floor
import kotlin.math.sin

/** The two looks of the set. Colours are linear-ish RGB 0..1 for the shader. */
enum class ChessTheme(
    val whiteBase: FloatArray, val whiteGrain: FloatArray,
    val blackBase: FloatArray, val blackGrain: FloatArray,
    val pattern: Int, val spec: Float, val shine: Float,
) {
    WOOD(floatArrayOf(0.93f, 0.83f, 0.64f), floatArrayOf(0.78f, 0.62f, 0.42f),
        floatArrayOf(0.13f, 0.09f, 0.07f), floatArrayOf(0.24f, 0.16f, 0.11f), 1, 0.40f, 50f),
    MARBLE(floatArrayOf(0.94f, 0.93f, 0.90f), floatArrayOf(0.60f, 0.61f, 0.64f),
        floatArrayOf(0.10f, 0.11f, 0.12f), floatArrayOf(0.45f, 0.47f, 0.50f), 2, 0.75f, 90f);

    /** Frame and table colours (wood for both looks; the marble board has a dark stone frame). */
    val frame get() = if (this == WOOD) floatArrayOf(0.30f, 0.18f, 0.10f) else floatArrayOf(0.09f, 0.10f, 0.11f)
}

/**
 * The board's top as a picture we make on the phone: the 64 squares with wood grain or marble
 * veins, the frame, an inlay line and the a–h / 1–8 letters, readable from the player's side.
 * Row 0 of the result is the near edge (it is uploaded as the texture's first row).
 */
object ChessArt {
    fun boardTop(theme: ChessTheme, whiteNear: Boolean, size: Int = 1024): Bitmap {
        val px = IntArray(size * size)
        val half = BoardLayout.HALF
        val per = size / (2 * half) // pixels per square
        for (y in 0 until size) {
            // Drawn as the player sees it: y = 0 is the far edge.
            val bz = half - (y + 0.5f) / per          // board units, far = +
            for (x in 0 until size) {
                val bx = (x + 0.5f) / per - half
                px[y * size + x] = colourAt(theme, bx, bz)
            }
        }
        val bmp = Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888).copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(bmp)
        // The inlay line between frame and squares.
        val inlay = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = per * 0.05f
            color = if (theme == ChessTheme.WOOD) Color.rgb(214, 178, 112) else Color.rgb(176, 160, 120)
        }
        val e = size / 2f; val r = 4.12f * per
        c.drawRect(e - r, e - r, e + r, e + r, inlay)
        // Letters on the frame, upright for the player.
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (theme == ChessTheme.WOOD) Color.rgb(226, 196, 140) else Color.rgb(200, 200, 196)
            textSize = per * 0.34f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
        val files = "abcdefgh"
        for (i in 0 until 8) {
            val f = if (whiteNear) files[i] else files[7 - i]
            val rank = if (whiteNear) (8 - i) else (i + 1)
            val cx = e + (i - 3.5f) * per
            c.drawText(f.toString(), cx, e + 4.36f * per + text.textSize * 0.36f, text)
            c.drawText(f.toString(), cx, e - 4.36f * per + text.textSize * 0.36f, text)
            val cy = e + (i - 3.5f) * per + text.textSize * 0.36f
            c.drawText(rank.toString(), e - 4.36f * per, cy, text)
            c.drawText(rank.toString(), e + 4.36f * per, cy, text)
        }
        // Flip so that row 0 is the near edge.
        val m = Matrix().apply { preScale(1f, -1f) }
        val out = Bitmap.createBitmap(bmp, 0, 0, size, size, m, false)
        bmp.recycle()
        return out
    }

    private fun colourAt(theme: ChessTheme, bx: Float, bz: Float): Int {
        val inside = bx >= -4f && bx < 4f && bz >= -4f && bz < 4f
        if (!inside) {
            val fr = theme.frame
            val along = if (kotlin.math.abs(bx) > kotlin.math.abs(bz)) bz else bx
            val across = if (kotlin.math.abs(bx) > kotlin.math.abs(bz)) bx else bz
            val g = grain(along * 0.35f, across * 3.2f, 11f)
            return if (theme == ChessTheme.WOOD) rgb(fr, 0.85f + 0.3f * g) else rgb(fr, 0.9f + 0.25f * marble(bx, bz, 5f))
        }
        val file = floor(bx + 4f).toInt(); val rankFromFar = floor(4f - bz).toInt()
        // a1 (near-left for white) is dark: near-left cell has file 0 and is 7 rows from the far edge.
        val dark = (file + (7 - rankFromFar)) % 2 == 0
        val seed = (file * 8 + rankFromFar) * 1.37f
        return if (theme == ChessTheme.WOOD) {
            // Grain runs along the files on light squares and across them on dark ones, like inlaid boards.
            val g = if (dark) grain(bx * 3.5f, bz * 0.4f, seed) else grain(bz * 3.5f, bx * 0.4f, seed)
            if (dark) rgb(floatArrayOf(0.42f, 0.26f, 0.15f), 0.86f + 0.28f * g)
            else rgb(floatArrayOf(0.86f, 0.71f, 0.50f), 0.88f + 0.2f * g)
        } else {
            val v = marble(bx + seed, bz - seed, seed)
            if (dark) rgb(floatArrayOf(0.16f + 0.28f * v, 0.22f + 0.26f * v, 0.20f + 0.25f * v), 1f)
            else rgb(floatArrayOf(0.90f - 0.30f * v, 0.90f - 0.29f * v, 0.88f - 0.26f * v), 1f)
        }
    }

    /** Wood: long rings with a wobble; 0..1. */
    private fun grain(a: Float, b: Float, seed: Float): Float {
        val w = noise(a * 0.8f + seed, b * 0.8f) * 2.5f + noise(a * 3f, b * 3f + seed) * 0.4f
        val ring = sin((b + w) * 6.0f).toFloat()
        return 0.5f + 0.5f * ring * (0.7f + 0.3f * noise(a * 6f, b * 0.5f + seed))
    }

    /** Marble: thin veins; 0 (plain) .. 1 (vein). */
    private fun marble(a: Float, b: Float, seed: Float): Float {
        val n = noise(a * 0.9f + seed, b * 0.9f) * 0.6f + noise(a * 2.3f, b * 2.3f + seed) * 0.3f + noise(a * 6f, b * 6f) * 0.1f
        val s = kotlin.math.abs(sin((a * 0.8f + b * 0.5f + n * 5f).toDouble())).toFloat()
        return (1f - (s / 0.12f).coerceIn(0f, 1f)) * 0.85f + n * 0.15f
    }

    private fun rgb(c: FloatArray, k: Float): Int = Color.rgb(
        (c[0] * k * 255).toInt().coerceIn(0, 255), (c[1] * k * 255).toInt().coerceIn(0, 255), (c[2] * k * 255).toInt().coerceIn(0, 255))

    // Value noise (our own small hash).
    private fun hash(x: Int, y: Int): Float {
        var h = x * 374761393 + y * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
    }

    private fun noise(x: Float, y: Float): Float {
        val xi = floor(x).toInt(); val yi = floor(y).toInt()
        val xf = x - xi; val yf = y - yi
        val u = xf * xf * (3 - 2 * xf); val v = yf * yf * (3 - 2 * yf)
        val a = hash(xi, yi); val b = hash(xi + 1, yi); val c = hash(xi, yi + 1); val d = hash(xi + 1, yi + 1)
        return (a + (b - a) * u) + ((c + (d - c) * u) - (a + (b - a) * u)) * v
    }
}
