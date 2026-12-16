package com.staros.vr

import com.staros.vr.vr.PoseFusion
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI

class PoseFusionTest {
    private fun yawQ(a: Float) = Quat.axisAngle(0f, 1f, 0f, a)
    private fun near(a: Vec3, b: Vec3, eps: Float = 1e-3f) {
        assertEquals("x", b.x, a.x, eps); assertEquals("y", b.y, a.y, eps); assertEquals("z", b.z, a.z, eps)
    }

    @Test fun startsAtZero() {
        val f = PoseFusion(cameraInHead = Vec3(0f, 0f, 0f))
        near(f.update(yawQ(0f), yawQ(0f), Vec3(5f, 1f, 2f), 0.016f), Vec3())
    }

    @Test fun walkingForwardMovesForward() {
        val f = PoseFusion(cameraInHead = Vec3(0f, 0f, 0f))
        f.update(yawQ(0f), yawQ(0f), Vec3(0f, 0f, 0f), 0.016f)
        near(f.update(yawQ(0f), yawQ(0f), Vec3(0f, 0f, -1f), 0.016f), Vec3(0f, 0f, -1f))
    }

    @Test fun arWorldTurnedIsTurnedBack() {
        // ARCore's world is turned 90 degrees from ours: its -X is our forward.
        val f = PoseFusion(cameraInHead = Vec3(0f, 0f, 0f))
        val ours = yawQ(0f)
        val ar = yawQ((PI / 2).toFloat())
        f.update(ours, ar, Vec3(0f, 0f, 0f), 0.016f)
        // Walking along the AR camera's forward (its -Z turned by 90 deg = -X) is our forward (-Z).
        near(f.update(ours, ar, Vec3(-1f, 0f, 0f), 0.016f), Vec3(0f, 0f, -1f))
    }

    @Test fun cameraAheadOfEyesIsRemoved() {
        // Turning the head in place moves the phone camera on a circle, not the eyes.
        val f = PoseFusion(cameraInHead = Vec3(0f, 0f, -0.1f))
        f.update(yawQ(0f), yawQ(0f), Vec3(0f, 0f, -0.1f), 0.016f)
        val a = (PI / 2).toFloat()
        val cam = yawQ(a).rotate(Vec3(0f, 0f, -0.1f))
        near(f.update(yawQ(a), yawQ(a), cam, 0.016f), Vec3())
    }

    @Test fun snapTurnKeepsPosition() {
        val f = PoseFusion(cameraInHead = Vec3(0f, 0f, 0f))
        f.update(yawQ(0f), yawQ(0f), Vec3(0f, 0f, 0f), 0.016f)
        val before = f.update(yawQ(0f), yawQ(0f), Vec3(1f, 0f, -2f), 0.016f)
        // Snap turn: our yaw jumps 30 degrees, ARCore's does not.
        val after = f.update(yawQ(0.5236f), yawQ(0f), Vec3(1f, 0f, -2f), 0.016f)
        near(after, before)
        // ...and walking forward now goes the new forward way.
        val step = f.update(yawQ(0.5236f), yawQ(0f), Vec3(1f, 0f, -3f), 0.016f) - after
        near(step, yawQ(0.5236f).rotate(Vec3(0f, 0f, -1f)))
    }

    @Test fun slowDriftIsSmoothed() {
        val f = PoseFusion(cameraInHead = Vec3(0f, 0f, 0f))
        f.update(yawQ(0f), yawQ(0f), Vec3(0f, 0f, 0f), 0.016f)
        f.update(yawQ(0.02f), yawQ(0f), Vec3(0f, 0f, 0f), 0.016f)
        // A small difference moves the offset only a little each frame.
        assert(f.yawOffset > 0f && f.yawOffset < 0.02f)
    }

