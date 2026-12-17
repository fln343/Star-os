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
 * taken in the hand ([hold]) and the robot dragged and thrown. A blade can cut it apart ([sever]): a joint splits in
 * two (a new point for the piece that comes off), the piece flies free; without an arm it keeps standing, without its
 * head, a leg or its waist it drops for good (until [stand] makes it whole). Pure maths (tested without a headset).
 * Metres, y up.
 */
class Ragdoll(val floorY: Float) {
    /** Where the points are (the first [count]; the body's own 16 first, split joints after), and a step ago. */
    val pos = Array(MAX_POINTS) { Vec3() }
    private val prev = Array(MAX_POINTS) { Vec3() }
    var count = COUNT
        private set
    /** Each point's size (a split joint takes its joint's). */
    val radius = FloatArray(MAX_POINTS).also { RADIUS.copyInto(it) }
    /** Which piece each point is in: 0 the robot, others cut off. */
    val piece = IntArray(MAX_POINTS)
    private var pieces = 1
    /** The bones now (pairs of points; a cut joint's bone moves to the new point), their lengths, and cut ones. */
    val sticks = STICKS.copyOf()
    private val cut = BooleanArray(STICKS.size / 2)
    /** Where each body point stands in the standing pose this step (the springs pull toward it). */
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

    /** Its head has been cut off. */
    var headOff = false
        private set
    /** Cut through so it cannot stand (head, a leg or the waist): it lies until made whole again. */
    var downForGood = false
        private set
    /** Anything cut off at all, and how long since the last cut (seconds). */
    var cutAny = false
        private set
    var sinceCut = 0f
        private set
    /** Joints split so far, each as (the body's point, the new point of the piece that came off). */
    val splits = ArrayList<Pair<Int, Int>>()
    /** The waist has been cut (the chest and the hips come apart). */
    var waistCut = false
        private set

    /** Places it standing at [at] facing [yaw], still and whole. */
    fun stand(at: Vec3, yaw: Float) {
        STICKS.copyInto(sticks); cut.fill(false); RADIUS.copyInto(radius); piece.fill(0); pieces = 1; count = COUNT
        headOff = false; downForGood = false; cutAny = false; sinceCut = 0f; waistCut = false; splits.clear()
        base.set(at); base.y = floorY; facing = yaw
        poseTargets(1f)
        for (i in 0 until COUNT) { pos[i].set(target[i]); prev[i].set(target[i]) }
        state = State.STANDING; strength = 1f; stateTime = 0f; heldPoint = -1
    }

    /**
     * A hit at point [i] by something moving at [velocity] (m/s). Returns how hard it was (the speed). A hard hit
     * knocks it out ([knock] false: it only reels, however hard: a blade's blows, so it stays up to be cut).
     */
    fun hit(i: Int, velocity: Vec3, knock: Boolean = true): Float {
        val speed = velocity.length()
        if (speed < MIN_HIT) return 0f
        // The blow moves the point it lands on, and its neighbours a little less.
        push(i, velocity, HIT_SHARE)
        for (s in sticks.indices step 2) {
            if (cut[s / 2]) continue
            val a = sticks[s]; val b = sticks[s + 1]
            if (a == i) push(b, velocity, HIT_SHARE * 0.5f) else if (b == i) push(a, velocity, HIT_SHARE * 0.5f)
        }
        // A blow to a piece that is off already only moves it.
        if (piece[i] != 0) return speed
        if (knock && (speed >= KNOCKOUT || state == State.OUT)) knockOut()
        else { strength = minOf(strength, REEL); if (state == State.RISING) knockOut() }
        return speed
    }

    private fun push(i: Int, v: Vec3, share: Float) {
        // Verlet: the speed is the step from the last position, so the blow moves the last position back.
        prev[i].x -= v.x * share * DT; prev[i].y -= v.y * share * DT; prev[i].z -= v.z * share * DT
    }

    private fun knockOut() { state = State.OUT; stateTime = 0f; strength = 0f }

    /** A blade through its neck: the head comes off and flies with [velocity]; the body drops. */
    fun cutHead(velocity: Vec3) { sever(HEAD_BONE, 0f, velocity) }

