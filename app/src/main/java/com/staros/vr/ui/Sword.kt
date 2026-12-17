package com.staros.vr.ui

import com.staros.vr.vr.Vec3
import kotlin.math.cos
import kotlin.math.sin

/**
 * The practice sword: it floats upright on a glowing stand beside the robot. Close your hand (or pinch) round its
 * grip and it is in your hand, its blade out of the thumb side of your fist as a real one; open your hand and it
 * drops (thrown if your hand was moving), and a moment after it lands it comes back to its stand. Pure maths: its
 * pose is a point (the middle of the grip) and three axes: [x] across the blade's flat, [y] along the blade to the
 * tip, [z] the way its edge faces. Metres, y up.
 */
class Sword(val floorY: Float) {
    enum class State { RESTING, HELD, DROPPED, RETURNING }
    var state = State.RESTING
        private set
    /** Which hand has it (0 left, 1 right), −1 none. */
    var heldBy = -1
        private set

    val pos = Vec3()
    val x = Vec3(1f, 0f, 0f)
    val y = Vec3(0f, 1f, 0f)
    val z = Vec3(0f, 0f, 1f)
    private val stand = Vec3()
    private val vel = Vec3()
    private val spin = Vec3()
    private var stateTime = 0f
    private val from = Vec3()
    private var time = 0f
    /** How long the holding hand has been open or unseen (it lets go only after a moment: a blurred swing is no drop). */
    private var openFor = 0f

    /** Where the blade starts (the guard) and its tip, now. */
    fun base(out: Vec3 = Vec3()) = out.set(pos).also { add(it, y, GUARD) }
    fun tip(out: Vec3 = Vec3()) = out.set(pos).also { add(it, y, TIP) }

    /** Puts it on its stand at [at] (the middle of its grip floats there). */
    fun setStand(at: Vec3) { stand.set(at); toStand() }

    private fun toStand() {
        state = State.RESTING; heldBy = -1; stateTime = 0f
        pos.set(stand); x.set(Vec3(1f, 0f, 0f)); y.set(Vec3(0f, 1f, 0f)); z.set(Vec3(0f, 0f, 1f))
        vel.set(Vec3()); spin.set(Vec3())
    }

    /** How near [p] is to the grip (metres): where a hand takes it. */
    fun gripDistance(p: Vec3): Float = segmentDistance(p, pos + y * GRIP_LOW, pos + y * GRIP_HIGH)

    /** How near [p] is to the blade. */
    fun bladeDistance(p: Vec3): Float = segmentDistance(p, base(), tip())

    /** Back on its stand now, whatever it was doing. */
    fun release() = toStand()

    /** Taken in hand [side] (0 left, 1 right). */
    fun take(side: Int) { state = State.HELD; heldBy = side; stateTime = 0f; openFor = 0f }

    /**
     * Held this frame: the grip at [grip], the blade along [blade] (unit), its edge toward [edge]. [holding] = the
     * hand is still closed on it; an open hand lets go after [LET_GO_S], leaving it with the hand's [handVel].
     */
    fun held(grip: Vec3, blade: Vec3, edge: Vec3, holding: Boolean, handVel: Vec3, dt: Float) {
        if (state != State.HELD) return
        openFor = if (holding) 0f else openFor + dt
        if (openFor >= LET_GO_S) { drop(handVel); return }
        pos.set(grip)
        y.set(blade.normalized())
        val e = edge - y * edge.dot(y)
        z.set(if (e.length() < 1e-4f) anyPerpendicular(y) else e.normalized())
        x.set(y.cross(z))
    }

    /** The hand that had it is gone from view for a while: it falls where it is. */
    fun lost(handVel: Vec3, dt: Float) {
        if (state != State.HELD) return
        openFor += dt
        if (openFor >= LOST_S) drop(handVel)
    }

    private fun drop(v: Vec3) {
        state = State.DROPPED; heldBy = -1; stateTime = 0f
        vel.set(v)
        // A thrown sword turns end over end a little.
        spin.set(x * (v.length() * 2.5f))
    }

