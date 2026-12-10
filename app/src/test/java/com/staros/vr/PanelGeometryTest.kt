package com.staros.vr

import com.staros.vr.panel.PanelGeometry
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class PanelGeometryTest {
    private val o = Vec3()

    @Test fun flatCentreHit() {
        val g = PanelGeometry(distance = 2f, width = 1.6f)
        val h = g.hit(o, Vec3(0f, 0f, -1f))!!
        assertEquals(0.5f, h.u, 1e-4f); assertEquals(0.5f, h.v, 1e-4f); assertEquals(2f, h.t, 1e-4f)
    }

    @Test fun flatTopLeftIsSmallUv() {
        val g = PanelGeometry(distance = 2f, width = 1.6f)
        val h = g.hit(o, Vec3(-0.7f, 0.4f, -2f).normalized())!!
        assertTrue(h.u < 0.1f); assertTrue(h.v < 0.15f)
    }

    @Test fun missesOutsideAndBehind() {
        val g = PanelGeometry(distance = 2f, width = 1.6f)
        assertNull(g.hit(o, Vec3(0f, 0f, 1f)))
        assertNull(g.hit(o, Vec3(-3f, 0f, -2f).normalized()))
    }

    @Test fun yawedPanelFacesPerson() {
        val g = PanelGeometry(yaw = 1.2f, distance = 2.5f, width = 1f)
        val dir = Quat.yawPitch(1.2f, 0f).rotate(Vec3(0f, 0f, -1f))
        val h = g.hit(o, dir)!!
        assertEquals(0.5f, h.u, 1e-3f); assertEquals(2.5f, h.t, 1e-3f)
        val n = g.normalAt(0.5f)
        assertEquals(-1f, n.dot(dir), 1e-3f)
    }

    @Test fun fullyCurvedIsEquidistant() {
        val g = PanelGeometry(distance = 2f, width = 3f, curved = true, curvature = 1f)
        assertEquals(1.5f, g.arc, 1e-4f)
        for (deg in listOf(-40, -20, 0, 15, 42)) {
            val a = Math.toRadians(deg.toDouble()).toFloat()
            val h = g.hit(o, Vec3(-sin(a), 0f, -cos(a)))
            assertNotNull("angle $deg", h)
            assertEquals("distance at $deg", 2f, h!!.t, 1e-3f)
            // Looking left (positive yaw) hits the left part of the window.
            assertEquals(0.5f - a / g.arc, h.u, 1e-3f)
        }
    }

    @Test fun curvedHitMatchesPointAt() {
        val g = PanelGeometry(yaw = -0.4f, pitch = 0.1f, distance = 1.7f, width = 2.2f, curved = true, curvature = 0.6f)
        for ((u, v) in listOf(0.1f to 0.2f, 0.5f to 0.5f, 0.93f to 0.8f)) {
            val p = g.pointAt(u, v)
            val h = g.hit(o, p.normalized())!!
            assertEquals(u, h.u, 2e-3f); assertEquals(v, h.v, 2e-3f); assertEquals(p.length(), h.t, 2e-3f)
        }
    }

    @Test fun curvedEdgesComeTowardsPerson() {
        val g = PanelGeometry(distance = 2f, width = 2f, curved = true, curvature = 1f)
        assertEquals(2f, g.pointAt(0f, 0.5f).length(), 1e-3f)
        val flat = PanelGeometry(distance = 2f, width = 2f)
        assertTrue(flat.pointAt(0f, 0.5f).length() > 2.2f)
    }

    @Test fun yawPitchRoundTrip() {
        val d = Quat.yawPitch(0.7f, -0.3f).rotate(Vec3(0f, 0f, -1f))
        val (y, p) = PanelGeometry.yawPitchOf(d)
        assertEquals(0.7f, y, 1e-4f); assertEquals(-0.3f, p, 1e-4f)
    }
}
