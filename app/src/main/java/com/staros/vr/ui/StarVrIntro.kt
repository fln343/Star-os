package com.staros.vr.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import com.staros.vr.R
import com.staros.vr.StarSystem
import com.staros.vr.VrWindow
import com.staros.vr.panel.Panel
import com.staros.vr.panel.PanelGeometry
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Coming into Star VR: a black wall rises from the floor and covers everything, a star falls from
 * the top and lands with a flash, "Welcome to Star VR" comes up under it, then it all fades into
 * the Star VR page. It fills your whole view and stays in front of your eyes; a tap skips it.
 */
class StarVrIntro(private val sys: StarSystem, private val onDone: () -> Unit) {
    val window: VrWindow
    private var done = false

    init {
        val root = FrameLayout(sys.ui)
        window = sys.open(Panel.Kind.BOOT, root, W_DP, H_DP,
            PanelGeometry(distance = DISTANCE, width = WIDTH_M, aspect = H_DP.toFloat() / W_DP).apply {
                fixedPosition = Vec3(0f, 0f, -DISTANCE); fixedRotation = Quat()
            })
        sys.gl {
            window.panel.grabbable = false; window.panel.resizable = false
            window.panel.onTop = true
        }
        root.addView(IntroView(sys.ui) { finish() }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
    }

    /** GL thread: keeps the picture in front of the eyes. */
    fun follow(head: Quat) {
        val g = window.panel.geometry
        g.fixedRotation = head
        g.fixedPosition = head.rotate(Vec3(0f, 0f, -DISTANCE))
    }

    private fun finish() {
        if (done) return
        done = true
        window.close()
        onDone()
    }

    companion object {
        private const val W_DP = 900
        private const val H_DP = 720
        private const val DISTANCE = 1.2f
        /** Wide enough to cover the whole view in any headset (about 120°). */
        private const val WIDTH_M = 4.2f
        /** Seconds, start to end. */
        const val TOTAL = 3.7f
        /** Plays it this many times slower (debug builds set it to photograph each moment). */
        @Volatile var slow = 1f
    }

    /** The animation itself, drawn by hand (ours). */
    @SuppressLint("ViewConstructor")
    private class IntroView(context: Context, private val onEnd: () -> Unit) : View(context) {
        private var t = 0f
        private val black = Paint().apply { color = Color.BLACK }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFBFD4FF.toInt() }
        private val star = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val trail = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }
        private val dots = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Fonts.get(context, true); letterSpacing = 0.04f
        }
        private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xD9FFFFFF.toInt(); textAlign = Paint.Align.CENTER; typeface = Fonts.get(context, false)
        }
        private val path = Path()
        private val welcome = context.getString(R.string.vr_welcome)
        private val subText = context.getString(R.string.vr_intro_sub)
        /** Little stars that come out once the big one lands (fixed places, ours). */
        private val sky = FloatArray(28 * 3).also { a ->
            val r = java.util.Random(7L)
            for (i in 0 until 28) { a[i * 3] = r.nextFloat(); a[i * 3 + 1] = r.nextFloat() * 0.9f; a[i * 3 + 2] = r.nextFloat() }
        }
        private val animator = ValueAnimator.ofFloat(0f, TOTAL).apply {
            duration = (TOTAL * 1000 * slow).toLong()
            interpolator = LinearInterpolator()
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { onEnd() }
            })
        }

        init {
            isClickable = true
            contentDescription = welcome
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); animator.start() }
        override fun onDetachedFromWindow() { animator.cancel(); super.onDetachedFromWindow() }

        /** A tap skips to the fade at the end. */
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_UP && animator.isRunning && t < FADE_AT) animator.currentPlayTime = (FADE_AT * 1000 * slow).toLong()
            return true
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            // The very end: everything fades out and the Star VR page is there.
            val out = 1f - smooth(span(t, FADE_AT, TOTAL))
            if (out <= 0f) return
            // 1) The black wall rises from the floor, with a soft top and a thin light line on it.
            val rise = easeInOut(span(t, 0f, 0.7f))
            val top = h * (1f - rise)
            val soft = h * 0.16f
            black.alpha = (255 * out).toInt()
            c.drawRect(0f, top, w, h, black)
            if (rise < 1f) {
                edge.shader = LinearGradient(0f, top - soft, 0f, top, 0x00000000, Color.argb((255 * out).toInt(), 0, 0, 0), Shader.TileMode.CLAMP)
                c.drawRect(0f, top - soft, w, top, edge)
                line.alpha = (150 * out * (1f - rise)).toInt()
                c.drawRect(0f, top - h * 0.002f, w, top + h * 0.002f, line)
            }
            // 2) The star falls from the top and lands at the middle, with a trail behind it.
            val cx = w / 2f
            val landY = h * 0.40f
            val size = minOf(w, h) * 0.06f
            val fall = span(t, 0.8f, 1.5f)
            if (fall <= 0f) return
            val y = -size + (landY + size) * easeOutBack(fall)
            if (fall < 1f) {
                trail.shader = LinearGradient(0f, y - h * 0.35f, 0f, y, 0x00FFFFFF, Color.argb((160 * out).toInt(), 200, 220, 255), Shader.TileMode.CLAMP)
                trail.strokeWidth = size * 0.22f
                trail.strokeCap = Paint.Cap.ROUND
                c.drawLine(cx, y - h * 0.35f, cx, y, trail)
            }
            // The landing: a flash ring that grows and fades, and a soft glow that stays.
            val landed = span(t, 1.5f, 2.3f)
            if (landed > 0f) {
                ring.alpha = (200 * (1f - landed) * out).toInt()
                ring.strokeWidth = size * 0.08f * (1f - landed) + 1f
                c.drawCircle(cx, landY, size * (1f + 4.5f * easeOut(landed)), ring)
                // The night comes out around it.
                for (i in 0 until 28) {
                    val tw = 0.5f + 0.5f * sin((t * 3f + sky[i * 3 + 2] * 6.3f).toDouble()).toFloat()
                    dots.alpha = (110 * easeOut(landed) * tw * out).toInt()
                    c.drawCircle(sky[i * 3] * w, sky[i * 3 + 1] * h, 1.2f + sky[i * 3 + 2] * 2.2f, dots)
                }
            }
            val pulse = 1f + 0.06f * sin((t * 4.0).toDouble()).toFloat() * if (landed > 0f) 1f else 0f
            glow.shader = RadialGradient(cx, y, size * 3.2f * pulse, intArrayOf(Color.argb((150 * out).toInt(), 170, 200, 255), 0x00000000), null, Shader.TileMode.CLAMP)
            c.drawCircle(cx, y, size * 3.2f * pulse, glow)
            star.alpha = (255 * out).toInt()
            drawStar(c, cx, y, size, star)
            // 3) "Welcome to Star VR" comes up under it, then the line under that.
            val tIn = easeOut(span(t, 1.7f, 2.3f))
            if (tIn > 0f) {
                fitText(title, welcome, h * 0.05f, w * TEXT_W)
                title.alpha = (255 * tIn * out).toInt()
                c.drawText(welcome, cx, h * 0.57f + (1f - tIn) * h * 0.03f, title)
            }
            val sIn = easeOut(span(t, 2.0f, 2.6f))
            if (sIn > 0f) {
                fitText(sub, subText, h * 0.028f, w * TEXT_W * 0.8f)
                sub.alpha = (217 * sIn * out).toInt()
                c.drawText(subText, cx, h * 0.625f + (1f - sIn) * h * 0.02f, sub)
            }
        }

        /** Sets the paint to [size], smaller if [text] would come out wider than [maxW]. */
        private fun fitText(p: Paint, text: String, size: Float, maxW: Float) {
            p.textSize = size
            val tw = p.measureText(text)
            if (tw > maxW) p.textSize = size * maxW / tw
        }

        /** A five-point star (ours), point up. */
        private fun drawStar(c: Canvas, cx: Float, cy: Float, r: Float, p: Paint) {
            path.reset()
            for (i in 0 until 10) {
                val a = -PI / 2 + i * PI / 5
                val rr = if (i % 2 == 0) r else r * 0.45f
                val x = cx + (rr * cos(a)).toFloat(); val y = cy + (rr * sin(a)).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            c.drawPath(path, p)
        }

        private fun span(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
        private fun smooth(x: Float) = x * x * (3 - 2 * x)
        private fun easeOut(x: Float) = 1f - (1f - x) * (1f - x) * (1f - x)
        private fun easeInOut(x: Float) = if (x < 0.5f) 4 * x * x * x else 1 - (-2 * x + 2).let { it * it * it } / 2
        private fun easeOutBack(x: Float): Float {
            val k = 1.4f
            val u = x - 1f
            return 1f + (k + 1f) * u * u * u + k * u * u
        }

        companion object {
            const val FADE_AT = 3.15f
            /** The panel spans about 120 deg; an eye sees roughly its middle half. Text stays inside
             *  the middle 30 %, so the words are whole in any headset. */
            const val TEXT_W = 0.30f
        }
    }
}
