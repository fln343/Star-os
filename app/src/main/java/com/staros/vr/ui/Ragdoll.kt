package com.staros.vr.ui

import com.staros.vr.vr.Vec3
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The practice robot's body: 16 points joined by fixed lengths (a ragdoll, moved by Verlet steps), held up in a
 * boxer's stance by springs toward its standing pose while it is "awake". A hit wobbles it; a hard one knocks it out:
 * the springs let go, it falls and lies on the floor, and after a moment it gets back up where it lies. A point can be
 * taken in the hand ([hold]) and the robot dragged and thrown. Pure maths (tested without a headset). Metres, y up.
 */
class Ragdoll(val floorY: Float) {
    /** Where the points are, and where they were a step ago (their speed). */
    val pos = Array(COUNT) { Vec3() }
    private val prev = Array(COUNT) { Vec3() }
    /** Where each point stands in the standing pose this step (the springs pull toward it). */
    private val target = Array(COUNT) { Vec3() }
    /** Where each point was when it started to get up (the rise blends from there to standing). */
    private val lying = Array(COUNT) { Vec3() }

    enum class State { STANDING, OUT, RISING }
    var state = State.STANDING
        private set
    /** 0 limp .. 1 holding its stance. */
    var strength = 1f
        private set
    private var stateTime = 0f
    private var time = 0f

    /** The spot it stands on and which way it faces (radians about y; 0 faces −z). */
    val base = Vec3()
    var facing = 0f
    /** Where it looks (the person's head): its head and guard turn a little toward it. */
    val lookAt = Vec3()

    /** A point held in a hand: its index (−1 none) and where the hand has it. */
    private var heldPoint = -1
    private val heldAt = Vec3()

    /** Bones cut through (a sword): they hold nothing any more. */
    private val cut = BooleanArray(STICKS.size / 2)
    /** Its head has been cut off: it falls and never gets up (until it is stood up whole again). */
    var headOff = false
        private set
    /** How long ago the head came off (seconds). */
    var headOffFor = 0f
        private set

    /** Places it standing at [at] facing [yaw], still and whole. */
    fun stand(at: Vec3, yaw: Float) {
        cut.fill(false); headOff = false; headOffFor = 0f
        base.set(at); base.y = floorY; facing = yaw
        poseTargets(1f)
        for (i in 0 until COUNT) { pos[i].set(target[i]); prev[i].set(target[i]) }
        state = State.STANDING; strength = 1f; stateTime = 0f; heldPoint = -1
    }

    /**
     * A hit at point [i] by something moving at [velocity] (m/s). Returns how hard it was (the speed). A hard hit
     * knocks it out; a lighter one makes it reel.
     */
    fun hit(i: Int, velocity: Vec3): Float {
        val speed = velocity.length()
        if (speed < MIN_HIT) return 0f
        // The blow moves the point it lands on, and its neighbours a little less.
        push(i, velocity, HIT_SHARE)
        for (s in STICKS.indices step 2) {
            val a = STICKS[s]; val b = STICKS[s + 1]
            if (a == i) push(b, velocity, HIT_SHARE * 0.5f) else if (b == i) push(a, velocity, HIT_SHARE * 0.5f)
        }
        if (speed >= KNOCKOUT || state == State.OUT) knockOut()
        else { strength = minOf(strength, REEL); if (state == State.RISING) knockOut() }
        return speed
    }

    private fun push(i: Int, v: Vec3, share: Float) {
        // Verlet: the speed is the step from the last position, so the blow moves the last position back.
        prev[i].x -= v.x * share * DT; prev[i].y -= v.y * share * DT; prev[i].z -= v.z * share * DT
    }

    private fun knockOut() { state = State.OUT; stateTime = 0f; strength = 0f }

    /** A blade through its neck: the head comes off and flies with [velocity]; the body drops. */
    fun cutHead(velocity: Vec3) {
        if (headOff) return
        headOff = true; headOffFor = 0f
        for (s in STICKS.indices step 2) if (STICKS[s] == HEAD || STICKS[s + 1] == HEAD) cut[s / 2] = true
        if (heldPoint == HEAD) heldPoint = -1
        push(HEAD, velocity, 0.5f)
        knockOut()
    }

