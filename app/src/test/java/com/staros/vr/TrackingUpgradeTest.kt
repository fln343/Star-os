package com.staros.vr

import com.staros.vr.input.FramePacer
import com.staros.vr.input.TrackingBudget
import com.staros.vr.vr.*
import org.junit.Assert.*
import org.junit.Test

class TrackingUpgradeTest {
    @Test fun closeOfAnOldSessionCannotReleaseANewOne() {
        val gate = CameraGate()
        val first = gate.acquire()
        assertTrue(runCatching { gate.acquire() }.isFailure)
        assertTrue(gate.release(first))
        val second = gate.acquire()
        assertFalse(gate.release(first))
        assertTrue(gate.busy())
        assertTrue(gate.release(second))
    }

    @Test fun chooseOnlyAdvertisedImageSizes() {
        assertNull(RearCamera.imageSize(emptyList()))
        assertEquals(720 to 480, RearCamera.imageSize(listOf(1920 to 1080, 720 to 480, 320 to 240)))
        assertEquals(640 to 480, RearCamera.imageSize(listOf(640 to 480, 800 to 600)))
    }

    @Test fun cameraTimeAndJitter() {
        val t = 4_000_000_000L
        assertEquals(t, HeadHistory.captureTime(t, t + 30_000_000, true))
        assertEquals(t - HeadHistory.TYPICAL_PICTURE_AGE_NS, HeadHistory.captureTime(1, t, false))
        val pacer = FramePacer()
        for (i in 0..59) {
            val capture = t + i * 33_333_333L + (i % 2) * 1_000_000
            assertTrue(pacer.accept(capture, 30))
            assertFalse(pacer.accept(capture, 30))
        }
        val low = FramePacer()
        assertEquals(30, (0..59).count { low.accept(t + it * 33_333_333L, 15) })
    }

    @Test fun workloadRecoversAndObeysThermalAndUserLimits() {
        val budget = TrackingBudget()
        repeat(24) { budget.observe(80f) }
        assertTrue(budget.rate < 30)
        repeat(220) { budget.observe(12f) }
        assertEquals(30, budget.rate)
        budget.pressure = true
        assertEquals(15, budget.rate)
        assertEquals(2, budget.step(640, 480, true))
        budget.pressure = false
        budget.ceiling = 15
        assertEquals(15, budget.rate)
    }

    @Test fun paddedYuvIsUprightForEveryMounting() {
        val y = byteArrayOf(1, 2, 3, 4, 0, 5, 6, 7, 8, 0)
        val uv = ByteArray(4) { -128 }
        val output = IntArray(8)
        fun checkRotation(degrees: Int, expected: List<Int>) {
            com.staros.vr.input.HandMath.yuvToArgb(y, uv, uv, 4, 2, 5, 4, 2, output, rotation = degrees)
            assertEquals(expected, output.map { it and 255 })
        }
        checkRotation(0, listOf(1, 2, 3, 4, 5, 6, 7, 8))
        checkRotation(90, listOf(5, 1, 6, 2, 7, 3, 8, 4))
        checkRotation(180, listOf(8, 7, 6, 5, 4, 3, 2, 1))
        checkRotation(270, listOf(4, 8, 3, 7, 2, 6, 1, 5))
    }

    @Test fun movingHandsDoNotChangeTrackedHead() {
        val head = TrackedHead(0.3f)
        val camera = Vec3(0f, 0f, -0.09f)
        val hands = Array(2) { com.staros.vr.input.HandMath.Lead() }
        repeat(30) { i ->
            val stamp = 1_000_000_000L + i * 33_333_333L
            head.sample(stamp, Quat(), Quat(), camera, false)
            for ((side, hand) in hands.withIndex()) {
                val p = Vec3()
                val q = Quat()
                assertTrue(head.history.at(stamp, q, p))
                val x = (0.1f + i * 0.01f) * (if (side == 0) -1 else 1)
                hand.observe(p + q.rotate(Vec3(x, i * 0.005f, -0.4f)), stamp)
                hand.offset(stamp + 30_000_000L, p)
                if (i > 3) assertTrue(p.x * x > 0f)
            }
            assertEquals(Vec3(), head.position(stamp))
        }
    }

    @Test fun movingPhoneWithFixedHandAndRecoveringAfterLoss() {
        val head = TrackedHead(0.3f)
        val fixed = Vec3(0.16f, 0.03f, -0.54f)
        val offset = Vec3(0f, 0f, -0.09f)
        val moved = Vec3(0.09f, -0.13f, 0.06f)
        val time = 2_000_000_000L
        head.sample(time, Quat(), Quat(), offset, false)
        val q = Quat.axisAngle(0.3f, 0.5f, 0.8f, 0.38f)
        val camera = moved + q.rotate(offset)
        val stamp = time + 33_000_000L
        head.sample(stamp, q, q, camera, false)
        val rotation = Quat()
        val eye = Vec3()
        assertTrue(head.history.at(stamp, rotation, eye))
        assertTrue((eye - moved).length() < 0.0001f)
        val seen = q.conjugate().rotate(fixed - camera)
        assertTrue((eye + rotation.rotate(seen + offset) - fixed).length() < 0.0001f)
        assertTrue((head.orientation(q).rotate(Vec3.UP) - q.rotate(Vec3.UP)).length() < 0.0001f)
        // Rendering again without a new camera sample cannot integrate motion again.
        assertTrue((head.position(stamp) - moved).length() < 0.0001f)
        head.interrupt()
        head.sample(stamp + 500_000_000L, q, q, Vec3(2f, 1f, -3f), false)
        assertTrue((head.position(stamp + 500_000_000L) - moved).length() < 0.0001f)
    }
}
