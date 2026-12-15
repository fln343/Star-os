package com.staros.vr.ui

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import java.util.Random

/**
 * Star OS's own space art for the home's welcome card and the Star VR page: a few stars, the
 * edge of a blue planet rising with a soft glow, and (optionally) the four-point star.
 * Drawn on the "end" side (left in Arabic, right in English) so the text has room.
 */
@android.annotation.SuppressLint("ViewConstructor")
class SpaceArt(context: Context, private val planet: Boolean = true, private val bigStar: Boolean = false,
               private val seed: Long = 5L, private val starCount: Int = 40) : View(context) {
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFFCFE0FF.toInt() }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF8FB4FF.toInt() }
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEEF4FF.toInt() }
    private val starGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9DBBFF.toInt() }
    private val star = Path()
    private val dots = ArrayList<FloatArray>()
    private val glowBlur by lazy { BlurMaskFilter(dp(10).toFloat(), BlurMaskFilter.Blur.NORMAL) }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        artW = if (planet) w * 0.55f else w.toFloat()
        x0 = if (!planet || rtl) 0f else w - artW
        val r = Random(seed)
        dots.clear()
        for (i in 0 until starCount) dots.add(floatArrayOf(x0 + r.nextFloat() * artW, r.nextFloat() * h * 0.75f,
            if (r.nextBoolean()) dp(0.8f).toFloat() else dp(1.3f).toFloat(), if (r.nextBoolean()) 105f else 180f))
        radius = artW * 0.95f
        cx = x0 + artW * 0.48f
        cy = h + radius * 0.62f
        fill.shader = RadialGradient(cx, cy - radius * 0.6f, radius * 1.4f,
            intArrayOf(0xFF3D5FC4.toInt(), 0xFF0B1230.toInt()), null, Shader.TileMode.CLAMP)
        val s = minOf(w, h) * 0.16f
        star.reset()
        Glyph.star(star, w / 2f, h * 0.42f, s, s * 0.40f)
        starGlow.maskFilter = BlurMaskFilter(s * 0.6f, BlurMaskFilter.Blur.NORMAL)
    }
    private var artW = 0f
    private var x0 = 0f
    private var radius = 0f
    private var cx = 0f
    private var cy = 0f

    override fun onDraw(c: Canvas) {
        if (width <= 0 || height <= 0) return
        for (d in dots) { dot.alpha = d[3].toInt(); c.drawCircle(d[0], d[1], d[2], dot) }
        if (planet) {
            glow.strokeWidth = dp(14).toFloat()
            glow.alpha = 120
            glow.maskFilter = glowBlur
            c.drawCircle(cx, cy, radius, glow)
            c.drawCircle(cx, cy, radius, fill)
            rim.strokeWidth = dp(1.5f).toFloat()
            rim.alpha = 205
            c.drawCircle(cx, cy, radius, rim)
        }
        if (bigStar) {
            starGlow.alpha = 150
            c.drawPath(star, starGlow)
            c.drawPath(star, starPaint)
        }
    }
}
