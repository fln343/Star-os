package com.staros.vr.vr

import kotlin.math.exp

/** One visual sample per exposure. The IMU supplies the rotation since that exposure. */
class TrackedHead(maxStepM: Float) {
    val fusion = PoseFusion(maxStepM = maxStepM)
    private val previous = Vec3()
    private val velocity = Vec3()
    private val zero = Vec3()
    private var correction = Quat()
    private var visual = Quat()
    private var useImu = false
    private var lastNs = 0L
    private var interrupted = false
    val history = HeadHistory()

    fun sample(timeNs: Long, sensor: Quat?, rotation: Quat, position: Vec3, recenter: Boolean) {
        if (timeNs <= 0 || timeNs == lastNs) return
        val dt = (timeNs - lastNs) / 1e9f
        val resumed = lastNs != 0L && (interrupted || dt !in 0f..0.25f)
        if (recenter) fusion.recenter()
        // Absolute AR orientation anchors the world. Using the corrected IMU here keeps slow
        // gyro drift from rotating the user's position around the room origin.
        val reference = when {
            sensor == null -> Quat.axisAngle(0f, 1f, 0f, fusion.yawOffset) * rotation
            recenter || !useImu -> sensor
            else -> correction * sensor
        }
        val eye = fusion.update(reference, rotation, position, dt, resumed, stableHeading = true)
        visual = (Quat.axisAngle(0f, 1f, 0f, fusion.yawOffset) * rotation).normalized()
        val reset = fusion.discontinuity || dt !in 0.005f..0.12f
        if (sensor != null) {
            val measured = (visual * sensor.conjugate()).normalized()
            correction = if (reset || !useImu) measured else correction.slerp(measured, 1f - exp(-dt / 0.18f))
        }
        useImu = sensor != null
        if (reset) {
            history.clear()
            velocity.set(zero)
        } else {
            val v = (eye - previous) * (1f / dt)
            if (v.length() > 3f) velocity.set(zero)
            else velocity.set(velocity.lerp(v, 1f - exp(-dt / 0.04f)))
        }
        history.record(timeNs, visual, eye)
        previous.set(eye)
        lastNs = timeNs
        interrupted = false
    }

    fun orientation(predicted: Quat): Quat = when {
        lastNs == 0L -> predicted
        useImu -> (correction * predicted).normalized()
        else -> visual
    }

    fun position(nowNs: Long): Vec3 {
        val lead = ((nowNs - lastNs) / 1e9f).coerceIn(0f, 0.045f)
        val speed = velocity.length()
        val moving = ((speed - 0.025f) / 0.1f).coerceIn(0f, 1f)
        return previous + velocity * (lead * moving)
    }

    fun interrupt() {
        interrupted = true
        velocity.set(zero)
    }

    fun reset() {
        fusion.reset()
        lastNs = 0L
        useImu = false
        interrupted = false
        history.clear()
        velocity.set(zero)
    }
}
