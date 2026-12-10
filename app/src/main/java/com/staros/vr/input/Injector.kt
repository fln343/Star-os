package com.staros.vr.input

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import com.staros.vr.panel.PanelHost

/** Turns VR pointer actions into real Android touch / mouse events on a window's views. UI thread. */
object Injector {
    private val props = arrayOf(MotionEvent.PointerProperties())
    private val coords = arrayOf(MotionEvent.PointerCoords())

    private fun event(down: Long, action: Int, x: Float, y: Float, source: Int, tool: Int,
                      vScroll: Float = 0f, hScroll: Float = 0f, buttons: Int = 0): MotionEvent {
        props[0].clear(); props[0].id = 0; props[0].toolType = tool
        coords[0].clear(); coords[0].x = x; coords[0].y = y; coords[0].pressure = 1f; coords[0].size = 1f
        if (vScroll != 0f) coords[0].setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll)
        if (hScroll != 0f) coords[0].setAxisValue(MotionEvent.AXIS_HSCROLL, hScroll)
        return MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, props, coords, 0, buttons,
            1f, 1f, 0, 0, source, 0)
    }

    /** A finger touch: DOWN / MOVE / UP / CANCEL. Returns whether a view took it. */
    fun touch(host: View, action: Int, x: Float, y: Float, downTime: Long): Boolean {
        val e = event(downTime, action, x, y, InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.TOOL_TYPE_FINGER)
        return try { host.dispatchTouchEvent(e) } finally { e.recycle() }
    }

    /** Mouse hover so buttons light up and web pages see the pointer. */
    fun hover(host: View, action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val e = event(now, action, x, y, InputDevice.SOURCE_MOUSE, MotionEvent.TOOL_TYPE_MOUSE)
        try { host.dispatchGenericMotionEvent(e) } finally { e.recycle() }
    }

    /** Mouse-wheel style scrolling (gamepad stick). Positive [v] scrolls content up (towards the top). */
    fun scroll(host: View, x: Float, y: Float, h: Float, v: Float) {
        val now = SystemClock.uptimeMillis()
        val e = event(now, MotionEvent.ACTION_SCROLL, x, y, InputDevice.SOURCE_MOUSE, MotionEvent.TOOL_TYPE_MOUSE, v, h)
        try { host.dispatchGenericMotionEvent(e) } finally { e.recycle() }
    }

    fun click(host: PanelHost, x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        touch(host, MotionEvent.ACTION_DOWN, x, y, t)
        touch(host, MotionEvent.ACTION_UP, x, y, t)
    }
}
