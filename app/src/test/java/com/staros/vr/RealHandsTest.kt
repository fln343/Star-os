package com.staros.vr

import com.staros.vr.input.HandMath
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

/**
 * Hands found by the app's own model (hand_landmarker.task) in real photos (MediaPipe's test pictures):
 * right_hands/left_hands show the backs of the hands, as you see your own hands in the headset;
 * pointing_up, victory and thumb_up show palms toward the camera. Only the points are kept here.
 */
class RealHandsTest {
    class Real(val photo: String, val label: String, val palmAway: Boolean, val img: FloatArray, val world: FloatArray)

    internal val hands = listOf(
        Real("right_hands.jpg", "Right", palmAway = true,
            floatArrayOf(0.8095f, 0.9249f, 0.7103f, 0.8816f, 0.6406f, 0.7582f, 0.5944f, 0.6213f, 0.5477f, 0.5352f, 0.6944f, 0.5714f, 0.6667f, 0.3696f, 0.6519f, 0.2418f, 0.6438f, 0.1346f, 0.7543f, 0.5456f, 0.7457f, 0.3177f, 0.7409f, 0.1693f, 0.7379f, 0.0539f, 0.8091f, 0.5580f, 0.8177f, 0.3493f, 0.8238f, 0.2080f, 0.8262f, 0.1024f, 0.8574f, 0.5892f, 0.8801f, 0.4256f, 0.8938f, 0.3237f, 0.9050f, 0.2368f),
            floatArrayOf(0.0129f, 0.0605f, 0.0396f, -0.0134f, 0.0439f, 0.0310f, -0.0244f, 0.0264f, 0.0280f, -0.0404f, 0.0043f, 0.0191f, -0.0624f, -0.0088f, 0.0097f, -0.0140f, 0.0000f, -0.0004f, -0.0216f, -0.0198f, -0.0041f, -0.0291f, -0.0399f, 0.0005f, -0.0375f, -0.0625f, 0.0088f, -0.0022f, -0.0014f, -0.0009f, -0.0030f, -0.0292f, -0.0029f, -0.0075f, -0.0565f, -0.0017f, -0.0165f, -0.0855f, 0.0070f, 0.0071f, -0.0016f, -0.0012f, 0.0105f, -0.0198f, -0.0004f, 0.0141f, -0.0490f, 0.0007f, 0.0120f, -0.0721f, 0.0070f, 0.0136f, 0.0087f, 0.0098f, 0.0262f, -0.0088f, 0.0088f, 0.0329f, -0.0318f, 0.0072f, 0.0330f, -0.0485f, 0.0109f)),
        Real("right_hands.jpg", "Right", palmAway = true,
            floatArrayOf(0.1906f, 0.0723f, 0.2888f, 0.1171f, 0.3584f, 0.2378f, 0.4049f, 0.3749f, 0.4515f, 0.4636f, 0.3013f, 0.4230f, 0.3313f, 0.6295f, 0.3481f, 0.7552f, 0.3576f, 0.8597f, 0.2416f, 0.4463f, 0.2516f, 0.6811f, 0.2582f, 0.8309f, 0.2622f, 0.9462f, 0.1881f, 0.4353f, 0.1794f, 0.6465f, 0.1743f, 0.7850f, 0.1724f, 0.8862f, 0.1410f, 0.4071f, 0.1203f, 0.5740f, 0.1073f, 0.6760f, 0.0961f, 0.7615f),
            floatArrayOf(-0.0123f, -0.0570f, 0.0429f, 0.0130f, -0.0395f, 0.0342f, 0.0242f, -0.0226f, 0.0285f, 0.0386f, -0.0038f, 0.0200f, 0.0594f, 0.0073f, 0.0074f, 0.0137f, 0.0010f, -0.0024f, 0.0222f, 0.0181f, -0.0058f, 0.0291f, 0.0379f, 0.0003f, 0.0388f, 0.0588f, 0.0110f, 0.0018f, 0.0012f, -0.0015f, 0.0026f, 0.0255f, -0.0038f, 0.0083f, 0.0543f, 0.0002f, 0.0169f, 0.0817f, 0.0127f, -0.0075f, 0.0011f, 0.0006f, -0.0103f, 0.0176f, 0.0020f, -0.0139f, 0.0461f, 0.0059f, -0.0123f, 0.0691f, 0.0134f, -0.0122f, -0.0074f, 0.0134f, -0.0242f, 0.0093f, 0.0130f, -0.0299f, 0.0301f, 0.0148f, -0.0303f, 0.0468f, 0.0187f)),
        Real("left_hands.jpg", "Left", palmAway = true,
            floatArrayOf(0.8193f, 0.0681f, 0.7185f, 0.1200f, 0.6426f, 0.2256f, 0.5930f, 0.3702f, 0.5502f, 0.4589f, 0.6971f, 0.4265f, 0.6628f, 0.6351f, 0.6476f, 0.7621f, 0.6360f, 0.8682f, 0.7570f, 0.4509f, 0.7479f, 0.6845f, 0.7453f, 0.8282f, 0.7470f, 0.9332f, 0.8109f, 0.4418f, 0.8225f, 0.6522f, 0.8285f, 0.7865f, 0.8365f, 0.8890f, 0.8576f, 0.4140f, 0.8793f, 0.5803f, 0.8963f, 0.6822f, 0.9058f, 0.7754f),
            floatArrayOf(0.0105f, -0.0431f, 0.0317f, -0.0069f, -0.0234f, 0.0253f, -0.0210f, -0.0100f, 0.0216f, -0.0321f, -0.0059f, 0.0184f, -0.0482f, 0.0053f, 0.0092f, 0.0012f, 0.0111f, -0.0022f, -0.0051f, 0.0109f, -0.0035f, -0.0158f, 0.0298f, 0.0041f, -0.0203f, 0.0518f, 0.0078f, 0.0019f, 0.0024f, -0.0009f, 0.0032f, 0.0117f, 0.0016f, 0.0055f, 0.0443f, 0.0062f, -0.0011f, 0.0688f, 0.0193f, -0.0016f, -0.0056f, 0.0001f, 0.0099f, 0.0048f, 0.0038f, 0.0180f, 0.0318f, 0.0080f, 0.0154f, 0.0561f, 0.0129f, 0.0054f, -0.0131f, 0.0091f, 0.0162f, 0.0003f, 0.0100f, 0.0274f, 0.0224f, 0.0102f, 0.0296f, 0.0403f, 0.0081f)),
        Real("left_hands.jpg", "Left", palmAway = true,
            floatArrayOf(0.1740f, 0.9302f, 0.2771f, 0.8724f, 0.3540f, 0.7680f, 0.4071f, 0.6293f, 0.4508f, 0.5358f, 0.2997f, 0.5669f, 0.3371f, 0.3662f, 0.3516f, 0.2386f, 0.3620f, 0.1317f, 0.2400f, 0.5465f, 0.2491f, 0.3150f, 0.2539f, 0.1717f, 0.2544f, 0.0642f, 0.1863f, 0.5601f, 0.1783f, 0.3523f, 0.1765f, 0.2237f, 0.1711f, 0.1269f, 0.1388f, 0.5910f, 0.1205f, 0.4270f, 0.1090f, 0.3304f, 0.1024f, 0.2419f),
            floatArrayOf(-0.0137f, 0.0431f, 0.0315f, 0.0054f, 0.0234f, 0.0255f, 0.0205f, 0.0106f, 0.0205f, 0.0332f, 0.0074f, 0.0175f, 0.0501f, -0.0055f, 0.0043f, -0.0006f, -0.0120f, -0.0004f, 0.0068f, -0.0110f, -0.0020f, 0.0166f, -0.0295f, 0.0041f, 0.0232f, -0.0511f, 0.0054f, -0.0024f, -0.0024f, -0.0008f, -0.0030f, -0.0111f, -0.0005f, -0.0032f, -0.0422f, 0.0036f, 0.0034f, -0.0677f, 0.0160f, 0.0009f, 0.0055f, -0.0007f, -0.0084f, -0.0034f, 0.0020f, -0.0139f, -0.0284f, 0.0078f, -0.0110f, -0.0520f, 0.0111f, -0.0068f, 0.0131f, 0.0076f, -0.0156f, 0.0015f, 0.0084f, -0.0228f, -0.0197f, 0.0111f, -0.0259f, -0.0378f, 0.0118f)),
        Real("pointing_up.jpg", "Right", palmAway = false,
            floatArrayOf(0.4792f, 0.7425f, 0.5403f, 0.6617f, 0.5774f, 0.5608f, 0.5265f, 0.5025f, 0.4428f, 0.4950f, 0.4730f, 0.4389f, 0.4803f, 0.3286f, 0.4842f, 0.2584f, 0.4735f, 0.1955f, 0.3913f, 0.4720f, 0.4183f, 0.4223f, 0.4578f, 0.5235f, 0.4509f, 0.5551f, 0.3313f, 0.5177f, 0.3570f, 0.4869f, 0.4075f, 0.5737f, 0.3998f, 0.5925f, 0.2783f, 0.5736f, 0.3089f, 0.5395f, 0.3548f, 0.5918f, 0.3484f, 0.6105f),
            floatArrayOf(0.0170f, 0.0864f, 0.0360f, 0.0420f, 0.0567f, 0.0197f, 0.0504f, 0.0318f, 0.0025f, 0.0433f, 0.0091f, -0.0249f, 0.0160f, 0.0051f, -0.0369f, 0.0245f, -0.0135f, 0.0041f, 0.0248f, -0.0414f, -0.0029f, 0.0258f, -0.0620f, -0.0103f, 0.0229f, -0.0797f, -0.0317f, 0.0007f, -0.0061f, 0.0049f, 0.0077f, -0.0170f, -0.0297f, 0.0176f, 0.0092f, -0.0369f, 0.0145f, 0.0175f, -0.0110f, -0.0181f, 0.0062f, -0.0027f, -0.0102f, 0.0053f, -0.0346f, 0.0044f, 0.0284f, -0.0329f, 0.0038f, 0.0360f, -0.0074f, -0.0318f, 0.0299f, -0.0089f, -0.0240f, 0.0216f, -0.0276f, -0.0085f, 0.0319f, -0.0323f, -0.0129f, 0.0387f, -0.0171f)),
        Real("victory.jpg", "Right", palmAway = false,
            floatArrayOf(0.5163f, 0.8045f, 0.6064f, 0.7115f, 0.6283f, 0.5888f, 0.5267f, 0.5207f, 0.4243f, 0.4991f, 0.5603f, 0.4494f, 0.5767f, 0.3229f, 0.5796f, 0.2419f, 0.5827f, 0.1695f, 0.4694f, 0.4602f, 0.4438f, 0.3169f, 0.4274f, 0.2227f, 0.4075f, 0.1427f, 0.3954f, 0.5061f, 0.3621f, 0.4388f, 0.4158f, 0.5267f, 0.4494f, 0.5945f, 0.3317f, 0.5730f, 0.3093f, 0.5037f, 0.3561f, 0.5573f, 0.3938f, 0.6116f),
            floatArrayOf(0.0129f, 0.0918f, 0.0105f, 0.0372f, 0.0639f, -0.0105f, 0.0398f, 0.0372f, -0.0292f, 0.0189f, 0.0124f, -0.0485f, -0.0127f, 0.0010f, -0.0443f, 0.0256f, -0.0081f, -0.0057f, 0.0281f, -0.0381f, -0.0102f, 0.0301f, -0.0600f, -0.0143f, 0.0272f, -0.0781f, -0.0323f, 0.0013f, -0.0051f, 0.0056f, -0.0024f, -0.0446f, -0.0037f, -0.0091f, -0.0664f, -0.0214f, -0.0091f, -0.0894f, -0.0370f, -0.0176f, 0.0038f, 0.0046f, -0.0219f, -0.0101f, -0.0237f, -0.0128f, 0.0083f, -0.0377f, -0.0000f, 0.0268f, -0.0372f, -0.0348f, 0.0223f, -0.0006f, -0.0358f, 0.0106f, -0.0175f, -0.0235f, 0.0185f, -0.0286f, -0.0136f, 0.0334f, -0.0262f)),
        Real("thumb_up.jpg", "Right", palmAway = false,
            floatArrayOf(0.6389f, 0.6712f, 0.6346f, 0.5364f, 0.5744f, 0.4129f, 0.4993f, 0.3258f, 0.4736f, 0.2514f, 0.4076f, 0.4711f, 0.3371f, 0.4675f, 0.4418f, 0.5098f, 0.4806f, 0.5187f, 0.3924f, 0.5494f, 0.3405f, 0.5563f, 0.4616f, 0.5833f, 0.4706f, 0.5641f, 0.3925f, 0.6185f, 0.3432f, 0.6280f, 0.4502f, 0.6431f, 0.4640f, 0.6220f, 0.3920f, 0.6816f, 0.3583f, 0.6983f, 0.4275f, 0.6988f, 0.4446f, 0.6873f),
            floatArrayOf(0.0675f, 0.0311f, 0.0552f, 0.0632f, -0.0038f, 0.0209f, 0.0547f, -0.0387f, 0.0109f, 0.0355f, -0.0685f, 0.0026f, 0.0192f, -0.0872f, 0.0068f, 0.0045f, -0.0276f, -0.0043f, -0.0031f, -0.0241f, -0.0340f, 0.0080f, -0.0189f, -0.0327f, 0.0255f, -0.0145f, -0.0045f, -0.0045f, -0.0040f, 0.0025f, -0.0108f, -0.0031f, -0.0362f, 0.0167f, 0.0030f, -0.0362f, 0.0199f, -0.0033f, 0.0043f, -0.0057f, 0.0171f, 0.0037f, -0.0105f, 0.0173f, -0.0288f, 0.0147f, 0.0194f, -0.0262f, 0.0212f, 0.0142f, 0.0012f, 0.0011f, 0.0436f, 0.0068f, -0.0102f, 0.0389f, -0.0156f, 0.0072f, 0.0361f, -0.0287f, 0.0130f, 0.0391f, -0.0125f)),
    )

