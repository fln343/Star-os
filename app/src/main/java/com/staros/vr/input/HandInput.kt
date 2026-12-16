package com.staros.vr.input

import android.os.SystemClock
import com.staros.vr.panel.Desktop
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3

/**
 * Turns tracked hands into the input router's hand pointers (GL thread, every frame):
 * - far: a ray from the shoulder through the hand; pinch = press, so pinch-release clicks,
 *   pinch-drag scrolls, pinch on a window bar moves it, push/pull changes its distance,
 *   two pinching hands on one window resize it;
 * - near: the index fingertip touches windows directly (the keyboard, when it is close);
 * - palm up and open for a moment: [onPalmUp] (opens the menu).
 * The one-euro filter keeps the ray still when the hand is still.
 */
class HandInput(private val router: InputRouter, private val desktop: Desktop) {
    var onPalmUp: (() -> Unit)? = null
    /** How long the palm stays up before [onPalmUp]. */
    var palmMs = PALM_MS

    private class Side(val pointer: Pointer, val right: Boolean) {
        val aim = OneEuro3(1.0f, 0.03f)
        val pinchAt = OneEuro3(1.2f, 0.03f)
        val tip = OneEuro3(1.5f, 0.05f)
        val aimF = Vec3(); val pinchF = Vec3(); val tipF = Vec3()
        val pinch = HandMath.Pinch()
        val grip = HandMath.Grip()
        val holdAt = OneEuro3(1.2f, 0.03f)
        val holdF = Vec3()
        /** What the current press began as: a closed hand grabs, a pinch clicks (or grabs a window's bar). */
        var pressFist = false
        var poking = false
        var palmSince = 0L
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
            step(s, p, head, headQ, dt)
        }
        visible = shown
    }

    private fun lose(s: Side) {
        s.pointer.active = false
        s.pointer.pressed = false
        s.pointer.pinchPoint = null
        s.aim.reset(); s.pinchAt.reset(); s.tip.reset(); s.holdAt.reset()
        s.pinch.reset(); s.grip.reset(); s.pressFist = false
        s.pointer.fist = false
        s.poking = false
        s.palmSince = 0L; s.palmFired = false
        s.pose = null
        s.turn = null
        s.pointer.handTurn = null
    }

    private fun step(s: Side, p: HandPose, head: Vec3, headQ: Quat, dt: Float) {
        val pts = p.points
        val a = HandMath.aimPoint(pts); s.aim.filter(a.x, a.y, a.z, dt, s.aimF)
        val pp = HandMath.pinchPoint(pts); s.pinchAt.filter(pp.x, pp.y, pp.z, dt, s.pinchF)
        val t = pts[HandMath.INDEX_TIP]; s.tip.filter(t.x, t.y, t.z, dt, s.tipF)
        val sh = HandMath.shoulder(head, headQ.yaw(), s.right)
        val ptr = s.pointer
        HandMath.handTurn(pts)?.let { now ->
            val was = s.turn
            s.turn = if (was == null) now else was.slerp(now, 1f - kotlin.math.exp(-dt * TURN_RATE))
            ptr.handTurn = s.turn
        }

        // Palm up and open: the menu. No clicking while the palm faces up.
        val n = HandMath.palmNormal(pts[HandMath.WRIST], pts[HandMath.INDEX_MCP], pts[HandMath.PINKY_MCP], s.right)
        val palmUp = n.y > 0.72f && HandMath.isOpen(pts) && p.pinchGap > 0.05f
        val nowMs = SystemClock.uptimeMillis()
        if (palmUp) {
            if (s.palmSince == 0L) s.palmSince = nowMs
            if (!s.palmFired && nowMs - s.palmSince > palmMs) { s.palmFired = true; onPalmUp?.invoke() }
            ptr.active = false; ptr.pressed = false
            return
        }
        s.palmSince = 0L; s.palmFired = false

        val pinched = s.pinch.update(p.pinchGap)
        val fist = s.grip.update(p.reach)
        val holding = pinched || fist
        // Near: is the fingertip at a window's surface? Only windows within arm's reach can be touched.
        val tipDir = (s.tipF - sh).normalized()
        val reachTip = (s.tipF - sh).length()
        val near = if (!holding && ptr.capture == null || s.poking) desktop.hit(sh, tipDir)?.takeIf { it.second.t < POKE_REACH_M } else null
        val gap = if (near != null) near.second.t - reachTip else Float.MAX_VALUE
        if (!holding && (s.poking || gap < POKE_HOVER_M)) {
            // Touch mode: the ray goes through the fingertip; pressing = the tip reaching the surface.
            if (s.poking && gap > POKE_RELEASE_M) s.poking = false
            else if (!s.poking && gap < POKE_PRESS_M) s.poking = true
            ptr.origin.set(sh); ptr.dir.set(tipDir)
            ptr.pressed = s.poking
            ptr.fist = false
            ptr.pinchPoint = null
            ptr.active = true
            return
        }
        s.poking = false
        // A press is a grab when it starts as a closed hand (or a pinch made while the other fingers are curled in).
        if (holding && !ptr.pressed) s.pressFist = fist || HandMath.othersCurled(p.reach)
        if (!holding) s.pressFist = false
        val hold = HandMath.palmCentre(pts); s.holdAt.filter(hold.x, hold.y, hold.z, dt, s.holdF)
        ptr.origin.set(sh)
        ptr.dir.set((s.aimF - sh).normalized())
        ptr.pressed = holding
        ptr.fist = s.pressFist
        // Where the hand holds: between the pinching fingertips, or the palm of a closed hand.
        ptr.pinchPoint = if (s.pressFist) s.holdF.copy3() else s.pinchF.copy3()
        ptr.active = true
    }

    companion object {
        /** A hand not seen for this long is gone. */
        const val LOST_NS = 220_000_000L
        const val PALM_MS = 600L
        /** How fast the smoothed hand turn follows the camera's (per second). */
        const val TURN_RATE = 18f
        /** Only windows nearer than this (from the shoulder) can be touched with a fingertip. */
        const val POKE_REACH_M = 0.75f
        /** Fingertip this close in front of a window: aim with the fingertip. */
        const val POKE_HOVER_M = 0.06f
        /** ...this close (or through it): touching. */
        const val POKE_PRESS_M = 0.008f
        /** ...pulled back this far: not touching any more. */
        const val POKE_RELEASE_M = 0.02f
    }
}
