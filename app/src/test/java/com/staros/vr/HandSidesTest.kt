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

    private fun check(known: Int) = com.staros.vr.input.HandSideCheck().also { c ->
        repeat(known) { c.correct(intArrayOf(HandSides.LEFT), listOf(false)) }
    }

    /** A right hand passes where the left one was and is taken for it: the camera's name wins. */
    @Test fun aHandStuckOnTheWrongSideIsPutRight() {
        for (known in listOf(0, 5, 60)) {
            val c = check(known); var at = 0
            for (k in 1..90) { val s = intArrayOf(HandSides.LEFT); if (c.correct(s, listOf(true))) { at = k; org.junit.Assert.assertEquals(HandSides.RIGHT, s[0]); break } }
            // At once when just found; known a while, it takes as long to be talked out of it.
            org.junit.Assert.assertTrue("$known known: $at", at in 1..(if (known == 0) 2 else known + 2))
        }
    }

    @Test fun wrongNamesNowAndThenChangeNothing() {
        val c = check(20)
        for (k in 0 until 60) org.junit.Assert.assertFalse(c.correct(intArrayOf(HandSides.LEFT), listOf(k % 10 < 3)))
        // Both hands called "right": only one can be, nobody moves.
        val d = com.staros.vr.input.HandSideCheck()
        for (k in 0 until 30) org.junit.Assert.assertFalse(d.correct(intArrayOf(HandSides.LEFT, HandSides.RIGHT), listOf(true, true)))
        // Both called the other side: they trade.
        val s = intArrayOf(HandSides.LEFT, HandSides.RIGHT)
        val t = com.staros.vr.input.HandSideCheck()
        org.junit.Assert.assertTrue(t.correct(s, listOf(true, false)) || t.correct(s, listOf(true, false)))
        org.junit.Assert.assertArrayEquals(intArrayOf(HandSides.RIGHT, HandSides.LEFT), s)
    }

    /** How far off a hand is swings by a third between pictures: in the same place of the view it is the same hand. */
    @Test fun aHandWhoseDistanceSwingsStaysTheSame() {
        val eye = Vec3(0f, 0f, 0f); val was = Vec3(.15f, -.1f, -.62f); val now = was * .6f
        for (label in listOf(true, false))
            org.junit.Assert.assertEquals(HandSides.RIGHT, HandSides.assign(null, was, listOf(now), listOf(label), eye)[0])
        // Two hands apart in the view stay two.
        val left = Vec3(-.15f, -.1f, -.5f)
        org.junit.Assert.assertArrayEquals(intArrayOf(HandSides.LEFT, HandSides.RIGHT), HandSides.assign(left, was, listOf(left * 1.2f, now), listOf(true, true), eye))
    }

    /** The reader's metres swing from half a hand to more than one: the size and the distance stay put. */
    @Test fun aHandKeepsItsSizeAndDistanceWhateverTheReaderSays() {
        val m = com.staros.vr.vr.HandModel.load(java.io.File("src/main/assets/handmesh/hand.bin").readBytes())
        val z = 0.4f; val fov = 1.1f; val t = 2f * kotlin.math.tan(fov / 2f)
        val img = FloatArray(42) { val p = m.restPoint(it / 2); if (it % 2 == 0) .5f + p.x / z / t else .5f - p.y / z / t }
        for (size in floatArrayOf(.46f, .7f, 1f, 1.15f)) {
            val w = FloatArray(63) { val p = m.restPoint(it / 3); size * when (it % 3) { 0 -> p.x; 1 -> -p.y; else -> -p.z } }
            org.junit.Assert.assertEquals(1f / size, com.staros.vr.input.HandMath.steadySize(w), .01f / size)
            org.junit.Assert.assertEquals(z, com.staros.vr.input.HandMath.handDepthRaw(img, w, fov, fov), .01f)
        }
    }
}
