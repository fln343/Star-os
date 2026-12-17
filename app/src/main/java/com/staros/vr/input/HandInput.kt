package com.staros.vr.input

import android.os.SystemClock
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3

/**
 * Turns tracked hands into the input router's hand pointers (GL thread, every frame):
 * - the pointer goes from the eyes through the point between the thumb and index fingertips, so its dot sits under
 *   your fingers as you see them; push the pointing hand forward a little (like pressing a real button) or pinch
 *   (thumb and index together) = press: press and let go clicks, press and move drags (a slider, a page, a window
 *   by its bar), two pinching hands on one window resize it (apart = bigger, together = smaller); a closed hand grabs;
 * - palm up and open for a moment: [onPalmUp] (opens the menu).
 * The one-euro filter keeps the ray still when the hand is still, and [HandMath.SteadyPress] keeps a pinch from
 * nudging it.
 */
class HandInput(private val router: InputRouter) {
    var onPalmUp: (() -> Unit)? = null
    /** How long the palm stays up before [onPalmUp]. */
    var palmMs = PALM_MS

    private class Side(val pointer: Pointer, val right: Boolean) {
        val pinchAt = OneEuro3(1.2f, 0.03f)
        val pinchF = Vec3()
        val steady = HandMath.SteadyPress()
        val dirNow = Vec3()
        val push = HandMath.PushPress()
        val flick = HandMath.IndexFlick()
        /** When the hand closed (a fist grabs only once held a moment; a quick bend of the finger is a tap). */
        var fistSince = 0L
        var lastPoseNs = 0L
        /** Drawn a little ahead of the last picture, where the hand is by now. */
        val lead = HandMath.Lead()
        val ahead = Vec3()
        /** The hand as drawn and used this frame (the last picture's, moved on by [lead]). */
        val drawn = HandPose(right)
        val pinch = HandMath.Pinch()
        val grip = HandMath.Grip()
        val holdAt = OneEuro3(1.2f, 0.03f)
        val holdF = Vec3()
        /** What the current press began as: a closed hand grabs, a pinch clicks (or grabs a window's bar). */
        var pressFist = false
        var palmSince = 0L
        val palmAt = Vec3()
        var palmFired = false
        var lastSeenNs = 0L
        var pose: HandPose? = null
        /** The hand's turn, smoothed (camera points shake a little). */
        var turn: Quat? = null
    }

    private val left = Side(router.left, right = false)
    private val right = Side(router.right, right = true)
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
        if (hands !== lastHands) {
            lastHands = hands
            take(hands, now)
        }
        val shown = ArrayList<HandPose>(2)
        for (s in arrayOf(left, right)) {
            val fresh = s.pose != null && now - s.lastSeenNs < LOST_NS
            if (!fresh) { lose(s); continue }
            val p = s.pose!!
            // Moved on to where the hand is by now (the picture is some tens of milliseconds old).
            s.lead.offset(now, s.ahead)
            val d = s.drawn
            for (i in 0 until HandMath.COUNT) d.points[i].set(p.points[i] + s.ahead)
            d.pinchGap = p.pinchGap; System.arraycopy(p.reach, 0, d.reach, 0, d.reach.size)
            d.timeNs = p.timeNs; d.rawDepth = p.rawDepth
            shown.add(d)
            step(s, d, head, headQ, dt, now)
        }
        visible = shown
    }

    /** A new camera result: each hand to the side it belongs to (see [HandSides]), the same hand never drawn twice. */
    private fun take(hands: List<HandPose>, now: Long) {
        if (hands.isEmpty()) return
        val fresh = { s: Side -> s.pose != null && now - s.lastSeenNs < LOST_NS }
        val centres = hands.map { HandMath.palmCentre(it.points) }
        val sides = HandSides.assign(
            left.pose?.takeIf { fresh(left) }?.let { HandMath.palmCentre(it.points) },
            right.pose?.takeIf { fresh(right) }?.let { HandMath.palmCentre(it.points) },
            centres, hands.map { it.right })
        for ((i, pose) in hands.withIndex()) {
            val s = when (sides[i]) { HandSides.LEFT -> left; HandSides.RIGHT -> right; else -> continue }
            if (s.pose !== pose) s.lead.observe(centres[i], pose.timeNs)
            s.pose = pose; s.lastSeenNs = pose.timeNs
        }
    }

    private fun lose(s: Side) {
        s.pointer.active = false
        s.pointer.pressed = false
        s.pointer.pinchPoint = null
        s.pinchAt.reset(); s.holdAt.reset(); s.steady.reset(); s.push.reset(); s.flick.reset(); s.fistSince = 0L
        s.lastPoseNs = 0L; s.lead.reset()
        s.pinch.reset(); s.grip.reset(); s.pressFist = false
        s.pointer.fist = false
        s.palmSince = 0L; s.palmFired = false
        s.pose = null
        s.turn = null
        s.pointer.handTurn = null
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
        val nowMs = SystemClock.uptimeMillis()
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
        // A closed hand grabs once it has been closed a moment: bending the finger quickly to tap is not a grab.
        val closed = s.grip.update(p.reach)
        if (!closed) s.fistSince = 0L else if (s.fistSince == 0L) s.fistSince = nowNs
        val fist = closed && (ptr.pressed && s.pressFist || nowNs - s.fistSince >= FIST_HOLD_NS)
        // Taps, once per camera picture: the pointing hand pushed forward a little, or the index straightened quickly.
        var tap = false
        var tapBack = 150_000_000L
        if (p.timeNs != s.lastPoseNs) {
            s.lastPoseNs = p.timeNs
            val was = s.push.pressed
            s.push.update(p.rawDepth, HandMath.pointerDir(head, pp), p.timeNs)
            if (s.push.pressed && !was) { tap = true; tapBack = (nowNs - s.push.startNs).coerceIn(0L, 500_000_000L) }
            if (s.flick.update(p.reach[0], HandMath.othersCurled(p.reach), p.timeNs)) tap = true
        }
        if (pinched || fist) { s.push.reset(); s.flick.reset(); tap = false }
        // Holding (to drag a page, a slider, a screen's bar) is a pinch, or a fist held on something.
        val holding = pinched || fist
        // A press is a grab when it starts as a closed hand (or a pinch made while the other fingers are curled in).
        if (holding && !ptr.pressed) s.pressFist = fist || (pinched && HandMath.othersCurled(p.reach))
        if (!holding) s.pressFist = false
        val hold = HandMath.palmCentre(pts); s.holdAt.filter(hold.x, hold.y, hold.z, dt, s.holdF)
        // From the eyes through the point between thumb and index: what is under your fingers is what you press.
        // A tap takes its aim from before the finger or hand moved to make it.
        val lookBack = if (tap) tapBack else 120_000_000L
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
        /** A hand not seen for this long is gone. */
        const val LOST_NS = 350_000_000L
        /** A closed hand grabs after this long (a quick bend of the finger to tap is not a grab). */
        const val FIST_HOLD_NS = 350_000_000L
        const val PALM_MS = 1100L
        /** Palm facing this nearly straight up (its normal's height). */
        const val PALM_UP = 0.85f
        /** The hand moving more than this while palm up starts the wait again: a still, deliberate gesture only. */
        const val PALM_STILL_M = 0.06f
        /** How fast the smoothed hand turn follows the camera's (per second). */
        const val TURN_RATE = 18f
    }
}
