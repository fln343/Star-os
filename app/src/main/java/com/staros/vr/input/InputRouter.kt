package com.staros.vr.input

import android.os.SystemClock
import android.view.MotionEvent
import com.staros.vr.panel.Desktop
import com.staros.vr.panel.Motion
import com.staros.vr.panel.Panel
import com.staros.vr.panel.PanelGeometry
import com.staros.vr.vr.Vec3
import com.staros.vr.vr.VrMath
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln

/** Something that points into the scene: the head (gaze), or a tracked hand. */
class Pointer(val kind: Kind) {
    enum class Kind { GAZE, LEFT_HAND, RIGHT_HAND }
    enum class Mode { NONE, TOUCH, GRAB, SCALE }

    val origin = Vec3()
    val dir = Vec3(0f, 0f, -1f)
    /** Has a usable ray this frame (a hand can leave the camera's view). */
    var active = true
    /** Pinch, screen tap or the A button. */
    var pressed = false
    /** Screen taps and button presses begun (see PressEdge): set with [pressed] = true. */
    @Volatile var pressesBegun = 0
    internal var pressesSeen = 0
    /** Hand pinch point in the world, for push/pull distance. */
    var pinchPoint: Vec3? = null
    /** How the hand is turned (see HandMath.handTurn), smoothed; null for the look or a lost hand. */
    var handTurn: com.staros.vr.vr.Quat? = null

    // Results, read by the renderer for cursors.
    var hoverPanel: Panel? = null
    var hoverU = 0f
    var hoverV = 0f
    var hitT = 2f
    /** A 3D object (not a window) under the pointer at this distance, or 0: set by that object each frame. */
    var sceneT = 0f
    var mode = Mode.NONE
        internal set

    internal var wasPressed = false
    internal var capture: Panel? = null
    internal var downTime = 0L
    internal var pressX = 0f
    internal var pressY = 0f
    internal var lastX = 0f
    internal var lastY = 0f
    internal var moving = false
    internal var grabYaw = 0f
    internal var grabPitch = 0f
    internal var grabDist = 0f
    internal var grabReach = 0f
    internal var lastMoveMs = 0L
    internal var lastLogDist = 0f
    /** How fast the held window's distance is changing (ln metres per second), for throwing. */
    internal var logDistSpeed = 0f
    internal var scaleStartWidth = 0f
    internal var scaleStartSpan = 0f
    internal var hovered = false
    internal var lastHoverX = -1f
    internal var lastHoverY = -1f
}

/**
 * Hand-first input: every pointer (gaze now, hands from the camera later) hovers, clicks, drags
 * to scroll, grabs window bars to move them, pushes/pulls them, and two hands scale them.
 * Runs on the GL thread; view events are posted to the UI thread.
 */
class InputRouter(private val desktop: Desktop, private val post: (Runnable) -> Unit) {
    val gaze = Pointer(Pointer.Kind.GAZE)
    val left = Pointer(Pointer.Kind.LEFT_HAND).apply { active = false }
    val right = Pointer(Pointer.Kind.RIGHT_HAND).apply { active = false }
    val pointers = listOf(gaze, left, right)

    /** The window last clicked or grabbed: gamepad size/distance buttons act on it. */
    var focused: Panel? = null
        private set

    /** Called on the UI thread, a few times a second, while two hands resize a window. */
    var onScaling: ((Panel) -> Unit)? = null
    private var scalingPostedMs = 0L
    /** Called on the UI thread with a panel after the person moved or resized it. */
    var onMoved: ((Panel) -> Unit)? = null
    /** Called on the UI thread when a window was clicked (to give it keyboard focus). */
    var onFocus: ((Panel) -> Unit)? = null
    /** Called on the UI thread with the gaze position (for look-to-click). */
    var onGaze: ((Panel?, Float, Float) -> Unit)? = null

    val handsActive get() = left.active || right.active

    fun update() {
        for (p in pointers) step(p)
        // Two hands grabbing the same window: scale it.
        val l = left; val r = right
        if (l.pressed && r.pressed && l.capture != null && l.capture === r.capture) {
            val panel = l.capture!!
            val lp = l.pinchPoint; val rp = r.pinchPoint
            if (lp != null && rp != null && panel.resizable) {
                val span = (lp - rp).length()
                if (l.mode != Pointer.Mode.SCALE || r.mode != Pointer.Mode.SCALE) {
                    cancelTouch(l); cancelTouch(r)
                    l.mode = Pointer.Mode.SCALE; r.mode = Pointer.Mode.SCALE
                    l.scaleStartWidth = panel.target.width; l.scaleStartSpan = maxOf(span, 0.05f)
                    panel.held = true
                }
                // The window glides to the new size (Desktop eases it), so the hands' shake is smoothed out.
                panel.target.width = (l.scaleStartWidth * span / l.scaleStartSpan).coerceIn(PanelGeometry.MIN_WIDTH, PanelGeometry.MAX_WIDTH)
                val now = SystemClock.uptimeMillis()
                if (now - scalingPostedMs > 80) {
                    scalingPostedMs = now
                    onScaling?.let { cb -> post(Runnable { cb(panel) }) }
                }
            }
        }
        // Hover rims.
        for (panel in desktop.panels) {
            panel.hoverTarget = if (panel.grabbable && pointers.any { it.active && (it.hoverPanel === panel || it.capture === panel) }) 1f else 0f
        }
        val g = gaze
        onGaze?.let { cb ->
            val panel = if (g.active && !handsActive) g.hoverPanel else null
            val x = g.hoverU * (panel?.host?.logicalW ?: 0); val y = g.hoverV * (panel?.host?.logicalH ?: 0)
            post(Runnable { cb(panel, x, y) })
        }
    }

