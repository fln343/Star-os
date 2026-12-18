package com.staros.vr.input

import android.os.SystemClock
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3

/**
 * Turns tracked hands into the input router's hand pointers (GL thread, every frame):
 * - a screen within reach is touched with the fingertip, like a real one: the fingertip at the screen aims right where
 *   it is, lights up as it nears, touches on reaching the surface (drag it to scroll, draw it back to let go), and the
 *   drawn hand stops at the surface instead of going through. On the keyboard each touch types at once;
 * - a screen further away is pointed at from the eyes through the point between thumb and index: pinch (thumb and
 *   index together) = press and hold (drag a page, a slider, a window by its bar), push the pointing hand forward a
 *   little = a click; two pinching hands on one window resize it; a closed hand held a moment grabs;
 * - palm up and open for a moment: [onPalmUp] (opens the menu).
 * The hands are drawn smoothly between camera pictures, a little ahead to where they are by now.
 */
class HandInput internal constructor(leftPointer: Pointer, rightPointer: Pointer,
                                     private val touchable: (Vec3, Vec3) -> Float?) {
    constructor(router: InputRouter) : this(router.left, router.right, router::touchable)
    var onPalmUp: (() -> Unit)? = null
    /** How long the palm stays up before [onPalmUp]. */
    var palmMs = PALM_MS

    private class Side(val pointer: Pointer, val right: Boolean) {
        val pinchAt = OneEuro3(1.2f, 7f)
        val pinchF = Vec3()
        val steady = HandMath.SteadyPress()
        val dirNow = Vec3()
        val push = HandMath.PushPress()
        /** The index straightened quickly from bent (the other fingers curled): a tap. */
        val flick = HandMath.IndexFlick()
        /** When the hand closed (a fist grabs only once held a moment; a quick bend of the finger is a tap). */
        var fistSince = 0L
        var openedNs = 0L
        var lastPoseNs = 0L
        /** Drawn a little ahead of the last picture, where the hand is by now. */
        val lead = HandMath.Lead()
        val ahead = Vec3()
        /** The hand as drawn and used this frame (the last picture's, moved on by [lead]). */
        val drawn = HandPose(right)
        val pinch = HandMath.Pinch()
        val grip = HandMath.Grip()
        val holdAt = OneEuro3(1.2f, 7f)
        val holdF = Vec3()
        /** What the current press began as: a closed hand grabs, a pinch clicks (or grabs a window's bar). */
        var pressFist = false
        var palmSince = 0L
        val palmAt = Vec3()
        var palmFired = false
        var lastSeenNs = 0L
        var pose: HandPose? = null
        var overlap = false
        var recoveringUntil = 0L
        var opacity = 0f
        val gripping get() = pointer.pressed && !pointer.touching && pointer.mode != Pointer.Mode.TOUCH
        val lifetime get() = when {
            gripping -> GRIP_LOST_NS
            overlap -> OVERLAP_LOST_NS
            else -> LOST_NS
        }
        /** The hand's turn, smoothed (camera points shake a little). */
        var turn: Quat? = null
        /** The index fingertip, smoothed, and its touch on a screen within reach. */
        val tipAt = OneEuro3(1.2f, 7f)
        val tipF = Vec3()
        val touch = HandMath.Touch()
        /** The fingertip is at a screen within reach (aiming and touching with it). */
        var near = false
        /** The hand as drawn: smoothed between camera pictures, and stopped at a screen it touches. */
        val shown = HandPose(right)
        val rel = Array(HandMath.COUNT) { Vec3() }
        val centreSm = Vec3()
        var smoothed = false
        val stop = Vec3()
    }

    private val left = Side(leftPointer, right = false)
    private val right = Side(rightPointer, right = true)
    private val sides = arrayOf(left, right)
    /** Hands to draw (null when not seen lately). */
    @Volatile var visible: List<HandPose> = emptyList()
        private set

    /** Debug builds: hands placed from adb (the emulator has no hand tracking). Always seen while set. */
    @Volatile var devHands: List<HandPose>? = null

    /** The last list of hands taken in (a new list comes with each camera result). */
    private var lastHands: List<HandPose>? = null

    fun update(tracker: HandTracker?, head: Vec3, headQ: Quat, dt: Float) {
        val now = SystemClock.elapsedRealtimeNanos()
        val dev = devHands
        dev?.forEach { it.timeNs = now }
        val hands = dev ?: tracker?.latest ?: emptyList()
        advance(hands, head, headQ, dt, now, dev != null, dev != null || tracker != null)
    }

    private val devTracks = HandSides.Tracks()

    internal fun advance(hands: List<HandPose>, head: Vec3, headQ: Quat, dt: Float, now: Long,
                         dev: Boolean = false, enabled: Boolean = true) {
        if (!enabled) {
            lose(left)
            lose(right)
            lastHands = null
            visible = emptyList()
            return
        }
        if (dev || hands !== lastHands) {
            lastHands = hands
            val mapped = if (dev) devTracks.match(hands.map { it.points }, hands.map { it.right }, now) else null
            for ((i, pose) in hands.withIndex()) {
                val s = when (mapped?.get(i) ?: if (pose.right) HandSides.RIGHT else HandSides.LEFT) {
                    HandSides.LEFT -> left
                    HandSides.RIGHT -> right
                    else -> continue
                }
                val gap = pose.timeNs - s.lastSeenNs
                if (s.pose != null && gap <= 0L) continue
                if (gap >= s.lifetime) lose(s)
                if (gap > LIVE_NS) {
                    // Never turn the jump across a gap into a throw, push, flick or menu gesture.
                    s.lead.reset()
                    s.push.reset()
                    s.flick.reset()
                    s.steady.reset()
                    s.palmSince = 0L
                    s.openedNs = 0L
                    if (!s.gripping) s.fistSince = 0L
                    if (s.pose != null) s.recoveringUntil = now + 110_000_000L
                }
                s.lead.observe(HandMath.palmCentre(pose.points), pose.timeNs)
                s.pose = pose
                s.lastSeenNs = pose.timeNs
                s.overlap = false
            }
            val l = left.pose
            val r = right.pose
            if (l != null && r != null && now - minOf(l.timeNs, r.timeNs) <= LIVE_NS &&
                (HandMath.palmCentre(l.points) - HandMath.palmCentre(r.points)).length() < 0.16f) {
                left.overlap = true
                right.overlap = true
            }
        }
        val shown = ArrayList<HandPose>(2)
        for (s in sides) {
            val age = now - s.lastSeenNs
            val fresh = s.pose != null && age < s.lifetime
            if (!fresh) { lose(s); continue }
            val p = s.pose!!
            // Moved on to where the hand is by now (the picture is some tens of milliseconds old).
            s.lead.offset(now, s.ahead)
            val d = s.drawn
            for (i in 0 until HandMath.COUNT) {
                d.points[i].x = p.points[i].x + s.ahead.x
                d.points[i].y = p.points[i].y + s.ahead.y
                d.points[i].z = p.points[i].z + s.ahead.z
            }
            d.pinchGap = p.pinchGap; System.arraycopy(p.reach, 0, d.reach, 0, d.reach.size)
            d.captureMeasured = p.captureMeasured
            d.timeNs = p.timeNs; d.rawDepth = p.rawDepth
            // Coast briefly, then freeze only a pre-existing grip. No clicks, new
            // grabs or long screen presses from stale points.
            if (age <= LIVE_NS) step(s, d, head, headQ, dt, now)
            else if (!s.gripping) {
                s.pointer.active = false
                s.pointer.pressed = false
                s.pointer.pinchPoint = null
                s.pointer.touchGlow = 0f
                s.pointer.touching = false
                s.pointer.fist = false
                s.near = false
            }
            val fade = if (s.gripping || s.overlap) 250_000_000L else 350_000_000L
            val limit = ((s.lifetime - age).toFloat() / fade).coerceIn(0f, 1f)
            s.opacity = minOf(limit, s.opacity + dt / FADE_IN_S)
            shown.add(draw(s, d, head, dt, now).also { it.alpha = s.opacity })
        }
        visible = shown
    }

    /**
     * The hand as drawn: its fingers follow the camera smoothly (no jumps from one picture to the next), and a
     * fingertip touching a screen stops at its surface (the hand never goes through it).
     */
    private fun draw(s: Side, d: HandPose, head: Vec3, dt: Float, now: Long): HandPose {
        val out = s.shown
        val pts = d.points
        val cx = (pts[HandMath.WRIST].x + pts[HandMath.INDEX_MCP].x + pts[HandMath.MIDDLE_MCP].x + pts[HandMath.PINKY_MCP].x) * 0.25f
        val cy = (pts[HandMath.WRIST].y + pts[HandMath.INDEX_MCP].y + pts[HandMath.MIDDLE_MCP].y + pts[HandMath.PINKY_MCP].y) * 0.25f
        val cz = (pts[HandMath.WRIST].z + pts[HandMath.INDEX_MCP].z + pts[HandMath.MIDDLE_MCP].z + pts[HandMath.PINKY_MCP].z) * 0.25f
        // Smoothing that adapts, as a real hand would feel: steady when the hand is still (the camera's shake is
        // hidden), quick when it moves (no lag behind a fast move or a hand closing).
        val first = !s.smoothed
        s.smoothed = true
        val c = s.centreSm
        val moveTau = if (now < s.recoveringUntil) 0.045f else MOVE_S + (MOVE_FAST_S - MOVE_S) * (s.lead.speed() / FAST_MOVE).coerceIn(0f, 1f)
        val kMove = if (first) 1f else 1f - kotlin.math.exp(-dt / moveTau)
        c.x += (cx - c.x) * kMove; c.y += (cy - c.y) * kMove; c.z += (cz - c.z) * kMove
        for (i in 0 until HandMath.COUNT) {
            val r = s.rel[i]
            val ex = pts[i].x - cx - r.x; val ey = pts[i].y - cy - r.y; val ez = pts[i].z - cz - r.z
            val err = kotlin.math.sqrt(ex * ex + ey * ey + ez * ez)
            val tau = if (now < s.recoveringUntil) 0.038f else SHAPE_S + (SHAPE_FAST_S - SHAPE_S) * (err / FAST_SHAPE).coerceIn(0f, 1f)
            val k = if (first) 1f else 1f - kotlin.math.exp(-dt / tau)
            r.x += ex * k; r.y += ey * k; r.z += ez * k
            out.points[i].x = c.x + r.x; out.points[i].y = c.y + r.y; out.points[i].z = c.z + r.z
        }
        // Touching a screen: the drawn hand is held back so the fingertip rests on its surface.
        var sx = 0f; var sy = 0f; var sz = 0f
        if (s.near) {
            val tip = out.points[HandMath.INDEX_TIP]
            val tx = tip.x - head.x; val ty = tip.y - head.y; val tz = tip.z - head.z
            val dist = kotlin.math.sqrt(tx * tx + ty * ty + tz * tz)
            if (dist > 1e-3f) {
                val dir = Vec3(tx / dist, ty / dist, tz / dist)
                val t = touchable(head, dir)
                if (t != null && dist > t) { val past = dist - t; sx = -dir.x * past; sy = -dir.y * past; sz = -dir.z * past }
            }
        }
        val kStop = 1f - kotlin.math.exp(-dt / STOP_S)
        val st = s.stop
        st.x += (sx - st.x) * kStop; st.y += (sy - st.y) * kStop; st.z += (sz - st.z) * kStop
        for (i in 0 until HandMath.COUNT) { out.points[i].x += st.x; out.points[i].y += st.y; out.points[i].z += st.z }
        out.pinchGap = d.pinchGap; System.arraycopy(d.reach, 0, out.reach, 0, out.reach.size)
        out.recovering = now < s.recoveringUntil
        out.captureMeasured = d.captureMeasured
        out.timeNs = d.timeNs; out.rawDepth = d.rawDepth
        return out
    }

    private fun lose(s: Side) {
        s.pointer.active = false
        s.pointer.pressed = false
        s.pointer.pinchPoint = null
        s.pinchAt.reset(); s.holdAt.reset(); s.steady.reset(); s.push.reset(); s.flick.reset(); s.fistSince = 0L
        s.lastPoseNs = 0L; s.openedNs = 0L; s.lead.reset()
        s.pinch.reset(); s.grip.reset(); s.pressFist = false
        s.pointer.fist = false
        s.palmSince = 0L; s.palmFired = false
        s.pose = null
        s.turn = null
        s.pointer.handTurn = null
        s.tipAt.reset(); s.touch.reset(); s.near = false; s.smoothed = false; s.opacity = 0f
        s.overlap = false; s.recoveringUntil = 0L; s.lastSeenNs = 0L
        s.stop.x = 0f; s.stop.y = 0f; s.stop.z = 0f
        s.pointer.touching = false; s.pointer.touchGlow = 0f
    }

    private fun step(s: Side, p: HandPose, head: Vec3, headQ: Quat, dt: Float, nowNs: Long) {
        val pts = p.points
        val pp = HandMath.pinchPoint(pts); s.pinchAt.filter(pp.x, pp.y, pp.z, dt, s.pinchF)
        val ptr = s.pointer
        HandMath.handTurn(pts)?.let { now ->
            val was = s.turn
            s.turn = if (was == null) now else was.slerp(now, 1f - kotlin.math.exp(-dt * TURN_RATE))
            ptr.handTurn = s.turn
        }

        // Palm up, open and held still a moment: the menu. No clicking while the palm faces up. Strict, so that
        // scrolling, pressing or moving a screen never brings the menu over what you were doing by surprise.
        val n = HandMath.palmNormal(pts[HandMath.WRIST], pts[HandMath.INDEX_MCP], pts[HandMath.PINKY_MCP], s.right)
        val palmUp = n.y > PALM_UP && HandMath.isOpen(pts) && p.pinchGap > 0.05f && !ptr.pressed
        val nowMs = nowNs / 1_000_000L
        val centre = HandMath.palmCentre(pts)
        if (palmUp && s.palmSince != 0L && (centre - s.palmAt).length() > PALM_STILL_M) s.palmSince = 0L
        if (palmUp) {
            if (s.palmSince == 0L) { s.palmSince = nowMs; s.palmAt.set(centre) }
            if (!s.palmFired && nowMs - s.palmSince > palmMs) { s.palmFired = true; onPalmUp?.invoke() }
            ptr.active = false; ptr.pressed = false
            return
        }
        s.palmSince = 0L; s.palmFired = false

        val pinched = s.pinch.update(p.pinchGap, p.reach[0])
        // A closed hand grabs once it has been closed a moment (a quick bend of the finger is not a grab).
        val curled = s.grip.update(p.reach)
        // One bad picture of a fist should not force the user to grab again.
        // A release needs another open observation, not repeated renders of that picture.
        if (curled || !ptr.pressed || !s.pressFist) s.openedNs = 0L
        else if (s.openedNs == 0L) s.openedNs = p.timeNs
        val closed = curled || (s.openedNs != 0L && p.timeNs - s.openedNs < 45_000_000L)
        if (!closed) s.fistSince = 0L else if (s.fistSince == 0L) s.fistSince = nowNs
        val fist = closed && (ptr.pressed && s.pressFist || nowNs - s.fistSince >= FIST_HOLD_NS)

        // The fingertip at a screen within reach: it aims right where it is and touches the screen.
        val tip = pts[HandMath.INDEX_TIP]
        s.tipAt.filter(tip.x, tip.y, tip.z, dt, s.tipF)
        val tx = s.tipF.x - head.x; val ty = s.tipF.y - head.y; val tz = s.tipF.z - head.z
        val tipDist = kotlin.math.sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-3f)
        val tipDir = Vec3(tx / tipDist, ty / tipDist, tz / tipDist)
        val surface = if (pinched || fist) null else touchable(head, tipDir)
        val past = if (surface != null) tipDist - surface else -1f
        val pointing = p.reach[0] >= HandMath.Touch.POINTING
        // Pushing the pointing finger forward presses, near a screen or far from it, whether or not the fingertip
        // reaches the screen's surface (the camera's guess of how far the hand is can fall short): the hand pushed
        // forward a little, or the index straightened quickly. Once per camera picture.
        var tap = false
        var tapBack = 0L
        if (p.timeNs != s.lastPoseNs) {
            s.lastPoseNs = p.timeNs
            if (pointing) {
                val was = s.push.pressed
                s.push.update(p.rawDepth, HandMath.pointerDir(head, pp), p.timeNs)
                if (s.push.pressed && !was) { tap = true; tapBack = (nowNs - s.push.startNs).coerceIn(0L, MAX_TAP_BACK_NS) }
            } else s.push.reset()
            if (s.flick.update(p.reach[0], HandMath.othersCurled(p.reach), p.timeNs)) { tap = true; tapBack = MAX_TAP_BACK_NS }
        }
        if (pinched || fist) { s.push.reset(); s.flick.reset(); tap = false }
        s.near = surface != null && (s.touch.down || (pointing && past > -HandMath.Touch.NEAR_M))
        if (s.near) {
            val down = s.touch.update(past, pointing)
            s.steady.reset(); s.pressFist = false
            // A push or a quick straightening short of the surface: a tap right where the fingertip is (and the
            // fingertip then reaching the surface does not press it again).
            if (tap && !down) { ptr.pressesBegun++; s.touch.block() }
            ptr.origin.set(head)
            ptr.dir.set(tipDir)
            ptr.pressed = down
            ptr.touching = true
            ptr.touchGlow = s.touch.glow(past)
            ptr.fist = false
            ptr.pinchPoint = s.tipF.copy3()
            ptr.active = true
            return
        }
        s.touch.reset()
        ptr.touching = false
        ptr.touchGlow = 0f

        // Holding (to drag a page, a slider, a screen's bar) is a pinch, or a fist held on something.
        val holding = pinched || fist
        // A press is a grab when it starts as a closed hand (or a pinch made while the other fingers are curled in).
        if (holding && !ptr.pressed) s.pressFist = fist || (pinched && HandMath.othersCurled(p.reach))
        if (!holding) s.pressFist = false
        val hold = HandMath.palmCentre(pts); s.holdAt.filter(hold.x, hold.y, hold.z, dt, s.holdF)
        // From the eyes through the point between thumb and index: what is under your fingers is what you press.
        // A press takes its aim from a moment before the hand moved to make it (never longer, or a quick next
        // press would land where you were before).
        val lookBack = if (tap) tapBack else MAX_TAP_BACK_NS
        s.steady.update(HandMath.pointerDir(head, s.pinchF), holding || tap, nowNs, s.dirNow, lookBack)
        ptr.origin.set(head)
        ptr.dir.set(s.dirNow)
        ptr.pressed = holding
        // A tap: down and up at once where you aimed (PressEdge.TAP), a click and nothing more.
        if (tap && !holding) ptr.pressesBegun++
        ptr.fist = s.pressFist
        // Where the hand holds: between the pinching fingertips, or the palm of a closed hand.
        ptr.pinchPoint = if (s.pressFist) s.holdF.copy3() else s.pinchF.copy3()
        ptr.active = true
    }

    companion object {
        const val LIVE_NS = 180_000_000L
        const val LOST_NS = 600_000_000L
        const val OVERLAP_LOST_NS = 1_100_000_000L
        const val GRIP_LOST_NS = 1_300_000_000L
        /** A hand found fades in over this long. */
        const val FADE_IN_S = 0.075f
        /** A closed hand grabs after this long (a quick bend of the finger to tap is not a grab). */
        const val FIST_HOLD_NS = 240_000_000L
        const val PALM_MS = 1100L
        /** Palm facing this nearly straight up (its normal's height). */
        const val PALM_UP = 0.85f
        /** The hand moving more than this while palm up starts the wait again: a still, deliberate gesture only. */
        const val PALM_STILL_M = 0.06f
        /** How fast the smoothed hand turn follows the camera's (per second). */
        const val TURN_RATE = 18f
        /** The most a press looks back for its aim (a quick next press must not land on the last one's spot). */
        const val MAX_TAP_BACK_NS = 100_000_000L
        /** How quickly the drawn hand follows: where it is (seconds; still .. moving fast) ... */
        const val MOVE_S = 0.035f
        const val MOVE_FAST_S = 0.008f
        /** The hand's speed (m/s) counted as fast. */
        const val FAST_MOVE = 1.0f
        /** ... its fingers' shape (still .. changing fast), a finger this far off its drawn place counting as fast ... */
        const val SHAPE_S = 0.05f
        const val SHAPE_FAST_S = 0.008f
        const val FAST_SHAPE = 0.018f
        /** ... and stopping at a screen it touches. */
        const val STOP_S = 0.03f
    }
}
