package com.staros.vr

import com.staros.vr.input.HandMath
import com.staros.vr.ui.HandDemo
import com.staros.vr.vr.HandModel
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Our own hand shape: the file is sound, and the shape follows the tracked points the way a hand would. */
class HandModelTest {
    private val right = HandModel.load(File("src/main/assets/handmesh/hand.bin").readBytes())
    private val left = right.mirrored()

    private fun rest(m: HandModel) = Array(HandMath.COUNT) { m.restPoint(it) }
    private fun bones(m: HandModel, pts: Array<Vec3>, shift: Vec3? = null) = FloatArray(HandModel.BONES * 16).also { m.bones(pts, shift, it) }
    private fun pos(m: HandModel, i: Int) = Vec3(m.vertices[i * HandModel.STRIDE], m.vertices[i * HandModel.STRIDE + 1], m.vertices[i * HandModel.STRIDE + 2])
    private fun dist(a: Vec3, b: Vec3) = (a - b).length()

    @Test fun theFileIsWhole() {
        assertTrue(right.vertexCount in 2000..12000)
        assertEquals(0, right.indices.size % 3)
        for (i in 0 until right.vertexCount) {
            val o = i * HandModel.STRIDE
            var sum = 0f
            for (k in 0 until 3) {
                assertTrue(right.vertices[o + 8 + k].toInt() in 0 until HandModel.BONES)
                sum += right.vertices[o + 11 + k]
            }
            assertEquals(1f, sum, 1e-3f)
            val n = Vec3(right.vertices[o + 3], right.vertices[o + 4], right.vertices[o + 5])
            assertEquals(1f, n.length(), 1e-2f)
            assertTrue(right.vertices[o + 6] in 0f..1f && right.vertices[o + 7] in 0f..1f)
        }
        // A hand's size: fingertip to wrist about 19 cm, a forearm behind it.
        val r = rest(right)
        assertEquals(0.19f, dist(r[HandMath.WRIST], r[12]), 0.02f)
    }

    @Test fun broken_or_foreign_files_are_refused() {
        val ok = File("src/main/assets/handmesh/hand.bin").readBytes()
        for (bad in listOf(ByteArray(0), "SHM2".toByteArray() + ok.copyOfRange(4, ok.size), ok.copyOf(ok.size - 2))) {
            val failed = try { HandModel.load(bad); false } catch (_: IllegalArgumentException) { true }
            assertTrue(failed)
        }
    }

    @Test fun atRestTheShapeIsUnchanged() {
        for (m in listOf(right, left)) {
            val b = bones(m, rest(m))
            val out = Vec3()
            for (i in 0 until m.vertexCount) assertTrue(dist(m.skinned(i, b, out), pos(m, i)) < 1e-4f)
        }
    }

    @Test fun movedAndTurnedTheWholeHandGoesWithIt() {
        val ax = Vec3(0.3f, 1f, -0.2f).normalized()
        val q = Quat.axisAngle(ax.x, ax.y, ax.z, 1.1f)
        val t = Vec3(0.12f, -0.3f, -0.45f)
        for (m in listOf(right, left)) {
            val pts = rest(m).map { q.rotate(it) + t }.toTypedArray()
            val b = bones(m, pts)
            val out = Vec3()
            for (i in 0 until m.vertexCount) assertTrue(dist(m.skinned(i, b, out), q.rotate(pos(m, i)) + t) < 2e-4f)
        }
    }

    @Test fun aShiftMovesItAll() {
        val shift = Vec3(0f, 0f, 0.03f)
        val b0 = bones(right, rest(right)); val b1 = bones(right, rest(right), shift)
        val a = Vec3(); val c = Vec3()
        for (i in 0 until right.vertexCount step 7) assertTrue(dist(right.skinned(i, b1, c), right.skinned(i, b0, a) + shift) < 1e-4f)
    }

    /** The index bent 90 degrees at its middle joint: its tip goes with it, the little finger stays. */
    @Test fun aBentFingerBendsAndTheOthersStay() {
        val r = rest(right)
        val pts = r.map { it.copy3() }.toTypedArray()
        // Fold the index's last two bones down toward the palm (−z) about the middle joint.
        val axisAt = pts[6]
        for (j in 7..8) {
            val d = r[j] - axisAt
            pts[j] = axisAt + Vec3(d.x, 0f, -d.y)
        }
        val b = bones(right, pts)
        val out = Vec3()
        val tipNear = (0 until right.vertexCount).minByOrNull { dist(pos(right, it), r[8]) }!!
        assertTrue("index tip ${dist(right.skinned(tipNear, b, out), pts[8])}", dist(right.skinned(tipNear, b, out), pts[8]) < 0.015f)
        val pinkyNear = (0 until right.vertexCount).minByOrNull { dist(pos(right, it), r[20]) }!!
        assertTrue(dist(right.skinned(pinkyNear, b, out), pos(right, pinkyNear)) < 1e-4f)
    }

    /** Real tracked shapes (the clip's pointing and open hands): nothing flies off, everything stays near the hand. */
    @Test fun realPosesStayHandShaped() {
        val f = HandDemo.Frame()
        for (t in floatArrayOf(0.3f, 1.0f, 4.6f, 9f, 13f)) {
            HandDemo.frame(t, f)
            for (h in 0 until f.count) {
                val m = if (h == 0) right else left
                val pts = f.hands[h]
                val b = bones(m, pts)
                val out = Vec3()
                for (i in 0 until m.vertexCount step 3) {
                    val p = m.skinned(i, b, out)
                    assertTrue(p.x.isFinite() && p.y.isFinite() && p.z.isFinite())
                    // Within reach of its hand: the forearm goes at most about 12 cm back from the wrist.
                    val near = pts.minOf { dist(it, p) }
                    assertTrue("vertex $i is ${near}m from the hand at t=$t", near < 0.13f)
                }
            }
        }
    }

    @Test fun aBrokenTrackingResultGivesNoNaN() {
        val b = bones(right, Array(HandMath.COUNT) { Vec3(0.1f, 0.2f, -0.3f) })
        for (v in b) assertTrue(v.isFinite())
        // A straight line of points (no palm).
        val line = bones(right, Array(HandMath.COUNT) { Vec3(0f, it * 0.01f, -0.4f) })
        for (v in line) assertTrue(v.isFinite())
    }

    @Test fun bothHandsFaceOutward() {
        for (m in listOf(right, left)) {
            var agree = 0; var tris = 0
            val idx = m.indices
            var k = 0
            while (k < idx.size) {
                val a = idx[k].toInt() and 0xFFFF; val b = idx[k + 1].toInt() and 0xFFFF; val c = idx[k + 2].toInt() and 0xFFFF
                val pa = pos(m, a); val face = (pos(m, b) - pa).cross(pos(m, c) - pa)
                val o = a * HandModel.STRIDE
                val n = Vec3(m.vertices[o + 3], m.vertices[o + 4], m.vertices[o + 5])
                if (face.dot(n) > 0f) agree++
                tris++; k += 3
            }
            assertTrue("$agree of $tris", agree > tris * 0.98)
        }
    }

    @Test fun theLeftHandIsTheRightOneInAMirror() {
        val r = rest(right); val l = rest(left)
        for (i in 0 until HandMath.COUNT) assertTrue(dist(l[i], Vec3(-r[i].x, r[i].y, r[i].z)) < 1e-6f)
        // Its thumb is on the other side.
        assertTrue(r[4].x < 0f && l[4].x > 0f)
    }

    private fun Float.isFinite() = !isNaN() && !isInfinite()
}
