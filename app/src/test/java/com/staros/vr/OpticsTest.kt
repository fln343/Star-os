package com.staros.vr

import com.staros.vr.vr.Optics
import com.staros.vr.vr.ScreenGeometry
import com.staros.vr.vr.ViewerProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpticsTest {
    // Galaxy S20 Ultra in landscape: 3200x1440, about 154 x 69.6 mm of active area.
    private val s20 = ScreenGeometry(3200, 1440, 154.0f, 69.6f)
    private val p = ViewerProfile.VR_BOX

    @Test fun eyesAreMirrorImages() {
        val l = Optics.eyeFov(p, s20, 0)
        val r = Optics.eyeFov(p, s20, 1)
        assertEquals(l.left, r.right, 1e-4f)
        assertEquals(l.right, r.left, 1e-4f)
        assertEquals(l.up, r.up, 1e-4f)
    }

    @Test fun fovIsClampedByTheLens() {
        val f = Optics.eyeFov(p, s20, 0)
        val maxT = Math.tan(Math.toRadians(p.maxFovDeg.toDouble())).toFloat()
        assertTrue(f.left <= maxT + 1e-5f && f.right <= maxT + 1e-5f && f.up <= maxT + 1e-5f)
        assertTrue(f.left > 0.3f && f.up > 0.3f)
    }

    @Test fun lensCentreSamplesTextureCentreOfFrustum() {
        val fov = Optics.eyeFov(p, s20, 0)
        // Ray straight through the lens centre (tangent 0) is at the frustum's zero point.
        val (ex, ey) = Optics.screenToEye(p, 0f, 0f)
        val u = (ex + fov.left) / (fov.left + fov.right)
        val v = (ey + fov.down) / (fov.down + fov.up)
        assertEquals(fov.left / (fov.left + fov.right), u, 1e-5f)
        assertEquals(fov.down / (fov.down + fov.up), v, 1e-5f)
    }

    @Test fun distortionPushesEdgesOutward() {
        val (e, _) = Optics.screenToEye(p, 0.8f, 0f)
        assertTrue(e > 0.8f)
    }

    @Test fun meshCoversHalfScreen() {
        val fov = Optics.eyeFov(p, s20, 1)
        val m = Optics.mesh(p, s20, 1, fov, 10)
        var minX = 9f; var maxX = -9f
        for (i in m.indices step 4) { minX = minOf(minX, m[i]); maxX = maxOf(maxX, m[i]) }
        assertEquals(0f, minX, 1e-5f)
        assertEquals(1f, maxX, 1e-5f)
        assertEquals(9 * 9 * 6, Optics.meshIndices(10).size)
    }
}
