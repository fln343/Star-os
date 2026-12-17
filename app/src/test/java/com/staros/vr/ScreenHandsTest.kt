package com.staros.vr

import com.staros.vr.input.TwoHands
import com.staros.vr.panel.FocusMode
import com.staros.vr.panel.Motion
import com.staros.vr.panel.Panel
import com.staros.vr.panel.PanelGeometry
import com.staros.vr.panel.ScreenSize
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenHandsTest {
    private val wide = 9f / 16f

    @Test fun sizesReadLikeTvs() {
        // A 16:9 picture 2.21 m wide is a 100-inch screen; 6.64 m is 300 inches.
        assertEquals(100, ScreenSize.inches(2.214f, wide))
        assertEquals(300, ScreenSize.inches(6.641f, wide))
        assertEquals(0, ScreenSize.inches(0f, wide))
        assertEquals(2.214f, ScreenSize.widthFor(100f, wide), 0.002f)
    }

    @Test fun twoHandsResizeByTheAngleBetweenThem() {
        val eye = Vec3(0f, 1.6f, 0f)
        // Hands 20 cm apart at arm's length: about 19 degrees.
        val l = Vec3(-0.1f, 1.4f, -0.55f); val r = Vec3(0.1f, 1.4f, -0.55f)
        val span = TwoHands.span(eye, l, r)
        assertEquals(0.34f, span, 0.02f)
        // Twice the angle: twice as wide.
        assertEquals(3f, TwoHands.width(1.5f, span, span * 2f, 3f), 1e-4f)
        // The same direction but the camera thinks one hand is twice as far: the angle is still the same,
        // so the size does not jump.
        val rFar = eye + (r - eye) * 2f
        assertEquals(span, TwoHands.span(eye, l, rFar), 1e-4f)
    }

    @Test fun twoHandsNeverMakeAHugeJump() {
        // Hands starting nearly together count as 8 degrees apart: spreading them cannot multiply the size by 20.
        assertEquals(1.5f * TwoHands.MAX_RATIO, TwoHands.width(1.5f, 0.01f, 1.2f, 10f), 1e-4f)
        // Never wider than about 95 degrees of view at its distance (a giant screen does not wrap round you).
        assertEquals(1.5f * Motion.WIDEST_PER_METRE, TwoHands.width(3f, 0.3f, 0.9f, 1.5f), 1e-4f)
        // And never smaller than the smallest window.
        assertEquals(PanelGeometry.MIN_WIDTH, TwoHands.width(0.3f, 0.6f, 0.05f, 2f), 1e-5f)
    }

    @Test fun turningBothWristsInBendsTheWindow() {
        val start = Quat()
        val sl = TwoHands.yawOf(start); val sr = TwoHands.yawOf(start)
        // Right hand turned 30 degrees to the left (counter-clockwise from above), left hand 30 to the right.
        val r = Quat.axisAngle(0f, 1f, 0f, 0.52f); val l = Quat.axisAngle(0f, 1f, 0f, -0.52f)
        val bend = TwoHands.bend(l, sl, r, sr)!!
        assertEquals(0.52f, bend, 0.01f)
        assertTrue(bend > TwoHands.BEND_RAD)
        // Both turned the same way (turning the whole window, not bending it): no bend.
        assertEquals(0f, TwoHands.bend(r, sl, r, sr)!!, 1e-4f)
        // Out: flatten.
        assertTrue(TwoHands.bend(r, sl, l, sr)!! < -TwoHands.BEND_RAD)
        // Unknown turn: nothing happens.
        assertEquals(null, TwoHands.bend(null, sl, r, sr))
        assertEquals(null, TwoHands.bend(l, Float.NaN, r, sr))
    }

    @Test fun handsCanMakeAScreenAsBigAsAnyoneAsks() {
        // The two-hand stretch stops only at the limit; 300 inches and beyond fit under it.
        assertTrue(ScreenSize.inches(PanelGeometry.MAX_WIDTH, wide) >= 800)
        assertTrue(PanelGeometry.MAX_DISTANCE >= 20f)
    }

    @Test fun pushingAndPullingScalesWithDistance() {
        assertEquals(2f, Motion.pushPull(2f, 0f), 1e-5f)
        // About 23 cm of reach doubles or halves the distance, near or far.
        assertEquals(4f, Motion.pushPull(2f, 0.231f), 0.05f)
        assertEquals(1f, Motion.pushPull(2f, -0.231f), 0.02f)
        assertEquals(16f, Motion.pushPull(8f, 0.231f), 0.2f)
    }

    @Test fun aStillHandKeepsTheScreenStill() {
        // The camera's guess of the hand's distance shakes by a centimetre or two: that moves nothing.
        assertEquals(0f, Motion.deadZone(0.02f), 0f)
        assertEquals(0f, Motion.deadZone(-0.024f), 0f)
        // A real push moves it, starting gently from the edge of the still zone (no jump).
        assertEquals(0.005f, Motion.deadZone(0.03f), 1e-5f)
        assertEquals(-0.075f, Motion.deadZone(-0.1f), 1e-5f)
    }

    @Test fun aQuickPushThrowsTheScreenOnASlowLetGoLeavesIt() {
        assertEquals(3f, Motion.fling(3f, 0.5f), 1e-5f)
        assertEquals(3f, Motion.fling(3f, -1.9f), 1e-5f)
        assertTrue(Motion.fling(3f, 2.5f) > 4.5f)
        // A quick pull brings it in a little more.
        assertTrue(Motion.fling(3f, -2.5f) < 2f)
        // Even a wild throw (or a shaky guess) moves it calmly: never more than FLING_MAX.
        assertEquals(3f * Motion.FLING_MAX, Motion.fling(3f, 40f), 1e-4f)
        assertEquals(3f / Motion.FLING_MAX, Motion.fling(3f, -40f), 1e-4f)
    }

    @Test fun aBigScreenCannotBePulledIntoYourFace() {
        // A 300-inch screen (6.6 m) stops about 3 m away; a small one may come as near as ever.
        assertEquals(6.64f / Motion.WIDEST_PER_METRE, Motion.nearestFor(6.64f), 1e-4f)
        assertEquals(PanelGeometry.MIN_DISTANCE, Motion.nearestFor(0.6f), 0f)
    }

    @Test fun openingWindowsGlideInFromALittleBehind() {
        val target = PanelGeometry(yaw = 0.3f, pitch = -0.1f, distance = 2f, width = 1.6f)
        val drawn = PanelGeometry()
        Motion.popFrom(drawn, target)
        assertEquals(1.6f * Motion.POP_SCALE, drawn.width, 1e-5f)
        assertEquals(2f * (1f + Motion.POP_BACK), drawn.distance, 1e-5f)
        assertEquals(0.3f, drawn.yaw, 1e-5f)
        // Easing covers most of the way in a quarter second whatever the frame rate.
        var left = 1f
        repeat(15) { left *= 1f - Motion.glide(1f / 60f) }
        var left2 = 1f
        repeat(30) { left2 *= 1f - Motion.glide(1f / 120f) }
        assertEquals(left, left2, 1e-4f)
        assertTrue(left < 0.1f)
    }

    @Test fun focusModeDarkensEverythingButTheScreen() {
        assertEquals(1f, FocusMode.panelDim(false, false, Panel.Kind.WINDOW), 0f)
        assertEquals(1f, FocusMode.panelDim(true, true, Panel.Kind.WINDOW), 0f)
        assertEquals(FocusMode.OTHER_WINDOW_DIM, FocusMode.panelDim(true, false, Panel.Kind.WINDOW), 0f)
        assertEquals(FocusMode.OTHER_WINDOW_DIM, FocusMode.panelDim(true, false, Panel.Kind.HOME), 0f)
        assertEquals(FocusMode.OTHER_WINDOW_DIM, FocusMode.panelDim(true, false, Panel.Kind.DOCK), 0f)
        // You still need to type and read notices.
        assertEquals(1f, FocusMode.panelDim(true, false, Panel.Kind.KEYBOARD), 0f)
        assertEquals(1f, FocusMode.panelDim(true, false, Panel.Kind.TOAST), 0f)
        assertTrue(FocusMode.PLACE_DIM < 0.15f)
    }
}
