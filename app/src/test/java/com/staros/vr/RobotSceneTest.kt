package com.staros.vr

import com.staros.vr.input.HandMath
import com.staros.vr.input.HandPose
import com.staros.vr.input.Pointer
import com.staros.vr.ui.Ragdoll
import com.staros.vr.ui.RobotScene
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Your hands and the robot: a punch lands, knocks it down and draws blood; a grab carries it; blood can be off. */
class RobotSceneTest {
    private val floor = -1.6f
    private val head = Vec3(0f, 0f, 0f)
    private val left = Pointer(Pointer.Kind.LEFT_HAND).apply { active = false }
    private val right = Pointer(Pointer.Kind.RIGHT_HAND).apply { active = true }

    private fun hand(at: Vec3) = HandPose(true).also { h -> for (i in 0 until HandMath.COUNT) h.points[i].set(at) }

    private fun scene(hits: MutableList<Float> = ArrayList()) =
        RobotScene({ throw IllegalStateException("no GL in tests") }, floor) { hits.add(it) }.also {
            // In front of you (yaw 0 = straight ahead), facing you.
            it.place(Vec3(0f, 0f, -0.6f), 0f)
        }

    private fun punch(s: RobotScene, target: Vec3) {
        // The fist comes from 30 cm in front of the target to its surface in a tenth of a second.
        for (k in 0..5) {
            val at = target + Vec3(0f, 0f, 0.3f - 0.06f * k)
            s.update(1f / 60f, listOf(hand(at)), left, right, head)
        }
    }

    @Test fun aPunchToTheHeadKnocksItDownWithBlood() {
        val hits = ArrayList<Float>()
        val s = scene(hits)
        repeat(30) { s.update(1f / 60f, emptyList(), left, right, head) }
        val face = s.body.pos[Ragdoll.HEAD].copy3() + Vec3(0f, 0f, Ragdoll.RADIUS[Ragdoll.HEAD])
        punch(s, face)
        assertEquals("one hit", 1, hits.size)
        assertTrue("a hard hit: ${hits[0]}", hits[0] >= Ragdoll.KNOCKOUT)
        assertEquals(Ragdoll.State.OUT, s.body.state)
        assertTrue(s.dropCount > 0)
        // The blood falls and stays on the floor; the robot lies down.
        repeat(150) { s.update(1f / 60f, emptyList(), left, right, head) }
        assertTrue(s.stainCount > 0)
        assertTrue(s.body.headHeight() < 0.5f)
    }

    @Test fun withBloodOffThereIsNone() {
        val s = scene()
        s.blood = false
        repeat(30) { s.update(1f / 60f, emptyList(), left, right, head) }
        punch(s, s.body.pos[Ragdoll.CHEST].copy3() + Vec3(0f, 0f, Ragdoll.RADIUS[Ragdoll.CHEST]))
        repeat(120) { s.update(1f / 60f, emptyList(), left, right, head) }
        assertEquals(0, s.dropCount)
        assertEquals(0, s.stainCount)
    }

    @Test fun aStillHandNearItDoesNothing() {
        val hits = ArrayList<Float>()
        val s = scene(hits)
        val near = s.body.pos[Ragdoll.CHEST].copy3() + Vec3(0f, 0f, Ragdoll.RADIUS[Ragdoll.CHEST] + 0.02f)
        repeat(60) { s.update(1f / 60f, listOf(hand(near)), left, right, head) }
        assertTrue(hits.isEmpty())
        assertEquals(Ragdoll.State.STANDING, s.body.state)
    }

    @Test fun aPinchCarriesItAndLettingGoThrowsIt() {
        val s = scene()
        repeat(20) { s.update(1f / 60f, emptyList(), left, right, head) }
        val at = s.body.pos[Ragdoll.HEAD].copy3()
        right.pinchPoint = at.copy3()
        right.pressed = true
        s.update(1f / 60f, listOf(hand(at)), left, right, head)
        // Carried 40 cm to the right.
        for (k in 1..20) {
            at.x += 0.02f
            right.pinchPoint = at.copy3()
            s.update(1f / 60f, listOf(hand(at)), left, right, head)
        }
        assertEquals(at.x, s.body.pos[Ragdoll.HEAD].x, 0.02f)
        right.pressed = false
        s.update(1f / 60f, listOf(hand(at)), left, right, head)
        assertTrue(!s.body.held)
    }
}