    /** Takes point [i] in a hand at [at] (it goes limp and follows the hand). */
    fun hold(i: Int, at: Vec3) {
        if (heldPoint != i) knockOut()
        heldPoint = i; heldAt.set(at)
    }

    /** Lets go of what the hand holds; it keeps the hand's last speed (a throw). */
    fun release() { heldPoint = -1 }

    val held get() = heldPoint >= 0

    /** The nearest point to [p] within [reach] metres (its body's size counted), or −1. */
    fun nearest(p: Vec3, reach: Float): Int {
        var best = -1; var bestD = Float.MAX_VALUE
        for (i in 0 until COUNT) {
            val d = (pos[i] - p).length() - RADIUS[i]
            if (d < reach && d < bestD) { best = i; bestD = d }
        }
        return best
    }

    /** One fixed step forward ([DT]); call it as often as time passes. */
    fun step() {
        time += DT; stateTime += DT
        if (headOff) headOffFor += DT
        when (state) {
            State.STANDING -> strength += (1f - strength) * (1f - exp(-DT / RECOVER_S))
            State.OUT -> if (!headOff && !held && stateTime > OUT_S && settled()) {
                state = State.RISING; stateTime = 0f
                for (i in 0 until COUNT) lying[i].set(pos[i])
                // It gets up where it lies, facing the way its chest points.
                base.x = pos[PELVIS].x; base.z = pos[PELVIS].z
            }
            State.RISING -> {
                if (stateTime >= RISE_S) { state = State.STANDING; strength = 1f }
            }
        }
        val rise = if (state == State.RISING) smooth(stateTime / RISE_S) else 1f
        poseTargets(rise)
        // Move: momentum and gravity, a little air drag.
        for (i in 0 until COUNT) {
            val p = pos[i]; val q = prev[i]
            val vx = (p.x - q.x) * DAMP; val vy = (p.y - q.y) * DAMP; val vz = (p.z - q.z) * DAMP
            q.set(p)
            p.x += vx; p.y += vy - GRAVITY * DT * DT; p.z += vz
        }
        // Standing (or getting up): springs toward the stance.
        val k = when (state) {
            State.STANDING -> strength * STANCE
            State.RISING -> STANCE * (0.4f + 0.6f * rise)
            State.OUT -> 0f
        }
        if (k > 0f) for (i in 0 until COUNT) {
            val p = pos[i]; val t = target[i]
            p.x += (t.x - p.x) * k; p.y += (t.y - p.y) * k; p.z += (t.z - p.z) * k
        }
        if (heldPoint >= 0) pos[heldPoint].set(heldAt)
        // Lengths, a few rounds; the floor; and limits so no limb folds through the body.
        repeat(ITERATIONS) {
            for (s in STICKS.indices step 2) if (!cut[s / 2]) keep(STICKS[s], STICKS[s + 1], REST_LEN[s / 2], REST_LEN[s / 2])
            for (s in APART_MIN.indices) {
                val a = APART[s * 2]; val b = APART[s * 2 + 1]
                if (headOff && (a == HEAD || b == HEAD)) continue
                keepApart(a, b, APART_MIN[s])
            }
            for (i in 0 until COUNT) {
                val p = pos[i]
                val low = floorY + RADIUS[i]
                if (p.y < low) {
                    p.y = low
                    // Friction on the floor.
                    val q = prev[i]
                    q.x += (p.x - q.x) * FLOOR_GRIP; q.z += (p.z - q.z) * FLOOR_GRIP
                }
            }
            if (heldPoint >= 0) pos[heldPoint].set(heldAt)
        }
    }

    /** Lying still enough to get up. */
    private fun settled(): Boolean {
        var e = 0f
        for (i in 0 until COUNT) e += (pos[i] - prev[i]).length()
        return e / COUNT < SETTLED_STEP
    }

