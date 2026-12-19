package com.staros.vr.input

import com.staros.vr.vr.Vec3
import kotlin.math.sqrt

/**
 * Quality of a returned skeleton, not a calibrated detection probability. The landmarker
 * has already applied its presence test. A handedness score must never stand in for that.
 * Hysteresis belongs to a tracked side and expires even if weak measurements keep coming.
 */
internal class HandConfidence {
    enum class Use { REJECT, POSITION, FULL }
    private var strongNs = 0L
    private val strongAt = Vec3()
    private var lastNs = 0L
    private val last = Vec3()
    private var movingUntil = 0L

    fun accept(quality: Float, centre: Vec3, now: Long, speed: Float): Use {
        if (now <= lastNs || !quality.isFinite() || !centre.x.isFinite() ||
            !centre.y.isFinite() || !centre.z.isFinite()) return Use.REJECT
        val dt = (now-lastNs) / 1e9f
        val continuing = strongNs > 0 && now-strongNs in 1L..180_000_000L
        // Maintain the lower continuation threshold through a reversal. Never
        // lower the threshold for starting a hand or for interaction.
        val travelling = speed > .80f || now < movingUntil
        val stay = if (travelling) .40f else .48f
        if (quality < (if (continuing) stay else ENTER)) return Use.REJECT
        // Do not teach the velocity estimator a single implausible teleport.
        if (lastNs > 0L && dt < .12f && (centre-last).length() > .045f + dt * 4.8f)
            return Use.REJECT
        if (quality < ENTER && (!continuing ||
            (centre-strongAt).length() > .07f + (now-strongNs)/1e9f * 3.8f)) return Use.REJECT
        if (speed > .80f) movingUntil = now + 115_000_000L
        lastNs = now
        last.set(centre)
        if (quality < ENTER) return Use.POSITION
        strongNs = now
        strongAt.set(centre)
        return Use.FULL
    }

    /**
     * A detector can confidently invent a bent index when its tip vanishes behind
     * an object. On a pointing hand this looks like a pinch for several frames.
     * Do not let that discontinuity arm a press, even if the palm stays visible.
     */
    class FingerEvidence {
        private var suspectUntil = 0L

        fun usable(previous: HandPose?, next: HandPose): Boolean {
            if (previous == null || next.timeNs - previous.timeNs > 400_000_000L) {
                suspectUntil = 0L
                return true
            }
            val dt = next.timeNs-previous.timeNs
            val gap = next.pinchGap
            val index = next.reach[0]
            if (dt in 1L..110_000_000L && previous.reach[0] > 1.57f &&
                previous.reach[0]-index > .29f && HandMath.othersCurled(previous.reach) &&
                HandMath.othersCurled(next.reach) && previous.pinchGap-gap > .038f &&
                (gap >= .016f || next.rawDepth > previous.rawDepth*1.025f)) {
                suspectUntil = next.timeNs+250_000_000L
            }
            if (gap > .045f && index >= 1.5f) suspectUntil = 0L
            return next.timeNs >= suspectUntil
        }
    }

    companion object {
        const val ENTER = .72f
        const val INPUT = .84f

        /** Survive an occluded tip without ever accepting its pinch or stretched geometry. */
        fun score(img: FloatArray, world: FloatArray, hint: Float = 1f): Float {
            if (img.size < 42 || world.size < 63 || !hint.isFinite()) return 0f
            var off = 0
            var uncertainTip = false
            var incompleteFinger = false
            var palm = 0
            for (i in 0..20) {
                val x = img[i*2]
                val y = img[i*2+1]
                if (x !in -.35f..1.35f || y !in -.35f..1.35f ||
                    world[3*i] !in -.32f.. .32f || world[3*i+1] !in -.32f.. .32f ||
                    world[3*i+2] !in -.32f.. .32f) return 0f
                if (x !in .004f.. .996f || y !in .004f.. .996f) {
                    off++
                    if (i == 4 || i == 8) uncertainTip = true
                    if (i in 12..20 && i%4 == 0) incompleteFinger = true
                    if (i == 0 || i == 5 || i == 9 || i == 13 || i == 17) palm++
                }
            }
            if (palm > 3 || off > 13) return 0f
            val width = length(world,5,17)
            val height = length(world,0,9)
            if (height !in .028f.. .155f || width > .134f) return 0f
            // In a two-hand VIDEO sequence the metric knuckle span can shrink below
            // 24 mm despite clearly separated knuckles in the image. Require agreement
            // between both sources before rejecting a collapsed palm.
            val ix = img[10]-img[34]
            val iy = img[11]-img[35]
            val separated = ix*ix+iy*iy > .025f*.025f
            if (width < .010f && !separated) return 0f
            // A partial palm can locate an existing hand for a short time.
            // This floor applies only to the field-of-view term. Never lift
            // invalid anatomy, missing model evidence, or a new acquisition.
            val coverage = 1f - .037f*off - .09f*palm
            var score = if (off > 0) maxOf(.49f, coverage) else coverage
            if (palm >= 2) score = minOf(score, .65f)
            if (width < .024f) score -= if (separated) .07f else .27f
            if (incompleteFinger) score = minOf(score,.80f)
            if (uncertainTip) score = minOf(score, .68f)
            // Compare actual metric segment lengths. Projected length may legitimately
            // vanish when a finger points directly at the lens.
            for (i in 1..20) {
                val root = i % 4 == 1
                val len = length(world, if (root) 0 else i-1, i)
                val limit = if (root) .167f else .075f
                if (len > limit*1.6f) return 0f
                if (len < .003f || len > limit) score -= .33f
                if (!root) {
                    val dx = img[2*i]-img[2*i-2]
                    val dy = img[2*i+1]-img[2*i-1]
                    if (dx*dx+dy*dy > .17f) score -= .35f
                }
            }
            return minOf(score, hint).coerceIn(0f,1f)
        }

        private fun length(p: FloatArray, a: Int, b: Int): Float {
            val x = p[a*3]-p[b*3]
            val y = p[a*3+1]-p[b*3+1]
            val z = p[a*3+2]-p[b*3+2]
            return sqrt(x*x+y*y+z*z)
        }
    }
}
