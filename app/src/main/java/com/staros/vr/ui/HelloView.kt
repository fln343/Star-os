package com.staros.vr.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import com.staros.vr.vr.VrMath
import kotlin.math.max
import kotlin.math.sin

/**
 * After the star: "hello" in many languages, one after another. Each word rises out of a soft
 * blur, glows in shifting colours, and fades as the next one comes. Our own animation (not any
 * phone maker's handwriting). A tap skips it.
 */
@android.annotation.SuppressLint("ViewConstructor")
class HelloView(context: Context, private val onDone: () -> Unit) : View(context) {
    private var t = 0f
    private var done = false
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }
    private val bg = Paint()
    private val m = android.graphics.Matrix()
    // Made once, moved and stretched with a matrix each frame (no allocations while drawing).
    private val wash = RadialGradient(0f, 0f, 1f, intArrayOf(0x55406CFF, Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
    private val sheen = LinearGradient(-0.5f, 0f, 0.5f, 0f, intArrayOf(Color.WHITE, 0xFFBFD4FF.toInt(), 0xFFE6C9FF.toInt(), Color.WHITE),
        null, Shader.TileMode.CLAMP)
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66FFFFFF; textAlign = Paint.Align.CENTER; typeface = Fonts.get(context, false)
    }
    var skipHint = ""
    private val animator = ValueAnimator.ofFloat(0f, TOTAL).apply {
        duration = (TOTAL * 1000).toLong()
        interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) { finish() }
        })
    }

    init { isClickable = true }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (!animator.isStarted) animator.start() }
    override fun onDetachedFromWindow() { animator.cancel(); super.onDetachedFromWindow() }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP) { performClick(); finish() }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    private fun finish() {
        if (done) return
        done = true
        animator.cancel()
        onDone()
    }

    /** One frame at [seconds], drawn off screen (previews). */
    fun drawFrame(c: Canvas, seconds: Float) { t = seconds; draw(c) }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.drawColor(Color.BLACK)
        // A slow, dim blue wash drifting behind the words.
        m.reset()
        m.setScale(max(w, h) * 0.7f, max(w, h) * 0.7f)
        m.postTranslate(w * (0.5f + 0.18f * sin(t * 0.5f)), h * 0.55f)
        wash.setLocalMatrix(m)
        bg.shader = wash
        c.drawRect(0f, 0f, w, h, bg)

        val fade = 1f - VrMath.smoothstep(TOTAL - 0.5f, TOTAL, t)
        val i = (t / STEP).toInt().coerceIn(0, WORDS.size - 1)
        val local = t - i * STEP
        drawWord(c, WORDS[i], local, w, h, fade)
        // The next word starts while this one leaves.
        if (local > STEP - OVERLAP && i + 1 < WORDS.size) drawWord(c, WORDS[i + 1], local - STEP, w, h, fade)
        if (skipHint.isNotEmpty()) {
            hint.textSize = minOf(w, h) * 0.035f
            c.drawText(skipHint, w / 2f, h - hint.textSize * 2f, hint)
        }
    }

    /** [s]: seconds since this word began (negative while it waits). */
    private fun drawWord(c: Canvas, word: String, s: Float, w: Float, h: Float, fade: Float) {
        val inT = VrMath.smoothstep(-OVERLAP, 0.45f, s)
        val outT = VrMath.smoothstep(STEP - OVERLAP, STEP + 0.1f, s)
        val a = inT * (1f - outT) * fade
        if (a <= 0.01f) return
        val size = minOf(w, h) * 0.16f
        text.textSize = size * (0.94f + 0.06f * inT + 0.03f * outT)
        val cx = w / 2f
        val cy = h * 0.5f + size * 0.35f + (1f - inT) * size * 0.18f - outT * size * 0.12f
        val tw = text.measureText(word)
        // The colours slide across the word as it settles.
        m.reset()
        m.setScale(tw * 1.6f, 1f)
        m.postTranslate(cx + tw * 0.4f * (1f - inT) - tw * 0.3f * outT, 0f)
        sheen.setLocalMatrix(m)
        text.shader = sheen
        // Soft focus: a few faint copies around the word, closing in as it sharpens.
        val blur = (1f - inT + outT) * size * 0.06f
        if (blur > 0.5f) {
            text.alpha = (a * 50).toInt()
            for (k in 0 until 8) {
                val ang = k * Math.PI.toFloat() / 4f
                c.drawText(word, cx + blur * kotlin.math.cos(ang), cy + blur * sin(ang), text)
            }
        }
        text.alpha = (a * 255 * (1f - 0.6f * (blur / (size * 0.06f)).coerceIn(0f, 1f))).toInt()
        c.drawText(word, cx, cy, text)
        text.shader = null
    }

    companion object {
        const val STEP = 0.85f
        const val OVERLAP = 0.35f
        /** "Hello" in many languages, ending on Arabic and English (the app's two languages). */
        val WORDS = listOf("Hello", "Hola", "Bonjour", "Ciao", "Hallo", "Olá", "Merhaba", "Привет",
            "こんにちは", "你好", "안녕하세요", "नमस्ते", "سلام", "مرحبا")
        val TOTAL = WORDS.size * STEP + 0.4f
    }
}
