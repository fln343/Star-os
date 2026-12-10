package com.staros.vr

import com.staros.vr.vr.Mat4
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import com.staros.vr.vr.VrMath
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI

class VrMathTest {
    private fun assertVec(e: Vec3, a: Vec3, eps: Float = 1e-4f) {
        assertEquals("x", e.x, a.x, eps); assertEquals("y", e.y, a.y, eps); assertEquals("z", e.z, a.z, eps)
    }

    @Test fun landscapeFacingNorthLooksDownMinusZ() {
        // Screen X = east, screen Y = up, screen Z (toward viewer) = south, in ENU.
        val r = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f)
        val q = VrMath.sensorToGl(r)
        assertVec(Vec3(0f, 0f, -1f), q.rotate(Vec3.FORWARD))
        assertVec(Vec3(0f, 1f, 0f), q.rotate(Vec3.UP))
        assertVec(Vec3(1f, 0f, 0f), q.rotate(Vec3.RIGHT))
    }

    @Test fun facingEastLooksDownPlusX() {
        // Screen right = south (0,-1,0), up = up, toward viewer = west (-1,0,0).
        val r = floatArrayOf(0f, 0f, -1f, -1f, 0f, 0f, 0f, 1f, 0f)
        val q = VrMath.sensorToGl(r)
        assertVec(Vec3(1f, 0f, 0f), q.rotate(Vec3.FORWARD))
        assertVec(Vec3(0f, 0f, 1f), q.rotate(Vec3.RIGHT))
    }

    @Test fun lyingFaceUpLooksDown() {
        // Identity: screen right = east, up = north, toward viewer = sky, so the viewer looks at the ground.
        val r = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        val q = VrMath.sensorToGl(r)
        assertVec(Vec3(0f, -1f, 0f), q.rotate(Vec3.FORWARD))
        assertEquals(-PI.toFloat() / 2, q.pitch(), 1e-4f)
    }

    @Test fun lookingUpPitchesUp() {
        // Camera at the sky: toward viewer = down, screen up = north, so screen right = west.
        val r = floatArrayOf(-1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, -1f)
        val q = VrMath.sensorToGl(r)
        assertVec(Vec3(0f, 1f, 0f), q.rotate(Vec3.FORWARD))
        assertEquals(PI.toFloat() / 2, q.pitch(), 1e-4f)
    }

    @Test fun recenterRemovesYaw() {
        val q = Quat.yawPitch(1.2f, 0.3f)
        val c = VrMath.applyRecenter(q, q.yaw())
        assertEquals(0f, c.yaw(), 1e-4f)
        assertEquals(0.3f, c.pitch(), 1e-4f)
    }

    @Test fun viewMatrixInvertsPose() {
        val p = Vec3(1f, 1.6f, -2f)
        val q = Quat.yawPitch(0.7f, -0.2f)
        val view = Mat4.view(FloatArray(16), p, q)
        // A point 3 m in front of the eye ends at (0,0,-3) in eye space.
        val world = p + q.rotate(Vec3(0f, 0f, -3f))
        assertVec(Vec3(0f, 0f, -3f), Mat4.transformPoint(view, world))
        // trs(p,q) * view == identity
        val m = Mat4.mul(Mat4.trs(FloatArray(16), p, q), view)
        val id = Mat4.identity()
        for (i in 0 until 16) assertEquals(id[i], m[i], 1e-4f)
    }

    @Test fun frustumMapsEdgesToClipEdges() {
        val proj = Mat4.frustumTan(FloatArray(16), 1f, 0.5f, 0.8f, 0.8f, 0.1f, 100f)
        // A point at tan(-1) horizontally (left edge) maps to NDC x = -1.
        val z = -2f
        val x = -1f * 2f
        val cx = proj[0] * x + proj[8] * z
        val cw = proj[11] * z
        assertEquals(-1f, cx / cw, 1e-4f)
        val x2 = 0.5f * 2f
        assertEquals(1f, (proj[0] * x2 + proj[8] * z) / cw, 1e-4f)
    }

    @Test fun lookRotationMatchesDirection() {
        val d = Vec3(0.3f, -0.2f, -1f).normalized()
        assertVec(d, Quat.lookRotation(d).rotate(Vec3.FORWARD))
    }

    @Test fun fromToTurnsOneDirectionOntoAnother() {
        val up = Vec3(0f, 1f, 0f)
        for (d in listOf(Vec3(1f, 2f, -0.5f), Vec3(0f, 0f, -1f), Vec3(0f, 1f, 0f), Vec3(0f, -1f, 0f), Vec3(-3f, 0.1f, 0f))) {
            assertVec(d.normalized(), Quat.fromTo(up, d).rotate(up))
        }
    }

    @Test fun slerpEnds() {
        val a = Quat.yawPitch(0f, 0f)
        val b = Quat.yawPitch(1f, 0f)
        assertEquals(0.5f, a.slerp(b, 0.5f).yaw(), 1e-4f)
    }
}
