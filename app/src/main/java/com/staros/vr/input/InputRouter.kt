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

/** Something that points into the scene: the head (gaze), or a tracked hand. */
class Pointer(val kind: Kind) {
    enum class Kind { GAZE, LEFT_HAND, RIGHT_HAND }
    enum class Mode { NONE, TOUCH, GRAB, SCALE }

    val origin = Vec3()
    val dir = Vec3(0f, 0f, -1f)
    /** Has a usable ray this frame (a hand can leave the camera's view). */
    var active = true
    /** True only on the frame consuming a new, reliable camera sample. */
    internal var observed = kind == Kind.GAZE
    /** End capture without committing a release action (loss, reset or conflicting gesture). */
    internal var cancelled = false
    internal var sampleNs = 0L
    /** Pinch, screen tap or the A button. */
    var pressed = false
    /** Screen taps and button presses begun (see PressEdge): set with [pressed] = true. */
    @Volatile var pressesBegun = 0
    internal var pressesSeen = 0
    /** When this pointer last pressed (uptime ms): the look's dot shows only for a while after a screen tap. */
    var lastPressMs = 0L
    /** Hand pinch point in the world, for push/pull distance. */
    var pinchPoint: Vec3? = null
    /** The press began as a closed hand: it grabs whatever it is on (a window anywhere, the dock, a cube). */
    var fist = false
    /** How the hand is turned (see HandMath.handTurn), smoothed; null for the look or a lost hand. */
    var handTurn: com.staros.vr.vr.Quat? = null
    /** The fingertip is at a screen within reach: it aims there, and [pressed] is its touch on the surface. */
    var touching = false
    /** How much the fingertip lights up (0 away from screens .. 1 touching): also which hand's hover a window shows. */
    var touchGlow = 0f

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
    internal var touchSent = false
    internal var pressX = 0f
    internal var pressY = 0f
    internal var lastX = 0f
    internal var lastY = 0f
    internal var moving = false
    internal var grabYaw = 0f
    internal var grabPitch = 0f
    internal var scaleStartWidth = 0f
    internal var scaleStartSpan = 0f
    /** Each hand's turn about the vertical when two hands took hold (for bending the window). */
    internal var bendStartYaw = 0f
    internal var bent = false
    internal var hovered = false
    internal var lastHoverX = -1f
    internal var lastHoverY = -1f
}

/**
 * Hand-first input: every pointer (gaze now, hands from the camera later) hovers, clicks, drags
 * to scroll, grabs window bars to move them, pushes/pulls them, and two hands scale them.
 * Runs on the GL thread; view events are posted to the UI thread.
 */