    private fun keep(a: Int, b: Int, min: Float, max: Float) {
        val pa = pos[a]; val pb = pos[b]
        val dx = pb.x - pa.x; val dy = pb.y - pa.y; val dz = pb.z - pa.z
        val d = sqrt(dx * dx + dy * dy + dz * dz)
        if (d < 1e-6f) return
        val want = d.coerceIn(min, max)
        if (want == d) return
        val wa = if (a == heldPoint) 0f else if (b == heldPoint) 1f else 0.5f
        val wb = 1f - wa
        val f = (d - want) / d
        pa.x += dx * f * wa; pa.y += dy * f * wa; pa.z += dz * f * wa
        pb.x -= dx * f * wb; pb.y -= dy * f * wb; pb.z -= dz * f * wb
    }

    private fun keepApart(a: Int, b: Int, min: Float) {
        val pa = pos[a]; val pb = pos[b]
        val dx = pb.x - pa.x; val dy = pb.y - pa.y; val dz = pb.z - pa.z
        val d = sqrt(dx * dx + dy * dy + dz * dz)
        if (d >= min || d < 1e-6f) return
        val f = (d - min) / d * 0.5f
        pa.x += dx * f; pa.y += dy * f; pa.z += dz * f
        pb.x -= dx * f; pb.y -= dy * f; pb.z -= dz * f
    }

    /** The standing pose at the base, facing its way, breathing, guard up, head toward [lookAt]; blended from lying by [rise]. */
    private fun poseTargets(rise: Float) {
        val c = cos(facing); val s = sin(facing)
        val breathe = sin(time * 2.1f) * 0.006f
        val sway = sin(time * 1.3f) * 0.012f
        for (i in 0 until COUNT) {
            val lx = REST[i * 3] + sway * (REST[i * 3 + 1] / 1.5f)
            val ly = REST[i * 3 + 1] + if (i <= CHEST || i == L_SHOULDER || i == R_SHOULDER) breathe else 0f
            val lz = REST[i * 3 + 2]
            // Facing: its −z turned by the yaw (yaw grows to the left, as for windows).
            val wx = base.x + lx * c + lz * s
            val wz = base.z - lx * s + lz * c
            val t = target[i]
            t.x = wx; t.y = floorY + ly; t.z = wz
            if (rise < 1f) {
                val l = lying[i]
                t.x = l.x + (t.x - l.x) * rise; t.y = l.y + (t.y - l.y) * rise; t.z = l.z + (t.z - l.z) * rise
            }
        }
    }

    private fun smooth(x: Float): Float { val t = x.coerceIn(0f, 1f); return t * t * (3f - 2f * t) }

    /** How high its head is above the floor (it is down when this is small). */
    fun headHeight() = pos[HEAD].y - floorY