    private fun px(panel: Panel, u: Float, v: Float) = Pair(u * panel.host.logicalW, v * panel.host.logicalH)

    private fun step(p: Pointer) {
        if (!p.active) {
            if (p.wasPressed || p.capture != null) release(p)
            setHover(p, null, 0f, 0f)
            p.wasPressed = false
            return
        }
        val cap = p.capture
        if (cap != null && p.mode == Pointer.Mode.TOUCH) {
            // Keep talking to the window we pressed even if the pointer slides off it.
            val h = cap.geometry.hit(p.origin, p.dir)
            if (h != null) { p.hoverU = h.u; p.hoverV = h.v; p.hitT = h.t }
        } else if (cap == null) {
            val hit = desktop.hit(p.origin, p.dir)
            if (hit != null) setHover(p, hit.first, hit.second.u, hit.second.v).also { p.hitT = hit.second.t }
            else setHover(p, null, 0f, 0f)
        }
        val begun = p.pressesBegun
        when (PressEdge.of(p.pressed, p.wasPressed, begun, p.pressesSeen)) {
            PressEdge.Kind.PRESS -> press(p)
            PressEdge.Kind.HOLD -> if (p.capture != null) drag(p)
            PressEdge.Kind.RELEASE -> release(p)
            // Down and up again before this frame: still a tap where the pointer is.
            PressEdge.Kind.TAP -> { press(p); release(p) }
            PressEdge.Kind.NONE -> {}
        }
        p.pressesSeen = begun
        p.wasPressed = p.pressed
    }

    private fun setHover(p: Pointer, panel: Panel?, u: Float, v: Float) {
        val old = p.hoverPanel
        if (old !== panel && old != null && p.hovered) {
            val host = old.host; val x = p.lastHoverX; val y = p.lastHoverY
            post(Runnable { Injector.hover(host, MotionEvent.ACTION_HOVER_EXIT, x, y) })
            p.hovered = false
        }
        p.hoverPanel = panel; p.hoverU = u; p.hoverV = v
        if (panel == null || p.capture != null) return
        val (x, y) = px(panel, u, v)
        if (!p.hovered) {
            p.hovered = true
            val host = panel.host
            post(Runnable { Injector.hover(host, MotionEvent.ACTION_HOVER_ENTER, x, y) })
        } else if (abs(x - p.lastHoverX) + abs(y - p.lastHoverY) > 0.7f) {
            val host = panel.host
            post(Runnable { Injector.hover(host, MotionEvent.ACTION_HOVER_MOVE, x, y) })
        }
        p.lastHoverX = x; p.lastHoverY = y
    }

    private fun press(p: Pointer) {
        val panel = p.hoverPanel ?: return
        p.capture = panel
        val (x, y) = px(panel, p.hoverU, p.hoverV)
        p.pressX = x; p.pressY = y; p.lastX = x; p.lastY = y; p.moving = false
        if (panel.kind != Panel.Kind.CONTROLS && panel.kind != Panel.Kind.DOCK) {
            focused = panel
            onFocus?.let { cb -> post(Runnable { cb(panel) }) }
        }
        if (panel.grabbable && panel.host.inGrabZone(x, y)) {
            p.mode = Pointer.Mode.GRAB
            panel.held = true
            val (yaw, pitch) = PanelGeometry.yawPitchOf(p.dir)
            p.grabYaw = VrMath.angleDiff(panel.target.yaw, yaw)
            p.grabPitch = panel.target.pitch - pitch
            p.grabDist = panel.target.distance
            p.grabReach = p.pinchPoint?.let { (it - p.origin).length() } ?: 0f
            p.lastMoveMs = SystemClock.uptimeMillis(); p.lastLogDist = ln(p.grabDist); p.logDistSpeed = 0f
            return
        }
        p.mode = Pointer.Mode.TOUCH
        p.downTime = SystemClock.uptimeMillis()
        val host = panel.host; val dt = p.downTime
        post(Runnable { Injector.touch(host, MotionEvent.ACTION_DOWN, x, y, dt) })
    }

