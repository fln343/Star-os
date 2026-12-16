package com.staros.vr

import com.staros.vr.ui.CubeBody
import com.staros.vr.ui.CubeHand
import com.staros.vr.ui.CubeWorld
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.acos
import kotlin.math.abs

class CubePlayTest {
    private fun deg(a: Vec3, b: Vec3) = Math.toDegrees(acos(a.normalized().dot(b.normalized()).coerceIn(-1f, 1f)).toDouble())
    private fun yaw(d: Vec3, degrees: Float) = Quat.axisAngle(0f, 1f, 0f, Math.toRadians(degrees.toDouble()).toFloat()).rotate(d)

    @Test fun aCubeUnderYourFingersCanBeTakenEvenIfTheyAreALittleOff() {
        val c = CubeBody(Vec3(0f, 0f, -1f), 0.2f)
        val eye = Vec3()
        // Aimed 3 cm beside its edge: under the fingers as you see it, though not exactly on it.
        val beside = (Vec3(0.13f, 0f, -1f) - eye).normalized()
        assertNull(c.rayHit(eye, beside))
        assertNotNull(c.rayHit(eye, beside, margin = CubeHand.PICK_MARGIN))
    }

    @Test fun aHeldCubeStaysUnderYourFingersAsYouMoveYourHand() {
        val eye = Vec3(0f, 0f, 0f)
        val hand = Vec3(0f, -0.2f, -0.4f)
        val cube = (hand - eye).normalized() * 1.3f
        val h = CubeHand()
        h.start(eye, hand, cube)
        // Hand moved 20 degrees to the side at the same distance: the cube follows, at its own distance.
        val moved = yaw(hand, -20f)
        val now = h.place(eye, moved)
        assertTrue("off the fingers by ${deg(now - eye, moved - eye)}°", deg(now - eye, moved - eye) < 0.5)
        assertEquals(1.3f, (now - eye).length(), 0.01f)
    }

    @Test fun aShakyDistanceGuessDoesNotShakeTheCube() {
        val eye = Vec3()
        val hand = Vec3(0f, -0.2f, -0.4f)
        val cube = (hand - eye).normalized() * 1.3f
        val h = CubeHand().also { it.start(eye, hand, cube) }
        // The camera's guess of the hand's distance wobbles by a centimetre: the cube stays put.
        val wobble = hand * 1.025f
        assertEquals(1.3f, (h.place(eye, wobble) - eye).length(), 0.001f)
        // Pulling the hand 10 cm towards you brings the cube closer, pushing sends it away.
        val pulled = hand.normalized() * (hand.length() - 0.1f)
        val pushed = hand.normalized() * (hand.length() + 0.1f)
        assertTrue((h.place(eye, pulled) - eye).length() < 1.1f)
        assertTrue((h.place(eye, pushed) - eye).length() > 1.5f)
    }

    @Test fun twoHandsGrowAndShrinkItByHowFarApartYouSeeThem() {
        assertEquals(0.4f, CubeHand.scaled(0.2f, startSpan = 0.3f, span = 0.6f), 1e-4f)
        assertEquals(0.1f, CubeHand.scaled(0.2f, startSpan = 0.3f, span = 0.15f), 1e-4f)
        // Never past the cube's own limits.
        assertEquals(CubeBody.MAX_SIZE, CubeHand.scaled(0.5f, startSpan = 0.1f, span = 1f), 1e-4f)
        assertEquals(CubeBody.MIN_SIZE, CubeHand.scaled(0.1f, startSpan = 1f, span = 0.05f), 1e-4f)
    }

    private fun run(world: List<CubeBody>, seconds: Float) {
        var t = 0f
        while (t < seconds) { CubeWorld.step(world, 1f / 60f); t += 1f / 60f }
    }

    @Test fun aCubeDroppedOnAnotherStaysOnTop() {
        val floor = -1.6f
        val bottom = CubeBody(Vec3(0f, floor + 0.15f, -1.5f), 0.3f, floor)
        val top = CubeBody(Vec3(0.03f, floor + 0.8f, -1.5f), 0.2f, floor)
        top.letGo(Vec3())
        run(listOf(bottom, top), 2f)
        assertEquals(floor + 0.3f + 0.1f, top.pos.y, 0.01f)
        assertEquals(floor + 0.15f, bottom.pos.y, 0.01f)
    }

    @Test fun takeTheBottomCubeAwayAndTheTopOneFalls() {
        val floor = -1.6f
        val bottom = CubeBody(Vec3(0f, floor + 0.15f, -1.5f), 0.3f, floor)
        val top = CubeBody(Vec3(0f, floor + 0.8f, -1.5f), 0.2f, floor)
        top.letGo(Vec3())
        run(listOf(bottom, top), 2f)
        // The bottom one is carried away in a hand.
        bottom.hold(); bottom.moveTo(Vec3(1f, 0f, -1f))
        run(listOf(bottom, top), 2f)
        assertEquals(floor + 0.1f, top.pos.y, 0.01f)
    }

    @Test fun aThrownCubeKnocksAStackOver() {
        val floor = -1.6f
        // Two small cubes side by side and one on top, as the lesson builds it; the cube you made big is thrown at it.
        val stack = listOf(
            CubeBody(Vec3(-0.075f, floor + 0.075f, -2f), 0.15f, floor),
            CubeBody(Vec3(0.075f, floor + 0.075f, -2f), 0.15f, floor),
            CubeBody(Vec3(0f, floor + 0.225f, -2f), 0.15f, floor),
        )
        stack.forEach { it.rest() }
        run(stack, 0.5f)
        // It stands by itself.
        assertEquals(floor + 0.225f, stack[2].pos.y, 0.005f)
        val start = stack.map { it.pos.copy3() }
        val ball = CubeBody(Vec3(0f, floor + 0.2f, -1f), 0.25f, floor)
        ball.letGo(Vec3(0f, 0.6f, -4.5f))
        run(stack + ball, 3f)
        val moved = stack.indices.count { (stack[it].pos - start[it]).length() > 0.1f }
        assertTrue("moved $moved of 3", moved >= 2)
        // Everything ends up resting, never inside the floor or each other.
        for (c in stack + ball) assertTrue(c.pos.y - c.size / 2f >= floor - 1e-3f)
        val all = stack + ball
        for (i in all.indices) for (j in i + 1 until all.size) {
            val a = all[i]; val b = all[j]
            val sep = (a.size + b.size) / 2f
            val overlap = abs(a.pos.x - b.pos.x) < sep - 0.02f && abs(a.pos.y - b.pos.y) < sep - 0.02f && abs(a.pos.z - b.pos.z) < sep - 0.02f
            assertTrue("cubes $i and $j inside each other", !overlap)
        }
    }
}
