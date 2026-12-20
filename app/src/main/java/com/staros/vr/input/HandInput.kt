package com.staros.vr.input

import android.os.SystemClock
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3

/**
 * Turns tracked hands into the input router's hand pointers (GL thread, every frame):
 * - a screen within reach is touched with the fingertip, like a real one: the fingertip at the screen aims right where
 *   it is, lights up as it nears, touches on reaching the surface (drag it to scroll, draw it back to let go), and the
 *   drawn hand stops at the surface instead of going through. On the keyboard each touch types at once;
 * - point with the index and advance it to press. Pinch and move to scroll. A closed hand moves a
 *   window and two closed hands adjust its apparent size and distance;
 * - palm up and open for a moment: [onPalmUp] (opens the menu).
 * The hands are drawn smoothly between camera pictures, a little ahead to where they are by now.
 */
class HandInput internal constructor(leftPointer: Pointer, rightPointer: Pointer,
                                     private val touchable: (Vec3, Vec3) -> Float?) {
    constructor(router: InputRouter) : this(router.left, router.right, router::touchable)
    var onPalmUp: (() -> Unit)? = null
    /** How long the palm stays up before [onPalmUp]. */
    var palmMs = PALM_MS
    @Volatile var response = HandResponse.COMFORTABLE

    private class Side(val pointer: Pointer, val right: Boolean) {
        val pinchAt = OneEuro3(1.2f, 9f)
        val pinchF = Vec3()
        val steady = HandMath.SteadyPress()
        val dirNow = Vec3()
        val intent = HandIntent()
        var missed = false
        var newFrame = false
        var lastReliableNs = 0L
        // Display clock when the last fresh measurement was consumed. A 100 ms
        // frame interval plus 90 ms pipeline latency is not a 190 ms dropout.
        var lastDeliveryNs = 0L
        var anchor: Vec3? = null
        var palmAxis: Vec3? = null
        var lastPoseNs = 0L
        /** Drawn a little ahead of the last picture, where the hand is by now. */
        val lead = HandMath.Lead()
        val ahead = Vec3()
        /** Render-only hand for this frame (the last picture's, moved on by [lead]). */
        val drawn = HandPose(right)
        val holdAt = OneEuro3(1.35f, 9f)
        val dragOffset = Vec3()
        val dragAt = Vec3()
        val dragDir = Vec3()
        val holdF = Vec3()
        var palmSince = 0L
        val palmAt = Vec3()
        var palmFired = false
        var lastSeenNs = 0L
        var pose: HandPose? = null
        var overlap = false
        var recoveringUntil = 0L
        var joinedSamples = 0
        var opacity = 0f
        var lastEvidence = 0L
        var consecutive = 0
        var established = false
        val gripping get() = pointer.pressed && !pointer.touching && pointer.mode != Pointer.Mode.TOUCH
        val lifetime get() = when {
            !established -> UNCONFIRMED_NS
            gripping -> GRIP_LOST_NS
            overlap -> OVERLAP_LOST_NS
            else -> LOST_NS
        }
        /** The hand's turn, smoothed (camera points shake a little). */
        var turn: Quat? = null
        /** The index fingertip, smoothed, and its touch on a screen within reach. */
        val tipAt = OneEuro3(1.2f, 9f)
        val tipF = Vec3()
        val touch = HandMath.Touch()
        /** The fingertip is at a screen within reach (aiming and touching with it). */
        var near = false
        /** The hand as drawn: smoothed between camera pictures, and stopped at a screen it touches. */
        val shown = HandPose(right)
        val shape = DisplayShape()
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
    @Volatile var devPreview = false

    /** The last list of hands taken in (a new list comes with each camera result). */
    private var lastHands: List<HandPose>? = null

    private var generation = -1L
    fun update(tracker: HandTracker?, head: Vec3, headQ: Quat, dt: Float) {
        val now = SystemClock.elapsedRealtimeNanos()
        val dev = devHands
        dev?.forEach { it.timeNs = now }
        val sample = tracker?.sample
        val next = if (dev != null) -2L else sample?.generation ?: -1L
        if (generation != next) {
            if (generation != -1L) { lose(left); lose(right); lastHands = null }
            generation = next
        }
        val hands = dev ?: sample?.poses ?: emptyList()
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
        for (s in sides) {
            s.newFrame = false
            s.pointer.observed = false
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
                if (gap <= 0L || pose.timeNs > now || now-pose.timeNs >= LOST_NS) continue
                if (s.pose != null && gap >= s.lifetime) lose(s)
                // A stalled GL thread might never have rendered the timeout frame.
                // Invalidate its captured screen press before processing the new result.
                val late = gap > INPUT_NS || (s.lastDeliveryNs > 0L && now-s.lastDeliveryNs > INPUT_NS)
                if (s.pointer.pressed && !s.gripping && (late || pose.timeNs-s.lastReliableNs > INPUT_NS)) cancel(s)
                if (s.pose != null && (late || s.missed || s.pose?.segment != pose.segment)) {
                    interrupt(s)
                    s.joinedSamples = 0
                    s.recoveringUntil = now + if (late) 110_000_000L else 45_000_000L
                    if (late) {
                        s.lead.reset()
                        s.tipAt.reset()
                        s.pinchAt.reset()
                        s.holdAt.reset()
                    }
                }
                if (pose.reliable) s.lead.observe(HandMath.palmCentre(pose.points), pose.timeNs)
                else s.lead.reset()
                s.pose = pose
                s.lastSeenNs = pose.timeNs
                s.newFrame = true
                // Input must re-arm after any gap, but render confirmation may
                // bridge one missed observation. A single stale sample never counts twice.
                if (pose.reliable) {
                    s.consecutive = if (pose.timeNs - s.lastEvidence < UNCONFIRMED_NS) s.consecutive + 1 else 1
                    s.lastEvidence = pose.timeNs
                }
                if (s.consecutive >= 2) s.established = true
                s.overlap = false
            }
            for (s in sides) if (!s.newFrame && s.pose != null && !s.missed) interrupt(s)
            val l = left.pose
            val r = right.pose
            // Do not promote an old lost pose to a new overlap just because
            // the remaining hand passed through its previous location.
            if (left.newFrame && right.newFrame && l != null && r != null && now - minOf(l.timeNs, r.timeNs) <= LIVE_NS &&
                (HandMath.palmCentre(l.points) - HandMath.palmCentre(r.points)).length() < 0.16f) {
                left.overlap = true
                right.overlap = true
            }
        }
        val shown = ArrayList<HandPose>(2)
        for (s in sides) {
            val age = now - s.lastSeenNs
            val fresh = s.pose != null && age < s.lifetime
            if (!fresh) { if (s.pose != null || s.pointer.active) lose(s); continue }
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
            d.reliable = s.newFrame && p.reliable && age <= INPUT_NS
            d.quality = p.quality
            d.timeNs = p.timeNs; d.rawDepth = p.rawDepth
            // A new measured sample is the sole authority for gesture state and pointer motion.
            // The extrapolated pose d is never passed to hit testing or gesture recognition.
            if (s.newFrame && age in 0L..INPUT_NS && p.reliable) {
                val delta = if (s.lastPoseNs == 0L) .033f else ((p.timeNs - s.lastPoseNs) / 1e9f).coerceIn(.005f,.12f)
                if (s.joinedSamples < 3) s.joinedSamples++
                s.lastPoseNs = p.timeNs
                s.lastReliableNs = p.timeNs
                s.lastDeliveryNs = now
                s.pointer.observed = true
                s.pointer.sampleNs = p.timeNs
                if (dev && devPreview) cancel(s) else step(s, p, head, delta, now < s.recoveringUntil)
                s.missed = false
            } else {
                // A redraw is not a failed observation. Nothing can press or move
                // here. A rejected camera result still interrupts immediately.
                val timeout = now-s.lastDeliveryNs > INPUT_NS
                if ((s.newFrame || timeout) && !s.missed) interrupt(s)
                val expired = if (s.gripping) now-s.lastReliableNs > GRIP_LOST_NS else timeout
                if (expired) cancel(s)
            }
            val fade = if (s.gripping || s.overlap) 250_000_000L else 350_000_000L
            val fraction = ((s.lifetime - age).toFloat() / fade).coerceIn(0f, 1f)
            val limit = fraction*fraction*(3f-2f*fraction)
            // Start drawing immediately, but a single isolated detection cannot bloom
            // into a full hand over the following empty display frames.
            val target = if (s.established) limit else
                (.40f * ((UNCONFIRMED_NS - age) / 100_000_000f).coerceIn(0f,1f))
            s.opacity = minOf(target, s.opacity + minOf(.32f,dt.coerceAtLeast(0f)/FADE_IN_S))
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
        val speed = s.lead.speed()
        val ex0 = cx-c.x; val ey0 = cy-c.y; val ez0 = cz-c.z
        val err0 = kotlin.math.sqrt(ex0*ex0+ey0*ey0+ez0*ez0)
        val rejoin = now < s.recoveringUntil
        val speedShare = maxOf(((speed-.045f)/FAST_MOVE).coerceIn(0f,1f),
            ((err0-.004f)/.034f).coerceIn(0f,1f))
        // Ease the first correction, then chase fresh movement as soon as two
        // more measurements agree. Keep the recovery speed limit throughout.
        val normalTau = MOVE_S+(MOVE_FAST_S-MOVE_S)*speedShare
        val moveTau = when {
            !rejoin -> normalTau
            s.joinedSamples < 2 -> .028f
            s.joinedSamples == 2 -> .018f
            else -> normalTau
        }
        // Bound a correction even when a rapid direction change follows a dropped frame.
        val moveLimit = (dt.coerceAtMost(.024f)*(if (rejoin) 4.3f else 5.75f)+.001f)/maxOf(err0,.001f)
        val kMove = if (first) 1f else minOf(moveLimit,1f-kotlin.math.exp(-dt/moveTau))
        c.x += (cx - c.x) * kMove; c.y += (cy - c.y) * kMove; c.z += (cz - c.z) * kMove
        s.shape.draw(d,c,cx,cy,cz,dt,now,rejoin,s.near || s.pointer.pressed,out.points)
        // Touching a screen: the drawn hand is held back so the fingertip rests on its surface.
        var sx = 0f; var sy = 0f; var sz = 0f
        if (s.near) {
            val tip = out.points[HandMath.INDEX_TIP]
            val tx = tip.x - head.x; val ty = tip.y - head.y; val tz = tip.z - head.z
            val dist = kotlin.math.sqrt(tx * tx + ty * ty + tz * tz)
            if (dist > 1e-3f) {
                // The direct touch ray is measured. Align the visible pad to it near
                // contact without feeding a predicted position back into picking.
                val dir = s.pointer.dir
                val t = touchable(head, dir)
                if (t != null) {
                    val weight = (s.pointer.touchGlow*2.5f).coerceAtMost(1f)
                    val hit = minOf(t,dist)
                    val along = hit/dist
                    sx = tx*(along-1f)+(dir.x*hit-tx*along)*weight
                    sy = ty*(along-1f)+(dir.y*hit-ty*along)*weight
                    sz = tz*(along-1f)+(dir.z*hit-tz*along)*weight
                }
            }
        }
        val kStop = 1f - kotlin.math.exp(-dt / STOP_S)
        val st = s.stop
        st.x += (sx - st.x) * kStop; st.y += (sy - st.y) * kStop; st.z += (sz - st.z) * kStop
        for (i in 0 until HandMath.COUNT) { out.points[i].x += st.x; out.points[i].y += st.y; out.points[i].z += st.z }
        out.pinchGap = d.pinchGap; System.arraycopy(d.reach, 0, out.reach, 0, out.reach.size)
        out.recovering = now < s.recoveringUntil
        out.interrupted = s.missed || now-s.lastDeliveryNs > INPUT_NS
        out.captureMeasured = d.captureMeasured
        out.reliable = d.reliable
        out.quality = d.quality
        out.timeNs = d.timeNs; out.rawDepth = d.rawDepth
        return out
    }

    private fun interrupt(s: Side) {
        s.missed = true
        s.shape.interrupt()
        s.intent.interrupt()
        s.steady.reset()
        s.palmSince = 0L
        s.anchor = null
        s.palmAxis = null
    }

    private fun cancel(s: Side) {
        val p = s.pointer
        if (p.pressed || p.wasPressed || p.capture != null) p.cancelled = true
        p.active = false
        p.pressed = false
        p.pressesSeen = p.pressesBegun
        p.pinchPoint = null
        p.touchGlow = 0f
        p.touching = false
        p.fist = false
        s.near = false
        s.intent.reset(neutralRequired = true)
    }

    private fun lose(s: Side) {
        cancel(s)
        s.pointer.observed = false
        s.pinchAt.reset(); s.holdAt.reset(); s.steady.reset()
        s.lastPoseNs = 0L; s.lead.reset()
        s.lastReliableNs = 0L; s.lastDeliveryNs = 0L; s.anchor = null; s.palmAxis = null
        s.missed = false
        s.palmSince = 0L; s.palmFired = false
        s.pose = null
        s.consecutive = 0
        s.lastEvidence = 0L
        s.joinedSamples = 0
        s.established = false
        s.turn = null
        s.pointer.handTurn = null
        s.shape.reset()
        s.tipAt.reset(); s.smoothed = false; s.opacity = 0f
        s.overlap = false; s.recoveringUntil = 0L; s.lastSeenNs = 0L
        s.stop.x = 0f; s.stop.y = 0f; s.stop.z = 0f
    }

    private fun step(s: Side, p: HandPose, head: Vec3, dt: Float, recovering: Boolean) {
        val pts = p.points
        val now = p.timeNs
        val ptr = s.pointer
        val pp = HandMath.pinchPoint(pts)
        val centre = HandMath.palmCentre(pts)
        val travel = s.anchor?.let { centre-it }
        val speed = (travel?.length() ?: 0f) / dt
        s.anchor = centre
        // The palm can turn rapidly with almost no change of centre. During
        // that turn the thumb crossing the index is not evidence of a pinch.
        val axis = (pts[HandMath.INDEX_MCP] - pts[HandMath.PINKY_MCP]).normalized()
        val turning = s.palmAxis?.let { it.dot(axis) < .82f && (it-axis).length() > 7f*dt } ?: false
        s.palmAxis = axis
        val fast = speed > 1.25f || turning
        if (s.intent.action != HandIntent.Action.PINCH || p.pinchGap < .043f)
            s.pinchAt.filter(pp.x, pp.y, pp.z, dt, s.pinchF)
        s.holdAt.filter(centre.x, centre.y, centre.z, dt, s.holdF)
        val tip = pts[HandMath.INDEX_TIP]
        s.tipAt.filter(tip.x, tip.y, tip.z, dt, s.tipF)
        HandMath.handTurn(pts)?.let { turn ->
            s.turn = s.turn?.slerp(turn, 1f-kotlin.math.exp(-dt*TURN_RATE)) ?: turn
            ptr.handTurn = s.turn
        }
        val n = HandMath.palmNormal(pts[0],pts[5],pts[17],s.right)
        val palmUp = n.y > PALM_UP && HandMath.isOpen(pts) && p.pinchGap > .05f && !ptr.pressed
        if (palmUp) {
            if (fast || recovering || (centre-s.palmAt).length()>PALM_STILL_M) s.palmSince = 0L
            if (s.palmSince == 0L) { s.palmSince = now; s.palmAt.set(centre) }
            if (!s.palmFired && now-s.palmSince > palmMs*1_000_000L) { s.palmFired = true; onPalmUp?.invoke() }
            cancel(s)
            return
        }
        s.palmSince = 0L; s.palmFired = false

        val tipDir = HandMath.pointerDir(head,s.tipF)
        val surface = touchable(head,tipDir)
        val past = surface?.let { (s.tipF-head).length()-it }
        // A brisk straight reach can cross a nearby screen between samples.
        // Carry only the prior in-front evidence. Still require fresh, stable
        // contact after the reach and reject sideways sweeps and jumps.
        val approaching = fast && !turning && speed <= 3.1f && travel != null &&
            travel.dot(tipDir) > (if (speed>2.2f) .99f else .96f) * travel.length()
        val action = s.intent.update(p,HandMath.pointerDir(head,pp),past,fast,recovering,response,approaching,head)
        if (action == HandIntent.Action.CANCEL) { cancel(s); return }
        if (s.intent.closingPinch && ptr.active && !ptr.pressed) {
            // Closing a finger changes both the tip and the midpoint. Keep the
            // last measured aim through confirmation, including the first frame
            // that stops pointing. A pending pinch cannot press anything.
            s.steady.update(ptr.dir,false,now,s.dirNow)
            return
        }
        val contact = action == HandIntent.Action.CONTACT
        val tap = action == HandIntent.Action.TAP
        val wasDown = ptr.pressed
        val wasTouch = ptr.touching
        val holding = s.intent.held
        s.near = contact || (!holding && past != null && p.reach[0] >= HandMath.Touch.POINTING &&
            past > -HandMath.Touch.NEAR_M)
        ptr.origin.set(head)
        ptr.active = true
        ptr.pressed = holding
        ptr.fist = action == HandIntent.Action.FIST
        // A release stays on its original input path for this final sample.
        ptr.touching = if (wasDown && !holding) wasTouch else s.near
        if (tap) ptr.pressesBegun++
        val indexAim = s.intent.indexAim
        if (indexAim != null) {
            ptr.dir.set(indexAim)
            ptr.pinchPoint = s.tipF
            ptr.touchGlow = 1f
            s.steady.update(indexAim,false,now,s.dirNow)
        } else if (ptr.touching || (!holding && s.intent.pointing)) {
            // A pinch may start over a close control such as the dock. Keep
            // its actual hover ray in the same history as distant pointing.
            s.steady.update(tipDir,false,now,s.dirNow)
            ptr.dir.set(tipDir)
            ptr.touchGlow = if (contact) 1f else if (ptr.touching) s.touch.glow(past ?: -.2f) else 0f
            ptr.pinchPoint = s.tipF
        } else {
            val pinching = action == HandIntent.Action.PINCH
            val lookBack = when {
                tap -> (now-s.intent.tapStart).coerceIn(0L,MAX_TAP_BACK_NS)
                pinching -> (now-s.intent.tapStart+1L).coerceIn(0L,MAX_TAP_BACK_NS+1L)
                else -> MAX_TAP_BACK_NS
            }
            val formingFist = p.reach.all { it < 1.15f }
            val anchor = if (ptr.fist || formingFist) s.holdF else s.pinchF
            s.steady.update(HandMath.pointerDir(head,anchor),holding || tap,now,s.dirNow,lookBack)
            // Finger closure changes the pinch midpoint by centimetres even when
            // the palm is perfectly still. Select at pre-closure aim, then carry that
            // point by the measured palm translation, including during release.
            if (pinching) {
                if (!wasDown || s.dragDir.length() < .5f || (recovering && s.missed)) {
                    val start = if (wasDown) ptr.dir else s.dirNow
                    val radius = (s.pinchF-head).length()
                    s.dragOffset.set(head+start*radius-s.holdF)
                }
                s.dragAt.set(s.holdF+s.dragOffset)
                s.dragDir.set(HandMath.pointerDir(head,s.dragAt))
                ptr.dir.set(s.dragDir)
                // World interactions and two-hand scaling still use the physical pinch.
                ptr.pinchPoint = s.pinchF
            } else {
                ptr.dir.set(s.dirNow)
                ptr.pinchPoint = anchor
            }
            ptr.touchGlow = 0f
        }
    }

    companion object {
        private const val UNCONFIRMED_NS = 235_000_000L
        const val INPUT_NS = 145_000_000L
        const val LIVE_NS = 180_000_000L
        const val LOST_NS = 600_000_000L
        const val OVERLAP_LOST_NS = 1_100_000_000L
        const val GRIP_LOST_NS = 1_300_000_000L
        /** A hand found fades in over this long. */
        const val FADE_IN_S = 0.075f
        /** A closed hand grabs after this long (a quick bend of the finger to tap is not a grab). */
        const val FIST_HOLD_NS = 350_000_000L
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
        const val MOVE_S = 0.049f
        const val MOVE_FAST_S = 0.0055f
        /** The hand's speed (m/s) counted as fast. */
        const val FAST_MOVE = .79f
        /** Time constant for stopping the rendered hand against a screen. */
        const val STOP_S = 0.03f
    }
}
