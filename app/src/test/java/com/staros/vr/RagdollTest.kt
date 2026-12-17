package com.staros.vr

import com.staros.vr.ui.Ragdoll
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The practice robot: it stands, reels, falls when hit hard, gets back up, and never comes apart. */
class RagdollTest {
    private val floor = -1.6f
    private fun robot() = Ragdoll(floor).also { it.stand(Vec3(0f, 0f, -0.6f), 0f) }
    private fun run(r: Ragdoll, seconds: Float) { repeat((seconds / Ragdoll.DT).toInt()) { r.step() } }

    private fun assertWhole(r: Ragdoll) {
        for (i in 0 until r.count) {
            val p = r.pos[i]
            assertTrue(!p.x.isNaN() && !p.y.isNaN() && !p.z.isNaN())
            assertTrue("under the floor: ${p.y}", p.y >= floor - 1e-3f)
        }
        for (s in r.sticks.indices step 2) {
            if (!r.boneHolds(s / 2)) continue
            val d = (r.pos[r.sticks[s]] - r.pos[r.sticks[s + 1]]).length()
            val want = Ragdoll.REST_LEN[s / 2]
            assertTrue("bone ${s / 2} is $d, should be $want", d in want * 0.85f..want * 1.15f)
        }
    }

    @Test fun itStandsStillWhenLeftAlone() {
        val r = robot()
        val standing = r.headHeight()
        run(r, 4f)
        assertEquals(Ragdoll.State.STANDING, r.state)
        assertEquals(standing, r.headHeight(), 0.04f)
        assertWhole(r)
    }

    @Test fun aLightHitMakesItReelNotFall() {
        val r = robot()
        run(r, 0.5f)
        r.hit(Ragdoll.CHEST, Vec3(0f, 0f, -1.0f))
        run(r, 3f)
        assertEquals(Ragdoll.State.STANDING, r.state)
        assertTrue(r.headHeight() > 1.2f)
        assertWhole(r)
    }

    @Test fun aHardHitKnocksItDownAndItGetsBackUp() {
        val r = robot()
        run(r, 0.5f)
        r.hit(Ragdoll.HEAD, Vec3(0.3f, 0.2f, -3.2f))
        assertEquals(Ragdoll.State.OUT, r.state)
        run(r, 1.6f)
        assertTrue("head at ${r.headHeight()}", r.headHeight() < 0.5f)
        assertWhole(r)
        // It lies a moment, then gets up where it fell.
        run(r, Ragdoll.OUT_S + Ragdoll.RISE_S + 2f)
        assertEquals(Ragdoll.State.STANDING, r.state)
        assertTrue("head at ${r.headHeight()}", r.headHeight() > 1.3f)
        assertWhole(r)
    }

    @Test fun takenInTheHandItFollowsAndFliesWhenThrown() {
        val r = robot()
        run(r, 0.3f)
        val at = r.pos[Ragdoll.HEAD].copy3()
        // Lift it by the head 30 cm, then throw it to the side.
        for (k in 1..30) { at.y += 0.01f; r.hold(Ragdoll.HEAD, at); r.step() }
        assertEquals(at.y, r.pos[Ragdoll.HEAD].y, 1e-4f)
        for (k in 1..10) { at.x += 0.03f; r.hold(Ragdoll.HEAD, at); r.step() }
        r.release()
        val x0 = r.pos[Ragdoll.HEAD].x
        run(r, 0.3f)
        assertTrue(r.pos[Ragdoll.HEAD].x > x0 + 0.1f)
        assertWhole(r)
    }

    @Test fun itNeverComesApart() {
        val r = robot()
        val rnd = Random(7)
        repeat(60) {
            val i = rnd.nextInt(Ragdoll.COUNT)
            r.hit(i, Vec3(rnd.nextFloat() * 8f - 4f, rnd.nextFloat() * 8f - 4f, rnd.nextFloat() * 8f - 4f))
            run(r, 0.15f)
        }
        run(r, 1f)
        assertWhole(r)
    }

    @Test fun aHandFindsTheNearestPart() {
        val r = robot()
        val head = r.pos[Ragdoll.HEAD]
        assertEquals(Ragdoll.HEAD, r.nearest(head + Vec3(0f, 0f, 0.13f), 0.06f))
        assertEquals(-1, r.nearest(head + Vec3(0f, 0f, 0.5f), 0.06f))
    }

    private fun bone(a: Int, b: Int): Int {
        for (i in Ragdoll.CUTTABLE.indices step 2) if (Ragdoll.CUTTABLE[i] == a && Ragdoll.CUTTABLE[i + 1] == b) return i / 2
        error("no bone")
    }

    @Test fun withoutAForearmItKeepsStandingAndTheArmFalls() {
        val r = robot()
        run(r, 0.3f)
        assertTrue(r.sever(bone(Ragdoll.L_ELBOW, Ragdoll.L_HAND), 0.6f, Vec3(2f, 0f, -1f)) >= 0)
        assertTrue(r.piece[Ragdoll.L_HAND] != 0)
        run(r, 2f)
        assertEquals(Ragdoll.State.STANDING, r.state)
        assertTrue(r.headHeight() > 1.3f)
        assertTrue("the forearm lies on the floor", r.pos[Ragdoll.L_HAND].y - floor < 0.15f)
        assertWhole(r)
        // The same cut again does nothing more.
        assertEquals(-1, r.sever(bone(Ragdoll.L_ELBOW, Ragdoll.L_HAND), 0.6f, Vec3(2f, 0f, -1f)))
    }

    @Test fun withoutALegOrItsWaistItDropsForGood() {
        for (cut in listOf(bone(Ragdoll.L_HIP, Ragdoll.L_KNEE), bone(Ragdoll.CHEST, Ragdoll.PELVIS), bone(Ragdoll.NECK, Ragdoll.HEAD))) {
            val r = robot()
            run(r, 0.3f)
            assertTrue(r.sever(cut, 0.2f, Vec3(0f, 0f, -2f)) >= 0)
            run(r, Ragdoll.OUT_S + Ragdoll.RISE_S + 3f)
            assertEquals(Ragdoll.State.OUT, r.state)
            assertTrue(r.downForGood)
            assertWhole(r)
        }
    }

    @Test fun choppedToPiecesItStaysWholeInEachPiece() {
        val r = robot()
        run(r, 0.3f)
        for (b in 0 until Ragdoll.CUTTABLE.size / 2) { r.sever(b, if (b % 2 == 0) 0.3f else 0.7f, Vec3(1f, 0.5f, -2f)); run(r, 0.2f) }
        run(r, 3f)
        assertWhole(r)
        assertTrue(r.count > Ragdoll.COUNT)
        // Made whole again.
        r.stand(Vec3(0f, 0f, -0.6f), 0f)
        assertEquals(Ragdoll.COUNT, r.count)
        for (s in 0 until Ragdoll.STICKS.size / 2) assertTrue(r.boneHolds(s))
        run(r, 1f)
        assertTrue(r.headHeight() > 1.3f)
    }
}