    @Test fun recenterMakesHereTheMiddle() {
        val f = PoseFusion(cameraInHead = Vec3(0f, 0f, 0f))
        f.update(yawQ(0f), yawQ(0f), Vec3(0f, 0f, 0f), 0.016f)
        f.update(yawQ(0f), yawQ(0f), Vec3(2f, 0.3f, 0f), 0.016f)
        f.recenter()
        val p = f.update(yawQ(0f), yawQ(0f), Vec3(2f, 0.3f, 0f), 0.016f)
        assertEquals(0f, p.x, 1e-3f); assertEquals(0f, p.z, 1e-3f)
        // Height is kept: recentering does not move the floor.
        assertEquals(0.3f, p.y, 1e-3f)
    }

    @Test fun floorIsLowestPlaneWellBelowEyes() {
        // Eyes at 1.5 m (AR world); a table at 0.75 m, the floor at 0.0 m, a shelf at 1.4 m.
        assertEquals(0f, PoseFusion.floorPlane(listOf(0.75f, 0f, 1.4f), eyeY = 1.5f)!!, 1e-6f)
        // A plane at eye height or just below is not a floor.
        assertEquals(null, PoseFusion.floorPlane(listOf(1.2f), eyeY = 1.5f))
    }

    @Test fun boundaryFadesNearTheEdge() {
        assertEquals(0f, PoseFusion.boundaryFade(0.5f, 1.5f), 1e-6f)
        assertEquals(1f, PoseFusion.boundaryFade(1.6f, 1.5f), 1e-6f)
        val mid = PoseFusion.boundaryFade(1.33f, 1.5f)
        assert(mid > 0.2f && mid < 0.9f)
    }

    @Test fun texMatrixFromCorners() {
        // A 90-degree turned mapping: uv(0,0)->(1,0), uv(1,0)->(1,1), uv(0,1)->(0,0).
        val m = PoseFusion.affineUv(floatArrayOf(1f, 0f, 1f, 1f, 0f, 0f))
        fun map(u: Float, v: Float) = Pair(m[0] * u + m[4] * v + m[12], m[1] * u + m[5] * v + m[13])
        assertEquals(Pair(1f, 0f), map(0f, 0f))
        assertEquals(Pair(1f, 1f), map(1f, 0f))
        assertEquals(Pair(0f, 0f), map(0f, 1f))
        assertEquals(Pair(0f, 1f), map(1f, 1f))
    }

    @Test fun heightStaysPutSoYouNeverSinkIntoTheFloor() {
        val f = PoseFusion(cameraInHead = Vec3(0f, 0f, 0f), lockHeight = true)
        f.update(yawQ(0f), yawQ(0f), Vec3(0f, 1.5f, 0f), 0.016f)
        // ARCore's height drifts down by 40 cm while you walk a metre forward.
        near(f.update(yawQ(0f), yawQ(0f), Vec3(0f, 1.1f, -1f), 0.016f), Vec3(0f, 0f, -1f))
    }

    @Test fun aTrackingJumpIsNotAStep() {
        val f = PoseFusion(cameraInHead = Vec3(0f, 0f, 0f), maxStepM = 0.3f)
        f.update(yawQ(0f), yawQ(0f), Vec3(0f, 0f, 0f), 0.016f)
        val a = f.update(yawQ(0f), yawQ(0f), Vec3(0f, 0f, -0.05f), 0.016f)
        near(a, Vec3(0f, 0f, -0.05f))
        // ARCore jumps 2 m in one picture: you stay where you were...
        near(f.update(yawQ(0f), yawQ(0f), Vec3(2f, 0f, -0.05f), 0.016f), a)
        // ...and the next real step moves you from there.
        near(f.update(yawQ(0f), yawQ(0f), Vec3(2f, 0f, -0.1f), 0.016f), Vec3(0f, 0f, -0.1f))
    }

    @Test fun theFloorIsMeasuredFromTheEyesNow() {
        // ARCore started with the phone at the waist (y 0); the floor is at -1.0, the eyes now at 0.6.
        assertEquals(-1.6f, PoseFusion.floorBelowEyes(-1.0f, 0.6f), 1e-5f)
        // Nonsense is kept between sitting and tall standing.
        assertEquals(-1.0f, PoseFusion.floorBelowEyes(-0.2f, 0f), 1e-5f)
        assertEquals(-2.0f, PoseFusion.floorBelowEyes(-3f, 0f), 1e-5f)
    }
}
