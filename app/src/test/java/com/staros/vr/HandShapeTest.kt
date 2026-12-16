package com.staros.vr

import com.staros.vr.vr.HandShape
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The grey shadow hand: one smooth hand shape (fingers, palm, wrist) built from the 21 tracked points. */
class HandShapeTest {

    /** An open right hand, fingers up, palm toward the viewer, 0.4 m in front (metres, like the tracker gives). */
    private fun openHand(): Array<Vec3> {
        val p = arrayOf(
            0f, 0f,
            0.025f, 0.02f, 0.045f, 0.045f, 0.06f, 0.07f, 0.075f, 0.09f,
            0.03f, 0.09f, 0.035f, 0.13f, 0.038f, 0.155f, 0.04f, 0.175f,
            0.008f, 0.095f, 0.008f, 0.14f, 0.008f, 0.168f, 0.008f, 0.19f,
            -0.013f, 0.09f, -0.016f, 0.13f, -0.018f, 0.155f, -0.02f, 0.175f,
            -0.032f, 0.08f, -0.038f, 0.11f, -0.042f, 0.128f, -0.045f, 0.145f,
        )
        return Array(21) { Vec3(p[it * 2], p[it * 2 + 1] - 0.3f, -0.4f) }
    }

    private fun build(pts: Array<Vec3>): FloatArray {
        val out = FloatArray(HandShape.VERTS * HandShape.STRIDE)
        HandShape.build(pts, out)
        return out
    }

    private fun v(o: FloatArray, i: Int) = Vec3(o[i * 7], o[i * 7 + 1], o[i * 7 + 2])
    private fun n(o: FloatArray, i: Int) = Vec3(o[i * 7 + 3], o[i * 7 + 4], o[i * 7 + 5])

    /** Does the line through [from] along [dir] cross any triangle of the shape? */
    private fun lineHits(o: FloatArray, from: Vec3, dir: Vec3): Boolean {
        val idx = HandShape.INDICES
        var t = 0
        while (t < idx.size) {
            val a = v(o, idx[t].toInt()); val b = v(o, idx[t + 1].toInt()); val c = v(o, idx[t + 2].toInt())
            t += 3
            val e1 = b - a; val e2 = c - a
            val pv = dir.cross(e2)
            val det = e1.dot(pv)
            if (abs(det) < 1e-12f) continue
            val tv = from - a
            val u = tv.dot(pv) / det
            if (u < 0f || u > 1f) continue
            val qv = tv.cross(e1)
            val w = dir.dot(qv) / det
            if (w < 0f || u + w > 1f) continue
            return true
        }
        return false
    }

    private fun segDist(p: Vec3, a: Vec3, b: Vec3): Float {
        val ab = b - a
        val l2 = ab.dot(ab)
        val t = if (l2 < 1e-12f) 0f else ((p - a).dot(ab) / l2).coerceIn(0f, 1f)
        return (p - (a + ab * t)).length()
    }

    /** Distance to the hand's skeleton: its bones and the forearm going back from the wrist. */
    private fun skeletonDist(p: Vec3, pts: Array<Vec3>): Float {
        val bones = com.staros.vr.input.HandMath.BONES
        var best = Float.MAX_VALUE
        var i = 0
        while (i < bones.size) { best = minOf(best, segDist(p, pts[bones[i]], pts[bones[i + 1]])); i += 2 }
        val back = pts[0] + (pts[0] - pts[9]).normalized() * 0.23f
        best = minOf(best, segDist(p, pts[0], back))
        // The palm between the knuckles.
        for (k in intArrayOf(5, 9, 13, 17)) best = minOf(best, segDist(p, pts[0], pts[k]))
        return best
    }

    @Test
    fun theShapeHasAFixedSizeAndValidIndices() {
        val o = build(openHand())
        assertEquals(HandShape.VERTS * 7, o.size)
        assertEquals(0, HandShape.INDICES.size % 3)
        for (k in HandShape.INDICES) assertTrue(k in 0 until HandShape.VERTS)
        // Light enough to rebuild every frame for both hands.
        assertTrue("verts ${HandShape.VERTS}", HandShape.VERTS < 1200)
    }

