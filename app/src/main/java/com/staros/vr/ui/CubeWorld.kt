package com.staros.vr.ui

import com.staros.vr.panel.Motion
import com.staros.vr.vr.Vec3
import kotlin.math.abs
import kotlin.math.max

/**
 * Cubes together: they stack (one rests on whatever is under it, and falls when that goes) and knock each other
 * (a thrown cube sends the ones it hits flying). Boxes stay upright for this, which is plenty for a stack of cubes.
 */
object CubeWorld {
    /** How bouncy a knock is (0 = none). */
    const val BOUNCE = 0.3f

    fun step(cubes: List<CubeBody>, dt: Float) {
        for (c in cubes) c.supportY = if (c.held) Float.NaN else support(c, cubes)
        for (c in cubes) c.step(dt)
        // Two passes settle a cube knocked into a third one.
        repeat(2) {
            for (i in cubes.indices) for (j in i + 1 until cubes.size) separate(cubes[i], cubes[j])
        }
    }

    /** The highest top right under [c]'s middle among the others (not in a hand), or NaN: a cube stays up only over another. */
    private fun support(c: CubeBody, cubes: List<CubeBody>): Float {
        var top = Float.NaN
        val bottom = c.pos.y - c.size / 2f
        for (o in cubes) {
            if (o === c || o.held) continue
            val reach = o.size / 2f + EDGE
            if (abs(o.pos.x - c.pos.x) > reach || abs(o.pos.z - c.pos.z) > reach) continue
            val t = o.pos.y + o.size / 2f
            if (t <= bottom + 0.02f && (top.isNaN() || t > top)) top = t
        }
        return top
    }

    /** Two cubes inside each other: pushed apart the shortest way; a moving one knocks the other. */
    private fun separate(a: CubeBody, b: CubeBody) {
        if (a.held && b.held) return
        val sep = (a.size + b.size) / 2f
        val dx = b.pos.x - a.pos.x; val dy = b.pos.y - a.pos.y; val dz = b.pos.z - a.pos.z
        val px = sep - abs(dx); val py = sep - abs(dy); val pz = sep - abs(dz)
        if (px <= 0f || py <= 0f || pz <= 0f) return
        // A cube resting on another is not inside it.
        if (py < 0.02f && py <= px && py <= pz) return
        val axis = when { px <= py && px <= pz -> 0; py <= pz -> 1; else -> 2 }
        val sign = when (axis) { 0 -> if (dx >= 0f) 1f else -1f; 1 -> if (dy >= 0f) 1f else -1f; else -> if (dz >= 0f) 1f else -1f }
        val depth = when (axis) { 0 -> px; 1 -> py; else -> pz }
        val n = when (axis) { 0 -> Vec3(sign, 0f, 0f); 1 -> Vec3(0f, sign, 0f); else -> Vec3(0f, 0f, sign) }
        // Who moves: a cube in a hand pushes the other all the way; otherwise half each (the lighter more).
        val ma = a.size * a.size * a.size; val mb = b.size * b.size * b.size
        val shareA = when { a.held -> 0f; b.held -> 1f; else -> mb / (ma + mb) }
        a.pos.set(a.pos - n * (depth * shareA))
        b.pos.set(b.pos + n * (depth * (1f - shareA)))
        // Knock: equal and opposite, with a little bounce, along the push.
        val va = if (a.held) 0f else a.vel.dot(n)
        val vb = if (b.held) 0f else b.vel.dot(n)
        val closing = va - vb
        if (a.held || b.held) {
            val other = if (a.held) b else a
            other.push(n * (if (a.held) 1f else -1f) * max(PUSH_SPEED, abs(closing)))
            return
        }
        if (closing <= 0f) return
        val j = (1f + BOUNCE) * closing / (ma + mb)
        a.push(n * (-j * mb))
        b.push(n * (j * ma))
    }

    /** A cube's middle may be this far past the edge of the one under it and still stand on it (metres). */
    private const val EDGE = 0.01f
    /** A cube in a hand nudges others at least this fast (m/s). */
    private const val PUSH_SPEED = 0.8f
}

/**
 * A cube held in a hand. It stays under your fingers as you see them (the camera knows exactly which way the hand
 * is, only roughly how far), and pushing or pulling the hand sends it away or brings it close, as with windows.
 */
class CubeHand {
    private var dist = 1f
    private var reach0 = 0.4f
    private val offset = Vec3()

    /** Taken: [eye] the eyes, [hand] the point between the pinching fingers, [cube] its middle. */
    fun start(eye: Vec3, hand: Vec3, cube: Vec3) {
        dist = (cube - eye).length().coerceIn(MIN_DIST, MAX_DIST)
        reach0 = (hand - eye).length()
        offset.set(cube - (eye + (hand - eye).normalized() * dist))
    }

    /** Where the cube goes for the hand at [hand] now. */
    fun place(eye: Vec3, hand: Vec3): Vec3 {
        val d = Motion.pushPull(dist, Motion.deadZone((hand - eye).length() - reach0)).coerceIn(MIN_DIST, MAX_DIST)
        return eye + (hand - eye).normalized() * d + offset * (d / dist)
    }

    companion object {
        /** A cube this close beside your fingers (as you see it) still counts as under them (metres). */
        const val PICK_MARGIN = 0.05f
        const val MIN_DIST = 0.25f
        const val MAX_DIST = 4f

        /** Size for two hands now [span] apart (as the eyes see them) that were [startSpan] apart at [startSize]. */
        fun scaled(startSize: Float, startSpan: Float, span: Float) =
            (startSize * span / max(startSpan, 1e-3f)).coerceIn(CubeBody.MIN_SIZE, CubeBody.MAX_SIZE)
    }
}
