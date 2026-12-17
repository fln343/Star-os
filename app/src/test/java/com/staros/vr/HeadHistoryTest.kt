package com.staros.vr

import com.staros.vr.vr.HeadHistory
import com.staros.vr.vr.HeadPredictor
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadHistoryTest {
    private val ms = 1_000_000L

    private fun yaw(deg: Double) = Quat.axisAngle(0f, 1f, 0f, Math.toRadians(deg).toFloat())

    @Test fun emptyHistoryLeavesThePoseAlone() {
        val h = HeadHistory()
        val q = Quat(); val p = Vec3(1f, 2f, 3f)
        assertFalse(h.at(5 * ms, q, p))
        assertEquals(1f, q.w, 0f); assertEquals(2f, p.y, 0f)
    }

    @Test fun blendsBetweenTheFramesAround() {
        val h = HeadHistory()
        h.record(100 * ms, yaw(0.0), Vec3(0f, 0f, 0f))
        h.record(120 * ms, yaw(20.0), Vec3(0.2f, 0f, 0f))
        val q = Quat(); val p = Vec3()
        assertTrue(h.at(110 * ms, q, p))
        assertEquals(10.0, Math.toDegrees(q.yaw().toDouble()).let { if (it < 0) -it else it }, 0.3)
        assertEquals(0.1f, p.x, 1e-5f)
        // Before the oldest: the oldest; after the newest: the newest, never guessed ahead.
        h.at(50 * ms, q, p); assertEquals(0f, p.x, 0f)
        h.at(500 * ms, q, p); assertEquals(0.2f, p.x, 0f)
    }

    @Test fun aTimeNotAfterTheNewestReplacesIt() {
        val h = HeadHistory()
        h.record(100 * ms, yaw(0.0), Vec3(0f, 0f, 0f))
        h.record(120 * ms, yaw(0.0), Vec3(1f, 0f, 0f))
        h.record(115 * ms, yaw(0.0), Vec3(2f, 0f, 0f))   // the guess ahead shrank: the newest is replaced, not reordered
        val q = Quat(); val p = Vec3()
        h.at(200 * ms, q, p); assertEquals(2f, p.x, 0f)
        h.at(100 * ms, q, p); assertEquals(0f, p.x, 0f)
    }

    @Test fun keepsOnlyTheLastSecondAndStillFindsIt() {
        val h = HeadHistory(size = 8)
        for (i in 0 until 30) h.record(i * 16 * ms, yaw(0.0), Vec3(i.toFloat(), 0f, 0f))
        val q = Quat(); val p = Vec3()
        h.at(26 * 16 * ms + 8 * ms, q, p); assertEquals(26.5f, p.x, 1e-4f)
        h.at(0L, q, p); assertEquals(22f, p.x, 0f)      // older than kept: the oldest kept
    }

    @Test fun pictureTimeUsesTheCameraStampWhenItIsOnTheSameClock() {
        val now = 10_000 * ms
        assertEquals(now - 50 * ms + HeadHistory.HALF_EXPOSURE_NS, HeadHistory.pictureTime(now - 50 * ms, now))
        // Another clock (far back, or ahead): a usual picture age instead.
        assertEquals(now - HeadHistory.TYPICAL_PICTURE_AGE_NS, HeadHistory.pictureTime(now - 9_000 * ms, now))
        assertEquals(now - HeadHistory.TYPICAL_PICTURE_AGE_NS, HeadHistory.pictureTime(now + 5 * ms, now))
        assertEquals(now - HeadHistory.TYPICAL_PICTURE_AGE_NS, HeadHistory.pictureTime(0L, now))
        // Never later than now.
        assertTrue(HeadHistory.pictureTime(now - 2 * ms, now) <= now)
    }

    /**
     * The owner's complaint, measured: a hand held still while the head turns at 90° a second. The picture is 60 ms old
     * when read, and the head drawn 30 ms ahead. Placed with the head of now, the hand swings by centimetres; placed
     * with the head of the picture's moment (frames 1/60 s apart), by about a millimetre.
     */
    @Test fun aStillHandStaysStillWhileTheHeadTurns() {
        val h = HeadHistory()
        val hand = Vec3(0.1f, -0.15f, -0.4f)                   // in the world
        val rate = 90.0                                           // degrees a second
        fun head(tNs: Long) = yaw(rate * tNs / 1e9)
        val frame = 1_000_000_000L / 60
        var worstOld = 0f; var worstNew = 0f
        var t = 0L
        while (t < 2_000_000_000L) {
            h.record(t + 30 * ms, head(t + 30 * ms), Vec3())     // what the renderer records: its pose 30 ms ahead
            val picture = t - 60 * ms
            if (picture > 200 * ms) {
                val seen = head(picture).conjugate().rotate(hand)  // what the camera saw, in the head's frame
                val old = head(t + 30 * ms).rotate(seen)
                val q = Quat(); val p = Vec3(); h.at(picture, q, p)
                val new = q.rotate(seen) + p
                worstOld = maxOf(worstOld, (old - hand).length()); worstNew = maxOf(worstNew, (new - hand).length())
            }
            t += frame
        }
        assertTrue("old way should swing the hand ($worstOld m)", worstOld > 0.05f)
        assertTrue("hand swings by $worstNew m", worstNew < 0.0015f)
    }

    @Test fun predictorSaysWhichMomentItsGuessIsFor() {
        val p = HeadPredictor(aheadS = 0.03f)
        var q = Quat()
        val step = 5 * ms
        for (i in 0..40) {
            q = yaw(i * 0.5)                                       // 100° a second
            p.add(q, i * step, i * step)
        }
        val now = 40 * step + 2 * ms
        p.predict(now)
        assertEquals((now + 30 * ms).toDouble(), p.targetNanos.toDouble(), 1.5e6)
        // Not guessing: the sample's own moment.
        val still = HeadPredictor(aheadS = 0f)
        still.add(q, 100 * ms, 100 * ms); still.predict(103 * ms)
        assertEquals(100 * ms, still.targetNanos)
    }
}
