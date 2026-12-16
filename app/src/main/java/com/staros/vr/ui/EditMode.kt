package com.staros.vr.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import java.lang.ref.WeakReference
import kotlin.math.PI
import kotlin.math.sin

/**
 * Taking icons off the screens. Hold an icon for [HOLD_MS] (a ring fills around it while you hold):
 * every icon starts to jiggle and gets a minus. Then pressing an icon asks before taking it off
 * ([onRemove]); "تم" or leaving the page ends it. [onChange] tells the window to show or hide
 * its "تم" bar.
 */
class EditMode(private val ctx: Context, private val onChange: (Boolean) -> Unit) {
    var active = false
        private set
    private val tiles = ArrayList<WeakReference<View>>()
    private var badgeIn = 0f
    private val jiggle = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { a ->
            val t = a.animatedFraction
            badgeIn = (badgeIn + 0.12f).coerceAtMost(1f)
            eachTile { v, d ->
                // A small rock, each icon a little out of step with its neighbours.
                v.rotation = (sin((t * 2 * PI * 3) + d.phase) * 2.2).toFloat()
                d.badge = badgeIn
                d.invalidateSelf()
            }
        }
    }

    /**
     * Makes [tile] (made by [tile]) part of this: a plain press calls [onOpen], or [onRemove]
     * while editing; a long hold starts editing.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun attach(tile: View, iconDp: Int, canRemove: Boolean = true, onOpen: () -> Unit, onRemove: () -> Unit) {
        val deco = TileMarks(ctx, iconDp, canRemove, (tiles.size * 1.7) % (2 * PI))
        tile.foreground = deco
        if (active) deco.badge = 1f
        tiles.removeAll { it.get() == null }
        tiles.add(WeakReference(tile))
        var holding: Runnable? = null
        var fired = false
        var downX = 0f; var downY = 0f
        fun stopHold() {
            holding?.let { tile.removeCallbacks(it) }
            holding = null; deco.hold = 0f; deco.invalidateSelf()
        }
        tile.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    fired = false
                    downX = e.x; downY = e.y
                    stopHold()
                    if (!active) {
                        val start = SystemClock.uptimeMillis()
                        // Timed by the clock, frame by frame, not by an animator: the phone's
                        // animation-speed setting scales animators (at 0 one ends at once, and
                        // every tap would start editing). The hold is always [HOLD_MS].
                        holding = object : Runnable {
                            override fun run() {
                                if (holding !== this) return
                                val held = SystemClock.uptimeMillis() - start
                                // The ring only shows once it is clearly a hold, not a tap.
                                deco.hold = HoldTiming.ring(held)
                                deco.invalidateSelf()
                                if (!HoldTiming.done(held)) { v.postOnAnimation(this); return }
                                holding = null
                                fired = true
                                deco.hold = 0f
                                v.isPressed = false
                                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                this@EditMode.start()
                            }
                        }.also { v.postOnAnimation(it) }
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val slop = v.width * 0.25f
                    if (kotlin.math.hypot(e.x - downX, e.y - downY) > slop) stopHold()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> stopHold()
            }
            false
        }
        tile.setOnClickListener {
            when {
                fired -> fired = false
                active -> if (canRemove) onRemove()
                else -> onOpen()
            }
        }
    }

    fun start() {
        if (active) return
        active = true
        badgeIn = 0f
        jiggle.start()
        onChange(true)
    }

    fun stop() {
        if (!active) return
        active = false
        jiggle.cancel()
        eachTile { v, d -> v.rotation = 0f; d.badge = 0f; d.invalidateSelf() }
        onChange(false)
    }

    private inline fun eachTile(f: (View, TileMarks) -> Unit) {
        val it = tiles.iterator()
        while (it.hasNext()) {
            val v = it.next().get()
            if (v == null) { it.remove(); continue }
            val d = v.foreground as? TileMarks ?: continue
            f(v, d)
        }
    }

    /**
     * Drawn over a tile: the ring that fills while you hold it, and the minus while editing (on the
     * icon's top corner, on the reading side). Ours to draw.
     */
    private class TileMarks(ctx: Context, iconDp: Int, private val canRemove: Boolean, val phase: Double) : Drawable() {
        var hold = 0f
        var badge = 0f
        private val icon = ctx.dp(iconDp).toFloat()
        private val top = ctx.dp(4).toFloat()
        private val r = ctx.dp(13).toFloat()
        private val rtl = ctx.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = ctx.dp(3).toFloat(); strokeCap = Paint.Cap.ROUND; color = 0xFFFFFFFF.toInt()
        }
        private val ringBack = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dp(3).toFloat(); color = 0x40FFFFFF }
        private val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF23A3F4C.toInt() }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dp(1.5f).toFloat(); color = 0xB3FFFFFF.toInt() }
        private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); strokeWidth = ctx.dp(3).toFloat(); strokeCap = Paint.Cap.ROUND }
        private val oval = RectF()

        override fun draw(c: Canvas) {
            val b = bounds
            val cx = b.exactCenterX()
            val cy = b.top + top + icon / 2f
            if (hold > 0f) {
                val rr = icon / 2f + ring.strokeWidth * 1.4f
                oval.set(cx - rr, cy - rr, cx + rr, cy + rr)
                c.drawOval(oval, ringBack)
                c.drawArc(oval, -90f, 360f * hold, false, ring)
            }
            if (badge > 0f && canRemove) {
                // On the corner of the circle, 45° up on the start side.
                val off = icon / 2f * 0.72f
                val bx = if (rtl) cx + off else cx - off
                val by = cy - off
                val s = r * easeOutBack(badge)
                c.drawCircle(bx, by, s, disc)
                c.drawCircle(bx, by, s, edge)
                c.drawLine(bx - s * 0.45f, by, bx + s * 0.45f, by, bar)
            }
        }

        private fun easeOutBack(x: Float): Float { val k = 1.6f; val u = x - 1f; return 1f + (k + 1f) * u * u * u + k * u * u }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    companion object {
        const val HOLD_MS = HoldTiming.HOLD_MS
    }
}

/** How long the hold that starts editing is, and how full its ring is (plain maths, tested). */
object HoldTiming {
    const val HOLD_MS = 5000L
    /** A press shorter than this is a tap: no ring. */
    const val RING_AFTER_MS = 450L

    fun done(heldMs: Long) = heldMs >= HOLD_MS
    fun ring(heldMs: Long) = if (heldMs < RING_AFTER_MS) 0f else (heldMs.toFloat() / HOLD_MS).coerceAtMost(1f)
}
