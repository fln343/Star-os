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

    private class Candidate {
        val image = FloatArray(HandMath.COUNT * 2)
        val metric = FloatArray(HandMath.COUNT * 3)
        var right = false
        var depth = 0f
    }

    private val candidates = Array(2) { Candidate() }
    private val points = Array(HandMath.COUNT) { Vec3() }
    private val previous = arrayOfNulls<Vec3>(2)
    private val previousTime = LongArray(2)
    private val filters = Array(2) { HandMath.DepthFilter() }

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
        val sides = HandSides.assign(previous[0], previous[1], centres, List(count) { candidates[it].right })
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
            pose.pinchGap = sqrt(dx * dx + dy * dy + dz * dz)
            HandMath.fingerReach(world, pose.reach)
            out.add(pose)
        }
        return out
    }
}
