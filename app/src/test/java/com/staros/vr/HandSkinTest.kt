package com.staros.vr

import com.staros.vr.input.HandMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The drawn hand takes the colour of your own hand, as the camera sees it. */
class HandSkinTest {
    private fun picture(w: Int, h: Int, colour: Int) = IntArray(w * h) { colour }
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    @Test fun yourSkinToneIsKeptButMadeBrightEnoughToSee() {
        // A dim room: the camera sees a warm brown hand, dark.
        val px = picture(64, 48, rgb(70, 45, 32))
        val c = HandMath.skinTone(px, 64, 48, floatArrayOf(0.5f, 0.5f), FloatArray(3))!!
        // Warm (red over green over blue), as the hand is, and bright enough to be seen in the headset.
        assertTrue(c[0] > c[1] && c[1] > c[2])
        assertTrue(c.max() in 0.75f..0.95f)
        // The same proportions as the real hand (only brighter).
        assertEquals(45f / 70f, c[1] / c[0], 0.05f)
    }

    @Test fun aGreyOrStrangelyLitPictureGivesNoColour() {
        // Too dark to tell, or a colour no skin has (a blue-lit room): keep the colour we had.
        assertEquals(null, HandMath.skinTone(picture(64, 48, rgb(4, 4, 5)), 64, 48, floatArrayOf(0.5f, 0.5f), FloatArray(3)))
        assertEquals(null, HandMath.skinTone(picture(64, 48, rgb(40, 60, 160)), 64, 48, floatArrayOf(0.5f, 0.5f), FloatArray(3)))
    }
}
