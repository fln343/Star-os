package com.staros.vr.input

import com.staros.vr.vr.Vec3

/** Resolve the two observations together, independently of detection order. All distances are metres. */
object HandSides {
    const val LEFT = 0
    const val RIGHT = 1
    const val DROP = -1
    const val NEAR_M = 0.14f

    // Two distinct palms can touch. Only merge nearly coincident observations with
    // matching landmarks, including the wrist and the thumb on opposite sides.
    internal fun duplicate(a: Array<Vec3>, b: Array<Vec3>): Boolean {
        var sum = 0f
        for (i in a.indices) {
            val x = a[i].x - b[i].x
            val y = a[i].y - b[i].y
            val z = a[i].z - b[i].z
            sum += x*x + y*y + z*z
        }
        return sum < a.size * 0.014f * 0.014f
    }

    fun assign(prevLeft: Vec3?, prevRight: Vec3?, centres: List<Vec3>, labelsRight: List<Boolean>,
               duplicatePair: Boolean? = null, axes: List<Vec3>? = null,
               leftAxis: Vec3? = null, rightAxis: Vec3? = null): IntArray {
        val out = IntArray(centres.size) { DROP }
        if (centres.isEmpty()) return out
        fun cost(i: Int, side: Int): Float {
            val previous = if (side == RIGHT) prevRight else prevLeft
            val axis = if (side == RIGHT) rightAxis else leftAxis
            val mismatch = labelsRight[i] != (side == RIGHT)
            val distance = previous?.let { (centres[i] - it).length() } ?: NEAR_M
            // Near a crossing, knuckle orientation and the label break positional ties.
            // A distant observation starts by label rather than inheriting an old track.
            val turn = if (distance < NEAR_M && axes != null && axis != null)
                (1f - axes[i].dot(axis)).coerceIn(0f, 2f) * 0.035f else 0f
            return minOf(distance, NEAR_M) + turn + (if (mismatch) 0.032f else 0f)
        }
        val l = cost(0, LEFT)
        val r = cost(0, RIGHT)
        if (centres.size == 1 || (duplicatePair ?: ((centres[0] - centres[1]).length() < 0.026f))) {
            out[0] = if (l < r) LEFT else RIGHT
        } else {
            val lr = l + cost(1, RIGHT)
            val rl = r + cost(1, LEFT)
            out[0] = if (lr < rl || (lr == rl && !labelsRight[0])) LEFT else RIGHT
            out[1] = 1 - out[0]
        }
        return out
    }

    /** Tracks live in world space. Prediction is for matching only, never for generating input. */
    internal class Tracks {
        private val last = arrayOfNulls<Vec3>(2)
        private val times = LongArray(2)
        private val across = arrayOfNulls<Vec3>(2)
        private val lead = Array(2) { HandMath.Lead() }

        fun match(points: List<Array<Vec3>>, labels: List<Boolean>, now: Long): IntArray {
            val centres = points.map { HandMath.palmCentre(it) }
            val axes = points.map { (it[HandMath.INDEX_MCP] - it[HandMath.PINKY_MCP]).normalized() }
            fun predict(side: Int): Vec3? {
                val centre = last[side] ?: return null
                val gap = now - times[side]
                if (gap !in 0L..650_000_000L) {
                    last[side] = null
                    across[side] = null
                    lead[side].reset()
                    return null
                }
                if (gap > 110_000_000L) return centre
                val motion = Vec3()
                lead[side].offset(now, motion)
                return centre + motion
            }
            val ids = assign(predict(LEFT), predict(RIGHT), centres, labels,
                points.size == 2 && duplicate(points[0], points[1]), axes, across[0], across[1])
            for (i in ids.indices) {
                val side = ids[i]
                if (side == DROP) continue
                last[side] = centres[i]
                times[side] = now
                across[side] = axes[i]
                lead[side].observe(centres[i], now)
            }
            return ids
        }
    }
}
