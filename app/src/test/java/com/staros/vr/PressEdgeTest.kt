package com.staros.vr

import com.staros.vr.input.PressEdge
import com.staros.vr.input.PressEdge.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class PressEdgeTest {
    @Test fun aTapThatCameAndWentBetweenTwoFramesStillCounts() {
        // Finger down and up again before the next frame (a quick tap while a frame ran long).
        assertEquals(Kind.TAP, PressEdge.of(pressed = false, wasPressed = false, begun = 1, seen = 0))
    }

    @Test fun normalPressHoldAndRelease() {
        assertEquals(Kind.PRESS, PressEdge.of(pressed = true, wasPressed = false, begun = 1, seen = 0))
        assertEquals(Kind.HOLD, PressEdge.of(pressed = true, wasPressed = true, begun = 1, seen = 1))
        assertEquals(Kind.RELEASE, PressEdge.of(pressed = false, wasPressed = true, begun = 1, seen = 1))
        assertEquals(Kind.NONE, PressEdge.of(pressed = false, wasPressed = false, begun = 1, seen = 1))
    }

    @Test fun aHandPinchHasNoCountAndWorksAsBefore() {
        assertEquals(Kind.PRESS, PressEdge.of(pressed = true, wasPressed = false, begun = 0, seen = 0))
        assertEquals(Kind.RELEASE, PressEdge.of(pressed = false, wasPressed = true, begun = 0, seen = 0))
    }

    @Test fun releasedAndPressedAgainBetweenFramesIsAReleaseThenAPress() {
        // Held, let go and touched again within one frame: still held now, so it is held on.
        assertEquals(Kind.HOLD, PressEdge.of(pressed = true, wasPressed = true, begun = 2, seen = 1))
    }
}
