package com.staros.vr

import com.staros.vr.vr.CameraShare
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CameraShareTest {
    @Test fun theSameExposureAsTheVersionThatFoundHands() {
        // The first version ran the camera itself, with the fastest range and then the highest floor,
        // and found hands on the owner's phone. A budget phone's list: that is a steady 30 a second
        // (each picture may take up to 1/30 s), which walking also wants.
        val ranges = listOf(15 to 15, 24 to 24, 7 to 30, 15 to 30, 30 to 30)
        assertEquals(30 to 30, CameraShare.fps(ranges, 30))
        // Without a steady 30, the next best that never falls below 15.
        assertEquals(15 to 30, CameraShare.fps(listOf(15 to 15, 7 to 30, 15 to 30), 30))
    }

    @Test fun neverSlowerThanWalkingCanFollow() {
        // 7..30 would let the picture fall to 7 a second: walking would lose its place.
        assertEquals(30 to 30, CameraShare.fps(listOf(7 to 30, 30 to 30), 30))
        assertNull(CameraShare.fps(listOf(7 to 30), 30))
        assertNull(CameraShare.fps(emptyList(), 30))
    }

    @Test fun neverFasterThanWalkingAsked() {
        // A 60 a second range caps each picture at 1/60 s: the dark picture we are getting away from.
        assertEquals(20 to 30, CameraShare.fps(listOf(30 to 60, 60 to 60, 20 to 30), 30))
    }

    @Test fun aSharedCameraThatWorksIsKept() {
        assertNull(CameraShare.verdict(ageMs = 20_000, active = true, msSinceFrame = 30, wantImages = true, msSinceImage = 40))
        // Still starting: patience.
        assertNull(CameraShare.verdict(ageMs = 3_000, active = false, msSinceFrame = 3_000, wantImages = true, msSinceImage = 3_000))
    }

    @Test fun aSharedCameraThatDoesNotWorkIsLeft() {
        // ARCore never came up on the shared camera.
        assertNotNull(CameraShare.verdict(ageMs = 7_000, active = false, msSinceFrame = 7_000, wantImages = false, msSinceImage = 7_000))
        // Up, but no pictures reach walking.
        assertNotNull(CameraShare.verdict(ageMs = 7_000, active = true, msSinceFrame = 7_000, wantImages = false, msSinceImage = 7_000))
        // Pictures stopped later on.
        assertNotNull(CameraShare.verdict(ageMs = 60_000, active = true, msSinceFrame = 6_000, wantImages = false, msSinceImage = 0))
        // Walking works but the hands get no pictures.
        assertNotNull(CameraShare.verdict(ageMs = 9_000, active = true, msSinceFrame = 30, wantImages = true, msSinceImage = 9_000))
    }
}
