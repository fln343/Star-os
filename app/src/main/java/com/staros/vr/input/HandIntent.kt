package com.staros.vr.input

import com.staros.vr.vr.Vec3

/** All profiles require independent measured frames and a neutral hand before a new pinch. */
enum class HandResponse(val pinchMs: Long, val touchMs: Long, val dwellMs: Long,
                       val repeatMs: Long, val tapMs: Long, val pushMs: Long, val approachM: Float) {
    COMFORTABLE(25,18,90,85,165,50,.016f),
    BALANCED(21,16,75,75,150,45,.014f),
    RESPONSIVE(16,14,62,65,135,38,.012f);

    companion object {
        fun from(index: Int) = entries.getOrNull(index) ?: COMFORTABLE
    }
}

/**
 * Per-hand arbitration on camera time. Never call this from extrapolation or replay a frame.
 * A held gesture owns the pointer until a measured release or a cancellation. No transition
 * can emit a click and start a second kind of press from the same motion.
 */
internal class HandIntent {
    enum class Action { IDLE, PINCH, FIST, CONTACT, TAP, CANCEL }
    var action = Action.IDLE
        private set
    val held get() = action == Action.PINCH || action == Action.FIST || action == Action.CONTACT
    var tapStart = 0L
        private set
    private val push = HandMath.PushPress()
    private val index = IndexStroke()
    var pointing = false
        private set
    val indexAim get() = if (action==Action.TAP && index.latched) index.aim else null
    private var profile = HandResponse.COMFORTABLE
    private var ready = false
    private var openFrames = 0
    private var closeSince = 0L
    private var closeFrames = 0
    val closingPinch get() = closeFrames > 0 && !held
    private var firstClosed = 0L
    private var openSince = 0L
    private var releaseFrames = 0
    private var firstPoint = 0L
    private var bentAt = 0L
    private var bentFrames = 0
    private var pointArmed = false
    private var touchArmed = false
    private var contactSince = 0L
    private var priorPast = -1f
    private var lastTime = 0L
    private var quietUntil = 0L
    private var pushLock = false
    private var highDepth = 0f
    private var pushPendingNs = 0L
    private var frontMost = 0f
    private var initialFist = true
    private var requireOpen = false
    private val still = Vec3()
    private var dwell = 0L

    fun reset(neutralRequired: Boolean = false) {
        action = Action.IDLE
        lastTime = 0L
        quietUntil = 0L
        initialFist = !neutralRequired
        requireOpen = neutralRequired
        pushLock = false
        index.clear()
        pointing = false
        releaseFrames = 0
        openSince = 0L
        clearCandidates()
    }

    /** Keep an already captured gesture through a short interruption. Never keep a pending one. */
    fun interrupt() {
        val current = action
        reset(neutralRequired = true)
        if (current in HELD) action = current
    }

    private fun clearCandidates() {
        clearPoint()
        ready = false
        openFrames = 0
        closeSince = 0L
        closeFrames = 0
        firstClosed = 0L
        touchArmed = false
        frontMost = 0f
        contactSince = 0L
        priorPast = -1f
    }

    private fun clearPoint() {
        push.reset()
        firstPoint = 0L
        bentAt = 0L
        bentFrames = 0
        pointArmed = false
        dwell = 0L
        pushPendingNs = 0L
    }

    private fun begin(kind: Action): Action {
        action = kind
        initialFist = false
        openSince = 0L
        releaseFrames = 0
        clearCandidates()
        return kind
    }

    private fun finish(now: Long, cancel: Boolean = false): Action {
        val old = action
        begin(if (cancel) Action.CANCEL else Action.IDLE)
        quietUntil = now + profile.repeatMs*1_000_000L
        requireOpen = cancel
        if (!cancel && old != Action.FIST) {
            // A deliberate release is evidence of neutral position. It cannot start a new press.
            openFrames = 2
            ready = true
        }
        return action
    }

