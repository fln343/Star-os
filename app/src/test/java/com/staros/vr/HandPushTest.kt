package com.staros.vr

import com.staros.vr.input.HandMath
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pressing by pushing the pointing hand forward a little, like pressing a real button. */
class HandPushTest {
    private val frame = 33_000_000L  // the camera's pictures, about 30 a second
    private val ahead = Vec3(0f, 0f, -1f)
    private fun yaw(d: Vec3, deg: Float) = Quat.axisAngle(0f, 1f, 0f, Math.toRadians(deg.toDouble()).toFloat()).rotate(d)

    /** Feeds [depths] one picture apart (with the aim from [aim]); returns whether it was pressed after each. */
    private fun feed(p: HandMath.PushPress, depths: List<Float>, aim: (Int) -> Vec3 = { ahead }, t0: Long = 0L): List<Boolean> =
        depths.mapIndexed { i, d -> p.update(d, aim(i), t0 + i * frame) }

    @Test fun aQuickPushPressesAndPullingBackLetsGo() {
        val p = HandMath.PushPress()
        val still = List(15) { 0.45f }
        val push = listOf(0.46f, 0.475f, 0.49f, 0.50f, 0.50f, 0.50f)
        val back = listOf(0.49f, 0.475f, 0.46f, 0.45f)
        val r = feed(p, still + push + back)
        assertFalse("not while still", r.take(15).any { it })
        assertTrue("pressed by the push", r.subList(15, 21).any { it })
        assertFalse("let go after pulling back", r.last())
    }

    @Test fun pushedAndHeldStaysPressedForADrag() {
        val p = HandMath.PushPress()
        val r = feed(p, List(15) { 0.45f } + listOf(0.47f, 0.49f, 0.50f) + List(30) { 0.50f })
        assertTrue(r.last())
    }

    @Test fun driftingSlowlyFurtherIsNotAPress() {
        val p = HandMath.PushPress()
        // 6 cm over two seconds: the arm tiring, not a press.
        val r = feed(p, List(60) { 0.45f + 0.06f * it / 59f })
        assertFalse(r.any { it })
    }

    @Test fun reachingOutToSomethingElseIsNotAPress() {
        val p = HandMath.PushPress()
        // The same quick 5 cm, but the hand sweeps 15 degrees across while it goes: moving to aim, not pressing.
        val depths = List(15) { 0.45f } + listOf(0.46f, 0.475f, 0.49f, 0.50f, 0.50f)
        val r = feed(p, depths, aim = { i -> if (i < 15) ahead else yaw(ahead, (i - 14) * 3f) })
        assertFalse(r.any { it })
    }

    @Test fun theCamerasShakyGuessIsNotAPress() {
        val p = HandMath.PushPress()
        val rnd = java.util.Random(7)
        // Five seconds of a still hand whose distance guess shakes by about 1 cm (2%) picture to picture.
        val r = feed(p, List(150) { 0.45f + (rnd.nextGaussian() * 0.009).toFloat() })
        assertFalse(r.any { it })
    }

    @Test fun oneWildGuessIsNotAPress() {
        val p = HandMath.PushPress()
        val r = feed(p, List(15) { 0.45f } + listOf(0.52f) + List(10) { 0.45f })
        assertFalse(r.any { it })
    }
}
