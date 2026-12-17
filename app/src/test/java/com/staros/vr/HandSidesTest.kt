package com.staros.vr

import com.staros.vr.input.HandSides
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which side (pointer, drawn hand) each hand the camera finds goes to. */
class HandSidesTest {
    private val L = HandSides.LEFT; private val R = HandSides.RIGHT; private val X = HandSides.DROP

    @Test fun aHandIsCalledTheOtherHandWhileMovingFastAndStaysTheSameHand() {
        // Your right hand, moving fast: the camera names it "left" for a moment. Still the right hand, not a second one.
        val got = HandSides.assign(prevLeft = null, prevRight = Vec3(0.2f, -0.2f, -0.4f),
            centres = listOf(Vec3(0.24f, -0.2f, -0.4f)), labelsRight = listOf(false))
        assertArrayEquals(intArrayOf(R), got)
    }

    @Test fun theSameHandFoundTwiceIsDrawnOnce() {
        val got = HandSides.assign(prevLeft = null, prevRight = null,
            centres = listOf(Vec3(0.2f, -0.2f, -0.4f), Vec3(0.22f, -0.21f, -0.41f)), labelsRight = listOf(true, false))
        assertArrayEquals(intArrayOf(R, X), got)
    }

    @Test fun twoRealHandsAreTwoHands() {
        val got = HandSides.assign(prevLeft = Vec3(-0.2f, -0.2f, -0.4f), prevRight = Vec3(0.2f, -0.2f, -0.4f),
            centres = listOf(Vec3(0.21f, -0.2f, -0.4f), Vec3(-0.19f, -0.2f, -0.4f)), labelsRight = listOf(true, false))
        assertArrayEquals(intArrayOf(R, L), got)
        // Even named the wrong way round, each goes to the side it was on.
        val swapped = HandSides.assign(prevLeft = Vec3(-0.2f, -0.2f, -0.4f), prevRight = Vec3(0.2f, -0.2f, -0.4f),
            centres = listOf(Vec3(0.21f, -0.2f, -0.4f), Vec3(-0.19f, -0.2f, -0.4f)), labelsRight = listOf(false, true))
        assertArrayEquals(intArrayOf(R, L), swapped)
    }

    @Test fun aNewHandTakesTheSideItIsNamed() {
        assertArrayEquals(intArrayOf(L), HandSides.assign(null, null, listOf(Vec3(0f, -0.2f, -0.4f)), listOf(false)))
        // Far from the hand seen before: a new hand, by its name.
        assertArrayEquals(intArrayOf(L), HandSides.assign(null, Vec3(0.3f, -0.2f, -0.4f), listOf(Vec3(-0.25f, -0.2f, -0.4f)), listOf(false)))
    }

    @Test fun twoHandsNamedTheSameShareTheSides() {
        // Both named "right": the one nearer where the right hand was keeps it, the other is the left.
        val got = HandSides.assign(prevLeft = null, prevRight = Vec3(0.2f, -0.2f, -0.4f),
            centres = listOf(Vec3(-0.2f, -0.2f, -0.4f), Vec3(0.21f, -0.2f, -0.4f)), labelsRight = listOf(true, true))
        assertArrayEquals(intArrayOf(L, R), got)
        assertEquals(2, got.size)
    }
}

/** Drawing a hand a little ahead, where it is going, so it keeps up with your real hand. */
class HandLeadTest {
    private val ms = 1_000_000L

    @Test fun aMovingHandIsDrawnWhereItIsByNow() {
        val lead = com.staros.vr.input.HandMath.Lead()
        // 1 m/s to the right, a picture every 33 ms.
        for (i in 0..5) lead.observe(Vec3(i * 0.033f, 0f, -0.4f), i * 33 * ms)
        val out = Vec3()
        // 50 ms after the last picture was taken: about 5 cm further on.
        lead.offset(5 * 33 * ms + 50 * ms, out)
        assertEquals(0.05f, out.x, 0.01f)
    }

    @Test fun neverTooFarAhead() {
        val lead = com.staros.vr.input.HandMath.Lead()
        for (i in 0..5) lead.observe(Vec3(i * 0.033f, 0f, -0.4f), i * 33 * ms)
        val out = Vec3()
        lead.offset(5 * 33 * ms + 400 * ms, out)
        assertEquals(1f * com.staros.vr.input.HandMath.Lead.MAX_LEAD_S, out.x, 0.01f)
    }

    @Test fun aStillHandStaysStill() {
        val lead = com.staros.vr.input.HandMath.Lead()
        for (i in 0..5) lead.observe(Vec3(i * 0.033f, 0f, -0.4f), i * 33 * ms)
        // It stops: two still pictures and the lead is (nearly) gone.
        lead.observe(Vec3(0.165f, 0f, -0.4f), 6 * 33 * ms)
        lead.observe(Vec3(0.165f, 0f, -0.4f), 7 * 33 * ms)
        val out = Vec3()
        lead.offset(7 * 33 * ms + 50 * ms, out)
        assertEquals(0f, out.length(), 0.01f)
    }

    @Test fun aJumpIsNotASpeed() {
        val lead = com.staros.vr.input.HandMath.Lead()
        lead.observe(Vec3(0f, 0f, -0.4f), 0L)
        // Half a metre in one picture: a mistaken find, not a hand moving at 15 m/s.
        lead.observe(Vec3(0.5f, 0f, -0.4f), 33 * ms)
        val out = Vec3()
        lead.offset(33 * ms + 50 * ms, out)
        assertEquals(0f, out.length(), 1e-4f)
    }
}
