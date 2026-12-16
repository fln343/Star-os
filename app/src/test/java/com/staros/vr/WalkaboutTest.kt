package com.staros.vr

import com.staros.vr.panel.PanelGeometry
import com.staros.vr.panel.Walkabout
import com.staros.vr.ui.Dock
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WalkaboutTest {
    private fun walk(w: Walkabout, head: Vec3, seconds: Float, tracked: Boolean = true, on: Boolean = true, nearest: Float = 9f) {
        var t = 0f
        while (t < seconds) { w.update(head, tracked, on, 1f / 60f, nearest); t += 1f / 60f }
    }

    @Test fun walkingUpToAFarBoardNeverSendsItAway() {
        // The "تبدأ؟" board 3.2 m away: walk 2.6 m towards it, it is 0.6 m in front of you.
        val w = Walkabout()
        walk(w, Vec3(0f, 0f, -2.6f), 4f, nearest = 0.6f)
        assertEquals(0f, w.center.z, 1e-6f)
        assertFalse(w.moving)
    }

    @Test fun steppingUpToAWindowDoesNotPushItAway() {
        val w = Walkabout()
        walk(w, Vec3(0f, 0f, -1.4f), 3f)
        assertEquals(0f, w.center.z, 1e-6f)
    }

    @Test fun walkingToAnotherRoomBringsTheWindowsAlong() {
        val w = Walkabout()
        walk(w, Vec3(3f, 0f, -2f), 5f)
        assertEquals(3f, w.center.x, 0.1f)
        assertEquals(-2f, w.center.z, 0.1f)
        assertFalse(w.moving)
    }

    @Test fun theyGlideNeverJump() {
        val w = Walkabout()
        val before = w.center.x
        w.update(Vec3(4f, 0f, 0f), true, true, 1f / 60f)
        assertTrue(w.center.x - before < 0.15f)
    }

    @Test fun switchedOffOrNotTrackedTheyGoBackToTheMiddle() {
        val w = Walkabout()
        walk(w, Vec3(3f, 0f, 0f), 5f)
        walk(w, Vec3(3f, 0f, 0f), 5f, on = false)
        assertEquals(0f, w.center.x, 1e-6f)
    }

    @Test fun callingThemOverBringsThemEvenAfterAShortStep() {
        val w = Walkabout()
        w.callOver()
        walk(w, Vec3(0.8f, 0f, 0f), 4f)
        assertEquals(0.8f, w.center.x, 0.1f)
    }

    @Test fun aWindowSitsAroundTheMiddle() {
        val g = PanelGeometry(yaw = 0f, pitch = 0f, distance = 2f)
        g.center.set(Vec3(1f, 0f, 1f))
        assertEquals(1f, g.position.x, 1e-5f)
        assertEquals(-1f, g.position.z, 1e-5f)
        assertTrue(g.hit(Vec3(1f, 0f, 1f), Vec3(0f, 0f, -1f)) != null)
    }

    @Test fun theDockWaitsOnYourLeftDuringAFilm() {
        val a = Dock.besideFilm(0.3f)
        assertTrue(a.yaw > 0.3f + 0.8f)   // yaw grows to the left
        assertTrue(a.distance < Dock.DISTANCE)
    }
}
