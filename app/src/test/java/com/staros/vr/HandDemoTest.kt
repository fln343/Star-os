package com.staros.vr

import com.staros.vr.input.HandMath
import com.staros.vr.ui.HandDemo
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The first-run clip shows exactly what the app takes as each gesture. */
class HandDemoTest {
    private val f = HandDemo.Frame()
    private fun world(p: Array<Vec3>) = FloatArray(HandMath.COUNT * 3).also { w -> for (i in p.indices) { w[i * 3] = p[i].x; w[i * 3 + 1] = p[i].y; w[i * 3 + 2] = p[i].z } }
    private fun reach(p: Array<Vec3>) = FloatArray(4).also { HandMath.fingerReach(world(p), it) }
    private fun gap(p: Array<Vec3>) = (p[HandMath.THUMB_TIP] - p[HandMath.INDEX_TIP]).length()

    /** The clip touches a screen standing where its fingertip reaches: two touches, with a pointing finger. */
    @Test fun theTapPartIsTwoTouchesTheAppTakes() {
        val touch = HandMath.Touch()
        HandDemo.frame(0f, f)
        val start = f.hands[0][HandMath.INDEX_TIP].z
        // The screen is a little short of the furthest the fingertip goes (z toward you, so further is less).
        val screen = start - HandDemo.TOUCH_REACH + 0.015f
        var touches = 0
        var t = 0f
        while (t < HandDemo.PART_S) {
            HandDemo.frame(t, f)
            assertEquals(HandDemo.Part.TAP, f.part)
            val r = reach(f.hands[0])
            assertTrue("pointing ${r[0]}", r[0] >= HandMath.Touch.POINTING)
            val was = touch.down
            if (touch.update(screen - f.hands[0][HandMath.INDEX_TIP].z, r[0] >= HandMath.Touch.POINTING) && !was) touches++
            t += 1f / 30f
        }
        assertEquals(2, touches)
        assertFalse(touch.down)
    }

    @Test fun thePinchPartsPinchAndThePointingDoesNot() {
        val pinch = HandMath.Pinch()
        HandDemo.frame(HandDemo.PART_S + 1.4f, f)
        assertEquals(HandDemo.Part.SCROLL, f.part)
        val r = reach(f.hands[0])
        assertTrue("gap ${gap(f.hands[0])} reach ${r[0]}", pinch.update(gap(f.hands[0]), r[0]))
        // The open hand before it is no pinch, nor is the pointing hand.
        pinch.reset()
        HandDemo.frame(HandDemo.PART_S + 0.05f, f)
        assertFalse(pinch.update(gap(f.hands[0]), reach(f.hands[0])[0]))
        pinch.reset()
        HandDemo.frame(1.5f, f)
        assertFalse(pinch.update(gap(f.hands[0]), reach(f.hands[0])[0]))
    }

    @Test fun twoHandsSpreadToMakeItBigger() {
        HandDemo.frame(2 * HandDemo.PART_S + 0.7f, f)
        assertEquals(2, f.count)
        val close = (f.hands[0][0] - f.hands[1][0]).length()
        HandDemo.frame(2 * HandDemo.PART_S + 2.4f, f)
        val far = (f.hands[0][0] - f.hands[1][0]).length()
        assertTrue("close $close far $far", far > close + 0.25f)
        for (p in f.hands) assertTrue("fist",reach(p).all {it<1.15f})
        HandDemo.frame(2*HandDemo.PART_S+3.36f,f)
        assertTrue((f.hands[0][0]-f.hands[1][0]).length()<far-.25f)
        for (p in f.hands) assertTrue(reach(p).all {it<1.15f})
    }

    @Test fun theBinPartGoesFarDown() {
        HandDemo.frame(3 * HandDemo.PART_S + 0.5f, f)
        val top = f.hands[0][0].y
        HandDemo.frame(3 * HandDemo.PART_S + 2.6f, f)
        assertTrue(top - f.hands[0][0].y > 0.25f)
    }

    @Test fun theHandsNeverJump() {
        val prev = Array(HandMath.COUNT) { Vec3() }
        var t = 0.05f
        HandDemo.frame(0f, f)
        for (i in prev.indices) prev[i].set(f.hands[0][i])
        while (t < HandDemo.LOOP_S - 0.05f) {
            HandDemo.frame(t, f)
            val part = f.part
            for (i in prev.indices) {
                val step = (f.hands[0][i] - prev[i]).length()
                // Between parts the hand changes shape; within a part it moves smoothly.
                if (part == HandDemo.Part.values()[((t - 1f / 60f) / HandDemo.PART_S).toInt().coerceIn(0, 3)])
                    assertTrue("jump $step at $t", step < 0.03f)
                prev[i].set(f.hands[0][i])
            }
            t += 1f / 60f
        }
    }
}
