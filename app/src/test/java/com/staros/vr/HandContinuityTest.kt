package com.staros.vr

import com.staros.vr.input.*
import com.staros.vr.ui.RobotScene
import com.staros.vr.ui.Sword
import com.staros.vr.vr.Quat
import com.staros.vr.vr.HandModel
import java.io.File
import com.staros.vr.vr.Vec3
import org.junit.Assert.*
import org.junit.Test

class HandContinuityTest {
    private val left = Pointer(Pointer.Kind.LEFT_HAND)
    private val right = Pointer(Pointer.Kind.RIGHT_HAND)
    private val input = HandInput(left, right) { _, _ -> null }
    private fun ns(ms: Int) = 1_000_000L * (ms + 1000)
    private fun pose(ms: Int, x: Float, right: Boolean, closed: Boolean = false) = HandPose(right).apply {
        timeNs = ns(ms)
        if (closed) reach.fill(0.8f)
        val dx = if (right) 0.032f else -0.032f
        for (p in points) p.set(Vec3(x, 0f, -0.42f))
        points[0].y = -0.08f
        for (i in 1..8) points[i].x -= dx
        for (i in 13..20) points[i].x += dx
    }
    private fun render(ms: Int, vararg hands: HandPose) =
        input.advance(hands.toList(), Vec3(), Quat(), 0.02f, ns(ms))

    @Test fun crossingAtSameCentreKeepsBothEvenWithBadLabelsAndChangingOrder() {
        val tracks = HandSides.Tracks()
        for (i in -5..5) {
            val a = pose(0, i * 0.02f, false).points
            val b = pose(0, -i * 0.02f, true).points
            val reverse = i % 2 != 0
            val ids = tracks.match(if (reverse) listOf(b,a) else listOf(a,b),
                listOf(reverse || i == 0, !reverse && i != 0), ns(i * 33))
            assertArrayEquals("step $i", if (reverse) intArrayOf(1,0) else intArrayOf(0,1), ids)
        }
    }

    @Test fun duplicateDetectionStillProducesOneHand() {
        val tracks = HandSides.Tracks()
        val a = pose(0, 0f, true).points
        val b = pose(0, 0.005f, true).points
        assertArrayEquals(intArrayOf(1,-1), tracks.match(listOf(a,b), listOf(true,false), ns(0)))
    }

    @Test fun occlusionHoldsBothWithoutGeneratingTouchesAndEventuallyExpires() {
        for (ms in 0..100 step 20) render(ms, pose(ms,0f,false),pose(ms,0.03f,true))
        for (ms in 120..900 step 20) render(ms, pose(ms,0.03f,true))
        assertEquals(2, input.visible.size)
        assertEquals(1f, input.visible.first().alpha, 0f)
        assertFalse(left.active)
        assertEquals(0, left.pressesBegun)
        render(1250,pose(1250,0.03f,true))
        assertTrue(input.visible.single().right)
    }

    @Test fun swordSurvivesBlurOneBadFrameAndRejoinThenDropsOnDeliberateOpen() {
        val scene = RobotScene({ error("No rendering") }, -1f) { _, _ -> }
        scene.place(Vec3(3f,0f,-3f),0f)
        scene.placeSword(Vec3(0f,0f,-0.42f))
        for (ms in 0..2000 step 20) {
            if (ms in 420..1280) render(ms)
            else render(ms, pose(ms, if (ms < 1300) 0f else 0.2f, true, ms != 340 && ms < 1540))
            scene.update(0.02f, input.visible, left, right, Vec3())
            if (ms in 300..1520) {
                assertTrue("lost press $ms", right.pressed)
                assertEquals("sword $ms", 1, scene.sword.heldBy)
                assertEquals(1f, input.visible.single().alpha, 0f)
            }
            if (ms == 1300) assertTrue(input.visible.single().points[0].x in 0.01f..0.12f)
        }
        assertEquals(Sword.State.DROPPED, scene.sword.state)
        assertFalse(right.pressed)
    }

    @Test fun staleHandCannotStartGripAndExistingGripExpires() {
        render(0,pose(0,0f,true,true))
        render(300)
        assertFalse(right.pressed)
        for (ms in 400..800 step 20) render(ms, pose(ms,0f,true,true))
        assertTrue(right.pressed)
        render(2200)
        assertFalse(right.pressed)
        assertTrue(input.visible.isEmpty())
    }

    @Test fun screenTouchIsNotKeptDownDuringLoss() {
        for (ms in 0..400 step 20) render(ms, pose(ms,0f,true,true))
        right.mode = Pointer.Mode.TOUCH
        render(620)
        assertFalse(right.pressed)
        assertFalse(right.active)
    }

    @Test fun smallAlternatingJitterDoesNotGetPredictedAsMotion() {
        val lead = HandMath.Lead()
        val delta = Vec3()
        for (i in 0..50) {
            lead.observe(Vec3(if (i % 2 == 0) 0.002f else -0.002f,0f,0f), ns(i * 33))
            lead.offset(ns(i * 33 + 55), delta)
            assertTrue(delta.length() < 0.0005f)
        }
    }

    @Test fun runawayJointsCannotStretchEitherRenderedHand() {
        val model = HandModel.load(File("src/main/assets/handmesh/hand.bin").readBytes())
        for (m in listOf(model, model.mirrored())) {
            val points = Array(21) { m.restPoint(it) }
            points[5].x += 0.22f
            points[7].y += 0.38f
            points[8].y += 0.38f
            points[20].x -= 0.42f
            val matrices = FloatArray(HandModel.BONES * 16)
            m.bones(points, null, matrices)
            val p = Vec3()
            for (i in 0 until m.vertexCount) {
                m.skinned(i, matrices, p)
                assertTrue("lateral stretch $p", kotlin.math.abs(p.x) < 0.115f)
                assertTrue("finger stretch $p", p.y < 0.235f)
            }
            // Only the mesh is constrained. Gesture recognition still has the original observations.
            assertTrue(points[8].y > 0.5f)
        }
    }
}
