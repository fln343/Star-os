package com.staros.vr

import com.staros.vr.input.HandMath
import com.staros.vr.input.HandPose
import com.staros.vr.input.Pointer
import com.staros.vr.ui.Ragdoll
import com.staros.vr.ui.RobotScene
import com.staros.vr.ui.Sword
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
        RobotScene({ throw IllegalStateException("no GL in tests") }, floor) { h, cut -> hits.add(if (cut) -h else h) }.also {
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

    /** A fist at [p] whose knuckles run along x: a sword in it points along +x, its edge forward (−z). */
    private fun fist(p: Vec3) = HandPose(true).also { h ->
        for (i in 0 until HandMath.COUNT) h.points[i].set(p)
        h.points[HandMath.INDEX_MCP].set(p + Vec3(0.04f, 0f, 0f))
        h.points[HandMath.PINKY_MCP].set(p + Vec3(-0.04f, 0f, 0f))
        h.points[HandMath.MIDDLE_MCP].set(p + Vec3(0.013f, 0f, -0.01f))
        h.points[HandMath.WRIST].set(p + Vec3(0f, 0f, 0.08f))
    }

    /** Takes the sword from its stand with the right hand at [at]. */
    private fun takeSword(s: RobotScene, at: Vec3) {
        s.placeSword(at)
        right.pressed = true; right.fist = true
        s.update(1f / 60f, listOf(fist(at)), left, right, head)
        assertEquals(Sword.State.HELD, s.sword.state)
        assertEquals(1, s.sword.heldBy)
    }

    @Test fun aFastSwingThroughTheNeckTakesTheHeadOff() {
        val hits = ArrayList<Float>()
        val s = scene(hits)
        repeat(20) { s.update(1f / 60f, emptyList(), left, right, head) }
        val neckY = (s.body.pos[Ragdoll.NECK].y + s.body.pos[Ragdoll.HEAD].y) / 2f
        // The hilt to the left at neck height, the blade reaching across in front of it ...
        val hilt = Vec3(-0.5f, neckY, -0.3f)
        takeSword(s, hilt)
        // ... swept back through the neck in a tenth of a second.
        for (k in 1..6) { hilt.z -= 0.1f; s.update(1f / 60f, listOf(fist(hilt)), left, right, head) }
        assertTrue("the head is off", s.body.headOff)
        assertTrue("a cut was heard", hits.any { it < 0f })
        // It drops; the head lies apart from the body.
        repeat(120) { s.update(1f / 60f, listOf(fist(hilt)), left, right, head) }
        assertTrue(s.body.headHeight() < 0.3f)
        assertTrue((s.body.pos[Ragdoll.HEAD] - s.body.pos[Ragdoll.NECK]).length() > 0.2f)
        // A while later a whole one stands there again.
        repeat((RobotScene.RESPAWN_S * 60).toInt()) { s.update(1f / 60f, listOf(fist(hilt)), left, right, head) }
        assertTrue(!s.body.headOff)
        repeat(60) { s.update(1f / 60f, emptyList(), left, right, head) }
        assertTrue(s.body.headHeight() > 1.3f)
    }

    @Test fun aSlowBladeDoesNotCut() {
        val s = scene()
        repeat(20) { s.update(1f / 60f, emptyList(), left, right, head) }
        val neckY = (s.body.pos[Ragdoll.NECK].y + s.body.pos[Ragdoll.HEAD].y) / 2f
        val hilt = Vec3(-0.5f, neckY, -0.3f)
        takeSword(s, hilt)
        // The same path, slowly (0.6 m/s): it only touches.
        for (k in 1..60) { hilt.z -= 0.01f; s.update(1f / 60f, listOf(fist(hilt)), left, right, head) }
        assertTrue(!s.body.headOff)
    }

    @Test fun letGoTheSwordFallsAndGoesBackToItsStand() {
        val s = scene()
        val at = Vec3(0.3f, -0.4f, -0.4f)
        takeSword(s, at)
        right.pressed = false; right.fist = false
        repeat(30) { s.update(1f / 60f, listOf(fist(at)), left, right, head) }
        assertTrue(s.sword.state == Sword.State.DROPPED)
        repeat(((Sword.RETURN_S + Sword.RETURN_TRIP_S + 2f) * 60).toInt()) { s.update(1f / 60f, emptyList(), left, right, head) }
        assertEquals(Sword.State.RESTING, s.sword.state)
        assertEquals(at.x, s.sword.pos.x, 0.01f)
    }

    @Test fun everyPunchBleedsAndLeavesAMark() {
        val s = scene()
        repeat(30) { s.update(1f / 60f, emptyList(), left, right, head) }
        // A light punch to the chest (about 1 m/s): it reels, blood flies, a mark stays on it.
        val chest = s.body.pos[Ragdoll.CHEST].copy3() + Vec3(0f, 0f, Ragdoll.RADIUS[Ragdoll.CHEST])
        for (k in 0..6) s.update(1f / 60f, listOf(hand(chest + Vec3(0f, 0f, 0.1f - 0.017f * k))), left, right, head)
        assertTrue("blood flies: ${s.dropCount}", s.dropCount >= 8)
        assertTrue("marks on it: ${s.woundCount}", s.woundCount >= 1)
        // It drips and the drops land: stains on the floor.
        repeat(120) { s.update(1f / 60f, emptyList(), left, right, head) }
        assertTrue(s.stainCount > 0)
        assertEquals(Ragdoll.State.STANDING, s.body.state)
    }

    @Test fun aSwingThroughAnArmCutsItOffAndItKeepsStanding() {
        val s = scene()
        repeat(20) { s.update(1f / 60f, emptyList(), left, right, head) }
        // The robot's right forearm (on your left as it faces you): a downward chop across it.
        val e = s.body.pos[Ragdoll.R_ELBOW]; val h = s.body.pos[Ragdoll.R_HAND]
        val mid = (e + h) * 0.5f
        // The blade runs along +x from the hilt: the hilt far to the side so its tip just passes the forearm and stops
        // short of the neck and the waist (in the middle), above the forearm; then a quick chop down through it.
        val hilt = Vec3(-0.13f - Sword.TIP, mid.y + 0.15f, mid.z)
        takeSword(s, hilt)
        for (k in 1..6) { hilt.y -= 0.05f; s.update(1f / 60f, listOf(fist(hilt)), left, right, head) }
        assertTrue("the arm came off", s.body.piece[Ragdoll.R_HAND] != 0)
        assertTrue("its head is on", !s.body.headOff)
        assertTrue("its waist holds", !s.body.waistCut)
        assertTrue("it is not down for good", !s.body.downForGood)
        repeat(60) { s.update(1f / 60f, listOf(fist(hilt)), left, right, head) }
        assertTrue("standing: head at ${s.body.headHeight()}, ${s.body.state}", s.body.headHeight() > 1.2f)
    }

    /** The arena (games section): it stands in reach where you look, the sword at hand height; a new one is clean. */
    @Test fun theArenaPlacesItAndANewOneIsWholeAndClean() {
        val s = scene()
        s.placeNear(head, six = false, robotYaw = 0.5f, swordYaw = -0.4f)
        val base = s.body.base
        assertEquals(RobotScene.ROBOT_REACH_M, kotlin.math.sqrt(base.x * base.x + base.z * base.z), 0.01f)
        // Yaw grows to the left: 0.5 is ahead and to the left (−x).
        assertTrue(base.x < 0f && base.z < 0f)
        assertEquals(head.y - RobotScene.SWORD_DROP_M, s.sword.pos.y, 0.02f)
        assertTrue(s.sword.pos.x > 0f)
        // Punch it till it bleeds and cut its head off, then a new one.
        repeat(10) { s.update(1f / 60f, emptyList(), left, right, head) }
        punch(s, s.body.pos[Ragdoll.CHEST].copy3() + (head - s.body.pos[Ragdoll.CHEST]).normalized() * Ragdoll.RADIUS[Ragdoll.CHEST])
        s.body.sever(0, 0f, Vec3(0f, 0f, -2f))
        repeat(60) { s.update(1f / 60f, emptyList(), left, right, head) }
        assertTrue("blood: ${s.dropCount} drops, ${s.stainCount} stains", s.dropCount + s.stainCount > 0)
        s.fresh()
        assertTrue(!s.body.headOff && !s.body.cutAny)
        assertEquals(0, s.dropCount); assertEquals(0, s.stainCount); assertEquals(0, s.woundCount)
        assertEquals(Sword.State.RESTING, s.sword.state)
    }
}