    @Test
    fun theShapeHugsTheHandAndItsNormalsPointOut() {
        val pts = openHand()
        val o = build(pts)
        for (i in 0 until HandShape.VERTS) {
            val p = v(o, i)
            assertFalse("NaN at $i", p.x.isNaN() || p.y.isNaN() || p.z.isNaN())
            val d = skeletonDist(p, pts)
            assertTrue("vertex $i is $d m from the hand", d < 0.045f)
            val nn = n(o, i)
            assertEquals("normal length at $i", 1f, nn.length(), 1e-3f)
        }
        // Every real (non-flat) triangle faces outward: its winding agrees with its vertex normals.
        val idx = HandShape.INDICES
        var t = 0
        var faces = 0
        while (t < idx.size) {
            val ia = idx[t].toInt(); val ib = idx[t + 1].toInt(); val ic = idx[t + 2].toInt()
            t += 3
            val a = v(o, ia); val b = v(o, ib); val c = v(o, ic)
            val g = (b - a).cross(c - a)
            if (g.length() < 1e-9f) continue
            val avg = n(o, ia) + n(o, ib) + n(o, ic)
            assertTrue("triangle ${t / 3 - 1} faces inward", g.dot(avg) > 0f)
            faces++
        }
        assertTrue(faces > HandShape.INDICES.size / 3 / 2)
    }

    @Test
    fun thePalmIsFilledAndTheFingersAreSeparate() {
        val pts = openHand()
        val o = build(pts)
        val toViewer = Vec3(0f, 0f, 1f)
        // Middle of the palm, and between the index and middle knuckles: covered (a hand, not a skeleton).
        assertTrue(lineHits(o, Vec3(0f, -0.25f, -0.4f), toViewer))
        assertTrue(lineHits(o, Vec3(0.019f, 0.085f - 0.3f, -0.4f), toViewer))
        // Each finger is solid along its length.
        assertTrue(lineHits(o, (pts[6] + pts[7]) * 0.5f, toViewer))
        assertTrue(lineHits(o, (pts[19] + pts[20]) * 0.5f, toViewer))
        // Between spread fingertips there is nothing: fingers, not a mitten.
        assertFalse(lineHits(o, (pts[8] + pts[12]) * 0.5f, toViewer))
        assertFalse(lineHits(o, (pts[16] + pts[20]) * 0.5f, toViewer))
        // Nothing far past the fingertip.
        assertFalse(lineHits(o, pts[12] + Vec3(0f, 0.012f, 0f), toViewer))
    }

    @Test
    fun theFingertipIsRoundedAtTheTrackedTip() {
        val pts = openHand()
        val o = build(pts)
        // The furthest point of the shape along the middle finger is the tracked tip itself (not short, not long).
        val dir = (pts[12] - pts[11]).normalized()
        var far = -1f
        for (i in 0 until HandShape.VERTS) far = maxOf(far, (v(o, i) - pts[11]).dot(dir))
        val tip = (pts[12] - pts[11]).length()
        assertEquals(tip, far, 0.002f)
    }

    @Test
    fun theWristFadesOutAndTheHandDoesNot() {
        val pts = openHand()
        val o = build(pts)
        var faded = 0
        for (i in 0 until HandShape.VERTS) {
            val fade = o[i * 7 + 6]
            assertTrue(fade in 0f..1f)
            val p = v(o, i)
            // Fingers and palm are fully there.
            if (p.y > pts[0].y + 0.03f) assertEquals("fade at $i", 1f, fade, 1e-6f)
            if (fade < 0.01f) {
                faded++
                assertTrue("only the wrist end fades", p.y < pts[0].y - 0.03f)
            }
        }
        assertTrue(faded > 0)
    }

    @Test
    fun aBigHandIsDrawnFullerThanASmallOne() {
        val small = openHand()
        val big = Array(21) { small[0] + (small[it] - small[0]) * 1.3f }
        /** Thickness of the middle finger at its middle joint, across the hand. */
        fun width(pts: Array<Vec3>, window: Float): Float {
            val o = build(pts)
            val c = pts[10]
            var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
            for (i in 0 until HandShape.VERTS) {
                val p = v(o, i)
                if (abs(p.y - c.y) < 0.004f && abs(p.x - c.x) < window) { lo = minOf(lo, p.x); hi = maxOf(hi, p.x) }
            }
            return hi - lo
        }
        val wSmall = width(small, 0.013f)
        val wBig = width(big, 0.017f)
        assertTrue("small $wSmall big $wBig", wBig > wSmall * 1.15f)
        assertTrue("small $wSmall", wSmall in 0.014f..0.026f)
    }

    @Test
    fun brokenPointsGiveNoNaN() {
        val o = build(Array(21) { Vec3() })
        for (f in o) assertFalse(f.isNaN())
        val line = Array(21) { Vec3(0f, it * 0.01f, -0.4f) }
        for (f in build(line)) assertFalse(f.isNaN())
    }
}
