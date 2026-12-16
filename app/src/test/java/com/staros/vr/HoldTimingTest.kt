package com.staros.vr

import com.staros.vr.ui.HoldTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The 5-second hold that starts taking icons off: timed by the clock, never by animation speed. */
class HoldTimingTest {
    @Test fun firesAtFiveSecondsNotBefore() {
        assertFalse(HoldTiming.done(0))
        assertFalse(HoldTiming.done(4999))
        assertTrue(HoldTiming.done(5000))
        assertTrue(HoldTiming.done(9000))
    }

    @Test fun ringHiddenForAQuickTap() {
        assertEquals(0f, HoldTiming.ring(0), 0f)
        assertEquals(0f, HoldTiming.ring(449), 0f)
    }

    @Test fun ringFillsWithTheHold() {
        assertEquals(0.09f, HoldTiming.ring(450), 0.001f)
        assertEquals(0.5f, HoldTiming.ring(2500), 0.001f)
        assertEquals(1f, HoldTiming.ring(5000), 0f)
        assertEquals(1f, HoldTiming.ring(8000), 0f)
    }
}
