package com.staros.vr.chess

import com.staros.vr.vr.Vec3
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Moving, turning and sizing the board with the hands, like a real thing (no buttons): one hand holding it
 * carries it anywhere (left, right, up, down, nearer, further); a second hand on it as well turns it round and
 * makes it bigger or smaller as the hands spread or come together. Pure maths on [layout]; GL thread.
 */
class BoardHands(private val layout: BoardLayout) {
    /** Hands holding the board now: 0, 1 or 2. */
    var hands = 0
        private set
    /** How much further the board moves than the hand (> 1 when it was taken from afar by pointing). */
    private var gain = 1f
    private val from = Vec3()
    private val startCenter = Vec3()
    private var startSquare = 0f
    private var startYaw = 0f
    private var startSpread = 0f
    /** The hands' direction across, seen from above, when the turn was started (NaN: not yet known). */
    private var startAngle = Float.NaN

    /** One hand takes the board at its pinch [at]. */
    fun take(at: Vec3, gain: Float = 1f) {
        hands = 1
        this.gain = gain
        anchor(at)
    }

    /** The one hand holding it is now at [at]. */
    fun carry(at: Vec3) {
        if (hands != 1) return
        layout.center = Vec3(startCenter.x + (at.x - from.x) * gain, startCenter.y + (at.y - from.y) * gain,
            startCenter.z + (at.z - from.z) * gain)
    }

    /** The other hand takes it too: [a] the first hand's pinch, [b] the second's. */
    fun takeSecond(a: Vec3, b: Vec3) {
        hands = 2
        from.set((a + b) * 0.5f)
        startCenter.set(layout.center)
        startSquare = layout.square
        startYaw = layout.yaw
        startSpread = maxOf((b - a).length(), MIN_SPREAD)
        startAngle = across(a, b)
    }

    /** Both hands holding it are now at [a] (the first) and [b]. */
    fun stretch(a: Vec3, b: Vec3) {
        if (hands != 2) return
        layout.square = (startSquare * (b - a).length() / startSpread).coerceIn(BoardLayout.MIN_SQUARE, BoardLayout.MAX_SQUARE)
        val angle = across(a, b)
        if (!angle.isNaN()) {
            if (startAngle.isNaN()) { startAngle = angle; startYaw = layout.yaw }
            layout.yaw = wrap(startYaw + wrap(angle - startAngle))
        }
        val mid = (a + b) * 0.5f
        layout.center = Vec3(startCenter.x + (mid.x - from.x) * gain, startCenter.y + (mid.y - from.y) * gain,
            startCenter.z + (mid.z - from.z) * gain)
    }

    /** One of two hands lets go; the other, now at [remaining], carries on carrying it. */
    fun letGoSecond(remaining: Vec3) {
        hands = 1
        anchor(remaining)
    }

    fun letGo() { hands = 0 }

    private fun anchor(at: Vec3) {
        from.set(at)
        startCenter.set(layout.center)
    }

    /** The turn (about the vertical) of the line from [a] to [b], or NaN when one hand is nearly above the other. */
    private fun across(a: Vec3, b: Vec3): Float {
        val dx = b.x - a.x; val dz = b.z - a.z
        if (sqrt(dx * dx + dz * dz) < MIN_ACROSS) return Float.NaN
        return atan2(-dz, dx)
    }

    private fun wrap(a: Float): Float {
        var x = a
        val tau = (2 * PI).toFloat()
        while (x > PI) x -= tau
        while (x < -PI) x += tau
        return x
    }

    companion object {
        /** Hands closer than this (metres) when the second takes hold count as this far apart. */
        const val MIN_SPREAD = 0.04f
        /** Across (seen from above) less than this, the hands give no turn. */
        const val MIN_ACROSS = 0.03f
    }
}
