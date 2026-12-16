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
        var lastPoseNs = 0L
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

    fun update(tracker: HandTracker?, head: Vec3, headQ: Quat, dt: Float) {
        val now = SystemClock.elapsedRealtimeNanos()
        val dev = devHands
        dev?.forEach { it.timeNs = now }
        val hands = dev ?: tracker?.latest ?: emptyList()
        val shown = ArrayList<HandPose>(2)
        for (s in arrayOf(left, right)) {
            val pose = hands.firstOrNull { it.right == s.right }
            if (pose != null) { s.pose = pose; s.lastSeenNs = pose.timeNs }
            val fresh = s.pose != null && now - s.lastSeenNs < LOST_NS
            if (!fresh) { lose(s); continue }
            val p = s.pose!!
            shown.add(p)
            step(s, p, head, headQ, dt, now)
        }
        visible = shown
    }

    private fun lose(s: Side) {
        s.pointer.active = false
        s.pointer.pressed = false
        s.pointer.pinchPoint = null
        s.pinchAt.reset(); s.holdAt.reset(); s.steady.reset(); s.push.reset(); s.lastPoseNs = 0L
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
        val fist = s.grip.update(p.reach)
        // Pushing forward: once per camera picture, from its raw distance guess. A pinch or a closed hand takes over.
        if (p.timeNs != s.lastPoseNs) {
            s.lastPoseNs = p.timeNs
            s.push.update(p.rawDepth, HandMath.pointerDir(head, pp), p.timeNs)
        }
        if (pinched || fist) s.push.reset()
        val pushed = s.push.pressed
        val holding = pinched || fist || pushed
        // A press is a grab when it starts as a closed hand (or a pinch made while the other fingers are curled in).
        if (holding && !ptr.pressed) s.pressFist = fist || (pinched && HandMath.othersCurled(p.reach))
        if (!holding) s.pressFist = false
        val hold = HandMath.palmCentre(pts); s.holdAt.filter(hold.x, hold.y, hold.z, dt, s.holdF)
        // From the eyes through the point between thumb and index: what is under your fingers is what you press.
        // A push takes its aim from when the hand was still, before it went forward.
        val lookBack = if (pushed && !ptr.pressed) (nowNs - s.push.startNs).coerceIn(0L, 500_000_000L) else 120_000_000L
        s.steady.update(HandMath.pointerDir(head, s.pinchF), holding, nowNs, s.dirNow, lookBack)
        ptr.origin.set(head)
        ptr.dir.set(s.dirNow)
        ptr.pressed = holding
        ptr.fist = s.pressFist
        // Where the hand holds: between the pinching fingertips, or the palm of a closed hand.
        ptr.pinchPoint = if (s.pressFist) s.holdF.copy3() else s.pinchF.copy3()
        ptr.active = true
    }

    companion object {
        /** A hand not seen for this long is gone. */
        const val LOST_NS = 220_000_000L
        const val PALM_MS = 1100L
        /** Palm facing this nearly straight up (its normal's height). */
        const val PALM_UP = 0.85f
        /** The hand moving more than this while palm up starts the wait again: a still, deliberate gesture only. */
        const val PALM_STILL_M = 0.06f
        /** How fast the smoothed hand turn follows the camera's (per second). */
        const val TURN_RATE = 18f
    }
}
