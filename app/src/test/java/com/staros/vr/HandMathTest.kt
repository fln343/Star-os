package com.staros.vr

import com.staros.vr.input.HandMath
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan

class HandMathTest {
    private val hFov = 2f * atan(0.5f)   // tan(h/2) = 0.5
    private val vFov = 2f * atan(0.375f)

    /** A flat hand facing the camera, [size] metres across, centred at picture point (cu, cv), [depth] away. */
    private fun flatHand(size: Float, depth: Float, cu: Float = 0.5f, cv: Float = 0.5f): Pair<FloatArray, FloatArray> {
        val img = FloatArray(42); val world = FloatArray(63)
        for (i in 0 until 21) {
            val a = i * 0.3f
            val x = kotlin.math.cos(a) * size / 2f * (i % 4 + 1) / 4f
            val y = kotlin.math.sin(a) * size / 2f * (i % 4 + 1) / 4f
            world[i * 3] = x; world[i * 3 + 1] = y; world[i * 3 + 2] = 0f
            img[i * 2] = cu + x / (2f * 0.5f * depth)
            img[i * 2 + 1] = cv + y / (2f * 0.375f * depth)
        }
        return img to world
    }

    @Test fun depthFromSize() {
        val (img, world) = flatHand(0.15f, 0.45f)
        assertEquals(0.45f, HandMath.handDepth(img, world, hFov, vFov), 0.005f)
        val (img2, world2) = flatHand(0.15f, 0.8f, 0.3f, 0.6f)
        assertEquals(0.8f, HandMath.handDepth(img2, world2, hFov, vFov), 0.01f)
    }

    @Test fun depthStaysWithinReach() {
        // A tiny hand in the picture is a far guess; a hand is never further than an arm (or closer than 15 cm).
        val (img, world) = flatHand(0.15f, 3f)
        assertEquals(HandMath.FARTHEST_M, HandMath.handDepth(img, world, hFov, vFov), 1e-5f)
        val (img2, world2) = flatHand(0.15f, 0.05f)
        assertEquals(HandMath.NEAREST_M, HandMath.handDepth(img2, world2, hFov, vFov), 1e-5f)
    }

    @Test fun depthFilterCalmsShakeButFollowsARealMove() {
        val f = HandMath.DepthFilter()
        val step = 33_000_000L
        var t = 1_000_000_000L
        // A still hand at 0.45 m whose guess shakes by +-6 % from picture to picture.
        var worst = 0f
        for (i in 0 until 60) {
            val raw = 0.45f * (if (i % 2 == 0) 1.06f else 0.94f)
            val d = f.filter(raw, t); t += step
            if (i > 10) worst = maxOf(worst, kotlin.math.abs(d - 0.45f))
        }
        assertTrue("still hand shakes $worst m", worst < 0.012f)
        // Pushing the hand out to 0.65 m over a third of a second: the filter gets there soon after.
        var d = 0f
        for (i in 0 until 10) { d = f.filter(0.45f + 0.2f * minOf(1f, (i + 1) / 10f), t); t += step }
        for (i in 0 until 8) { d = f.filter(0.65f, t); t += step }
        assertEquals(0.65f, d, 0.02f)
    }

    @Test fun depthFilterStartsFreshAfterTheHandWasGone() {
        val f = HandMath.DepthFilter()
        f.filter(0.3f, 1_000_000_000L)
        // Seen again a second later somewhere else: no gliding over from the old distance.
        assertEquals(0.7f, f.filter(0.7f, 2_000_000_000L), 1e-4f)
    }

    @Test fun unprojectCentreAndCorner() {
        val c = HandMath.unproject(0.5f, 0.5f, 0.5f, hFov, vFov)
        assertEquals(0f, c.x, 1e-5f); assertEquals(0f, c.y, 1e-5f); assertEquals(-0.5f, c.z, 1e-5f)
        // Right edge at depth 1 is tan(h/2) = 0.5 m to the right; top edge is up.
        val r = HandMath.unproject(1f, 0f, 1f, hFov, vFov)
        assertEquals(0.5f, r.x, 1e-5f); assertEquals(0.375f, r.y, 1e-5f)
    }

