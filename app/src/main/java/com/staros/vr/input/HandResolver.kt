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

    var qualityDrops = 0
        private set
    var rawCount = 0
        private set
    val motion get() = if (rawCount == 0) 0f else tracks.speed

    private class Candidate {
        val points = Array(HandMath.COUNT) { Vec3() }
        val image = FloatArray(HandMath.COUNT * 2)
        val metric = FloatArray(HandMath.COUNT * 3)
        var right = false
        var certainty = .5f
        var quality = 0f
        var depth = 0f
    }

    private val candidates = Array(2) { Candidate() }
    private val points = Array(HandMath.COUNT) { Vec3() }
    private val tracks = HandSides.Tracks()
    private val filters = Array(2) { HandMath.DepthFilter() }
    private val kept = arrayOfNulls<HandPose>(2)
    private val fingers = Array(2) { HandConfidence.FingerEvidence() }
    private val scores = FloatArray(2)
    private val labelScores = FloatArray(2)

    fun resolve(result: HandLandmarkerResult, horizontal: Float, vertical: Float, timeNs: Long): List<HandPose> {
        rejected = 0L
        rawCount = result.landmarks().size
        qualityDrops = rawCount
        var count = 0
        for (k in result.landmarks().indices) {
            if (count == candidates.size) break
            val landmarks = result.landmarks()[k]
            val metric = result.worldLandmarks().getOrNull(k) ?: continue
            val label = result.handedness().getOrNull(k)?.firstOrNull() ?: continue
            if (landmarks.size < HandMath.COUNT || metric.size < HandMath.COUNT) continue
            val candidate = candidates[count]
            val world = candidate.metric
            val img = candidate.image
            var hint = 1f
            for (i in 0 until HandMath.COUNT) {
                val point = landmarks[i]
                hint = minOf(hint, point.visibility().orElse(1f), point.presence().orElse(1f))
                img[i * 2] = landmarks[i].x()
                img[i * 2 + 1] = landmarks[i].y()
                world[i * 3] = metric[i].x()
                world[i * 3 + 1] = metric[i].y()
                world[i * 3 + 2] = metric[i].z()
            }
            candidate.quality = HandConfidence.score(img,world,hint)
            if (candidate.quality <= 0f) continue
            val depth = HandMath.handDepthRaw(img, world, horizontal, vertical)
            if (!depth.isFinite() || depth <= 0f || depth > HandMath.NOT_YOURS_M) {
                qualityDrops--
                rejected++
                continue
            }
            candidate.depth = depth.coerceIn(HandMath.NEAREST_M, HandMath.FARTHEST_M)
            candidate.right = HandMath.isRightHand(label.categoryName())
            candidate.certainty = label.score().takeIf { it.isFinite() }?.coerceIn(.5f, 1f) ?: .5f
            count++
        }
        if (count == 0) return emptyList()
        if (count == 2 && candidates[0].depth > candidates[1].depth) {
            val nearer = candidates[1]
            candidates[1] = candidates[0]
            candidates[0] = nearer
        }
        val observations = List(count) { i ->
            val c = candidates[i]
            scores[i] = c.quality
            labelScores[i] = c.certainty
            HandMath.handPoints(c.image, c.metric, horizontal, vertical, points, c.depth)
            for (j in points.indices) {
                points[j].z += HandTracker.CAMERA_IN_HEAD.z
                val p = rotation.rotate(points[j], c.points[j])
                p.x += position.x
                p.y += position.y
                p.z += position.z
            }
            c.points
        }
        val duplicateImage = count == 2 && candidates[0].right == candidates[1].right &&
            HandSides.sameProjection(candidates[0].image, candidates[1].image)
        val sides = tracks.match(observations, List(count) { candidates[it].right }, timeNs, scores, labelScores,
            duplicateImage)
        val out = ArrayList<HandPose>(count)
        for (i in 0 until count) {
            val side = sides[i]
            if (side == HandSides.DROP) continue
            val c = candidates[i]
            val pose = HandPose(side == HandSides.RIGHT)
            pose.rawDepth = c.depth
            pose.timeNs = timeNs
            pose.quality = c.quality
            val world = c.metric
            val a = HandMath.THUMB_TIP * 3
            val b = HandMath.INDEX_TIP * 3
            val dx = world[a] - world[b]
            val dy = world[a + 1] - world[b + 1]
            val dz = world[a + 2] - world[b + 2]
            pose.pinchGap = sqrt(dx * dx + dy * dy + dz * dz)
            HandMath.fingerReach(world, pose.reach)
            val prior = kept[side]
            val shape = tracks.use[side] == HandConfidence.Use.FULL && fingers[side].usable(prior,pose)
            pose.reliable = shape && c.quality >= HandConfidence.INPUT
            // Do not let a covered fingertip or an unstable depth estimate corrupt the
            // filter, the skeleton, or the next gesture. Translate the last real shape only.
            if (!shape) {
                if (prior == null || timeNs-prior.timeNs>295_000_000L) continue
                val delta = HandMath.palmCentre(c.points) - HandMath.palmCentre(prior.points)
                val distance = delta.length()
                val f = minOf(1f, .12f / maxOf(.001f,distance))
                for (j in pose.points.indices) {
                    val p = pose.points[j].set(prior.points[j])
                    p.x += delta.x*f
                    p.y += delta.y*f
                    p.z += delta.z*f*.35f
                }
                pose.pinchGap = prior.pinchGap
                prior.reach.copyInto(pose.reach)
                pose.rawDepth = prior.rawDepth
                qualityDrops--
                out.add(pose)
                continue
            }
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
            kept[side] = pose
            qualityDrops--
            out.add(pose)
        }
        return out
    }
}
