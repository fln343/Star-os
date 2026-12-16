package com.staros.vr

import com.staros.vr.input.HandMath
import com.staros.vr.panel.ViewFollow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewFollowTest {
    private val frame = 1f / 60f
    private fun rad(deg: Double) = Math.toRadians(deg).toFloat()
    /** A screen [yaw] / [pitch] (degrees) from you, about 45 by 28 degrees in size. */
    private fun screen(yaw: Double, pitch: Double = 0.0) = ViewFollow.Screen(rad(yaw), rad(pitch), rad(22.0), rad(14.0))

    /** Runs [seconds] with the head at ([yaw], [pitch]) degrees, turning [screens] as asked; returns the turns. */
    private fun hold(f: ViewFollow, screens: MutableList<ViewFollow.Screen>, yaw: Double, pitch: Double, seconds: Float,
                     holding: Boolean = false): List<Pair<Float, Float>> {
        val out = ArrayList<Pair<Float, Float>>()
        var t = 0f
        while (t < seconds) {
            f.update(rad(yaw), rad(pitch), screens, frame, holding)?.let { turn ->
                out.add(turn)
                for (i in screens.indices) screens[i] = screens[i].copy(yaw = screens[i].yaw + turn.first, pitch = screens[i].pitch + turn.second)
            }
            t += frame
        }
        return out
    }

    @Test fun aScreenOnYourRightComesInFrontOfYou() {
        val f = ViewFollow()
        val s = mutableListOf(screen(-90.0))
        val turns = hold(f, s, 0.0, 0.0, 2f)
        assertEquals(1, turns.size)
        assertEquals(0f, s[0].yaw, 1e-4f)
    }

    @Test fun turnRoundAndYourScreenComes() {
        val f = ViewFollow()
        val s = mutableListOf(screen(0.0))
        assertEquals(1, hold(f, s, 170.0, 0.0, 3f).size)
        assertEquals(rad(170.0), s[0].yaw, 1e-4f)
        // Staying there: nothing more.
        assertTrue(hold(f, s, 170.0, 0.0, 3f).isEmpty())
    }

    @Test fun aGlanceAwayChangesNothing() {
        val f = ViewFollow()
        val s = mutableListOf(screen(0.0))
        assertTrue(hold(f, s, 90.0, 0.0, 0.6f).isEmpty())
        assertTrue(hold(f, s, 0.0, 0.0, 2f).isEmpty())
    }

    @Test fun lookingAtAnyOfYourScreensChangesNothing() {
        val f = ViewFollow()
        // A screen in front and one on the right: look at the right one, or at the front one's edge.
        val s = mutableListOf(screen(0.0), screen(-60.0))
        assertTrue(hold(f, s, -60.0, 0.0, 5f).isEmpty())
        assertTrue(hold(f, s, 25.0, 10.0, 5f).isEmpty())
    }

    @Test fun theNearestScreenIsTheOneThatComes() {
        val f = ViewFollow()
        val s = mutableListOf(screen(100.0), screen(-150.0))
        hold(f, s, 0.0, 0.0, 2f)
        assertEquals(0f, s[0].yaw, 1e-4f)
        // They keep how they sit around each other.
        assertEquals(rad(-250.0), s[1].yaw, 1e-4f)
    }

    @Test fun lieDownAndItComesUpWithYou() {
        val f = ViewFollow()
        val s = mutableListOf(screen(0.0))
        assertEquals(1, hold(f, s, 0.0, 70.0, 3f).size)
        assertEquals(rad(70.0), s[0].pitch, 1e-4f)
        // Sitting up again: it comes back down.
        hold(f, s, 0.0, 0.0, 3f)
        assertEquals(0f, s[0].pitch, 1e-4f)
        // Looking straight up: it stops short of overhead, where it would face you edge on.
        val s2 = mutableListOf(screen(0.0))
        hold(ViewFollow(), s2, 0.0, 90.0, 3f)
        assertEquals(ViewFollow.MAX_PITCH, s2[0].pitch, 1e-4f)
    }

    @Test fun notWhileYouHoldAWindow() {
        val f = ViewFollow()
        val s = mutableListOf(screen(0.0))
        assertTrue(hold(f, s, 170.0, 0.0, 3f, holding = true).isEmpty())
        assertEquals(1, hold(f, s, 170.0, 0.0, 3f).size)
    }

    @Test fun pointingWithTheIndexIsNotAPinch() {
        // Measured on real photos: a straight index reaches 1.75..1.84 palm lengths from the wrist.
        val p = HandMath.Pinch()
        // The thumb's tip guessed close to a straight, pointing index: not a pinch.
        assertFalse(p.update(0.025f, indexReach = 1.8f))
        // Thumb and index tips together, the index bent to meet it: a pinch.
        assertTrue(p.update(0.02f, indexReach = 1.45f))
        // Held: straightening a little while dragging does not let go.
        assertTrue(p.update(0.03f, indexReach = 1.8f))
        p.reset()
        // Tips right on each other is a pinch however the index looks.
        assertTrue(p.update(0.01f, indexReach = 1.8f))
    }
}