    @Test fun allRealHandsMeetTheStrictInputGateAndAnOccludedTipCannotClick() {
        for (h in hands) {
            val quality = com.staros.vr.input.HandConfidence.score(h.img,h.world)
            assertTrue("${h.photo} q=$quality", quality >= com.staros.vr.input.HandConfidence.INPUT)
            val occluded = h.img.copyOf()
            occluded[16] = -.01f
            assertTrue(com.staros.vr.input.HandConfidence.score(occluded,h.world) < com.staros.vr.input.HandConfidence.ENTER)
            assertEquals(0f,com.staros.vr.input.HandConfidence.score(h.img,FloatArray(63)),0f)
            occluded[0] = Float.NaN
            assertEquals(0f,com.staros.vr.input.HandConfidence.score(occluded,h.world),0f)
        }
    }

    @Test fun projectedKnucklesRescueNarrowMetricPalmInVideoTracking() {
        val h = hands.first()
        val world = h.world.copyOf()
        for (d in 0..2) world[5*3+d] = world[17*3+d]
        world[5*3] += .018f
        assertTrue(com.staros.vr.input.HandConfidence.score(h.img,world) >= com.staros.vr.input.HandConfidence.INPUT)
        val image = h.img.copyOf()
        image[10] = image[34]
        image[11] = image[35]
        for (d in 0..2) world[5*3+d] = world[17*3+d]
        assertEquals(0f,com.staros.vr.input.HandConfidence.score(image,world),0f)
    }

