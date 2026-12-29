package com.staros.vr.input

import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import kotlin.math.sqrt

/** Worker-local scratch. Resolve identity before filtering depth so a label flip cannot swap filters. */
internal class HandResolver {
    val rotation = Quat()
    val position = Vec3()
    var rejected = 0L
        private set

    private val PALM = intArrayOf(0, 5, 9, 13, 17)

    private class Candidate {
        val image = FloatArray(HandMath.COUNT * 2)
        val metric = FloatArray(HandMath.COUNT * 3)
        var right = false
        var depth = 0f
        /** What the reader's metres were multiplied by (see HandMath.steadySize). */
        var scale = 1f
    }

    private val candidates = Array(2) { Candidate() }
    private val points = Array(HandMath.COUNT) { Vec3() }
    private val previous = arrayOfNulls<Vec3>(2)
    private val previousTime = LongArray(2)
    private val filters = Array(2) { HandMath.DepthFilter() }
    private val check = HandSideCheck()

    fun resolve(result: HandLandmarkerResult, horizontal: Float, vertical: Float, timeNs: Long): List<HandPose> {
        rejected = 0L
        var count = 0
        for (k in result.landmarks().indices) {
            if (count == candidates.size) break
            val landmarks = result.landmarks()[k]
            val metric = result.worldLandmarks().getOrNull(k) ?: continue
            val label = result.handedness().getOrNull(k)?.firstOrNull()?.categoryName() ?: continue
            if (landmarks.size < HandMath.COUNT || metric.size < HandMath.COUNT) continue
            val candidate = candidates[count]
            val world = candidate.metric
            val img = candidate.image
            for (i in 0 until HandMath.COUNT) {
                img[i * 2] = landmarks[i].x()
                img[i * 2 + 1] = landmarks[i].y()
                world[i * 3] = metric[i].x()
                world[i * 3 + 1] = metric[i].y()
                world[i * 3 + 2] = metric[i].z()
            }
            if (world.any { !it.isFinite() } || img.any { !it.isFinite() }) continue
            candidate.scale = HandMath.steadySize(world)
            val depth = HandMath.handDepthRaw(img, world, horizontal, vertical)
            if (!depth.isFinite() || depth <= 0f || depth > HandMath.NOT_YOURS_M) {
                rejected++
                continue
            }
            candidate.depth = depth.coerceIn(HandMath.NEAREST_M, HandMath.FARTHEST_M)
            candidate.right = HandMath.isRightHand(label)
            count++
        }
        if (count == 0) return emptyList()
        if (count == 2 && candidates[0].depth > candidates[1].depth) {
            val nearer = candidates[1]
            candidates[1] = candidates[0]
            candidates[0] = nearer
        }
        val centres = List(count) { i ->
            val c = candidates[i]
            HandMath.handPoints(c.image, c.metric, horizontal, vertical, points, c.depth)
            position + rotation.rotate(HandMath.palmCentre(points) + HandTracker.CAMERA_IN_HEAD)
        }
        for (side in previous.indices) {
            if (timeNs - previousTime[side] > 250_000_000L) {
                previous[side] = null
                filters[side].reset()
            }
        }
        // One hand, read as two a moment ago, is still near both places: it goes on as the surer of them.
        if (count == 1 && previous.all { it != null && HandSides.apart(it, centres[0], position) < HandSides.NEAR_M }) {
            val weak = check.weaker(); previous[weak] = null; filters[weak].reset()
        }
        val labels = List(count) { candidates[it].right }
        val sides = HandSides.assign(previous[0], previous[1], centres, labels, position)
        if (check.correct(sides, labels)) {
            // The same hands under their right names: what was known of each goes with it.
            val p = previous[0]; previous[0] = previous[1]; previous[1] = p
            val t = previousTime[0]; previousTime[0] = previousTime[1]; previousTime[1] = t
            val f = filters[0]; filters[0] = filters[1]; filters[1] = f
            // Alone: the place it left on the other side is its own, and must not call it back.
            if (count == 1) { val left = 1 - sides[0]; previous[left] = null; filters[left].reset() }
        }
        val out = ArrayList<HandPose>(count)
        for (i in 0 until count) {
            val side = sides[i]
            if (side == HandSides.DROP) continue
            val c = candidates[i]
            previous[side] = centres[i]
            previousTime[side] = timeNs
            val pose = HandPose(side == HandSides.RIGHT)
            pose.rawDepth = c.depth
            pose.timeNs = timeNs
            pose.trusted = c.right == pose.right
            pose.partly = PALM.count { c.image[it * 2] !in 0f..1f || c.image[it * 2 + 1] !in 0f..1f } / PALM.size.toFloat()
            val depth = filters[side].filter(c.depth, timeNs)
            HandMath.handPoints(c.image, c.metric, horizontal, vertical, points, depth)
            for (j in points.indices) {
                val local = points[j]
                local.z += HandTracker.CAMERA_IN_HEAD.z
                val p = rotation.rotate(local, pose.points[j])
                p.x += position.x
                p.y += position.y
                p.z += position.z
            }
            val world = c.metric
            val a = HandMath.THUMB_TIP * 3
            val b = HandMath.INDEX_TIP * 3
            val dx = world[a] - world[b]
            val dy = world[a + 1] - world[b + 1]
            val dz = world[a + 2] - world[b + 2]
            // The pinch was tuned on the reader's own metres.
            pose.pinchGap = sqrt(dx * dx + dy * dy + dz * dz) / c.scale
            HandMath.fingerReach(world, pose.reach)
            out.add(pose)
        }
        return out
    }
}