    /** Moves it on: falling and resting on the floor, then back to its stand. */
    fun step(dt: Float) {
        time += dt; stateTime += dt
        when (state) {
            State.RESTING -> {
                // Floating on its stand, bobbing gently.
                pos.set(stand); pos.y += sin(time * 1.6f) * 0.008f
            }
            State.HELD -> {}
            State.DROPPED -> {
                vel.y -= GRAVITY * dt
                pos.x += vel.x * dt; pos.y += vel.y * dt; pos.z += vel.z * dt
                turn(spin, dt)
                // On the floor: it lies flat on its side, still.
                val low = minOf(tip().y, pos.y + y.y * POMMEL)
                if (low <= floorY + 0.01f) {
                    pos.y += floorY + 0.01f - low
                    vel.x *= 0.6f; vel.z *= 0.6f; vel.y = 0f
                    spin.x *= 0.5f; spin.y *= 0.5f; spin.z *= 0.5f
                    val flat = Vec3(y.x, 0f, y.z)
                    if (flat.length() > 1e-3f) {
                        y.set(y.lerp(flat.normalized(), 0.25f).normalized())
                        z.set(Vec3(0f, 1f, 0f).let { it - y * it.dot(y) }.normalized())
                        x.set(y.cross(z))
                    }
                }
                if (stateTime > RETURN_S || pos.y < floorY - 1f) { state = State.RETURNING; stateTime = 0f; from.set(pos) }
            }
            State.RETURNING -> {
                val k = (stateTime / RETURN_TRIP_S).coerceIn(0f, 1f)
                val e = k * k * (3f - 2f * k)
                pos.set(from.lerp(stand, e))
                y.set(y.lerp(Vec3(0f, 1f, 0f), e).normalized())
                z.set(Vec3(0f, 0f, 1f).let { it - y * it.dot(y) }.normalized())
                x.set(y.cross(z))
                if (k >= 1f) toStand()
            }
        }
    }

    /** Turns the axes by [w] (radians a second) for [dt]. */
    private fun turn(w: Vec3, dt: Float) {
        val a = w.length() * dt
        if (a < 1e-6f) return
        val k = w * (1f / w.length())
        for (v in arrayOf(x, y, z)) v.set(rotate(v, k, a))
        // Keep them square.
        y.set(y.normalized()); z.set((z - y * z.dot(y)).normalized()); x.set(y.cross(z))
    }

    companion object {
        /** Along the blade from the middle of the grip (metres): pommel, grip ends, guard, tip. */
        const val POMMEL = -0.075f
        const val GRIP_LOW = -0.06f
        const val GRIP_HIGH = 0.095f
        const val GUARD = 0.11f
        const val TIP = 0.92f
        /** An open hand lets go after this long; an unseen one after [LOST_S]. */
        const val LET_GO_S = 0.25f
        const val LOST_S = 0.6f
        /** Lying on the floor this long, it goes back to its stand, taking [RETURN_TRIP_S]. */
        const val RETURN_S = 3f
        const val RETURN_TRIP_S = 0.7f
        const val GRAVITY = 9.8f

        fun segmentDistance(p: Vec3, a: Vec3, b: Vec3): Float {
            val ab = b - a
            val t = ((p - a).dot(ab) / ab.dot(ab).coerceAtLeast(1e-9f)).coerceIn(0f, 1f)
            return (p - (a + ab * t)).length()
        }

        /** The nearest distance between segments [a0]–[a1] and [b0]–[b1], and where along [a0]–[a1] (0..1) it is. */
        fun closest(a0: Vec3, a1: Vec3, b0: Vec3, b1: Vec3): Pair<Float, Float> {
            var best = Float.MAX_VALUE; var at = 0f
            for (i in 0..16) {
                val d = segmentDistance(a0.lerp(a1, i / 16f), b0, b1)
                if (d < best) { best = d; at = i / 16f }
            }
            return best to at
        }

        /** The nearest distance between segments [a0]–[a1] and [b0]–[b1] (sampled finely: short and simple). */
        fun segmentsDistance(a0: Vec3, a1: Vec3, b0: Vec3, b1: Vec3): Float {
            var best = Float.MAX_VALUE
            for (i in 0..16) {
                val p = a0.lerp(a1, i / 16f)
                best = minOf(best, segmentDistance(p, b0, b1))
            }
            return best
        }

        private fun add(v: Vec3, d: Vec3, s: Float) { v.x += d.x * s; v.y += d.y * s; v.z += d.z * s }

        private fun anyPerpendicular(v: Vec3): Vec3 =
            (if (kotlin.math.abs(v.y) < 0.9f) Vec3(0f, 1f, 0f) else Vec3(1f, 0f, 0f)).let { it - v * it.dot(v) }.normalized()

        /** [v] turned by [angle] about unit axis [k] (Rodrigues). */
        fun rotate(v: Vec3, k: Vec3, angle: Float): Vec3 {
            val c = cos(angle); val s = sin(angle)
            return v * c + k.cross(v) * s + k * (k.dot(v) * (1f - c))
        }

    }
}