    fun update(p: HandPose, dir: Vec3, past: Float?, fast: Boolean, recovering: Boolean,
               response: HandResponse = HandResponse.COMFORTABLE, approaching: Boolean = false, head: Vec3? = null): Action {
        // A settings change cannot turn a pending observation into a press.
        if (response != profile && !held && closeFrames == 0 && !pointArmed && !touchArmed) profile = response
        val now = p.timeNs
        if (now <= lastTime) return if (held) action else Action.IDLE
        lastTime = now
        val finger = p.reach[0]
        val curled = HandMath.othersCurled(p.reach)
        // A pointing index need not be accompanied by three tightly curled fingers.
        // At least two other fingers must be shorter so reaching with an open palm
        // still cannot trigger a remote button.
        var shorter = 0
        for (i in 1..3) if (p.reach[i] < finger-.18f) shorter++
        val point = finger >= HandMath.Touch.POINTING && (curled || shorter >= 2)
        val fist = finger < 1.15f && curled && p.reach.all { it < 1.15f }
        val gap = p.pinchGap
        pointing = point && gap > .032f
        if (!pointing || fast || recovering || held) index.clear()
        val pinch = gap < .015f || (gap < .025f && finger < 1.65f)

        if (held) {
            // A lost surface or an ambiguous recovery is a cancellation, not a release-click.
            if (action == Action.CONTACT && (past == null || fist || pinch)) return finish(now, true)
            val release = when (action) {
                Action.CONTACT -> past!! < -.026f
                Action.PINCH -> gap >= .043f
                else -> finger > 1.52f || p.reach.sum() >= 5.4f
            }
            if (!release) {
                openSince = 0L
                releaseFrames = 0
            } else {
                if (recovering && action != Action.FIST) return finish(now, true)
                if (releaseFrames++ == 0) openSince = now
                val needed = if (action == Action.FIST) 45_000_000L else 20_000_000L
                if (releaseFrames >= 2 && now-openSince >= needed) return finish(now, cancel = recovering)
            }
            return action
        }
        action = Action.IDLE
        if (recovering || fast) {
            val oldClosed = firstClosed
            // A straight, quick reach may cross the surface between captures.
            // Keep only the prior evidence of being in front. Never count the
            // fast sample itself towards pressing or bypass the neutral check.
            val priorFront = frontMost
            val wasInFront = touchArmed && !recovering && approaching &&
                past != null && finger >= HandMath.Touch.POINTING && gap > .032f
            clearCandidates()
            touchArmed = wasInFront
            if (wasInFront) frontMost = priorFront
            initialFist = false
            if (recovering) {
                requireOpen = true
                if (fist && !fast) firstClosed = if (oldClosed != 0L) oldClosed else now
            }
            return action
        }
        val neutral = !fist && ((gap >= .04f && finger >= 1.29f) ||
            (gap > .032f && finger >= HandMath.Touch.POINTING))
        if (neutral) {
            initialFist = false
            if (++openFrames >= 2) { ready = true; requireOpen = false }
        } else openFrames = 0

        if (index.latched && head != null) {
            index.update(p,head,profile)
            return action
        }
        if (pushLock) {
            highDepth = maxOf(highDepth,p.rawDepth)
            if (!point || p.rawDepth < highDepth-.029f) pushLock = false
            else return action
        }
        if (now < quietUntil) return action

        // A fist often hides the thumb under the index. Never classify that as a pinch.
        if (fist) {
            if (firstClosed == 0L) firstClosed = now
            val hold = if (initialFist && p.reach.all { it <= .9f }) 300_000_000L else HandInput.FIST_HOLD_NS
            if (now - firstClosed >= hold && (!requireOpen || now - firstClosed >= HandInput.FIST_HOLD_NS)) return begin(Action.FIST)
        } else firstClosed = 0L

        // During a grab the folded fingers can hide the thumb before the
        // index fully closes. Do not let that transition capture the button.
        val folding = curled && finger < 1.29f
        if (ready && pinch && !folding) {
            if (closeFrames++ == 0) closeSince = now
            clearPoint()
            contactSince = 0L
            if (closeFrames >= 2 && now-closeSince >= profile.pinchMs*1_000_000L) {
                tapStart = closeSince
                return begin(Action.PINCH)
            }
            return action
        }
        closeSince = 0L
        closeFrames = 0

        // Touch requires a real approach from in front. Sweeping across a screen from
        // behind it, or a single noisy depth estimate, cannot type a key.
        if (past != null && finger >= HandMath.Touch.POINTING && gap > .032f) {
            if (past <= -profile.approachM) {
                touchArmed = true
                frontMost = minOf(frontMost,past)
            }
            // A fingertip has a pad. Allow a small depth error only after a
            // measured approach. Hovering just in front cannot arm contact.
            val touching = past >= 0f || (past >= -.008f && past-frontMost >= .016f)
            if (touchArmed && ready && touching) {
                if (contactSince == 0L && priorPast <= past) contactSince = now
                if (contactSince != 0L && now-contactSince >= profile.touchMs*1_000_000L) return begin(Action.CONTACT)
            } else contactSince = 0L
            priorPast = past
        } else { touchArmed = false; frontMost = 0f; contactSince = 0L; priorPast = -1f }

        // A short poke does not require the entire palm to change depth. Direct
        // surface contact still owns a hold or scroll when a surface is reached.
        if (pointing && ready && head!=null && contactSince==0L &&
            index.update(p,head,profile,touchArmed && past!=null && past>=-.075f)) {
            tapStart=now
            return tap(now)
        }

        // An actual pointing pose must precede both a push and a bend/straighten.
        // Opening a resting fist, a palm reaching out, and a pointing finger swept sideways do not tap.
        if ((!point && !curled) || !ready || gap < .03f) {
            clearPoint()
            return action
        }
        if (point) {
            if (firstPoint == 0L) { firstPoint = now; still.set(dir); dwell = now }
            if (still.dot(dir) < .995f) { clearPoint(); return action }
            if (now - dwell >= profile.dwellMs*1_000_000L) pointArmed = true
            if (pointArmed && curled && bentFrames >= 2 && finger >= 1.66f && now-bentAt in 32_000_000L..220_000_000L) {
                tapStart = bentAt
                return tap(now)
            }
            if (bentFrames > 0) { clearPoint(); return action }
            // Exclude the instant the pose changes, then collect the baseline
            // for a push. A noisy minimum in that first frame used to veto an
            // entire subsequent push, even after a long steady aim.
            if (now-firstPoint < profile.pushMs*1_000_000L) return action
            val pressed = push.update(p.rawDepth,dir,now)
            if (!pressed) pushPendingNs = 0L
            if (pointArmed && pressed && now-push.startNs >= profile.pushMs*1_000_000L) {
                // Let actual contact own a hold or drag. If depth stops short,
                // deliver the forward tap instead of swallowing the last 75 mm.
                if (past != null && past >= -.075f && touchArmed) {
                    if (contactSince != 0L) return action
                    if (pushPendingNs == 0L) pushPendingNs = now
                    if (now-pushPendingNs < 65_000_000L) return action
                }
                tapStart = push.startNs
                highDepth = p.rawDepth
                pushLock = true
                return tap(now)
            }
        } else {
            push.reset()
            pushPendingNs = 0L
            if (pointArmed && finger < 1.29f) {
                if (bentFrames++ == 0) bentAt = now
                if (now-bentAt > 220_000_000L) clearPoint()
            } else if (!pointArmed) clearPoint()
        }
        return action
    }

    private fun tap(now: Long): Action {
        quietUntil = now + profile.tapMs*1_000_000L
        return begin(Action.TAP)
    }

    companion object {
        private val HELD = setOf(Action.PINCH,Action.FIST,Action.CONTACT)
    }
}