    private fun drag(p: Pointer) {
        val panel = p.capture ?: return
        when (p.mode) {
            Pointer.Mode.GRAB -> {
                val (yaw, pitch) = PanelGeometry.yawPitchOf(p.dir)
                // Move where the window is going; what is drawn follows it smoothly (Desktop.update).
                val g = panel.target
                g.yaw = yaw + p.grabYaw
                g.pitch = (pitch + p.grabPitch).coerceIn(-1.35f, 1.35f)
                val pin = p.pinchPoint
                if (pin != null && p.grabReach > 0f) {
                    // Push the hand away to send the window further, pull to bring it closer.
                    val reach = (pin - p.origin).length()
                    g.distance = Motion.pushPull(p.grabDist, reach - p.grabReach).coerceIn(PanelGeometry.MIN_DISTANCE, PanelGeometry.MAX_DISTANCE)
                    val now = SystemClock.uptimeMillis()
                    val dt = (now - p.lastMoveMs).coerceAtLeast(1L) / 1000f
                    val logD = ln(g.distance)
                    p.logDistSpeed = p.logDistSpeed * 0.5f + (logD - p.lastLogDist) / dt * 0.5f
                    p.lastLogDist = logD; p.lastMoveMs = now
                }
            }
            Pointer.Mode.TOUCH -> {
                val (x, y) = px(panel, p.hoverU, p.hoverV)
                val slop = maxOf(14f, panel.host.logicalW * 0.012f)
                if (!p.moving && hypot(x - p.pressX, y - p.pressY) > slop) p.moving = true
                if (p.moving && hypot(x - p.lastX, y - p.lastY) > 0.5f) {
                    p.lastX = x; p.lastY = y
                    val host = panel.host; val dt = p.downTime
                    post(Runnable { Injector.touch(host, MotionEvent.ACTION_MOVE, x, y, dt) })
                }
            }
            else -> {}
        }
    }

    private fun release(p: Pointer) {
        val panel = p.capture
        p.capture = null
        if (panel != null) {
            when (p.mode) {
                Pointer.Mode.TOUCH -> {
                    val x = if (p.moving) p.lastX else p.pressX
                    val y = if (p.moving) p.lastY else p.pressY
                    val host = panel.host; val dt = p.downTime
                    post(Runnable { Injector.touch(host, MotionEvent.ACTION_UP, x, y, dt) })
                }
                Pointer.Mode.GRAB, Pointer.Mode.SCALE -> {
                    // Let go while pushing or pulling fast: the window is thrown on a little.
                    if (p.mode == Pointer.Mode.GRAB && p.pinchPoint != null &&
                        SystemClock.uptimeMillis() - p.lastMoveMs < 120) {
                        val t = panel.target
                        t.distance = Motion.fling(t.distance, p.logDistSpeed).coerceIn(PanelGeometry.MIN_DISTANCE, PanelGeometry.MAX_DISTANCE)
                    }
                    if (pointers.none { it !== p && it.capture === panel }) {
                        panel.held = false
                        onMoved?.let { cb -> post(Runnable { cb(panel) }) }
                    }
                }
                else -> {}
            }
        }
        p.mode = Pointer.Mode.NONE
    }

    private fun cancelTouch(p: Pointer) {
        val panel = p.capture ?: return
        if (p.mode == Pointer.Mode.TOUCH) {
            val host = panel.host; val x = p.lastX; val y = p.lastY; val dt = p.downTime
            post(Runnable { Injector.touch(host, MotionEvent.ACTION_CANCEL, x, y, dt) })
        }
    }

    /** Gamepad stick / wheel scrolling on whatever the gaze points at. */
    fun scroll(h: Float, v: Float) {
        val p = if (gaze.active) gaze else return
        val panel = p.hoverPanel ?: return
        val (x, y) = px(panel, p.hoverU, p.hoverV)
        val host = panel.host
        post(Runnable { Injector.scroll(host, x, y, h, v) })
    }

    /** Buttons on a window bar or gamepad: scale width by [factor], move by [dDistance] metres. */
    fun adjust(panel: Panel?, factor: Float, dDistance: Float) {
        val target = panel ?: focused ?: return
        if (!target.resizable) return
        val t = target.target
        t.width = (t.width * factor).coerceIn(PanelGeometry.MIN_WIDTH, PanelGeometry.MAX_WIDTH)
        t.distance = (t.distance + dDistance).coerceIn(PanelGeometry.MIN_DISTANCE, PanelGeometry.MAX_DISTANCE)
        onMoved?.let { cb -> post(Runnable { cb(target) }) }
    }

    fun setFocused(panel: Panel?) { focused = panel }

    /** Forget a window that is closing. */
    fun forget(panel: Panel) {
        if (focused === panel) focused = null
        for (p in pointers) {
            if (p.capture === panel) { p.capture = null; p.mode = Pointer.Mode.NONE }
            if (p.hoverPanel === panel) { p.hoverPanel = null; p.hovered = false }
        }
    }
}
