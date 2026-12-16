package com.staros.vr

import com.staros.vr.input.HandMath
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Finger shapes measured by MediaPipe on photos of real hands (world landmarks in metres,
 * from the public MediaPipe test pictures: a fist, a thumb up, a pointing finger, a victory sign, an open hand).
 */
class HandShapesTest {
    private companion object {
        private val FIST = floatArrayOf(-0.0048f,0.0828f,-0.0066f,0.0299f,0.0605f,-0.0208f,0.0514f,0.0322f,-0.0230f,0.0490f,0.0003f,-0.0280f,0.0127f,-0.0070f,-0.0288f,0.0287f,-0.0042f,0.0011f,0.0332f,-0.0193f,-0.0231f,0.0327f,-0.0068f,-0.0295f,0.0278f,0.0128f,-0.0089f,0.0015f,-0.0050f,0.0064f,0.0080f,-0.0204f,-0.0279f,0.0120f,0.0081f,-0.0379f,0.0116f,0.0119f,-0.0035f,-0.0209f,0.0012f,0.0004f,-0.0133f,-0.0117f,-0.0295f,-0.0052f,0.0127f,-0.0350f,-0.0045f,0.0215f,-0.0118f,-0.0416f,0.0145f,-0.0086f,-0.0333f,0.0008f,-0.0237f,-0.0200f,0.0146f,-0.0353f,-0.0242f,0.0250f,-0.0229f)
        private val THUMB_UP = floatArrayOf(0.0706f,0.0271f,0.0507f,0.0643f,-0.0062f,0.0160f,0.0553f,-0.0406f,0.0014f,0.0373f,-0.0739f,-0.0083f,0.0180f,-0.0934f,-0.0056f,0.0039f,-0.0280f,-0.0088f,-0.0039f,-0.0218f,-0.0379f,0.0109f,-0.0192f,-0.0370f,0.0244f,-0.0139f,-0.0100f,-0.0040f,-0.0035f,0.0034f,-0.0119f,-0.0032f,-0.0369f,0.0157f,0.0030f,-0.0379f,0.0151f,-0.0052f,-0.0004f,-0.0065f,0.0177f,0.0060f,-0.0095f,0.0195f,-0.0266f,0.0106f,0.0174f,-0.0271f,0.0137f,0.0114f,-0.0018f,0.0011f,0.0449f,0.0109f,-0.0105f,0.0394f,-0.0130f,0.0052f,0.0362f,-0.0284f,0.0105f,0.0387f,-0.0146f)
        private val POINTING = floatArrayOf(0.0157f,0.0857f,0.0339f,0.0396f,0.0590f,0.0171f,0.0489f,0.0322f,-0.0020f,0.0406f,0.0097f,-0.0267f,0.0106f,0.0062f,-0.0344f,0.0254f,-0.0117f,0.0002f,0.0230f,-0.0422f,-0.0063f,0.0244f,-0.0619f,-0.0150f,0.0186f,-0.0818f,-0.0333f,0.0007f,-0.0055f,0.0054f,0.0074f,-0.0193f,-0.0319f,0.0151f,0.0092f,-0.0392f,0.0123f,0.0156f,-0.0138f,-0.0179f,0.0050f,-0.0006f,-0.0107f,0.0044f,-0.0347f,0.0024f,0.0291f,-0.0313f,0.0014f,0.0364f,-0.0065f,-0.0340f,0.0283f,-0.0051f,-0.0263f,0.0183f,-0.0258f,-0.0114f,0.0311f,-0.0332f,-0.0168f,0.0368f,-0.0164f)
        private val VICTORY = floatArrayOf(0.0149f,0.0902f,0.0225f,0.0381f,0.0640f,-0.0025f,0.0373f,0.0376f,-0.0255f,0.0144f,0.0152f,-0.0481f,-0.0170f,0.0032f,-0.0474f,0.0249f,-0.0086f,-0.0068f,0.0285f,-0.0382f,-0.0138f,0.0293f,-0.0591f,-0.0170f,0.0273f,-0.0782f,-0.0340f,0.0017f,-0.0055f,0.0047f,-0.0032f,-0.0442f,-0.0058f,-0.0105f,-0.0657f,-0.0223f,-0.0126f,-0.0901f,-0.0379f,-0.0170f,0.0041f,0.0051f,-0.0235f,-0.0107f,-0.0241f,-0.0154f,0.0089f,-0.0382f,-0.0038f,0.0286f,-0.0374f,-0.0352f,0.0243f,0.0037f,-0.0369f,0.0127f,-0.0152f,-0.0245f,0.0194f,-0.0287f,-0.0130f,0.0352f,-0.0221f)
        private val OPEN = floatArrayOf(-0.0145f,-0.0508f,0.0408f,0.0101f,-0.0360f,0.0319f,0.0196f,-0.0228f,0.0266f,0.0342f,-0.0060f,0.0156f,0.0559f,0.0044f,0.0046f,0.0095f,0.0011f,-0.0003f,0.0186f,0.0157f,-0.0058f,0.0270f,0.0340f,-0.0026f,0.0351f,0.0565f,0.0051f,0.0017f,0.0004f,-0.0010f,0.0022f,0.0233f,-0.0062f,0.0069f,0.0510f,-0.0065f,0.0171f,0.0805f,0.0017f,-0.0041f,0.0010f,-0.0010f,-0.0081f,0.0139f,-0.0025f,-0.0138f,0.0444f,-0.0009f,-0.0123f,0.0687f,0.0059f,-0.0088f,-0.0071f,0.0105f,-0.0208f,0.0076f,0.0088f,-0.0301f,0.0298f,0.0078f,-0.0295f,0.0470f,0.0116f)
    }

    private fun reach(w: FloatArray) = FloatArray(4).also { HandMath.fingerReach(w, it) }

    @Test fun aFistGrabs() {
        assertTrue(HandMath.Grip().update(reach(FIST)))
        assertTrue(HandMath.Grip().update(reach(THUMB_UP)))
    }

    @Test fun anOpenOrPointingHandDoesNotGrab() {
        assertFalse(HandMath.Grip().update(reach(OPEN)))
        assertFalse(HandMath.Grip().update(reach(POINTING)))
        assertFalse(HandMath.Grip().update(reach(VICTORY)))
    }

    @Test fun aHeldFistStaysClosedUntilTheHandOpens() {
        val g = HandMath.Grip()
        g.update(reach(FIST))
        assertTrue(g.update(reach(FIST)))
        assertFalse(g.update(reach(OPEN)))
    }

    @Test fun otherFingersCurledTellsAPinchFromAGrab() {
        assertTrue(HandMath.othersCurled(reach(FIST)))
        assertTrue(HandMath.othersCurled(reach(POINTING)))
        assertFalse(HandMath.othersCurled(reach(OPEN)))
        assertFalse(HandMath.othersCurled(reach(VICTORY)))
    }
}
