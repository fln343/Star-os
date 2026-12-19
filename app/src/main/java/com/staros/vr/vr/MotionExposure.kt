package com.staros.vr.vr

import kotlin.math.roundToInt

/** Camera2 only. Keep scene metering, anti-banding, and autofocus with the camera.
 * A small AE bias may shorten a long exposure. Cameras may change ISO instead.
 * Never request manual shutter speeds or continuously restart the preview session. */
internal class MotionExposure(stepEv: Float, minSteps: Int) {
    private val bias = if (!stepEv.isFinite() || stepEv !in .01f.. .5f || minSteps >= 0) 0
        else (-.36f/stepEv).roundToInt().coerceIn(minSteps,-1)
    private var requested = 0
    private var consecutive = 0
    private var lastAdjusted = 0L
    private var lastFast = 0L
    private var baseline = 0L
    private var ineffective = false
    private var unhelpfulFrames = 0

    fun update(nowNs: Long, exposureNs: Long, iso: Int, luma: Int, moving: Boolean, economy: Boolean): Int? {
        if (bias == 0 || ineffective) return null
        if (moving) lastFast = nowNs
        val dark = luma < 76 || iso > 850 || iso < 1 || exposureNs < 1
        if (requested != 0) {
            val settled = nowNs-lastAdjusted >= 800_000_000L
            // If the camera reacted by changing ISO with no measurable reduction in
            // exposure, stop darkening the preview and disable the hint for this session.
            // A single metering fluctuation should not disable the hint for
            // the entire session. Require sustained failure to shorten exposure.
            unhelpfulFrames = if (settled && moving && !dark && exposureNs >= baseline*.97f)
                unhelpfulFrames + 1 else 0
            if (unhelpfulFrames >= 4) ineffective = true
            if (!economy && !dark && !ineffective && nowNs-lastFast < 1_300_000_000L) return null
            requested = 0
            lastAdjusted = nowNs
            consecutive = 0
            return 0
        }
        val good = !economy && moving && luma >= 100 && iso in 1..640 && exposureNs >= 10_000_000L
        consecutive = if (good) consecutive+1 else 0
        if (consecutive < 3 || (lastAdjusted > 0L && nowNs-lastAdjusted < 2_000_000_000L)) return null
        unhelpfulFrames = 0
        baseline = exposureNs
        lastAdjusted = nowNs
        requested = bias
        return bias
    }
}

/** Match capture metadata by timestamp only. A YUV frame can precede its callback. */
internal class ExposureHistory {
    private val stamps = LongArray(8)
    private val exposures = LongArray(8)
    private var index = 0
    fun add(stampNs: Long, exposureNs: Long) {
        stamps[index] = stampNs
        exposures[index] = exposureNs
        index = (index+1) % stamps.size
    }
    fun forFrame(stampNs: Long): Long {
        if (stampNs > 0L) for (i in stamps.indices) if (stamps[i] == stampNs) return exposures[i]
        return 0L
    }
}
