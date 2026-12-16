package com.staros.vr

import com.staros.vr.web.CinemaHall
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.atan

/** Your screen is the cinema's screen: it covers the hall's screen exactly as you see it from your seat. */
class CinemaHallTest {
    @Test fun yourScreenFillsTheHallsScreen() {
        val s = CinemaHall.seat(aspect = 9f / 16f)
        // The hall's screen, as drawn: 14 m wide, from 1.6 m below the eyes to 6.3 m above, 14.5 m away.
        val hallHalfWidth = atan(7f / 14.5f)
        val hallMiddle = (atan(-1.6f / 14.5f) + atan(6.3f / 14.5f)) / 2f
        val hallHalfHeight = (atan(6.3f / 14.5f) - atan(-1.6f / 14.5f)) / 2f
        assertEquals(hallHalfWidth, atan(s.width / 2f / s.distance), 0.01f)
        assertEquals(hallMiddle, s.pitch, 0.01f)
        assertEquals(hallHalfHeight, atan(s.width * 9f / 16f / 2f / s.distance), 0.02f)
    }

    @Test fun aWiderPictureStillFitsInsideTheScreen() {
        val wide = CinemaHall.seat(aspect = 1f / 2.39f)
        val normal = CinemaHall.seat(aspect = 9f / 16f)
        // The screen's full width, shorter: it never spills past the screen's frame. A 16:9 film is within a few
        // percent of the full width (the hall's screen is a touch wider than 16:9).
        assertEquals(2f * 6f * 7f / 14.5f, wide.width, 1e-3f)
        assert(normal.width >= wide.width * 0.97f)
        // A taller picture (4:3) is made narrower so it fits the screen's height.
        val tall = CinemaHall.seat(aspect = 3f / 4f)
        assert(tall.width * 3f / 4f <= normal.width * 9f / 16f * 1.05f)
    }
}
