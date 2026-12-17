package com.staros.vr.ui

import com.staros.vr.input.HandMath
import com.staros.vr.vr.Vec3

/**
 * The first-run clip: a hand (two for resizing) showing each gesture, instead of words. It loops through four parts:
 * TAP reach out and touch the screen with the fingertip; SCROLL pinch and move; SIZE pinch with both hands and spread them; BIN
 * pinch a screen and bring it far down. The pointing hand is a real hand's measured points (MediaPipe's own test
 * pictures), the open one the hand our shape is made around, bent where a gesture needs it, so the clip shows exactly
 * what the app takes as that gesture.
 * Positions are metres in the clip's own frame: x right, y up, z toward you.
 */
object HandDemo {
    enum class Part { TAP, SCROLL, SIZE, BIN }

    const val PART_S = 4f
    /** How far the hand reaches forward to touch the screen in the clip (metres). */
    const val TOUCH_REACH = 0.07f
    const val LOOP_S = PART_S * 4

    class Frame {
        val hands = arrayOf(Array(HandMath.COUNT) { Vec3() }, Array(HandMath.COUNT) { Vec3() })
        /** How many of [hands] show (the right first). */
        var count = 1
        var part = Part.TAP
        /** A touch or a pinch is happening now (the fingertip lights up at [ringAt]). */
        var ring = false
        val ringAt = Vec3()
    }

    /** An open hand: the one our own hand shape is made around (tools/gen_hand_mesh.py), middle knuckle at 0. */
    private val OPEN = floatArrayOf(
        0.0060f, -0.0950f, -0.0020f,
        -0.0160f, -0.0730f, -0.0120f,
        -0.0360f, -0.0510f, -0.0160f,
        -0.0510f, -0.0270f, -0.0150f,
        -0.0610f, -0.0050f, -0.0130f,
        -0.0200f, -0.0040f, -0.0050f,
        -0.0250f, 0.0360f, -0.0040f,
        -0.0280f, 0.0600f, -0.0040f,
        -0.0300f, 0.0820f, -0.0050f,
        0.0000f, 0.0000f, 0.0000f,
        -0.0010f, 0.0440f, 0.0000f,
        -0.0010f, 0.0720f, -0.0010f,
        -0.0010f, 0.0960f, -0.0020f,
        0.0190f, -0.0050f, -0.0020f,
        0.0230f, 0.0360f, -0.0020f,
        0.0260f, 0.0620f, -0.0030f,
        0.0280f, 0.0850f, -0.0040f,
        0.0360f, -0.0160f, -0.0070f,
        0.0430f, 0.0160f, -0.0070f,
        0.0470f, 0.0350f, -0.0070f,
        0.0500f, 0.0540f, -0.0080f,
    )
    private val POINT = floatArrayOf(
        -0.017f, -0.0864f, 0.036f,
        -0.042f, -0.0567f, 0.0197f,
        -0.0504f, -0.0318f, 0.0025f,
        -0.0433f, -0.0091f, -0.0249f,
        -0.016f, -0.0051f, -0.0369f,
        -0.0245f, 0.0135f, 0.0041f,
        -0.0248f, 0.0414f, -0.0029f,
        -0.0258f, 0.062f, -0.0103f,
        -0.0229f, 0.0797f, -0.0317f,
        -0.0007f, 0.0061f, 0.0049f,
        -0.0077f, 0.017f, -0.0297f,
        -0.0176f, -0.0092f, -0.0369f,
        -0.0145f, -0.0175f, -0.011f,
        0.0181f, -0.0062f, -0.0027f,
        0.0102f, -0.0053f, -0.0346f,
        -0.0044f, -0.0284f, -0.0329f,
        -0.0038f, -0.036f, -0.0074f,
        0.0318f, -0.0299f, -0.0089f,
        0.024f, -0.0216f, -0.0276f,
        0.0085f, -0.0319f, -0.0323f,
        0.0129f, -0.0387f, -0.0171f,
    )

    private fun pose(a: FloatArray) = Array(HandMath.COUNT) { Vec3(a[it * 3], a[it * 3 + 1], a[it * 3 + 2]) }

