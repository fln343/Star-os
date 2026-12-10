package com.staros.vr.input

import kotlin.math.PI
import kotlin.math.abs

/**
 * One Euro filter (Casiez et al. 2012): smooths hand-tracking jitter when the hand is still but
 * follows quickly when it moves. Our own implementation of the published algorithm.
 */
class OneEuro(private val minCutoff: Float = 1.2f, private val beta: Float = 0.02f, private val dCutoff: Float = 1f) {
    private var x = 0f
    private var dx = 0f
    private var has = false

    private fun alpha(rate: Float, cutoff: Float): Float {
        val tau = 1f / (2f * PI.toFloat() * cutoff)
        val te = 1f / rate
        return 1f / (1f + tau / te)
    }

    fun filter(value: Float, dt: Float): Float {
        if (!has || dt <= 0f) { x = value; dx = 0f; has = true; return value }
        val rate = 1f / dt
        val d = (value - x) * rate
        dx += alpha(rate, dCutoff) * (d - dx)
        val cutoff = minCutoff + beta * abs(dx)
        x += alpha(rate, cutoff) * (value - x)
        return x
    }

    fun reset() { has = false }
}

/** One Euro on three axes. */
class OneEuro3(minCutoff: Float = 1.2f, beta: Float = 0.02f) {
    val fx = OneEuro(minCutoff, beta); val fy = OneEuro(minCutoff, beta); val fz = OneEuro(minCutoff, beta)
    fun filter(x: Float, y: Float, z: Float, dt: Float, out: com.staros.vr.vr.Vec3) {
        out.x = fx.filter(x, dt); out.y = fy.filter(y, dt); out.z = fz.filter(z, dt)
    }
    fun reset() { fx.reset(); fy.reset(); fz.reset() }
}