    /**
     * A blade through bone [bone] (an index into [CUTTABLE]) at [along] (0 at its body end .. 1 at its far end),
     * moving at [velocity]. The bone comes apart at its nearer joint: the piece beyond flies off with the blade's
     * push. Returns the body's point where it was cut (for the blood), or −1 if that is off already.
     */
    fun sever(bone: Int, along: Float, velocity: Vec3): Int {
        val a = CUTTABLE[bone * 2]; val b = CUTTABLE[bone * 2 + 1]
        val at: Int
        when {
            a == NECK && b == HEAD -> {
                if (headOff) return -1
                headOff = true; downForGood = true
                cutBetween(setOf(HEAD), setOf(NECK, CHEST))
                newPiece(listOf(HEAD))
                at = NECK
            }
            a == CHEST && b == PELVIS -> {
                if (waistCut) return -1
                waistCut = true; downForGood = true
                // Every bone (and brace) between the chest and the hips comes apart.
                cutBetween(setOf(CHEST, NECK, HEAD, L_SHOULDER, R_SHOULDER), setOf(PELVIS, L_HIP, R_HIP))
                newPiece(listOf(PELVIS, L_HIP, R_HIP, L_KNEE, R_KNEE, L_FOOT, R_FOOT).filter { piece[it] == 0 })
                at = CHEST
            }
            else -> {
                // The nearer joint of the bone (a hand or a foot is never split off its own bone: its joint above is).
                val joint = if (along < 0.5f || b == L_HAND || b == R_HAND || b == L_FOOT || b == R_FOOT) a else b
                at = splitJoint(joint) ?: return -1
                when (joint) {
                    L_HIP, R_HIP, L_KNEE, R_KNEE -> downForGood = true
                }
            }
        }
        cutAny = true; sinceCut = 0f
        // The blade's push on what came off.
        for (i in 0 until count) if (piece[i] != 0 && piece[i] == pieces - 1) push(i, velocity, 0.45f)
        if (downForGood) knockOut() else { strength = minOf(strength, REEL) }
        return at
    }

    /** Cuts every bone between the points of [a] and of [b]. */
    private fun cutBetween(a: Set<Int>, b: Set<Int>) {
        for (s in sticks.indices step 2) {
            val x = sticks[s]; val y = sticks[s + 1]
            if ((x in a && y in b) || (y in a && x in b)) cut[s / 2] = true
        }
    }

    /**
     * Splits joint [j]: a new point at the same place takes the bones toward the limb's far end, and with them the
     * points beyond become a piece of their own. Returns [j], or null when there is no room or it is split already.
     */
    private fun splitJoint(j: Int): Int? {
        if (count >= MAX_POINTS || splits.any { it.first == j }) return null
        val beyond = BEYOND[j] ?: return null
        if (beyond.all { piece[it] != 0 }) return null
        val n = count++
        pos[n].set(pos[j]); prev[n].set(prev[j]); radius[n] = radius[j] * 0.9f
        val next = beyond.first()
        for (s in sticks.indices step 2) {
            if (cut[s / 2]) continue
            if (sticks[s] == j && sticks[s + 1] == next) sticks[s] = n
            else if (sticks[s + 1] == j && sticks[s] == next) sticks[s + 1] = n
            // Braces from the body to the far points are cut.
            else if ((sticks[s] in beyond && sticks[s + 1] !in beyond && sticks[s + 1] != j) ||
                (sticks[s + 1] in beyond && sticks[s] !in beyond && sticks[s] != j)) cut[s / 2] = true
        }
        newPiece(listOf(n) + beyond.filter { piece[it] == 0 })
        splits.add(j to n)
        return j
    }

    private fun newPiece(points: List<Int>) {
        val id = pieces++
        for (p in points) piece[p] = id
    }

    /** Takes point [i] in a hand at [at] (it goes limp and follows the hand). */
    fun hold(i: Int, at: Vec3) {
        if (heldPoint != i && piece[i] == 0) knockOut()
        heldPoint = i; heldAt.set(at)
    }

    /** Lets go of what the hand holds; it keeps the hand's last speed (a throw). */
    fun release() { heldPoint = -1 }

    val held get() = heldPoint >= 0

