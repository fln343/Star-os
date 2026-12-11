package com.staros.vr.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.animation.LinearInterpolator
import com.staros.vr.vr.VrMath

/**
 * The start-up animation: a plain white star on black grows in softly, then "Star OS" is
 * revealed under it letter by letter, then everything fades. No detail, Apple/Oculus style.
 */
class BootView(context: Context, private val solidBackground: Boolean, private val onDone: () -> Unit) : View(context) {
    private var t = 0f
    private val total = 3.1f
    private val star = Path()
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
        letterSpacing = 0.32f
    }
    private val animator = ValueAnimator.ofFloat(0f, total).apply {
        duration = (total * 1000).toLong()
        interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) { onDone() }
        })
    }
    private var started = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!started) { started = true; animator.start() }
    }

    override fun onDetachedFromWindow() { animator.cancel(); super.onDetachedFromWindow() }

    /** One frame at [seconds] into the animation, drawn off screen (debug previews of the animation). */
    fun drawFrame(c: Canvas, seconds: Float) {
        t = seconds.coerceIn(0f, total)
        draw(c)
    }

    val seconds get() = total

    override fun onDraw(c: Canvas) {
        if (solidBackground) c.drawColor(Color.BLACK)
        val w = width.toFloat(); val h = height.toFloat()
        val fadeOut = 1f - VrMath.smoothstep(2.5f, 3.05f, t)
        // Star
        val k = VrMath.easeOutCubic(t / 1.1f)
        val size = minOf(w, h) * 0.17f * (0.72f + 0.28f * k)
        val a = VrMath.smoothstep(0f, 0.7f, t) * fadeOut
        val cx = w / 2f; val cy = h * 0.42f
        star.reset()
        Glyph.star(star, cx, cy, size, size * 0.40f)
        if (a > 0f) {
            // Soft halo that blooms once and settles.
            val bloom = VrMath.smoothstep(0.3f, 0.9f, t) * (1f - VrMath.smoothstep(0.9f, 2.2f, t))
            if (bloom > 0.01f) {
                glowPaint.maskFilter = BlurMaskFilter(size * 0.6f, BlurMaskFilter.Blur.NORMAL)
                glowPaint.alpha = (bloom * a * 110).toInt()
                c.drawPath(star, glowPaint)
            }
            starPaint.alpha = (a * 255).toInt()
            c.drawPath(star, starPaint)
        }
        // "Star OS", revealed from left to right.
        val textT = VrMath.smoothstep(0.85f, 2.05f, t)
        if (textT > 0f) {
            textPaint.textSize = minOf(w, h) * 0.085f
            val ty = cy + size * 1.55f + textPaint.textSize
            val tw = textPaint.measureText(TEXT)
            val left = cx - tw / 2f - textPaint.textSize
            val right = cx + tw / 2f + textPaint.textSize
            val edge = left + (right - left) * textT
            val soft = textPaint.textSize * 1.4f
            textPaint.shader = LinearGradient(edge - soft, 0f, edge, 0f,
                intArrayOf(Color.argb((255 * fadeOut).toInt(), 255, 255, 255), Color.argb(0, 255, 255, 255)),
                null, Shader.TileMode.CLAMP)
            c.drawText(TEXT, cx, ty, textPaint)
            textPaint.shader = null
        }
    }

    companion object { const val TEXT = "Star OS" }
}
