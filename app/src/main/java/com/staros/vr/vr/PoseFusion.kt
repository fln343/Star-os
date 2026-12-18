package com.staros.vr.vr

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp

/**
 * Walking (6DoF): ARCore gives where the phone is, about 30 times a second; the gyro gives how the
 * head is turned, quicker. The picture uses the gyro's turning and ARCore's position, turned into
 * our world (ARCore's "north" is wherever the phone faced when it started; ours follows recentering).
 * Pure maths, so it is unit tested.
 */
class PoseFusion(
    /** Where the phone camera sits relative to the middle of the eyes (head axes, metres). */
    private val cameraInHead: Vec3 = Vec3(0f, 0f, -0.09f),
    /**
     * Keep the eyes at one height: you walk on a floor. ARCore's height drifts when it sees the room
     * poorly, which sank the person into the ground; walking only needs the floor plan.
     */
    private val lockHeight: Boolean = false,
    /** A step longer than this between two ARCore poses (metres) is a tracking jump, not a step. */
    private val maxStepM: Float = Float.MAX_VALUE,
) {
    private val lastEye = Vec3()
    /** Our yaw minus ARCore's, radians. Follows slow gyro drift; jumps with snap turns. */
    var yawOffset = 0f
        private set
    private var have = false
    /** ARCore-world eye position that is our (0, 0, 0). */
    private val origin = Vec3()
    private var wantRecenter = false
    var discontinuity = false
        private set

    /** Our head position for this frame. [ours] = gyro head turn, [ar] / [arCamera] = ARCore's camera pose. */
    fun update(ours: Quat, ar: Quat, arCamera: Vec3, dt: Float,
               relocalizing: Boolean = false, stableHeading: Boolean = false): Vec3 {
        discontinuity = !have || wantRecenter || relocalizing
        val eye = arCamera - ar.rotate(cameraInHead)
        // Both are level with gravity, so their difference is a turn about "up" only.
        val diff = (ours * ar.conjugate()).normalized().rotate(Vec3(0f, 0f, -1f))
        val d = atan2(-diff.x, -diff.z)
        if (!have) {
            have = true
            origin.set(eye)
            yawOffset = d
        } else {
            // A jump (ARCore finding itself again, or a bad picture): stay where you were.
            val step = eye - lastEye
            if (relocalizing || step.length() > maxStepM) {
                origin.set(origin + step)
                discontinuity = true
            }
            val err = VrMath.angleDiff(d, yawOffset)
            if (abs(err) > SNAP_RAD || relocalizing) {
                // Snap turn or recenter: turn the world about where the person stands, so they do not jump.
                val rel = turn(yawOffset, eye - origin)
                yawOffset = d
                origin.set(eye - turn(-yawOffset, rel))
            } else if (!stableHeading) {
                yawOffset = VrMath.angleDiff(yawOffset + err * (1f - exp(-dt / DRIFT_SECONDS)), 0f)
            }
        }
        lastEye.set(eye)
        if (wantRecenter) {
            wantRecenter = false
            origin.x = eye.x; origin.z = eye.z
            yawOffset = d
        }
        val out = turn(yawOffset, eye - origin)
        if (lockHeight) out.y = 0f
        return out
    }

    /** Where the person stands becomes the middle (height is kept, so the floor stays put). */
    fun recenter() { wantRecenter = true }

    fun reset() { have = false; wantRecenter = false; yawOffset = 0f }

    /** Height of ARCore's world origin in our world, to place the floor. */
    fun originY() = origin.y

    private fun turn(a: Float, v: Vec3) = Quat.axisAngle(0f, 1f, 0f, a).rotate(v)

    companion object {
        /** Bigger yaw differences than this are deliberate turns, not drift. */
        const val SNAP_RAD = 0.15f
        const val DRIFT_SECONDS = 2f

        /** The floor: the lowest flat surface clearly below the eyes (tables and beds are higher). */
        fun floorPlane(planeHeights: List<Float>, eyeY: Float): Float? =
            planeHeights.filter { it < eyeY - 0.9f }.minOrNull()

        /**
         * Where the floor is below the eyes (negative metres), from ARCore's floor height and the eyes'
         * height now, both in ARCore's world. Measured from the eyes now, not from where ARCore started
         * (the phone may have been at the waist then), and kept between sitting and tall standing.
         */
        fun floorBelowEyes(floorArY: Float, eyeArY: Float): Float = (floorArY - eyeArY).coerceIn(-2.0f, -1.0f)

        /** 0 inside the play area, rising to 1 at its edge (the real room shows through). */
        fun boundaryFade(distance: Float, radius: Float) = VrMath.smoothstep(radius - 0.35f, radius, distance)

        /**
         * Texture matrix (column-major) from where three quad corners land in the texture:
         * [c] = uv(0,0), uv(1,0), uv(0,1) as x, y pairs. The mapping is affine (turns, flips, crops).
         */
        fun affineUv(c: FloatArray, out: FloatArray = FloatArray(16)): FloatArray {
            out.fill(0f)
            out[0] = c[2] - c[0]; out[1] = c[3] - c[1]
            out[4] = c[4] - c[0]; out[5] = c[5] - c[1]
            out[10] = 1f
            out[12] = c[0]; out[13] = c[1]
            out[15] = 1f
            return out
        }
    }
}