class InputRouter internal constructor(
    private val panels: List<Panel>,
    private val hitTest: (Vec3, Vec3) -> Pair<Panel,com.staros.vr.panel.PanelHit>?,
    private val post: (Runnable) -> Unit,
) {
    constructor(desktop: Desktop, post: (Runnable) -> Unit) :
        this(desktop.panels, { o,d -> desktop.hit(o,d) }, post)
    companion object {
        /**
         * A pointer moving less than this (pixels, or this share of the window's width) is still: no hover move is
         * sent, so a page (a video's buttons) is not woken by the hand's or head's small shake.
         */
        const val HOVER_STILL_PX = 6f
        const val HOVER_STILL_SHARE = 0.012f
    }

    private val fistZoom = FistZoom()

    val gaze = Pointer(Pointer.Kind.GAZE)
    val left = Pointer(Pointer.Kind.LEFT_HAND).apply { active = false }
    val right = Pointer(Pointer.Kind.RIGHT_HAND).apply { active = false }
    val pointers = listOf(gaze, left, right)

    /** The window last clicked or grabbed: gamepad size/distance buttons act on it. */
    var focused: Panel? = null
        private set

    /** Called on the UI thread when two hands bend a window: true = curved, false = flat. */
    var onBend: ((Panel, Boolean) -> Unit)? = null
    /** GL thread, every frame a window is held and moved (for the bin under it). */
    var onGrabMove: ((Panel) -> Unit)? = null
    /** GL thread, when a held window is let go (before it is let go of). */
    var onGrabEnd: ((Panel) -> Unit)? = null
    var onGrabCancel: (() -> Unit)? = null
    /** Called on the UI thread with a panel after the person moved or resized it. */
    var onMoved: ((Panel) -> Unit)? = null
    /** Called on the UI thread when a window was clicked (to give it keyboard focus). */
    var onFocus: ((Panel) -> Unit)? = null
    /** Called on the UI thread with the gaze position (for look-to-click). */
    var onGaze: ((Panel?, Float, Float) -> Unit)? = null

    val handsActive get() = left.active || right.active
    /**
     * The look's pointer shows pages where it is (a mouse hover). Off with hand tracking on: your head's small
     * movements would keep waking a video's buttons over the film.
     */
    @Volatile var gazeHovers = true

    /** Full-screen streaming owns the hands. Never replay its presses on the desktop. */
    fun suspendHands() {
        for (p in pointers) {
            if (p.kind == Pointer.Kind.GAZE) continue
            if (p.capture != null) release(p, cancel = true)
            p.pressesSeen = p.pressesBegun
            p.wasPressed = p.pressed
            p.cancelled = false
            if (p.hoverPanel != null) setHover(p,null,0f,0f)
        }
    }

    fun update() {
        for (p in pointers) step(p)
        // Two hands holding the same window: spread them to make it bigger, bring them together for smaller,
        // turn both wrists in (like bending a sheet) to curve it, out to flatten it.
        val l = left; val r = right
        val eye = gaze.origin
        // Never combine a touch with a grab, or a fist with a pinch.
        if (l.observed && r.observed && l.sampleNs == r.sampleNs &&
            l.pressed && r.pressed && l.fist == r.fist && !l.touching && !r.touching && l.capture != null && l.capture === r.capture &&
            l.capture!!.kind != Panel.Kind.KEYBOARD) {
            val panel = l.capture!!
            val lp = l.pinchPoint; val rp = r.pinchPoint
            if (lp != null && rp != null && panel.resizable) {
                // The angle between the hands as seen from the eyes: the camera sees directions exactly,
                // while its guess of each hand's distance shakes (and would make the window jump).
                val span = TwoHands.span(eye, lp, rp)
                if (l.mode != Pointer.Mode.SCALE || r.mode != Pointer.Mode.SCALE) {
                    cancelTouch(l); cancelTouch(r)
                    l.mode = Pointer.Mode.SCALE; r.mode = Pointer.Mode.SCALE
                    l.scaleStartWidth = panel.target.width; l.scaleStartSpan = maxOf(span, TwoHands.MIN_SPAN)
                    l.bendStartYaw = l.handTurn?.let { TwoHands.yawOf(it) } ?: Float.NaN
                    r.bendStartYaw = r.handTurn?.let { TwoHands.yawOf(it) } ?: Float.NaN
                    if (l.fist) {
                        onGrabCancel?.invoke()
                        fistZoom.start(panel.target,span)
                    }
                    l.bent = false
                    panel.held = true
                }
                // The window glides to the new size (Desktop eases it), so the hands' shake is smoothed out.
                if (l.fist) fistZoom.update(panel.target,span)
                else panel.target.width = TwoHands.width(l.scaleStartWidth, l.scaleStartSpan, span, panel.target.distance)
                val turned = if (l.fist) null else TwoHands.bend(l.handTurn, l.bendStartYaw, r.handTurn, r.bendStartYaw)
                if (turned != null && !l.bent) {
                    val curve = when {
                        turned > TwoHands.BEND_RAD && !panel.target.curved -> true
                        turned < -TwoHands.BEND_RAD && panel.target.curved -> false
                        else -> null
                    }
                    if (curve != null) {
                        l.bent = true
                        onBend?.let { cb -> post(Runnable { cb(panel, curve) }) }
                    }
                }
            }
        }
        // One of two hands let go: the other carries on moving the window from where it is now.
        for (p in listOf(l, r)) {
            val other = if (p === l) r else l
            val panel = p.capture
            if (p.mode == Pointer.Mode.SCALE && panel != null && p.pressed && !(other.pressed && other.capture === panel)) {
                other.takeIf { it.mode == Pointer.Mode.SCALE && it.capture !== panel }?.mode = Pointer.Mode.NONE
                beginGrab(p, panel)
            }
        }
        // Hover rims.
        for (panel in panels) {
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
        if (!p.active || p.cancelled) {
            if (p.kind != Pointer.Kind.GAZE) p.lastPressMs = 0L
            if (p.wasPressed || p.capture != null) release(p, cancel = p.cancelled || p.kind != Pointer.Kind.GAZE)
            p.cancelled = false
            p.pressesSeen = p.pressesBegun
            setHover(p, null, 0f, 0f)
            p.wasPressed = false
            return
        }
        if (!p.observed && p.kind != Pointer.Kind.GAZE) return
        val cap = p.capture
        if (cap != null && p.mode == Pointer.Mode.TOUCH) {
            // Keep talking to the window we pressed even if the pointer slides off it.
            val h = cap.geometry.hit(p.origin, p.dir)
            if (h != null) { p.hoverU = h.u; p.hoverV = h.v; p.hitT = h.t }
        } else if (cap == null) {
            val hit = hitTest(p.origin, p.dir)
            if (hit != null) setHover(p, hit.first, hit.second.u, hit.second.v).also { p.hitT = hit.second.t }
            else setHover(p, null, 0f, 0f)
        }
        val begun = p.pressesBegun
        val edge = PressEdge.of(p.pressed, p.wasPressed, begun, p.pressesSeen)
        if (edge == PressEdge.Kind.TAP || (edge == PressEdge.Kind.PRESS && (p.touching || p.kind == Pointer.Kind.GAZE)))
            p.lastPressMs = SystemClock.uptimeMillis()
        when (edge) {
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
        if (p.kind == Pointer.Kind.GAZE && !gazeHovers) return
        if (panel.nearHoverOnly && !p.touching) {
            // Was hovering it with a fingertip and drew back: the page sees the pointer leave, once.
            if (p.hovered) {
                val host = panel.host; val x = p.lastHoverX; val y = p.lastHoverY
                post(Runnable { Injector.hover(host, MotionEvent.ACTION_HOVER_EXIT, x, y) })
                p.hovered = false
            }
            return
        }
        // Both hands over one window: it shows the hover of the hand nearer touching it (a window has one hover).
        val other = if (p === left) right else if (p === right) left else null
        if (other != null && other.active && other.hoverPanel === panel && other.touchGlow > p.touchGlow) return
        val (x, y) = px(panel, u, v)
        if (!p.hovered) {
            p.hovered = true
            val host = panel.host
            post(Runnable { Injector.hover(host, MotionEvent.ACTION_HOVER_ENTER, x, y) })
        } else if (abs(x - p.lastHoverX) + abs(y - p.lastHoverY) > maxOf(HOVER_STILL_PX, panel.host.logicalW * HOVER_STILL_SHARE)) {
            val host = panel.host
            post(Runnable { Injector.hover(host, MotionEvent.ACTION_HOVER_MOVE, x, y) })
        } else return
        p.lastHoverX = x; p.lastHoverY = y
    }

    private fun press(p: Pointer) {
        val other = if (p === left) right else left
        val panel = p.hoverPanel ?: other.capture?.takeIf {
            p.fist && other.fist && other.pressed && other.observed && other.sampleNs == p.sampleNs &&
                it.grabbable && it.resizable && it.visible && !it.closing
        } ?: return
        // A fist can only grab a movable window. It is never a fallback click on a key or dialog.
        if (p.fist && (!panel.grabbable || panel.kind == Panel.Kind.KEYBOARD)) return
        p.capture = panel
        val (x, y) = px(panel, p.hoverU, p.hoverV)
        p.pressX = x; p.pressY = y; p.lastX = x; p.lastY = y; p.moving = false
        if (panel.kind != Panel.Kind.CONTROLS && panel.kind != Panel.Kind.DOCK) {
            focused = panel
            onFocus?.let { cb -> post(Runnable { cb(panel) }) }
        }
        // A window's bar, or a closed hand anywhere on a window or the dock (never the keyboard: typing curls the
        // fingers): take hold of it.
        if (panel.grabbable && (panel.host.inGrabZone(x, y) || (p.fist && panel.kind != Panel.Kind.KEYBOARD))) {
            beginGrab(p, panel)
            return
        }
        // A fingertip on the keyboard types the key at once, and holds nothing: tap, tap, tap, with either hand.
        if (p.touching && panel.kind == Panel.Kind.KEYBOARD) {
            p.capture = null
            p.mode = Pointer.Mode.NONE
            val host = panel.host
            post(Runnable { Injector.click(host, x, y) })
            return
        }
        p.mode = Pointer.Mode.TOUCH
        // A stationary pinch is not a button press. Defer its Android event
        // until a real drag starts, so it cannot click or long-press on release.
        p.touchSent = false
        if (p.kind == Pointer.Kind.GAZE || p.touching || !p.pressed) sendDown(p,panel)
    }

    private fun sendDown(p: Pointer, panel: Panel) {
        p.touchSent = true
        p.downTime = SystemClock.uptimeMillis()
        val host = panel.host; val dt = p.downTime
        val x = p.pressX; val y = p.pressY
        post(Runnable { Injector.touch(host, MotionEvent.ACTION_DOWN, x, y, dt) })
    }

    /** [p] takes hold of [panel] where it is now (pressing on its bar, a closed hand, or one of two hands letting go). */
    private fun beginGrab(p: Pointer, panel: Panel) {
        p.mode = Pointer.Mode.GRAB
        panel.held = true
        val (yaw, pitch) = PanelGeometry.yawPitchOf(p.dir)
        p.grabYaw = VrMath.angleDiff(panel.target.yaw, yaw)
        p.grabPitch = panel.target.pitch - pitch
    }

    private fun drag(p: Pointer) {
        val panel = p.capture ?: return
        when (p.mode) {
            Pointer.Mode.GRAB -> {
                val (yaw, pitch) = PanelGeometry.yawPitchOf(p.dir)
                // Move where the window is going; what is drawn follows it smoothly (Desktop.update).
                val g = panel.target
                // Only across and up or down: the camera's guess of how far the hand is shakes, and following it
                // sent windows far away or right up close by surprise. Nearer and further are the window's buttons.
                g.yaw = yaw + p.grabYaw
                g.pitch = (pitch + p.grabPitch).coerceIn(-1.35f, 1.35f)
                onGrabMove?.invoke(panel)
            }
            Pointer.Mode.TOUCH -> {
                val (x, y) = px(panel, p.hoverU, p.hoverV)
                val slop = maxOf(14f, panel.host.logicalW * 0.012f)
                if (!p.moving && hypot(x - p.pressX, y - p.pressY) > slop) p.moving = true
                if (p.moving && hypot(x - p.lastX, y - p.lastY) > 0.5f) {
                    if (!p.touchSent) sendDown(p,panel)
                    p.lastX = x; p.lastY = y
                    val host = panel.host; val dt = p.downTime
                    post(Runnable { Injector.touch(host, MotionEvent.ACTION_MOVE, x, y, dt) })
                }
            }
            else -> {}
        }
    }

    private fun release(p: Pointer, cancel: Boolean = false) {
        val panel = p.capture
        p.capture = null
        if (panel != null) {
            when (p.mode) {
                Pointer.Mode.TOUCH -> {
                    if (!p.touchSent) { p.mode = Pointer.Mode.NONE; return }
                    p.touchSent = false
                    val x = if (p.moving) p.lastX else p.pressX
                    val y = if (p.moving) p.lastY else p.pressY
                    val host = panel.host; val dt = p.downTime
                    val action = if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP
                    post(Runnable { Injector.touch(host, action, x, y, dt) })
                }
                Pointer.Mode.GRAB, Pointer.Mode.SCALE -> {
                    // You put it here yourself: it stays here.
                    panel.userPlaced = true
                    if (p.mode == Pointer.Mode.GRAB) {
                        if (cancel) onGrabCancel?.invoke() else onGrabEnd?.invoke(panel)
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
        if (p.mode == Pointer.Mode.TOUCH && p.touchSent) {
            p.touchSent = false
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

    /** Buttons on a window bar or gamepad: scale width by [factor], and distance by [distanceFactor]. */
    fun adjust(panel: Panel?, factor: Float, distanceFactor: Float) {
        val target = panel ?: focused ?: return
        if (!target.resizable) return
        target.userPlaced = true
        val t = target.target
        t.width = (t.width * factor).coerceIn(PanelGeometry.MIN_WIDTH, minOf(PanelGeometry.MAX_WIDTH, TwoHands.widest(t.distance)))
        t.distance = (t.distance * distanceFactor).coerceIn(Motion.nearestFor(t.width), PanelGeometry.MAX_DISTANCE)
        onMoved?.let { cb -> post(Runnable { cb(target) }) }
    }

    fun setFocused(panel: Panel?) { focused = panel }

    /**
     * How far along [dir] from [origin] (the eyes) a screen you can touch is: the nearest window within reach
     * ([HandMath.Touch.REACH_M]), or null when there is none that way.
     */
    fun touchable(origin: Vec3, dir: Vec3): Float? {
        val hit = hitTest(origin, dir) ?: return null
        val kind = hit.first.kind
        if (kind == Panel.Kind.TOAST || kind == Panel.Kind.BOOT) return null
        return hit.second.t.takeIf { it <= HandMath.Touch.REACH_M }
    }

    /** Forget a window that is closing. */
    fun forget(panel: Panel) {
        if (focused === panel) focused = null
        for (p in pointers) {
            if (p.capture === panel) { cancelTouch(p); p.capture = null; p.mode = Pointer.Mode.NONE }
            if (p.hoverPanel === panel) { p.hoverPanel = null; p.hovered = false }
        }
    }
}

/**
 * Two hands on one window, as pure maths (tested without a headset). Sizes follow the angle between the hands as
 * the eyes see it, never their guessed distances, and stay within what is comfortable to look at.
 */
object TwoHands {
    /** Hands closer together than this (about 8 degrees) count as this far apart, so a small start cannot explode. */
    const val MIN_SPAN = 0.14f
    /** One two-handed move can make a window at most this many times bigger or smaller. */
    const val MAX_RATIO = 3f
    /** Turning both wrists in (or out) by this much bends (or flattens) the window: about 25 degrees. */
    const val BEND_RAD = 0.44f

    /** Angle between the hands seen from [eye], radians. */
    fun span(eye: Vec3, a: Vec3, b: Vec3): Float {
        val da = (a - eye).normalized(); val db = (b - eye).normalized()
        return kotlin.math.acos(da.dot(db).coerceIn(-1f, 1f))
    }

    /** The widest a window [distance] metres away may be: about 95 degrees of view, never wrapped round your head. */
    fun widest(distance: Float) = distance * Motion.WIDEST_PER_METRE

    /** Width for hands now [span] apart that were [startSpan] apart when the window was [startWidth] wide. */
    fun width(startWidth: Float, startSpan: Float, span: Float, distance: Float): Float {
        val ratio = (maxOf(span, MIN_SPAN * 0.5f) / maxOf(startSpan, MIN_SPAN)).coerceIn(1f / MAX_RATIO, MAX_RATIO)
        val most = minOf(PanelGeometry.MAX_WIDTH, widest(distance)).coerceAtLeast(PanelGeometry.MIN_WIDTH)
        return (startWidth * ratio).coerceIn(PanelGeometry.MIN_WIDTH, most)
    }

    /**
     * How far both hands have turned inward about the vertical since they took hold (radians, + = in, like bending
     * a sheet's edges towards you): the right hand turned left and the left hand turned right, averaged.
     * Null when a hand's turn is unknown or its knuckles point too far up or down to tell.
     */
    fun bend(left: com.staros.vr.vr.Quat?, leftStart: Float, right: com.staros.vr.vr.Quat?, rightStart: Float): Float? {
        if (left == null || right == null || leftStart.isNaN() || rightStart.isNaN()) return null
        if (!level(left) || !level(right)) return null
        return (VrMath.angleDiff(yawOf(right), rightStart) - VrMath.angleDiff(yawOf(left), leftStart)) * 0.5f
    }

    /** Which way a hand's knuckle line points in the horizontal plane (radians, counter-clockwise seen from above). */
    fun yawOf(turn: com.staros.vr.vr.Quat): Float {
        val x = turn.rotate(Vec3(1f, 0f, 0f))
        return kotlin.math.atan2(-x.z, x.x)
    }

    private fun level(turn: com.staros.vr.vr.Quat) = kotlin.math.abs(turn.rotate(Vec3(1f, 0f, 0f)).y) < 0.7f
}