    /** Pointing, index straight. */
    private val point = pose(POINT)
    /** An open hand, back toward you. */
    private val open = pose(OPEN)
    /** The open hand pinching: thumb and index tips meet in front of the palm, the index bent to it. */
    private val pinch = pose(OPEN).also { p ->
        val palm = (open[0] + open[5] + open[9] + open[13] + open[17]) * 0.2f
        val q = ((open[4] + open[8]) * 0.5f).lerp(palm, 0.3f)
        p[6] = open[5].lerp(q, 0.45f) + Vec3(0f, 0.012f, -0.006f)
        p[7] = open[5].lerp(q, 0.78f) + Vec3(0f, 0.008f, -0.004f)
        p[8] = q + Vec3(0.004f, 0f, 0f)
        p[3] = open[2].lerp(q, 0.55f)
        p[4] = q - Vec3(0.004f, 0f, 0f)
    }

    private fun blend(a: Array<Vec3>, b: Array<Vec3>, k: Float, shift: Vec3, out: Array<Vec3>, mirror: Boolean = false) {
        for (i in 0 until HandMath.COUNT) {
            val p = a[i].lerp(b[i], k.coerceIn(0f, 1f))
            out[i].set(Vec3(if (mirror) -p.x else p.x, p.y, p.z) + shift)
        }
    }

    /** Smooth 0..1 between [a] and [b] seconds. */
    private fun ramp(t: Float, a: Float, b: Float): Float {
        val x = ((t - a) / (b - a)).coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    /** The clip at [t] seconds (it loops). */
    fun frame(t: Float, out: Frame) {
        val lt = ((t % LOOP_S) + LOOP_S) % LOOP_S
        val part = Part.values()[(lt / PART_S).toInt().coerceIn(0, 3)]
        val u = lt - part.ordinal * PART_S
        out.part = part; out.count = 1; out.ring = false
        val here = Vec3()
        when (part) {
            Part.TAP -> {
                // Pointing, the hand reaches forward until the fingertip touches the screen, and draws back; twice.
                val k = maxOf(ramp(u, 0.5f, 0.95f) - ramp(u, 1.45f, 1.85f), ramp(u, 2.3f, 2.75f) - ramp(u, 3.25f, 3.65f))
                blend(point, point, 0f, Vec3(0f, 0f, -TOUCH_REACH * k), out.hands[0])
                out.ring = k > 0.95f
                out.ringAt.set(out.hands[0][8])
            }
            Part.SCROLL -> {
                // Pinch, move down (the page goes with it), let go, back up.
                val k = ramp(u, 0.2f, 0.5f) - ramp(u, 2.4f, 2.7f)
                val down = ramp(u, 0.6f, 2.2f) - ramp(u, 2.9f, 3.8f)
                blend(open, pinch, k, Vec3(0f, -0.14f * down, 0f), out.hands[0])
                out.ring = k > 0.9f
                out.ringAt.set((out.hands[0][4] + out.hands[0][8]) * 0.5f)
            }
            Part.SIZE -> {
                // Both hands pinch close together, spread apart (bigger), let go, come back.
                out.count = 2
                val k = ramp(u, 0.2f, 0.5f) - ramp(u, 2.6f, 2.9f)
                val apart = 0.06f + 0.16f * (ramp(u, 0.6f, 2.4f) - ramp(u, 3.0f, 3.9f))
                blend(open, pinch, k, Vec3(apart, 0f, 0f), out.hands[0])
                blend(open, pinch, k, Vec3(-apart, 0f, 0f), out.hands[1], mirror = true)
                out.ring = k > 0.9f
                out.ringAt.set((out.hands[0][4] + out.hands[0][8]) * 0.5f)
            }
            Part.BIN -> {
                // Pinch the screen's bar and bring it far down to the bin, let go.
                val k = ramp(u, 0.2f, 0.5f) - ramp(u, 2.7f, 3.0f)
                val down = ramp(u, 0.6f, 2.5f) - ramp(u, 3.1f, 3.9f)
                blend(open, pinch, k, Vec3(0f, -0.3f * down, 0.04f * down), out.hands[0])
                out.ring = k > 0.9f
                out.ringAt.set((out.hands[0][4] + out.hands[0][8]) * 0.5f)
            }
        }
    }
}