    @Test fun pointsLandWhereTheHandIs() {
        val (img, world) = flatHand(0.15f, 0.5f, 0.7f, 0.5f)
        val pts = Array(21) { Vec3() }
        HandMath.handPoints(img, world, hFov, vFov, pts)
        var cx = 0f; var cz = 0f
        for (p in pts) { cx += p.x; cz += p.z }
        // Centre 0.2 of the picture right of middle at 0.5 m: 0.2 * 2 * 0.5 * 0.5 = 0.1 m right.
        assertEquals(0.1f, cx / 21f, 0.005f)
        assertEquals(-0.5f, cz / 21f, 0.01f)
    }

    @Test fun uprightTurns() {
        val o = FloatArray(2)
        HandMath.upright(0.2f, 0.1f, 0, o); assertEquals(0.2f, o[0], 1e-6f); assertEquals(0.1f, o[1], 1e-6f)
        HandMath.upright(0.2f, 0.1f, 180, o); assertEquals(0.8f, o[0], 1e-6f); assertEquals(0.9f, o[1], 1e-6f)
        // Clockwise quarter turn: top-left corner goes to top-right.
        HandMath.upright(0f, 0f, 90, o); assertEquals(1f, o[0], 1e-6f); assertEquals(0f, o[1], 1e-6f)
        HandMath.upright(0f, 0f, 270, o); assertEquals(0f, o[0], 1e-6f); assertEquals(1f, o[1], 1e-6f)
    }

    @Test fun pinchHasHysteresis() {
        val p = HandMath.Pinch()
        assertFalse(p.update(0.035f))   // between: stays open
        assertTrue(p.update(0.02f))     // closes
        assertTrue(p.update(0.035f))    // between: stays closed
        assertFalse(p.update(0.05f))    // opens
    }

    @Test fun backCameraHandednessIsTakenAsGiven() {
        assertTrue(HandMath.isRightHand("Right"))
        assertFalse(HandMath.isRightHand("Left"))
    }

    @Test fun palmUpPointsUp() {
        // Right hand, palm up, fingers forward: thumb side (index knuckle) on the right.
        val n = HandMath.palmNormal(Vec3(0f, 0f, 0f), Vec3(0.03f, 0f, -0.08f), Vec3(-0.03f, 0f, -0.07f), right = true)
        assertTrue(n.y > 0.9f)
        // Left hand, palm up: mirror image (index knuckle on the left).
        val m = HandMath.palmNormal(Vec3(0f, 0f, 0f), Vec3(-0.03f, 0f, -0.08f), Vec3(0.03f, 0f, -0.07f), right = false)
        assertTrue(m.y > 0.9f)
    }

    @Test fun openAndClosedHand() {
        val open = Array(21) { Vec3() }
        open[HandMath.MIDDLE_MCP].set(Vec3(0f, 0.09f, 0f))
        for (t in intArrayOf(8, 12, 16, 20)) open[t].set(Vec3(0f, 0.18f, 0f))
        assertTrue(HandMath.isOpen(open))
        val fist = Array(21) { Vec3() }
        fist[HandMath.MIDDLE_MCP].set(Vec3(0f, 0.09f, 0f))
        for (t in intArrayOf(8, 12, 16, 20)) fist[t].set(Vec3(0f, 0.07f, 0.02f))
        assertFalse(HandMath.isOpen(fist))
    }

    @Test fun shoulderBesideAndBelowHead() {
        val s = HandMath.shoulder(Vec3(0f, 0f, 0f), 0f, right = true)
        assertTrue(s.x > 0.1f && s.y < -0.1f)
        val l = HandMath.shoulder(Vec3(0f, 0f, 0f), 0f, right = false)
        assertTrue(l.x < -0.1f)
    }

