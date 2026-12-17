package com.staros.vr

import com.staros.vr.input.HandMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

/** Touching screens with a fingertip, ignoring hands that are not yours, and seeing hands in dim pictures. */
class TouchTest {
    @Test fun aFingertipTouchesOnReachingTheSurface() {
        val t = HandMath.Touch()
        // Coming closer: no touch yet, however near.
        for (past in floatArrayOf(-0.12f, -0.06f, -0.02f, -0.004f)) assertFalse(t.update(past, pointing = true))
        // On the surface (or just through it): touching.
        assertTrue(t.update(0.002f, pointing = true))
    }

    @Test fun aTouchDoesNotFlickerWithTheCamerasShake() {
        val t = HandMath.Touch()
        t.update(0.01f, pointing = true)
        // The camera's guess of the distance shakes a centimetre or two either way: still touching.
        for (past in floatArrayOf(-0.015f, 0.012f, -0.022f, 0.0f, -0.02f)) assertTrue(t.update(past, pointing = true))
        // Drawn back clearly: let go, once.
        assertFalse(t.update(-0.04f, pointing = true))
        assertFalse(t.update(-0.02f, pointing = true))
        // The finger relaxing while it touches does not let go (scrolling with a softer finger).
        assertTrue(t.update(0.0f, pointing = true))
        assertTrue(t.update(0.005f, pointing = false))
    }

    @Test fun onlyAPointingFingerStartsATouch() {
        val t = HandMath.Touch()
        // A curled hand passing through a screen is no touch.
        assertFalse(t.update(0.03f, pointing = false))
    }

    @Test fun theFingertipLightsUpAsItNears() {
        val t = HandMath.Touch()
        assertEquals(0f, t.glow(-0.3f), 1e-6f)
        val far = t.glow(-0.1f); val near = t.glow(-0.02f)
        assertTrue(far > 0f && near > far && near < 1f)
        t.update(0f, pointing = true)
        assertEquals(1f, t.glow(0f), 1e-6f)
    }

    /** Someone else's hand across the room is ignored; yours, within reach, is not. */
    @Test fun aHandFarAwayIsNotYours() {
        val hFov = (66 * PI / 180).toFloat(); val vFov = (51 * PI / 180).toFloat()
        // A pointing hand (the photo's points), seen at about 0.4 m ...
        val world = floatArrayOf(0.0170f, 0.0864f, 0.0360f, 0.0420f, 0.0567f, 0.0197f, 0.0504f, 0.0318f, 0.0025f, 0.0433f, 0.0091f, -0.0249f, 0.0160f, 0.0051f, -0.0369f, 0.0245f, -0.0135f, 0.0041f, 0.0248f, -0.0414f, -0.0029f, 0.0258f, -0.0620f, -0.0103f, 0.0229f, -0.0797f, -0.0317f, 0.0007f, -0.0061f, 0.0049f, 0.0077f, -0.0170f, -0.0297f, 0.0176f, 0.0092f, -0.0369f, 0.0145f, 0.0175f, -0.0110f, -0.0181f, 0.0062f, -0.0027f, -0.0102f, 0.0053f, -0.0346f, 0.0044f, 0.0284f, -0.0329f, 0.0038f, 0.0360f, -0.0074f, -0.0318f, 0.0299f, -0.0089f, -0.0240f, 0.0216f, -0.0276f, -0.0085f, 0.0319f, -0.0323f, -0.0129f, 0.0387f, -0.0171f)
        val img = FloatArray(HandMath.COUNT * 2)
        fun seenAt(depth: Float) {
            for (i in 0 until HandMath.COUNT) {
                img[i * 2] = 0.5f + world[i * 3] / (2f * kotlin.math.tan(hFov / 2f) * depth)
                img[i * 2 + 1] = 0.5f + world[i * 3 + 1] / (2f * kotlin.math.tan(vFov / 2f) * depth)
            }
        }
        seenAt(0.4f)
        assertEquals(0.4f, HandMath.handDepthRaw(img, world, hFov, vFov), 0.01f)
        assertTrue(HandMath.handDepthRaw(img, world, hFov, vFov) < HandMath.NOT_YOURS_M)
        // ... and the same hand across the room (2 m): not yours. The clamped guess would have put it within reach.
        seenAt(2f)
        assertEquals(2f, HandMath.handDepthRaw(img, world, hFov, vFov), 0.05f)
        assertTrue(HandMath.handDepthRaw(img, world, hFov, vFov) > HandMath.NOT_YOURS_M)
        assertTrue(HandMath.handDepth(img, world, hFov, vFov) <= HandMath.FARTHEST_M)
    }

    @Test fun dimPicturesAreLiftedBrightOnesAreNot() {
        assertEquals(1f, HandMath.liftFor(-1), 0f)
        assertEquals(1f, HandMath.liftFor(140), 0f)
        assertEquals(HandMath.DIM_LUMA / 40f, HandMath.liftFor(40), 1e-4f)
        assertEquals(HandMath.MAX_GAIN, HandMath.liftFor(4), 0f)
        // A dim grey pixel twice as bright, still grey; a bright one clipped at white.
        val out = IntArray(4)
        val y = byteArrayOf(40, 40, 200.toByte(), 200.toByte())
        val uv = byteArrayOf(128.toByte())
        HandMath.yuvToArgb(y, uv, uv, 2, 2, 2, 1, 1, out, gain = 2f)
        val r = (out[0] shr 16) and 0xFF; val g = (out[0] shr 8) and 0xFF; val b = out[0] and 0xFF
        assertEquals(80, r); assertEquals(80, g); assertEquals(80, b)
        assertEquals(255, (out[2] shr 16) and 0xFF)
    }

    /** A push already pressed: the fingertip then reaching the surface does not press a second time. */
    @Test fun aTapThenTheSurfaceDoesNotPressTwice() {
        val t = HandMath.Touch()
        t.update(-0.05f, pointing = true)
        t.block()
        assertFalse(t.update(0.01f, pointing = true))
        assertFalse(t.update(-0.02f, pointing = true))
        // Drawn back clearly, it touches again next time.
        assertFalse(t.update(-0.05f, pointing = true))
        assertTrue(t.update(0.0f, pointing = true))
    }
}
