package com.staros.vr.panel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.webkit.WebView
import android.widget.FrameLayout

/**
 * Holds the real Android views of one window. Instead of drawing into the phone's screen, it
 * draws into [surface], which the GL thread shows as a texture in VR. Lives on the UI thread.
 * (Same trick Flutter uses to show Android views inside its own renderer.)
 */
@SuppressLint("ViewConstructor")
class PanelHost(context: Context, val logicalW: Int, val logicalH: Int) : FrameLayout(context) {
    /** Set on the UI thread only. */
    var surface: Surface? = null
        set(value) { field = value; invalidate() }

    /** Areas (logical px) where pressing grabs the window to move it instead of clicking. */
    @Volatile var grabZones: List<RectF> = emptyList()

    /** Set by the GL side when the window is not shown, so we skip drawing. */
    @Volatile var paused = false

    @Volatile var lastDrawError: String? = null

    /** How many times this window was drawn (debug builds report it; costs nothing). */
    @Volatile var draws = 0

    init {
        clipChildren = true
        // Keeps descendants' invalidations flowing to us even though we draw elsewhere.
        setWillNotDraw(false)
    }

    override fun draw(canvas: Canvas) {
        val s = surface ?: return
        if (paused || !s.isValid) return
        val c: Canvas = try {
            s.lockHardwareCanvas()
        } catch (t: Throwable) {
            try { s.lockCanvas(null) } catch (t2: Throwable) { lastDrawError = t2.toString(); return }
        }
        draws++
        try {
            c.drawColor(0, PorterDuff.Mode.CLEAR)
            val save = c.save()
            c.scale(c.width.toFloat() / logicalW, c.height.toFloat() / logicalH)
            super.draw(c)
            c.restoreToCount(save)
        } catch (t: Throwable) {
            lastDrawError = t.toString()
        } finally {
            try { s.unlockCanvasAndPost(c) } catch (_: Throwable) {}
        }
    }

    override fun onDescendantInvalidated(child: View, target: View) {
        super.onDescendantInvalidated(child, target)
        invalidate()
    }

    @Deprecated("Deprecated in Java")
    override fun invalidateChildInParent(location: IntArray?, dirty: Rect?): ViewParent? {
        invalidate()
        @Suppress("DEPRECATION")
        return super.invalidateChildInParent(location, dirty)
    }

    private var downOn: View? = null
    private var downX = 0f
    private var downY = 0f

    /** Notices taps on our own buttons (not on web pages) for the click sound and gamepad tick. */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downOn = clickableAt(e.x, e.y); downX = e.x; downY = e.y }
            MotionEvent.ACTION_UP -> {
                val v = downOn
                downOn = null
                val still = kotlin.math.abs(e.x - downX) < TAP_SLOP && kotlin.math.abs(e.y - downY) < TAP_SLOP
                if (v != null && still && v === clickableAt(e.x, e.y)) onTap?.invoke()
            }
            MotionEvent.ACTION_CANCEL -> downOn = null
        }
        return super.dispatchTouchEvent(e)
    }

    /** True when (x, y) lands on something that reacts to a click (for gaze "look to click"). */
    fun clickableAt(x: Float, y: Float): View? = find(this, x, y)

    private fun find(v: View, x: Float, y: Float): View? {
        if (v.visibility != VISIBLE || !v.isEnabled) return null
        if (v is WebView) return null
        if (v is ViewGroup) {
            for (i in v.childCount - 1 downTo 0) {
                val c = v.getChildAt(i)
                val cx = x - c.left + v.scrollX - c.translationX
                val cy = y - c.top + v.scrollY - c.translationY
                if (cx >= 0 && cy >= 0 && cx < c.width && cy < c.height) {
                    val r = find(c, cx, cy)
                    if (r != null) return r
                }
            }
        }
        return if (v.isClickable && v !== this) v else null
    }

    fun inGrabZone(x: Float, y: Float) = grabZones.any { it.contains(x, y) }

    /** Grab-zone helper: marks [view]'s area (relative to this host) as a move handle. */
    fun setGrabViews(vararg views: View) {
        val out = ArrayList<RectF>()
        for (v in views) {
            if (v.width == 0) continue
            val r = Rect(0, 0, v.width, v.height)
            offsetDescendantRectToMyCoords(v, r)
            out.add(RectF(r))
        }
        grabZones = out
    }

    companion object {
        /** UI thread: a tap landed on a button of some window. */
        var onTap: (() -> Unit)? = null
        /** Logical px a press may move and still be a tap. */
        const val TAP_SLOP = 14f
    }
}