    @Test fun yuvColours() {
        val w = 2; val h = 2
        fun px(yv: Int, uv: Int, vv: Int): Int {
            val out = IntArray(4)
            HandMath.yuvToArgb(ByteArray(4) { yv.toByte() }, ByteArray(1) { uv.toByte() }, ByteArray(1) { vv.toByte() },
                w, h, 2, 1, 1, out)
            return out[0]
        }
        assertEquals(0xFFFFFFFF.toInt(), px(255, 128, 128))
        assertEquals(0xFF000000.toInt(), px(0, 128, 128))
        val red = px(76, 85, 255)
        assertTrue((red shr 16 and 0xFF) > 240 && (red shr 8 and 0xFF) < 20 && (red and 0xFF) < 20)
    }

    @Test fun yuvHalfSize() {
        val y = ByteArray(16) { (it * 16).toByte() }
        val out = IntArray(4)
        HandMath.yuvToArgb(y, ByteArray(4) { 128.toByte() }, ByteArray(4) { 128.toByte() }, 4, 4, 4, 2, 1, out, step = 2)
        // Output pixel (1,1) reads input (2,2) = index 10, Y = 160.
        assertEquals(160, out[3] and 0xFF)
    }

    @Test fun handTurnFollowsTheHand() {
        // A right hand, fingers up, palm toward the eyes.
        val xy = floatArrayOf(0f, 0f, 0.025f, 0.02f, 0.045f, 0.045f, 0.06f, 0.07f, 0.075f, 0.09f,
            0.03f, 0.09f, 0.035f, 0.13f, 0.038f, 0.155f, 0.04f, 0.175f, 0.008f, 0.095f, 0.008f, 0.14f, 0.008f, 0.168f,
            0.008f, 0.19f, -0.013f, 0.09f, -0.016f, 0.13f, -0.018f, 0.155f, -0.02f, 0.175f, -0.032f, 0.08f,
            -0.038f, 0.11f, -0.042f, 0.128f, -0.045f, 0.145f)
        val hand = Array(21) { Vec3(xy[it * 2], xy[it * 2 + 1], -0.4f) }
        val a = HandMath.handTurn(hand)!!
        // Turned 70 degrees about a slanted axis and moved: the turn between the two is exactly that.
        val r = com.staros.vr.vr.Quat.axisAngle(0.3f, 0.8f, 0.52f, 1.22f).normalized()
        val moved = Array(21) { r.rotate(hand[it]) + Vec3(0.1f, -0.2f, 0.05f) }
        val b = HandMath.handTurn(moved)!!
        val rel = b * a.conjugate()
        for (v in listOf(Vec3(1f, 0f, 0f), Vec3(0f, 1f, 0f), Vec3(0f, 0f, 1f))) {
            val want = r.rotate(v); val got = rel.rotate(v)
            assertEquals(want.x, got.x, 1e-4f); assertEquals(want.y, got.y, 1e-4f); assertEquals(want.z, got.z, 1e-4f)
        }
        // Fingers point along the turn's y.
        val up = a.rotate(Vec3(0f, 1f, 0f))
        assertTrue(up.y > 0.95f)
        // All points on one spot: no turn.
        assertEquals(null, HandMath.handTurn(Array(21) { Vec3() }))
    }

    @Test fun aCoveredCameraIsToldApartFromADimRoom() {
        val w = 64; val h = 48
        val black = ByteArray(w * h) { 3 }
        val room = ByteArray(w * h) { 90 }
        assertTrue(HandMath.cameraBlocked(HandMath.meanLuma(black, w, h, w)))
        assertFalse(HandMath.cameraBlocked(HandMath.meanLuma(room, w, h, w)))
        // Not known yet: say nothing.
        assertFalse(HandMath.cameraBlocked(-1))
        // A row wider than the picture (padding) is read right.
        val padded = ByteArray(80 * h) { if (it % 80 < w) 90 else 0 }
        assertEquals(90, HandMath.meanLuma(padded, w, h, 80))
    }

