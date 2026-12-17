package com.staros.vr

import com.staros.vr.input.HandMath
import com.staros.vr.panel.TrashDrop
import com.staros.vr.panel.ViewFollow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenUseTest {
    private fun rad(deg: Double) = Math.toRadians(deg).toFloat()

    @Test fun takeAScreenDownToTheBinToCloseIt() {
        // Held in front or a little low: no bin.
        assertFalse(TrashDrop.shows(rad(-10.0)))
        // Brought well down: the bin comes up under it, but it is not over it yet.
        assertTrue(TrashDrop.shows(rad(-30.0)))
        assertFalse(TrashDrop.over(rad(-30.0)))
        // All the way down: over the bin; let go and it is gone.
        assertTrue(TrashDrop.over(rad(-45.0)))
    }

    @Test fun aScreenYouPutSomewhereStaysThere() {
        val f = ViewFollow()
        // The one you put on your right stays; the home (not moved by you) comes round to you.
        val placed = ViewFollow.Screen(rad(-90.0), 0f, rad(22.0), rad(14.0), moves = false)
        val home = ViewFollow.Screen(0f, 0f, rad(22.0), rad(14.0), moves = true)
        var turn: Pair<Float, Float>? = null
        var t = 0f
        while (t < 2f && turn == null) { turn = f.update(rad(180.0), 0f, listOf(placed, home), 1f / 60f, false); t += 1f / 60f }
        // The home comes (the turn is the home's), not the nearer screen you placed.
        assertEquals(rad(180.0), kotlin.math.abs(turn!!.first), 1e-3f)
    }

    @Test fun lookingAtAScreenYouPlacedChangesNothing() {
        val f = ViewFollow()
        val placed = ViewFollow.Screen(rad(-90.0), 0f, rad(22.0), rad(14.0), moves = false)
        val home = ViewFollow.Screen(0f, 0f, rad(22.0), rad(14.0), moves = true)
        var any: Pair<Float, Float>? = null
        var t = 0f
        while (t < 3f) { any = any ?: f.update(rad(-90.0), 0f, listOf(placed, home), 1f / 60f, false); t += 1f / 60f }
        assertNull(any)
    }

    private val ms = 1_000_000L

    @Test fun straighteningThePointingFingerQuicklyIsATap() {
        val flick = HandMath.IndexFlick()
        // Curled, then straight within a few pictures, the other fingers curled (pointing): one tap.
        var taps = 0
        var t = 0L
        repeat(5) { if (flick.update(1.0f, true, t)) taps++; t += 33 * ms }
        for (r in listOf(1.3f, 1.7f, 1.8f, 1.8f, 1.8f)) { if (flick.update(r, true, t)) taps++; t += 33 * ms }
        assertEquals(1, taps)
        // Bend and straighten again: another tap.
        for (r in listOf(1.2f, 1.0f, 1.5f, 1.8f)) { if (flick.update(r, true, t)) taps++; t += 33 * ms }
        assertEquals(2, taps)
    }

    @Test fun openingTheWholeHandIsNotATap() {
        val flick = HandMath.IndexFlick()
        var taps = 0
        var t = 0L
        repeat(5) { if (flick.update(1.0f, true, t)) taps++; t += 33 * ms }
        // All fingers open together: the others are not curled.
        for (r in listOf(1.4f, 1.8f, 1.9f)) { if (flick.update(r, false, t)) taps++; t += 33 * ms }
        assertEquals(0, taps)
    }

    @Test fun slowlyStraighteningIsNotATap() {
        val flick = HandMath.IndexFlick()
        var taps = 0
        var t = 0L
        // Over a second: relaxing the hand, not pressing.
        for (i in 0..30) { if (flick.update(1.0f + 0.85f * i / 30f, true, t)) taps++; t += 33 * ms }
        assertEquals(0, taps)
    }
}
