package com.staros.vr.stream

import com.staros.vr.input.HandInput
import com.staros.vr.input.HandPose
import com.staros.vr.input.Pointer
import com.staros.vr.vr.Vec3
import com.staros.vr.vr.Quat

/** One controller for exactly one resolved side. Pose continuity and button
 * authority have different clocks. Only an observed edge can start an action. */
internal class StreamHand {
    var grip = 0f
        private set
    var trigger = 0f
        private set
    private var blocked = false
    private var stamp = 0L
    private var lastNs = 0L
    private val position = Vec3()
    private var wasTracked = false
    private var blend = 0f
    private var step = 1f
    private var lastRotation = Quat()

    fun rotation(target: Quat): Quat {
        lastRotation = if (step < 1f) lastRotation.slerp(target,step) else target
        return lastRotation
    }

    fun update(h: HandPose?, pointer: Pointer, now: Long) {
        if (h == null || !pointer.active || pointer.cancelled || pointer.touching) {
            blocked = true
            trigger = 0f
            grip = 0f
            return
        }
        val lost = h.interrupted || h.recovering || now-h.timeNs !in 0L..HandInput.INPUT_NS
        if (lost) {
            blocked = true
            trigger = 0f
            if (!pointer.pressed || !pointer.fist) grip = 0f
            return
        }
        if (!h.reliable || !pointer.observed || h.timeNs != pointer.sampleNs || h.timeNs <= stamp) return
        stamp = h.timeNs
        if (!pointer.pressed) {
            trigger = 0f
            grip = 0f
            blocked = false
        } else if (pointer.fist) {
            trigger = 0f
            if (!blocked) grip = 1f
        } else {
            grip = 0f
            // No second edge from flickering analog estimates or a closed re-entry.
            if (!blocked) trigger = maxOf(trigger, ((.065f-h.pinchGap)/.045f).coerceIn(0f,1f))
        }
    }

    /** The render pose has already been filtered and time-compensated once.
     * Ease back to gamepad placement only after the hand has fully faded. */
    fun position(aim: Vec3?, pad: Vec3, now: Long): Vec3 {
        val elapsed = now-lastNs
        if (lastNs == 0L || elapsed !in 1L..350_000_000L) {
            position.set(aim ?: pad)
            blend = 0f
        } else if ((aim != null) != wasTracked) blend = 1f
        lastNs = now
        wasTracked = aim != null
        val target = aim ?: pad
        step = 1f
        if (blend <= 0f) return position.set(target)
        val k = (elapsed/1e9f / (.17f*blend)).coerceIn(0f,1f)
        step = k
        blend *= 1f-k
        position.x += (target.x-position.x)*k
        position.y += (target.y-position.y)*k
        position.z += (target.z-position.z)*k
        return position
    }
}