    companion object {
        const val COUNT = 16
        const val HEAD = 0; const val NECK = 1; const val CHEST = 2; const val PELVIS = 3
        const val L_SHOULDER = 4; const val L_ELBOW = 5; const val L_HAND = 6
        const val R_SHOULDER = 7; const val R_ELBOW = 8; const val R_HAND = 9
        const val L_HIP = 10; const val L_KNEE = 11; const val L_FOOT = 12
        const val R_HIP = 13; const val R_KNEE = 14; const val R_FOOT = 15

        /** One physics step (seconds). */
        const val DT = 1f / 90f
        const val GRAVITY = 9.8f
        private const val DAMP = 0.995f
        private const val ITERATIONS = 6
        private const val FLOOR_GRIP = 0.35f
        /** How strongly the stance holds per step while awake (0..1). */
        private const val STANCE = 0.12f
        /** A hit slower than this (m/s) does nothing; this fast or faster knocks it out. */
        const val MIN_HIT = 0.5f
        const val KNOCKOUT = 1.7f
        /** A lighter hit leaves it this strong for a moment, reeling. */
        private const val REEL = 0.25f
        private const val RECOVER_S = 0.45f
        /** Share of the hand's speed a hit gives the point it lands on. */
        private const val HIT_SHARE = 1.1f
        /** Down at least this long, and still, before it gets up; getting up takes [RISE_S]. */
        const val OUT_S = 2.2f
        const val RISE_S = 1.4f
        private const val SETTLED_STEP = 0.0012f

        /**
         * The standing pose, in its own space (x right, y up from the floor, z toward whoever it faces is −z: it
         * faces −z), 1.55 m tall, guard up like a boxer.
         */
        val REST = floatArrayOf(
            0f, 1.43f, 0f,          // head
            0f, 1.30f, 0f,          // neck
            0f, 1.12f, 0f,          // chest
            0f, 0.86f, 0f,          // pelvis
            -0.19f, 1.27f, 0f,      // left shoulder
            -0.24f, 1.02f, -0.12f,  // left elbow
            -0.12f, 1.24f, -0.24f,  // left hand (guard)
            0.19f, 1.27f, 0f,       // right shoulder
            0.24f, 1.02f, -0.12f,   // right elbow
            0.12f, 1.22f, -0.22f,   // right hand
            -0.10f, 0.82f, 0f,      // left hip
            -0.12f, 0.45f, -0.03f,  // left knee
            -0.13f, 0.06f, 0f,      // left foot
            0.10f, 0.82f, 0f,       // right hip
            0.12f, 0.45f, 0.03f,    // right knee
            0.13f, 0.06f, 0.04f,    // right foot
        )
        /** Each point's body around it (metres): what a hand hits and what rests on the floor. */
        val RADIUS = floatArrayOf(0.11f, 0.06f, 0.15f, 0.13f, 0.07f, 0.055f, 0.06f, 0.07f, 0.055f, 0.06f,
            0.075f, 0.065f, 0.06f, 0.075f, 0.065f, 0.06f)
        /** Bones (pairs of points kept at their standing length) and braces that keep the trunk's shape. */
        val STICKS = intArrayOf(
            HEAD, NECK, NECK, CHEST, CHEST, PELVIS,
            NECK, L_SHOULDER, NECK, R_SHOULDER, L_SHOULDER, R_SHOULDER,
            L_SHOULDER, L_ELBOW, L_ELBOW, L_HAND, R_SHOULDER, R_ELBOW, R_ELBOW, R_HAND,
            PELVIS, L_HIP, PELVIS, R_HIP, L_HIP, R_HIP,
            L_HIP, L_KNEE, L_KNEE, L_FOOT, R_HIP, R_KNEE, R_KNEE, R_FOOT,
            // Braces: the chest box and the head held on.
            L_SHOULDER, CHEST, R_SHOULDER, CHEST, L_HIP, CHEST, R_HIP, CHEST, L_SHOULDER, PELVIS, R_SHOULDER, PELVIS,
            HEAD, CHEST, L_SHOULDER, L_HIP, R_SHOULDER, R_HIP,
        )
        val REST_LEN = FloatArray(STICKS.size / 2) { s ->
            val a = STICKS[s * 2]; val b = STICKS[s * 2 + 1]
            val dx = REST[a * 3] - REST[b * 3]; val dy = REST[a * 3 + 1] - REST[b * 3 + 1]; val dz = REST[a * 3 + 2] - REST[b * 3 + 2]
            sqrt(dx * dx + dy * dy + dz * dz)
        }
        /** Points that may come no nearer than [APART_MIN] (no knee folding back into the hip, no hand through the chest). */
        private val APART = intArrayOf(
            L_HIP, L_FOOT, R_HIP, R_FOOT, L_SHOULDER, L_HAND, R_SHOULDER, R_HAND,
            L_HAND, CHEST, R_HAND, CHEST, HEAD, PELVIS, L_KNEE, R_KNEE, L_FOOT, R_FOOT,
        )
        private val APART_MIN = floatArrayOf(0.42f, 0.42f, 0.16f, 0.16f, 0.17f, 0.17f, 0.45f, 0.12f, 0.12f)
    }
}