    /** The nearest point to [p] within [reach] metres (its body's size counted), or −1. */
    fun nearest(p: Vec3, reach: Float): Int {
        var best = -1; var bestD = Float.MAX_VALUE
        for (i in 0 until count) {
            val d = (pos[i] - p).length() - radius[i]
            if (d < reach && d < bestD) { best = i; bestD = d }
        }
        return best
    }

    /** Whether bone [s] (an index into [sticks] / 2) still holds. */
    fun boneHolds(s: Int) = !cut[s]

    /** One fixed step forward ([DT]); call it as often as time passes. */
    fun step() {
        time += DT; stateTime += DT
        if (cutAny) sinceCut += DT
        when (state) {
            State.STANDING -> strength += (1f - strength) * (1f - exp(-DT / RECOVER_S))
            State.OUT -> if (!downForGood && !held && stateTime > OUT_S && settled()) {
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
        for (i in 0 until count) {
            val p = pos[i]; val q = prev[i]
            val vx = (p.x - q.x) * DAMP; val vy = (p.y - q.y) * DAMP; val vz = (p.z - q.z) * DAMP
            q.set(p)
            p.x += vx; p.y += vy - GRAVITY * DT * DT; p.z += vz
        }
        // Standing (or getting up): springs toward the stance, for what is still the robot.
        val k = when (state) {
            State.STANDING -> strength * STANCE
            State.RISING -> STANCE * (0.4f + 0.6f * rise)
            State.OUT -> 0f
        }
        if (k > 0f) for (i in 0 until COUNT) {
            if (piece[i] != 0) continue
            val p = pos[i]; val t = target[i]
            p.x += (t.x - p.x) * k; p.y += (t.y - p.y) * k; p.z += (t.z - p.z) * k
        }
        if (heldPoint >= 0) pos[heldPoint].set(heldAt)
        // Lengths, a few rounds; the floor; and limits so no limb folds through the body.
        repeat(ITERATIONS) {
            for (s in sticks.indices step 2) if (!cut[s / 2]) keep(sticks[s], sticks[s + 1], REST_LEN[s / 2], REST_LEN[s / 2])
            for (s in APART_MIN.indices) {
                val a = APART[s * 2]; val b = APART[s * 2 + 1]
                if (piece[a] != piece[b]) continue
                keepApart(a, b, APART_MIN[s])
            }
            for (i in 0 until count) {
                val p = pos[i]
                val low = floorY + radius[i]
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

    /** Seconds since the head came off (0 while it is on). */
    val headOffFor get() = if (headOff) sinceCut else 0f

    companion object {
        const val COUNT = 16
        /** Room for the joints a sword splits. */
        const val MAX_POINTS = 26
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

        /**
         * The bones a blade can cut, as (body end, far end): the neck, each upper arm and forearm, each thigh and
         * shin, and the waist.
         */
        val CUTTABLE = intArrayOf(
            NECK, HEAD,
            L_SHOULDER, L_ELBOW, L_ELBOW, L_HAND, R_SHOULDER, R_ELBOW, R_ELBOW, R_HAND,
            L_HIP, L_KNEE, L_KNEE, L_FOOT, R_HIP, R_KNEE, R_KNEE, R_FOOT,
            CHEST, PELVIS,
        )
        const val HEAD_BONE = 0
        /** How thick each cuttable bone is (what a blade must pass through). */
        val CUT_RADIUS = floatArrayOf(0.06f, 0.05f, 0.045f, 0.05f, 0.045f, 0.065f, 0.055f, 0.065f, 0.055f, 0.1f)
        /** For a joint a blade splits, the points that come off with it (the first is the bone's far end). */
        private val BEYOND: Map<Int, List<Int>> = mapOf(
            L_SHOULDER to listOf(L_ELBOW, L_HAND), L_ELBOW to listOf(L_HAND),
            R_SHOULDER to listOf(R_ELBOW, R_HAND), R_ELBOW to listOf(R_HAND),
            L_HIP to listOf(L_KNEE, L_FOOT), L_KNEE to listOf(L_FOOT),
            R_HIP to listOf(R_KNEE, R_FOOT), R_KNEE to listOf(R_FOOT),
        )
    }
}