    private fun palm(h: Real): Vec3 {
        val pts = Array(HandMath.COUNT) { Vec3() }
        HandMath.handPoints(h.img, h.world, (66 * PI / 180).toFloat(), (51 * PI / 180).toFloat(), pts)
        return HandMath.palmNormal(pts[HandMath.WRIST], pts[HandMath.INDEX_MCP], pts[HandMath.PINKY_MCP], HandMath.isRightHand(h.label))
    }

    @Test fun theRightHandIsTheRightHand() {
        // The photo is of right hands seen from their owner's side: backs of the hands, thumbs toward the middle.
        hands.filter { it.photo == "right_hands.jpg" }.also { assertEquals(2, it.size) }
            .forEach { assertTrue("right_hands.jpg read as a left hand", HandMath.isRightHand(it.label)) }
        hands.filter { it.photo == "left_hands.jpg" }.also { assertEquals(2, it.size) }
            .forEach { assertTrue("left_hands.jpg read as a right hand", !HandMath.isRightHand(it.label)) }
    }

    @Test fun thePalmPointsWhereTheRealPalmFaces() {
        for (h in hands) {
            val n = palm(h)
            // The camera looks along -z: a palm facing away from it points to -z.
            if (h.palmAway) assertTrue("${h.photo} palm should face away, got $n", n.z < -0.5f)
            else assertTrue("${h.photo} palm should face the camera, got $n", n.z > 0.5f)
        }
    }

    @Test fun aHandHeldPalmDownIsNotTakenForPalmUp() {
        // The backs-of-hands photos, seen from above (the camera looking down at hands held palm down):
        // turning camera space so its forward (-z) is straight down, a palm facing away from the camera faces down.
        for (h in hands.filter { it.palmAway }) {
            val n = palm(h)
            val down = Vec3(n.x, n.z, -n.y)   // camera forward (-z) becomes world down (-y)
            assertTrue("${h.photo} would open the menu (palm up) with the palm down: $down", down.y < -0.5f)
        }
    }
}
