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

    /** Compare corresponding points in the actual picture as well as world space.
     * A drifting VIDEO crop can disagree in depth with a second crop of the same hand.
     * Opposing palms and different finger poses must not qualify by centre alone. */
    internal fun sameProjection(a: FloatArray, b: FloatArray): Boolean {
        fun span(p: FloatArray): Float {
            val x = p[10]-p[34]; val y = p[11]-p[35]
            val dx = p[0]-p[18]; val dy = p[1]-p[19]
            return x*x+y*y+dx*dx+dy*dy
        }
        val dot = (a[10]-a[34])*(b[10]-b[34]) + (a[11]-a[35])*(b[11]-b[35])
        if (dot <= 0f) return false
        val scale = maxOf(span(a),span(b))
        var error = 0f
        for (i in 0 until HandMath.COUNT) {
            val x = a[2*i]-b[2*i]; val y = a[2*i+1]-b[2*i+1]
            error += x*x+y*y
        }
        return error < .064f * scale * HandMath.COUNT
    }

    fun assign(prevLeft: Vec3?, prevRight: Vec3?, centres: List<Vec3>, labelsRight: List<Boolean>,
               duplicatePair: Boolean? = null, axes: List<Vec3>? = null,
               leftAxis: Vec3? = null, rightAxis: Vec3? = null, radius: Float = NEAR_M,
               certainty: FloatArray? = null): IntArray {
        val out = IntArray(centres.size) { DROP }
        if (centres.isEmpty()) return out
        fun cost(i: Int, side: Int): Float {
            val previous = if (side == RIGHT) prevRight else prevLeft
            val axis = if (side == RIGHT) rightAxis else leftAxis
            val mismatch = labelsRight[i] != (side == RIGHT)
            val distance = previous?.let { (centres[i] - it).length() } ?: radius
            // Near a crossing, knuckle orientation and the label break positional ties.
            // A distant observation starts by label rather than inheriting an old track.
            // At the edge of the matching radius an old knuckle direction can
            // be almost opposite after a wrist turn. Decay this term continuously,
            // or a distant track can beat the nearer one by crossing the cutoff.
            val proximity = ((minOf(radius,NEAR_M)-distance)/.085f).coerceIn(0f,1f)
            val turn = if (axes != null && axis != null)
                (1f - axes[i].dot(axis)).coerceIn(0f, 2f) * .035f * proximity else 0f
            val labelWeight = certainty?.getOrNull(i)?.let { .006f+.026f*((it-.5f)*2f).coerceIn(0f,1f) } ?: .032f
            return minOf(distance, radius) + turn + (if (mismatch) labelWeight else 0f)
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

        private val quality = Array(2) { HandConfidence() }
        val use = Array(2) { HandConfidence.Use.REJECT }
        private var pendingPairNs = 0L
        private var pairFrames = 0
        var speed = 0f
            private set

        fun match(points: List<Array<Vec3>>, labels: List<Boolean>, now: Long,
                  scores: FloatArray? = null, certainty: FloatArray? = null,
                  duplicateImage: Boolean = false): IntArray {
            speed = 0f
            use.fill(HandConfidence.Use.REJECT)
            var radius = NEAR_M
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
                if (gap > 180_000_000L) return centre
                // At 15 Hz a 2.5 m/s hand advances 17 cm between frames before any loss.
                // Keep distance informative through missed frames and direction reversals.
                radius = maxOf(radius, minOf(.36f, .094f + gap/1e9f * 2.55f + lead[side].speed()*.024f))
                if (gap > 110_000_000L) return centre
                val motion = Vec3()
                lead[side].offset(now, motion)
                return centre + motion
            }
            val left = predict(LEFT)
            val right = predict(RIGHT)
            val twin = points.size == 2 && duplicate(points[0], points[1])
            val ids = assign(left, right, centres, labels, twin, axes, across[0], across[1], radius, certainty)
            // Extrapolation is a bad match on the first sample of a reversal.
            // Check the last measured position too before spawning a second side.
            if (points.size == 1 && (left == null) != (right == null)) {
                val active = if (left == null) RIGHT else LEFT
                val gap = (now - times[active]) / 1e9f
                if (ids[0] != active && gap in .005f.. .115f) {
                    val travel = (centres[0] - last[active]!!).length()
                    val aligned = across[active]?.dot(axes[0]) ?: 0f
                    val plausible = minOf(.32f, .045f + gap * 4.0f)
                    if (travel <= plausible && aligned > .60f &&
                        (lead[active].speed() > .65f || (certainty?.get(0) ?: 1f) < .72f))
                        ids[0] = active
                }
            }
            if (twin && scores != null && scores[1] > scores[0]) {
                ids[1] = ids[0]
                ids[0] = DROP
            }
            // With sparse video, an old crop can follow the same moving hand
            // for two or three results at a different estimated depth. Require
            // persistence only for ambiguous new tracks. Established pairs and
            // opposing palms always keep both observations.
            val single = (left == null) != (right == null)
            val active = if (left != null) LEFT else RIGHT
            val pair = !twin && single && points.size == 2
            val sameLabel = pair && labels[0] == labels[1]
            val uncertain = pair && certainty != null && minOf(certainty[0],certainty[1]) < .79f
            val distance = if (pair) (centres[0]-centres[1]).length() else Float.MAX_VALUE
            val aligned = pair && axes[0].dot(axes[1]) > -.05f
            val suspect = aligned && (uncertain || sameLabel) && distance < .16f &&
                certainty != null && (uncertain || kotlin.math.abs(certainty[0]-certainty[1]) > .035f)
            val closePair = suspect || (sameLabel && aligned && (distance < .090f || duplicateImage))
            if (!closePair || now-pendingPairNs !in 1L..145_000_000L) pairFrames=0
            if (closePair) pairFrames++
            pendingPairNs = if (closePair) now else 0L
            if (closePair && (duplicateImage || pairFrames < (if (suspect) 4 else 2))) {
                // Prefer anatomical support, then alignment with the established
                // palm. Label confidence only breaks ties on identity.
                fun support(k: Int): Float {
                    val span = points[k][HandMath.INDEX_MCP] - points[k][HandMath.PINKY_MCP]
                    val width = kotlin.math.sqrt(span.x*span.x + span.y*span.y)
                    val identity = if (labels[k] == (active == RIGHT)) (certainty?.get(k) ?: 0f) else 0f
                    val agreement = across[active]?.dot(axes[k]) ?: 0f
                    return (scores?.get(k) ?: 1f) + minOf(.09f,width) + .12f*agreement + .10f*identity
                }
                val keep = if (support(0) >= support(1)) 0 else 1
                ids[keep] = active
                ids[1-keep] = DROP
            }
            for (i in ids.indices) {
                val side = ids[i]
                if (side == DROP) continue
                val accepted = quality[side].accept(scores?.get(i) ?: 1f, centres[i], now, lead[side].speed())
                use[side] = accepted
                if (accepted == HandConfidence.Use.REJECT) { ids[i] = DROP; continue }
                if (accepted == HandConfidence.Use.FULL) {
                    last[side] = centres[i]
                    times[side] = now
                    across[side] = axes[i]
                    lead[side].observe(centres[i], now)
                }
                speed = maxOf(speed, lead[side].speed())
            }
            return ids
        }
    }
}
