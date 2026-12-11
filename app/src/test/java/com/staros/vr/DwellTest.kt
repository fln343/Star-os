package com.staros.vr

import com.staros.vr.input.Dwell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DwellTest {
    private val a = Any(); private val b = Any()

    /** Looks at [t] from [from] to [to] ms in 20 ms steps; returns how many clicks happened. */
    private fun Dwell.look(t: Any?, from: Long, to: Long): Int {
        var n = 0; var now = from
        while (now <= to) { if (update(t, now, enabled = true, seconds = 1f)) n++; now += 20 }
        return n
    }

    @Test fun clicksAfterTheDwellTime() {
        val d = Dwell()
        assertEquals(0, d.look(a, 0, 980))
        assertTrue(d.update(a, 1000, true, 1f))
    }

    @Test fun staringDoesNotClickTheSameThingAgain() {
        val d = Dwell()
        assertEquals(1, d.look(a, 0, 10_000))
    }

    @Test fun lookingAwayAndBackClicksAgain() {
        val d = Dwell()
        assertEquals(1, d.look(a, 0, 1500))
        d.look(null, 1520, 1600)
        assertEquals(1, d.look(a, 2500, 4000))
    }

    @Test fun movingToAnotherThingStartsOver() {
        val d = Dwell()
        d.look(a, 0, 600)
        assertEquals(0, d.look(b, 620, 1500))
        assertTrue(d.progress in 0.8f..1f)
    }

    @Test fun offNeverClicks() {
        val d = Dwell()
        var n = 0
        for (t in 0L..5000L step 20) if (d.update(a, t, enabled = false, seconds = 1f)) n++
        assertEquals(0, n)
        assertFalse(d.progress > 0f)
    }
}
