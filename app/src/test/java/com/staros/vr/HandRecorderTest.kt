package com.staros.vr

import com.staros.vr.input.HandPose
import com.staros.vr.input.HandRecorder
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hand recording: everything needed to play it back, nothing after its time, small enough to send. */
class HandRecorderTest {
    private val s = 1_000_000_000L

    @Test fun itHoldsThePicturesTheHandsAndWhatWasDrawn() {
        val r = HandRecorder(5 * s, "app 1")
        val img = FloatArray(42) { it / 100f }; val met = FloatArray(63) { it / 1000f }
        r.picture(5 * s + 100_000_000, 5 * s + 180_000_000, 1.1f, .8f, Quat(), Vec3(0f, 1f, 2f), 1)
        r.hand(true, .97f, img, met)
        val h = HandPose(false); h.points[8].set(Vec3(.1f, -.2f, -.4f)); h.alpha = .5f
        r.drawn(5 * s + 200_000_000, Quat(), Vec3(), listOf(h))
        val lines = r.finish().trim().split('\n')
        assertEquals("app 1", lines[1])
        assertEquals("P 1000 1800 11000 8000 0 0 0 10000 0 10000 20000 1", lines[2])
        val hand = lines[3].split(' ')
        assertEquals(listOf("H", "R", "97"), hand.take(3)); assertEquals(3 + 42 + 63, hand.size)
        assertEquals("4100", hand[3 + 41]); assertEquals("620", hand.last())
        assertTrue(lines[4].startsWith("D 2000 "))
        val drawn = lines[5].split(' ')
        assertEquals(listOf("S", "L", "50"), drawn.take(3)); assertEquals(3 + 3 * HandRecorder.DRAWN.size, drawn.size)
        val tip = 3 + 3 * HandRecorder.DRAWN.indexOf(8)
        assertEquals(listOf("1000", "-2000", "-4000"), drawn.subList(tip, tip + 3))
    }

    @Test fun itStopsByItselfAndStaysSmall() {
        val r = HandRecorder(0, "x")
        val img = FloatArray(42) { .5432f }; val met = FloatArray(63) { -.0512f }
        val two = listOf(HandPose(false), HandPose(true)); for (h in two) for (p in h.points) p.set(Vec3(-.1234f, -.2345f, -.4567f))
        for (f in 0 until 60 * 40) {
            val now = f * s / 60
            if (f % 4 == 0) { r.picture(now - 90_000_000, now, 1f, 1f, Quat(), Vec3(), 2); repeat(2) { if (!r.over(now)) r.hand(true, 1f, img, met) } }
            r.drawn(now, Quat(), Vec3(), two)
        }
        assertEquals(300, r.pictures); assertEquals(600, r.handsRead)
        assertTrue(r.over(20 * s)); assertEquals(0f, r.left(30 * s), 0f)
        val text = r.finish()
        assertTrue("${text.length}", text.length < 1_500_000)
        r.drawn(s, Quat(), Vec3(), two)
        assertEquals("nothing after the end", text, r.finish())
    }
}
