package com.staros.vr

import com.staros.vr.vr.HeadPredictor
import com.staros.vr.vr.Quat
import org.junit.Assert.assertEquals
import org.junit.Test

class HeadPredictorTest {
    private val ms = 1_000_000L

    /** Turns at [radPerS] from yaw [from], one sample every [every] ns, until [until]. */
    private fun turning(p: HeadPredictor, radPerS: Float, until: Long, from: Long = 0L, startYaw: Float = 0f,
                        every: Long = 5 * ms) {
        var t = from
        while (t <= until) { p.add(Quat.axisAngle(0f, 1f, 0f, startYaw + radPerS * (t - from) / 1e9f), t); t += every }
    }

    @Test fun aTurningHeadIsDrawnWhereItWillBe() {
        val p = HeadPredictor(aheadS = 0.03f)
        turning(p, 1f, 500 * ms)
        // Last sample at 0.5 rad, drawn 4 ms later and 30 ms ahead: 0.534.
        assertEquals(0.534f, p.predict(504 * ms).yaw(), 0.01f)
    }

    @Test fun aStillHeadStaysStill() {
        val p = HeadPredictor(aheadS = 0.03f)
        for (k in 0..100) p.add(Quat.axisAngle(0f, 1f, 0f, 0.3f), k * 5 * ms)
        assertEquals(0.3f, p.predict(503 * ms).yaw(), 1e-4f)
    }

    @Test fun tinySensorNoiseIsNotMagnified() {
        val p = HeadPredictor(aheadS = 0.03f)
        for (k in 0..100) p.add(Quat.axisAngle(0f, 1f, 0f, 0.3f + if (k % 2 == 0) 0.0001f else -0.0001f), k * 5 * ms)
        assertEquals(0.3f, p.predict(503 * ms).yaw(), 0.0003f)
    }

    @Test fun aHeadThatStopsDoesNotSwingOn() {
        val p = HeadPredictor(aheadS = 0.03f)
        turning(p, 2f, 400 * ms)                                   // ends at 0.8 rad
        turning(p, 0f, 480 * ms, from = 405 * ms, startYaw = 0.8f) // then holds still for 75 ms
        assertEquals(0.8f, p.predict(482 * ms).yaw(), 0.003f)
    }

    @Test fun aStalledSensorIsNotGuessedAt() {
        val p = HeadPredictor(aheadS = 0.03f)
        turning(p, 2f, 300 * ms)
        // No sample for a second: show the last real pose, not 2 rad further on.
        assertEquals(0.6f, p.predict(1300 * ms).yaw(), 1e-3f)
    }

    @Test fun offMeansTheSensorAsItIs() {
        val p = HeadPredictor(aheadS = 0f)
        turning(p, 1f, 500 * ms)
        assertEquals(0.5f, p.predict(520 * ms).yaw(), 1e-4f)
    }

    @Test fun neverLooksFurtherAheadThanTheCap() {
        val p = HeadPredictor(aheadS = 0.5f)
        turning(p, 1f, 500 * ms)
        assertEquals(0.5f + HeadPredictor.MAX_AHEAD_S, p.predict(500 * ms).yaw(), 0.01f)
    }
}
