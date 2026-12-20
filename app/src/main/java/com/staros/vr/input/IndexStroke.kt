package com.staros.vr.input

import com.staros.vr.vr.Vec3
import com.staros.vr.vr.Quat
import kotlin.math.abs

/** A deliberate index stroke on the viewing ray. Measured, distinct frames only.
 * The thumb is never the origin of a button press. */
internal class IndexStroke {
    private val rest = Vec3()
    private val base = Vec3()
    val aim = Vec3()
    private var palm = Quat()
    private var depth = 0f
    private var since = 0L
    private var samples = 0
    private var crossed = 0L
    private var retreat = 0
    var latched = false
        private set

    fun clear() {
        samples=0
        crossed=0L
        retreat=0
        latched=false
    }

    fun update(p: HandPose, head: Vec3, response: HandResponse, approachingSurface: Boolean = false): Boolean {
        val tip=p.points[HandMath.INDEX_TIP]
        val knuckle=p.points[HandMath.INDEX_MCP]
        val now=p.timeNs
        val turn=HandMath.handTurn(p.points) ?: run { clear(); return false }
        val delta=tip-rest
        val forward=delta.dot(aim)
        if (latched) {
            // Require an actual withdrawal. Long holds and repeat renders cannot retrigger.
            retreat=if (forward<.007f) retreat+1 else 0
            if (retreat>=2) clear()
            return false
        }
        val lateral=delta-aim*forward
        val aligned=abs(turn.x*palm.x+turn.y*palm.y+turn.z*palm.z+turn.w*palm.w)
        if (samples==0 || now-since>500_000_000L || lateral.length()>.021f ||
            aligned<.996f || forward<-.008f || (samples==1 && abs(forward)>.006f)) {
            rest.set(tip)
            base.set(knuckle)
            aim.set(HandMath.pointerDir(head,tip))
            palm=turn
            depth=p.rawDepth
            since=now
            samples=1
            crossed=0L
            return false
        }
        if (samples>1 && abs(forward)<.004f && now-since>250_000_000L) {
            // Refresh the stationary reference before a slow drift can build up.
            since=now-response.dwellMs*1_000_000L
            rest.set(tip)
            base.set(knuckle)
            depth=p.rawDepth
            aim.set(HandMath.pointerDir(head,tip))
            palm=turn
            crossed=0L
            return false
        }
        samples++
        val baseTravel=(knuckle-base).dot(aim)
        val fingerTravel=forward-baseTravel
        // A small independent flex, or a short reach corroborated by the
        // camera's depth estimate. Reject apparent motion from a wrist turn.
        val independent=fingerTravel>=.011f && fingerTravel<.065f
        val reach=baseTravel>=.015f && p.rawDepth-depth>=.017f
        if (forward<response.approachM || (!independent && !reach)) {
            crossed=0L
            return false
        }
        if (crossed==0L) crossed=now
        if (now-crossed < response.touchMs*1_000_000L || now-since < response.dwellMs*1_000_000L) return false
        // Let a continuous whole-hand reach land on a nearby surface first
        // so the user can hold and scroll. A stationary-palm poke stays immediate.
        if (approachingSurface && !independent && now-crossed<115_000_000L) return false
        latched=true
        return true
    }
}
