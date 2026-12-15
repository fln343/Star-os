package com.staros.vr

import com.staros.vr.panel.FocusMode
import com.staros.vr.panel.Motion
import com.staros.vr.panel.Panel
import com.staros.vr.panel.PanelGeometry
import com.staros.vr.panel.ScreenSize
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

    @Test fun handsCanMakeAScreenAsBigAsAnyoneAsks() {
        // The two-hand stretch stops only at the limit; 300 inches and beyond fit under it.
        assertTrue(ScreenSize.inches(PanelGeometry.MAX_WIDTH, wide) >= 800)
        assertTrue(PanelGeometry.MAX_DISTANCE >= 20f)
    }

    @Test fun pushingAndPullingScalesWithDistance() {
        assertEquals(2f, Motion.pushPull(2f, 0f), 1e-5f)
        // 20 cm of reach about doubles or halves the distance, near or far.
        assertEquals(4f, Motion.pushPull(2f, 0.2f), 0.05f)
        assertEquals(1f, Motion.pushPull(2f, -0.2f), 0.02f)
        assertEquals(16f, Motion.pushPull(8f, 0.2f), 0.2f)
    }

    @Test fun aQuickPushThrowsTheScreenOnASlowLetGoLeavesIt() {
        assertEquals(3f, Motion.fling(3f, 0.5f), 1e-5f)
        assertEquals(3f, Motion.fling(3f, -0.5f), 1e-5f)
        assertTrue(Motion.fling(3f, 2.5f) > 6f)
        // A quick pull brings it in a little more.
        assertTrue(Motion.fling(3f, -2.5f) < 1.5f)
    }

    @Test fun openingWindowsGlideInFromALittleBehind() {
        val target = PanelGeometry(yaw = 0.3f, pitch = -0.1f, distance = 2f, width = 1.6f)
        val drawn = PanelGeometry()
        Motion.popFrom(drawn, target)
        assertEquals(1.6f * Motion.POP_SCALE, drawn.width, 1e-5f)
        assertEquals(2f + Motion.POP_BACK, drawn.distance, 1e-5f)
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