    @Test fun aCoverThatLetsLightThroughIsStillACover() {
        val w = 64; val h = 48
        // Even, dull light through a cover: bright enough, but no detail.
        val cover = ByteArray(w * h) { (50 + (it % 3)).toByte() }
        // A room: light and dark things side by side.
        val room = ByteArray(w * h) { if ((it / 7 + it / w) % 2 == 0) 40 else (180).toByte() }
        val c = IntArray(2); HandMath.lumaStats(java.nio.ByteBuffer.wrap(cover), w, h, w, c)
        val r = IntArray(2); HandMath.lumaStats(java.nio.ByteBuffer.wrap(room), w, h, w, r)
        assertTrue("cover ${c.toList()}", HandMath.cameraBlocked(c[0], c[1]))
        assertFalse("room ${r.toList()}", HandMath.cameraBlocked(r[0], r[1]))
        assertTrue(r[1] > 30)
    }

    @Test fun theMainBackCameraIsPickedNotTheDepthOrMacroOne() {
        val C = com.staros.vr.vr.CameraFeed.Companion
        fun cam(id: String, ordinary: Boolean, mp: Long) = com.staros.vr.vr.CameraFeed.Companion.BackCamera(id, ordinary, mp * 1_000_000)
        // A budget phone listing a depth sensor first, then the main camera, then a macro one.
        assertEquals("2", C.pickMain(listOf(cam("0", false, 2), cam("2", true, 50), cam("3", true, 2))))
        // The usual order: main first.
        assertEquals("0", C.pickMain(listOf(cam("0", true, 12), cam("2", true, 12), cam("3", true, 2))))
        assertEquals(null, C.pickMain(emptyList()))
    }

    @Test fun exposureMayLengthenInADimRoom() {
        val C = com.staros.vr.vr.CameraFeed.Companion
        assertEquals(15 to 30, C.pickFps(listOf(15 to 15, 15 to 30, 30 to 30, 60 to 60)))
        assertEquals(24 to 30, C.pickFps(listOf(7 to 30, 24 to 30)))
        assertEquals(30 to 30, C.pickFps(listOf(30 to 30, 60 to 60)))
        assertEquals(60 to 60, C.pickFps(listOf(60 to 60)))
    }

    @Test fun anUpsideDownPictureIsFoundFromTheHands() {
        val v = HandMath.UprightVotes()
        // Fingers above the wrist: the picture is upright, nothing to fix, ever.
        repeat(100) { assertEquals(0, v.add(0.01f, -0.1f, 0.5f, 0.8f)) }
        // Fingers below the wrist, the arm coming in from the top, hand after hand: turn it half way round.
        var fix = 0
        repeat(60) { if (fix == 0) fix = v.add(-0.01f, 0.1f, 0.5f, 0.25f) }
        assertEquals(180, fix)
    }

    @Test fun aSidewaysPictureIsFoundToo() {
        val v = HandMath.UprightVotes()
        var fix = 0
        // Fingers point right of the wrist, the arm coming in from the left: a quarter turn; turn it back.
        repeat(60) { if (fix == 0) fix = v.add(0.1f, 0.0f, 0.2f, 0.5f) }
        assertEquals(270, fix)
    }

    @Test fun mixedHandsChangeNothing() {
        val v = HandMath.UprightVotes()
        // Hands waved about: up most of the time, down now and then.
        repeat(200) { assertEquals(0, if (it % 3 == 0) v.add(0f, 0.1f, 0.5f, 0.3f) else v.add(0f, -0.1f, 0.5f, 0.7f)) }
        // Tiny hands (far, or a fist seen end on) do not vote.
        repeat(100) { assertEquals(0, v.add(0f, 0.01f, 0.5f, 0.3f)) }
    }

    @Test fun reachingDownInAnUprightPictureTurnsNothing() {
        val v = HandMath.UprightVotes()
        // Reaching for something on the floor: fingers down, but the arm comes in from the bottom as always.
        repeat(300) { assertEquals(0, v.add(0.01f, 0.1f, 0.5f, 0.85f)) }
        // Pointing across the body: fingers to the right, wrist near the middle.
        repeat(300) { assertEquals(0, v.add(0.1f, 0.01f, 0.5f, 0.7f)) }
    }
}
