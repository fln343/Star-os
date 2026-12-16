package com.staros.vr

import com.staros.vr.input.HandMath
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.acos

class HandAimTest {
    private fun deg(a: Vec3, b: Vec3) = Math.toDegrees(acos(a.normalized().dot(b.normalized()).coerceIn(-1f, 1f)).toDouble())

    @Test fun theDotIsUnderYourFingersEvenWhenTheDistanceGuessIsWrong() {
        // The camera sits 9 cm in front of the eyes and sees exactly which way the hand is; only its guess of how
        // far the hand is can be off. The same picture point guessed at 35 cm and at 70 cm:
        val eye = Vec3(0f, 0f, 0f)
        val cam = Vec3(0f, 0f, -0.09f)
        val ray = Vec3(0.25f, -0.3f, -1f).normalized()
        val near = cam + ray * 0.35f
        val far = cam + ray * 0.7f
        // Aimed from the eyes through the hand, the dot hardly moves: it stays under the fingers you see.
        val fromEyes = deg(HandMath.pointerDir(eye, near), HandMath.pointerDir(eye, far))
        assertTrue("from the eyes $fromEyes°", fromEyes < 3.0)
        // Aimed from the shoulder (as before), the same guess moved the dot far from the hand.
        val shoulder = HandMath.shoulder(eye, 0f, right = true)
        val fromShoulder = deg(near - shoulder, far - shoulder)
        assertTrue("from the shoulder $fromShoulder°", fromShoulder > 8.0)
    }

    private fun turned(d: Vec3, yawDeg: Float) = Quat.axisAngle(0f, 1f, 0f, Math.toRadians(yawDeg.toDouble()).toFloat()).rotate(d)

    @Test fun aPinchLandsWhereYouAimedBeforeTheFingersClosed() {
        val steady = HandMath.SteadyPress()
        val aimed = Vec3(0f, 0f, -1f)
        val out = Vec3()
        var t = 0L
        val frame = 16_000_000L
        repeat(20) { steady.update(aimed, false, t, out); t += frame }
        // Closing the fingers drags the point between them 3 degrees aside just before the pinch is seen.
        val closing = turned(aimed, 3f)
        repeat(4) { steady.update(aimed.lerp(closing, (it + 1) / 4f), false, t, out); t += frame }
        steady.update(closing, true, t, out); t += frame
        assertTrue("pressed at ${deg(out, aimed)}° from the aim", deg(out, aimed) < 0.6)
        // Held: moving the hand still moves the pointer (a drag), from where the press began.
        val moved = turned(closing, 10f)
        repeat(5) { steady.update(moved, true, t, out); t += frame }
        assertTrue("dragged ${deg(out, aimed)}°", kotlin.math.abs(deg(out, aimed) - 10.0) < 0.8)
        // Let go: the pointer follows the hand as it is again.
        steady.update(moved, false, t, out)
        assertTrue(deg(out, moved) < 0.01)
    }

    @Test fun aPressRightAtTheStartUsesTheAimItHas() {
        val steady = HandMath.SteadyPress()
        val out = Vec3()
        val d = Vec3(0.1f, 0f, -1f).normalized()
        steady.update(d, true, 0L, out)
        assertTrue(deg(out, d) < 0.01)
    }
}
