package com.staros.vr

import com.staros.vr.env.PhotoPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoPlaceTest {
    @Test fun a360PhotoIsAWholePlace() {
        assertTrue(PhotoPlace.isPanorama(8000, 4000))
        assertTrue(PhotoPlace.isPanorama(5376, 2688))
        assertFalse(PhotoPlace.isPanorama(4000, 3000))
        assertFalse(PhotoPlace.isPanorama(1080, 1920))
        assertFalse(PhotoPlace.isPanorama(100, 0))
    }

    @Test fun aWidePhotoStandsStraightAheadAtEyeLevel() {
        val r = PhotoPlace.frontRect(4096, 2048, 4000, 3000)
        // 100° wide in a 360° picture, centred on the front (the middle column) and on the horizon.
        assertEquals(1138, r[2] - r[0], 2)
        assertEquals(4096, r[0] + r[2])
        assertEquals(2048, r[1] + r[3])
        assertEquals((r[2] - r[0]) * 3 / 4, r[3] - r[1], 2)
    }

    @Test fun aTallPhotoIsNotStretchedOverYourHead() {
        val r = PhotoPlace.frontRect(4096, 2048, 1080, 1920)
        // At most 75° tall (a 4:3 phone photo still fills 100° wide), and still in proportion.
        assertEquals(853, r[3] - r[1], 2)
        assertEquals((r[3] - r[1]) * 1080 / 1920, r[2] - r[0], 2)
        assertEquals(4096, r[0] + r[2])
        assertEquals(2048, r[1] + r[3])
    }

    private fun assertEquals(expected: Int, actual: Int, slack: Int) =
        assertTrue("expected $expected ±$slack, was $actual", kotlin.math.abs(expected - actual) <= slack)
}
