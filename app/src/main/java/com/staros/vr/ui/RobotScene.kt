package com.staros.vr.ui

import android.opengl.GLES30
import com.staros.vr.gl.Mesh
import com.staros.vr.gl.Program
import com.staros.vr.gl.ShaderLib
import com.staros.vr.input.HandMath
import com.staros.vr.input.HandPose
import com.staros.vr.input.Pointer
import com.staros.vr.vr.Mat4
import com.staros.vr.vr.SceneLayer
import com.staros.vr.vr.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The practice robot in the first-run place: white and grey with a glowing visor, standing guard in front of you.
 * Hit it with your hands and it reels or falls (a [Ragdoll]); it gets back up. Pinch it or close your hand on it to
 * grab it, drag it about and throw it. Beside it a [Sword] floats on its stand: close your hand on the grip and swing;
 * the blade knocks it about, and through its neck it takes the head off (the body drops, the head rolls, and a
 * moment later a whole robot stands there again). With [blood] on, hard hits and cuts spray blood that splashes and
 * stays on the floor a while. Our own shapes and colours, drawn with the chess set's lit material. GL thread.
 */
class RobotScene(
    private val lib: () -> ShaderLib,
    floorY: Float,
    /** A hit landed (its speed, m/s; [cut]: the head came off), for the sound. */
    private val onHit: (speed: Float, cut: Boolean) -> Unit,
) : SceneLayer {
    val body = Ragdoll(floorY)
    val sword = Sword(floorY)
    /** Where it was first stood (a new one stands there after its head came off). */
    private val spawnAt = Vec3()
    private var spawnYaw = 0f
    // The head once off: its own axes (it tumbles as it flies and rolls), and how fast it turns.
    private val headX = Vec3(); private val headY = Vec3(); private val headZ = Vec3()
    private val headSpin = Vec3()
    // The blade a frame ago (for a fast swing between pictures), and its speed.
    private val lastBase = Vec3(); private val lastTip = Vec3(); private var bladeSeen = false
    private val tipVel = Vec3()
    private val partHitS = FloatArray(Ragdoll.MAX_POINTS) { -9f }
    /** How bloody the blade is (0 clean .. 1): cuts and blows wet it; it slowly dries off. */
    private var bladeBlood = 0f
    @Volatile var blood = true
    @Volatile var visible = true

    private var prog: Program? = null
    private var sphere: Mesh? = null
    private var tube: Mesh? = null
    private var box: Mesh? = null
    /** A small, plain ball for blood (many are drawn). */
    private var blob: Mesh? = null
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)
    private var accum = 0f
    private val rnd = Random(11)

    // Hands: where each was a frame ago, its smoothed speed, when it last landed a hit, and what it holds.
    private class HandState {
        val last = Vec3(); var seen = false
        val vel = Vec3()
        var lastHitS = -9f
        var holding = -1
        var wasPressed = false
    }
    private val hands = arrayOf(HandState(), HandState())
    private var time = 0f

    private class Drop(val pos: Vec3, val vel: Vec3, val size: Float)
    /**
     * Blood on the floor: a splat stretched [stretch] times along [angle] (the way the drop was going), growing by
     * [grow] m/s up to [most] (a pool), darkening as it dries.
     */
    private class Stain(val pos: Vec3, var radius: Float, val grow: Float, val most: Float, var age: Float, val angle: Float, val stretch: Float)
    private val drops = ArrayList<Drop>()
    /** Blood from a cut: at [point], away from [from] (−1: any way up), for [left] more seconds. */
    private class Fountain(val point: Int, val from: Int, var left: Float) { var pooled = false }
    /** A cut that has stopped spurting goes on dripping a while: point [point], for [left] more seconds. */
    private class Dripper(val point: Int, var left: Float)
    private val drippers = ArrayList<Dripper>()
    private val fountains = ArrayList<Fountain>()
    /** A blood mark on a part, its direction from the part's middle in the trunk's axes. */
    private class Wound(val part: Int, val dir: Vec3, val size: Float, var drip: Float)
    private val wounds = ArrayList<Wound>()
    private val stains = ArrayList<Stain>()
    private var poolDone = false

    /** Stands it at [at] (on the floor) facing [yaw] (as a window's yaw: it faces you when you look that way). */
    fun place(at: Vec3, yaw: Float) {
        spawnAt.set(at); spawnYaw = yaw
        body.stand(at, yaw + PI.toFloat())
    }

    /** The sword's stand: the middle of its grip floats at [at]. */
    fun placeSword(at: Vec3) = sword.setStand(at)

    /**
     * Stands it near you ([head], your eyes): the robot at [robotYaw], the sword on its stand at [swordYaw] (yaws as
     * for windows, growing to the left), in reach when you cannot walk ([six] false), a step away when you can.
     */
    fun placeNear(head: Vec3, six: Boolean, robotYaw: Float, swordYaw: Float) {
        val d = if (six) ROBOT_STEP_M else ROBOT_REACH_M
        place(Vec3(head.x - sin(robotYaw) * d, 0f, head.z - cos(robotYaw) * d), robotYaw)
        val sd = if (six) SWORD_STEP_M else SWORD_REACH_M
        placeSword(Vec3(head.x - sin(swordYaw) * sd, head.y - SWORD_DROP_M, head.z - cos(swordYaw) * sd))
    }

    /** A whole new robot where the first one stood; the sword back on its stand; the floor clean. */
    fun fresh() {
        body.stand(spawnAt, spawnYaw + PI.toFloat())
        fountains.clear(); wounds.clear(); drippers.clear(); drops.clear(); stains.clear()
        sword.release(); bladeBlood = 0f
    }

    /**
     * Once a frame: your hands hit, grab and throw it; it moves; blood flies and settles. [shown] are the drawn hands
     * (where you see them), [pointers] the left and right hand pointers (pinch / closed hand), [head] your eyes.
     */
    fun update(dt: Float, shown: List<HandPose>, left: Pointer, right: Pointer, head: Vec3) {
        if (!visible) return
        time += dt
        body.lookAt.set(head)
        val step = dt.coerceIn(1e-4f, 0.1f)
        for (h in shown) {
            val s = hands[if (h.right) 1 else 0]
            val ptr = if (h.right) right else left
            val palm = HandMath.palmCentre(h.points)
            val uncertain = h.recovering || h.interrupted
            if (!s.seen || uncertain) {
                s.vel.x = 0f; s.vel.y = 0f; s.vel.z = 0f
            } else {
                val k = 0.55f
                s.vel.x += ((palm.x - s.last.x) / step - s.vel.x) * k
                s.vel.y += ((palm.y - s.last.y) / step - s.vel.y) * k
                s.vel.z += ((palm.z - s.last.z) / step - s.vel.z) * k
            }
            s.last.set(palm); s.seen = true
            val side = if (h.right) 1 else 0
            // The sword: a closed hand (or a pinch) on its grip takes it; held, it follows the fist.
            if (sword.heldBy == side) {
                if (uncertain) bladeSeen = false
                holdSword(h, ptr.pressed, s.vel, step)
                s.wasPressed = ptr.pressed
                continue
            }
            if (!uncertain && h.reliable && ptr.pressed && !s.wasPressed && !ptr.touching && s.holding < 0 && sword.heldBy < 0 &&
                sword.gripDistance(palm) < SWORD_REACH) {
                sword.take(side)
                holdSword(h, true, s.vel, step)
                s.wasPressed = true
                continue
            }
            // Grab: a pinch or a closed hand on it takes the part under it; letting go throws it.
            val grabAt = if (ptr.fist) palm else (ptr.pinchPoint ?: palm)
            if (!uncertain && h.reliable && ptr.pressed && !ptr.touching && !s.wasPressed && s.holding < 0) s.holding = body.nearest(grabAt, GRAB_REACH)
            if (!ptr.pressed && s.holding >= 0) { s.holding = -1; body.release() }
            s.wasPressed = ptr.pressed
            if (s.holding >= 0) { body.hold(s.holding, grabAt); continue }
            // Hit: a fast hand reaching a part of it.
            if (time - s.lastHitS < HIT_GAP_S) continue
            val speed = s.vel.length()
            if (speed < Ragdoll.MIN_HIT) continue
            for (k in HIT_POINTS) {
                val p = h.points[k]
                val part = body.nearest(p, HIT_REACH)
                if (part < 0) continue
                // Moving into it, not away.
                val into = (body.pos[part] - p).dot(s.vel)
                if (into <= 0f) continue
                val hard = body.hit(part, s.vel * HIT_GAIN)
                if (hard > 0f) {
                    s.lastHitS = time
                    onHit(hard, false)
                    if (blood) { bleed(body.pos[part], p, s.vel, hard * PUNCH_BLOOD); wound(part, p) }
                }
                break
            }
        }
        // A hand gone from view lets go of what it held (the sword only after a moment: a blurred swing is no drop).
        for (side in 0..1) if (shown.none { (if (it.right) 1 else 0) == side }) {
            val s = hands[side]
            s.seen = false
            s.wasPressed = false
            if (s.holding >= 0) { s.holding = -1; body.release() }
            if (sword.heldBy == side) sword.lost(s.vel, step)
        }
        sword.step(step)
        blade(step)
        bladeBlood = (bladeBlood - step / BLADE_DRY_S).coerceAtLeast(0f)
        accum += step
        var n = 0
        while (accum >= Ragdoll.DT && n < 10) { body.step(); accum -= Ragdoll.DT; n++ }
        if (n == 10) accum = 0f
        if (body.headOff) tumbleHead(step)
        stepFountains(step)
        // Some time after the last cut that brought it down (or after its arms are gone), a whole one stands again.
        if ((body.downForGood && body.sinceCut > RESPAWN_S) || (body.cutAny && body.sinceCut > ARMLESS_S)) {
            body.stand(spawnAt, spawnYaw + PI.toFloat())
            fountains.clear(); wounds.clear(); drippers.clear()
        }
        stepBlood(step)
    }

    /** The sword in hand [h]: the grip inside the fist, the blade out of the thumb side, its edge facing forward. */
    private fun holdSword(h: HandPose, closed: Boolean, vel: Vec3, dt: Float) {
        val p = h.points
        val knuckles = (p[HandMath.INDEX_MCP] + p[HandMath.PINKY_MCP]) * 0.5f
        val grip = knuckles.lerp(HandMath.palmCentre(p), 0.45f)
        val blade = p[HandMath.INDEX_MCP] - p[HandMath.PINKY_MCP]
        val edge = p[HandMath.MIDDLE_MCP] - p[HandMath.WRIST]
        sword.held(grip, blade.normalized(), edge, closed, vel, dt)
    }

    /**
     * What the blade does this frame: through the neck fast enough, the head comes off; against the body, a blow.
     * The swing between two frames is checked in steps, so a fast one is not missed.
     */
    private fun blade(dt: Float) {
        val base = sword.base(); val tip = sword.tip()
        val moving = sword.state == Sword.State.HELD || sword.state == Sword.State.DROPPED
        if (!moving) { bladeSeen = false; return }
        if (!bladeSeen) {
            tipVel.x = 0f; tipVel.y = 0f; tipVel.z = 0f
            lastBase.set(base); lastTip.set(tip); bladeSeen = true; return
        }
        val k = 0.6f
        tipVel.x += ((tip.x - lastTip.x) / dt - tipVel.x) * k
        tipVel.y += ((tip.y - lastTip.y) / dt - tipVel.y) * k
        tipVel.z += ((tip.z - lastTip.z) / dt - tipVel.z) * k
        val speed = tipVel.length()
        if (speed >= CUT_SPEED) {
            for (i in 0..STEPS) {
                val f = i.toFloat() / STEPS
                val b = lastBase.lerp(base, f); val t = lastTip.lerp(tip, f)
                // Through a bone (the neck, an arm, a leg, the waist): it comes off there.
                var severed = false
                for (bone in 0 until Ragdoll.CUTTABLE.size / 2) {
                    val a = Ragdoll.CUTTABLE[bone * 2]; val c = Ragdoll.CUTTABLE[bone * 2 + 1]
                    if (body.piece[a] != body.piece[c]) continue
                    val (d, along) = Sword.closest(body.pos[a], body.pos[c], b, t)
                    if (d < Ragdoll.CUT_RADIUS[bone] + BLADE_THICK) { if (cut(bone, along, tipVel)) severed = true }
                }
                if (severed) break
                // Against the body: a blow where it lands.
                for (part in 0 until body.count) {
                    if (time - partHitS[part] < HIT_GAP_S) continue
                    if (Sword.segmentDistance(body.pos[part], b, t) > body.radius[part] + 0.015f) continue
                    partHitS[part] = time
                    // The blade there moves about as fast as the part of it that struck.
                    val along = ((body.pos[part] - b).dot(t - b) / (t - b).dot(t - b).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
                    // It reels from the blade's blows but stays up, to be cut (a cut through a leg brings it down).
                    val hard = body.hit(part, tipVel * (0.35f + 0.65f * along) * BLADE_GAIN, knock = false)
                    if (hard > 0f) {
                        onHit(hard, false)
                        if (blood) {
                            bleed(body.pos[part], b.lerp(t, along), tipVel, hard); wound(part, b.lerp(t, along))
                            bladeBlood = (bladeBlood + 0.15f).coerceAtMost(1f)
                        }
                    }
                }
            }
        }
        lastBase.set(base); lastTip.set(tip)
    }

    /** The blade through bone [bone] at [along]: it comes off there, with a cut's sound and blood. */
    private fun cut(bone: Int, along: Float, v: Vec3): Boolean {
        val p = body.pos
        if (bone == Ragdoll.HEAD_BONE && !body.headOff) {
            // The head's axes as they are now, so it flies off as it was; it tumbles the way the blade swept it.
            val right = (p[Ragdoll.R_SHOULDER] - p[Ragdoll.L_SHOULDER]).normalized()
            val up0 = p[Ragdoll.HEAD] - p[Ragdoll.NECK]
            headY.set((up0 - right * up0.dot(right)).normalized())
            headX.set(right); headZ.set(right.cross(headY))
            headSpin.set(headY.cross(v.normalized()) * (6f + v.length() * 2f))
        }
        val at = body.sever(bone, along, v * 0.6f)
        if (at < 0) return false
        onHit(v.length(), true)
        if (blood) bladeBlood = (bladeBlood + 0.5f).coerceAtMost(1f)
        if (blood) {
            bleed(p[at], p[at] - v.normalized() * 0.1f, v, maxOf(v.length(), 2.5f))
            // Both sides of the cut bleed a while: the body's stump and the piece that came off.
            fountains.add(Fountain(at, outward(at), FOUNTAIN_S))
            body.splits.lastOrNull()?.takeIf { it.first == at }?.let { fountains.add(Fountain(it.second, -1, FOUNTAIN_S * 0.6f)) }
        }
        return true
    }

    /** Which way blood leaves a cut at body point [at]: away from the middle of the trunk. */
    private fun outward(at: Int): Int = when (at) {
        Ragdoll.L_HIP, Ragdoll.R_HIP, Ragdoll.L_KNEE, Ragdoll.R_KNEE -> Ragdoll.PELVIS
        else -> Ragdoll.CHEST
    }

    /** The head off: it turns as it flies, and settles once it lies on the floor. */
    private fun tumbleHead(dt: Float) {
        val w = headSpin.length()
        if (w > 1e-4f) {
            val k = headSpin * (1f / w)
            for (a in arrayOf(headX, headY, headZ)) a.set(Sword.rotate(a, k, w * dt))
            headY.set(headY.normalized()); headZ.set((headZ - headY * headZ.dot(headY)).normalized()); headX.set(headY.cross(headZ))
        }
        if (body.pos[Ragdoll.HEAD].y < body.floorY + Ragdoll.RADIUS[Ragdoll.HEAD] + 0.01f) {
            headSpin.x *= 0.9f; headSpin.y *= 0.9f; headSpin.z *= 0.9f
        }
    }

    /**
     * Blood from each cut: it pours out in a steady stream, like a light fountain, gently swelling with the beat and
     * weakening as it goes, from the body's stump away from the trunk (a piece pours anyhow); a stump lying near the
     * floor pools.
     */
    private fun stepFountains(dt: Float) {
        val it = fountains.iterator()
        while (it.hasNext()) {
            val f = it.next()
            f.left -= dt
            if (f.left <= 0f) { it.remove(); drippers.add(Dripper(f.point, STUMP_DRIP_S)); continue }
            val at = body.pos[f.point]
            val out = if (f.from >= 0) (at - body.pos[f.from]).normalized() else Vec3(rnd.nextFloat() - 0.5f, 1f, rnd.nextFloat() - 0.5f).normalized()
            val strong = f.left / FOUNTAIN_S
            // A steady stream that swells a little with each beat (never stops between beats).
            val beat = 0.82f + 0.18f * sin(time * BEAT * 2f * PI.toFloat())
            val n = (2 + strong * 3f).toInt()
            for (i in 0 until n) {
                if (drops.size >= MAX_DROPS) drops.removeAt(0)
                val spread = Vec3(rnd.nextFloat() - 0.5f, rnd.nextFloat() - 0.5f, rnd.nextFloat() - 0.5f) * 0.28f
                val speed = (0.8f + 1.0f * strong) * beat * (0.9f + rnd.nextFloat() * 0.2f)
                drops.add(Drop(at + out * 0.03f, out * speed + spread, 0.004f + rnd.nextFloat() * 0.006f))
            }
            // Near the floor: a pool spreads under it.
            if (at.y < body.floorY + 0.25f && !f.pooled) {
                f.pooled = true
                addStain(Vec3(at.x, body.floorY, at.z), 0.04f, POOL_GROW, POOL_MAX, 0f, 1f)
            }
        }
    }

    /** A blood mark on part [part] where [from] struck it: it stays on the robot, moving with it. */
    private fun wound(part: Int, from: Vec3) {
        if (wounds.size >= MAX_WOUNDS) wounds.removeAt(0)
        // Kept in the trunk's own axes, so it turns with the robot as it falls.
        val (rx, ry, rz) = trunkAxes()
        val d = (from - body.pos[part]).normalized()
        wounds.add(Wound(part, Vec3(d.dot(rx), d.dot(ry), d.dot(rz)), 0.03f + rnd.nextFloat() * 0.03f, WOUND_DRIP_S))
        // A few smaller spatters around it.
        repeat(2) {
            if (wounds.size >= MAX_WOUNDS) wounds.removeAt(0)
            val j = (d + Vec3(rnd.nextFloat() - 0.5f, rnd.nextFloat() - 0.5f, rnd.nextFloat() - 0.5f) * 0.7f).normalized()
            wounds.add(Wound(part, Vec3(j.dot(rx), j.dot(ry), j.dot(rz)), 0.01f + rnd.nextFloat() * 0.014f, 0f))
        }
    }

    /** The trunk's axes: right across the shoulders, up the spine, back. */
    private fun trunkAxes(): Triple<Vec3, Vec3, Vec3> {
        val p = body.pos
        val right = (p[Ragdoll.R_SHOULDER] - p[Ragdoll.L_SHOULDER]).normalized()
        val up0 = p[Ragdoll.NECK] - (if (body.waistCut) p[Ragdoll.CHEST] else p[Ragdoll.PELVIS])
        val up = (up0 - right * up0.dot(right)).normalized()
        return Triple(right, up, right.cross(up))
    }

    /**
     * A spray from a hit at [at] (on the part): heavy drops carried on with the blow, a fine mist, and some that run
     * down from the wound. Harder hits, more blood.
     */
    private fun bleed(at: Vec3, from: Vec3, vel: Vec3, hard: Float) {
        val count = (hard * 14f).toInt().coerceIn(8, 60)
        val out = (at - from).normalized()
        for (i in 0 until count) {
            if (drops.size >= MAX_DROPS) drops.removeAt(0)
            val mist = i % 3 == 0
            val spread = Vec3(rnd.nextFloat() - 0.5f, rnd.nextFloat() * 0.9f - 0.2f, rnd.nextFloat() - 0.5f) * (if (mist) 3.2f else 1.8f)
            val v = vel * (0.2f + rnd.nextFloat() * 0.45f) + out * (0.5f + rnd.nextFloat() * 1.4f) + spread
            val size = if (mist) 0.002f + rnd.nextFloat() * 0.004f else 0.005f + rnd.nextFloat() * 0.014f
            drops.add(Drop(at + out * 0.05f, v, size))
        }
    }

    private fun stepBlood(dt: Float) {
        val floor = body.floorY
        val it = drops.iterator()
        while (it.hasNext()) {
            val d = it.next()
            d.vel.y -= Ragdoll.GRAVITY * dt
            d.pos.x += d.vel.x * dt; d.pos.y += d.vel.y * dt; d.pos.z += d.vel.z * dt
            if (d.pos.y <= floor + 0.001f) {
                it.remove()
                // A splat: stretched the way it was going, the faster the longer, with a few tiny spatters past it.
                val flat = kotlin.math.sqrt(d.vel.x * d.vel.x + d.vel.z * d.vel.z)
                val angle = kotlin.math.atan2(d.vel.z, d.vel.x)
                val stretch = (1f + flat * 0.6f).coerceAtMost(3f)
                addStain(Vec3(d.pos.x, floor, d.pos.z), d.size * (1.8f + rnd.nextFloat() * 1.4f), 0f, 0f, angle, stretch)
                if (d.size > 0.009f && flat > 0.8f) repeat(2) {
                    val k = 0.02f + rnd.nextFloat() * 0.05f
                    addStain(Vec3(d.pos.x + kotlin.math.cos(angle) * k, floor, d.pos.z + kotlin.math.sin(angle) * k),
                        d.size * (0.4f + rnd.nextFloat() * 0.5f), 0f, 0f, angle, 1.4f)
                }
            }
        }
        // Wounds drip a while after the blow.
        if (blood) {
            val (rx, ry, rz) = trunkAxes()
            for (w in wounds) {
                if (w.drip <= 0f || w.part >= body.count) continue
                w.drip -= dt
                if (rnd.nextFloat() < dt * DRIPS_PER_S) {
                    if (drops.size >= MAX_DROPS) drops.removeAt(0)
                    val dir = rx * w.dir.x + ry * w.dir.y + rz * w.dir.z
                    drops.add(Drop(body.pos[w.part] + dir * body.radius[w.part], Vec3(0f, -0.2f, 0f), 0.004f + rnd.nextFloat() * 0.005f))
                }
            }
        }
        // Cut ends drip on after the spurting stops; the bloody blade drips from its lower end.
        if (blood) {
            val dr = drippers.iterator()
            while (dr.hasNext()) {
                val d = dr.next()
                d.left -= dt
                if (d.left <= 0f || d.point >= body.count) { dr.remove(); continue }
                if (rnd.nextFloat() < dt * STUMP_DRIPS_PER_S * (0.4f + 0.6f * d.left / STUMP_DRIP_S)) {
                    if (drops.size >= MAX_DROPS) drops.removeAt(0)
                    drops.add(Drop(body.pos[d.point] + Vec3(0f, -0.02f, 0f), Vec3(0f, -0.3f, 0f), 0.005f + rnd.nextFloat() * 0.006f))
                }
            }
            if (bladeBlood > 0.08f && sword.state != Sword.State.RESTING && rnd.nextFloat() < dt * bladeBlood * BLADE_DRIPS_PER_S) {
                if (drops.size >= MAX_DROPS) drops.removeAt(0)
                val tip = sword.tip(); val base = sword.base()
                val low = if (tip.y < base.y) tip else base.lerp(tip, 0.6f)
                drops.add(Drop(low, Vec3(0f, -0.2f, 0f), 0.004f + rnd.nextFloat() * 0.005f))
            }
        }
        // Knocked out and lying still: a pool slowly spreads under its head.
        if (body.state == Ragdoll.State.OUT && blood && !body.headOff) {
            if (!poolDone && body.headHeight() < 0.3f && wounds.isNotEmpty()) {
                poolDone = true
                val hp = body.pos[Ragdoll.HEAD]
                addStain(Vec3(hp.x, floor, hp.z), 0.03f, POOL_GROW * 0.6f, POOL_MAX * 0.8f, 0f, 1f)
            }
        } else poolDone = false
        val s = stains.iterator()
        while (s.hasNext()) {
            val st = s.next()
            st.age += dt
            if (st.grow > 0f && st.radius < st.most) st.radius += st.grow * dt
            if (st.age > STAIN_S) s.remove()
        }
    }

    private fun addStain(at: Vec3, radius: Float, grow: Float, most: Float, angle: Float, stretch: Float) {
        if (stains.size >= MAX_STAINS) {
            // The oldest small one goes first; pools stay.
            val i = stains.indexOfFirst { it.grow == 0f }
            stains.removeAt(if (i >= 0) i else 0)
        }
        // Each a little above the last, so overlapping ones do not flicker.
        at.y += 0.0006f + (stains.size % 12) * 0.00012f
        stains.add(Stain(at, radius, grow, most, 0f, angle, stretch))
    }

    override fun glDraw(viewProj: FloatArray, eye: Vec3, dim: Float, light: FloatArray) {
        if (!visible) return
        if (prog == null) initGl()
        val pr = prog ?: return
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)
        pr.use()
        pr.f3("uEye", eye.x, eye.y, eye.z)
        pr.f3("uLight", light[0], light[1], light[2])
        pr.f1("uFade", dim)
        pr.f1("uAlpha", 1f)
        pr.f3("uGlow", 0f, 0f, 0f)
        pr.i1("uPattern", 0)
        pr.f1("uSeed", 0f)
        val p = body.pos
        // The trunk's frame: right across the shoulders, up along the spine, facing forward.
        val (right, up, back) = trunkAxes()
        // Plates: white, glossy.
        plate(pr)
        val chestC = (p[Ragdoll.CHEST] * 0.6f + p[Ragdoll.NECK] * 0.4f) - up * 0.02f
        draw(box, viewProj, chestC, right, up, back, 0.17f, 0.15f, 0.105f)
        // The hips go with the trunk, or once cut from the chest, have their own frame (across the hips, up from the knees).
        var hipR = right; var hipUp = up; var hipBack = back
        if (body.waistCut) {
            val r0 = (p[Ragdoll.R_HIP] - p[Ragdoll.L_HIP]).normalized()
            val u0 = p[Ragdoll.PELVIS] - (p[Ragdoll.L_KNEE] + p[Ragdoll.R_KNEE]) * 0.5f
            val u1 = u0 - r0 * u0.dot(r0)
            if (u1.length() > 1e-3f) { hipR = r0; hipUp = u1.normalized(); hipBack = r0.cross(hipUp) }
        }
        draw(box, viewProj, p[Ragdoll.PELVIS] + hipUp * 0.02f, hipR, hipUp, hipBack, 0.13f, 0.08f, 0.09f)
        // The head: its own up toward the head point, a little rounded block; off, it keeps its own tumbling axes.
        val hX: Vec3; val hUp: Vec3; val hBack: Vec3
        if (body.headOff) { hX = headX; hUp = headY; hBack = headZ } else {
            val hUp0 = p[Ragdoll.HEAD] - p[Ragdoll.NECK]
            hUp = (hUp0 - right * hUp0.dot(right)).normalized(); hX = right; hBack = right.cross(hUp)
        }
        val headC = p[Ragdoll.HEAD]
        draw(box, viewProj, headC, hX, hUp, hBack, 0.095f, 0.11f, 0.1f)
        // Limbs: upper and lower plates, each between the points its bone joins now (a cut joint's new point).
        for (l in LIMBS.indices step 3) {
            val s0 = LIMB_STICK[l / 3]
            if (!body.boneHolds(s0)) continue
            limb(viewProj, body.sticks[s0 * 2], body.sticks[s0 * 2 + 1], LIMB_R[l / 3])
        }
        // Fists and boots.
        ball(viewProj, p[Ragdoll.L_HAND], 0.058f); ball(viewProj, p[Ragdoll.R_HAND], 0.058f)
        for ((f, shinStick) in arrayOf(Ragdoll.L_FOOT to SHIN_L, Ragdoll.R_FOOT to SHIN_R)) {
            val knee = body.sticks[shinStick * 2]
            val shin = (p[f] - p[knee]).normalized()
            val fwd = -hipBack
            val toe0 = fwd - shin * fwd.dot(shin)
            val toe = if (toe0.length() < 1e-3f) back else toe0.normalized()
            val side = shin.cross(toe).normalized()
            draw(box, viewProj, p[f] + toe * 0.04f - shin * 0.01f, side, -shin, toe, 0.055f, 0.035f, 0.1f)
        }
        // Joints: dark grey, satin (a cut joint on both sides of the cut).
        pr.f3("uBase", 0.16f, 0.17f, 0.2f); pr.f3("uBase2", 0.16f, 0.17f, 0.2f); pr.f1("uSpec", 0.35f); pr.f1("uShine", 24f)
        for (j in intArrayOf(Ragdoll.NECK, Ragdoll.L_SHOULDER, Ragdoll.R_SHOULDER, Ragdoll.L_ELBOW, Ragdoll.R_ELBOW,
                Ragdoll.L_HIP, Ragdoll.R_HIP, Ragdoll.L_KNEE, Ragdoll.R_KNEE)) ball(viewProj, p[j], JOINT_R[j])
        for ((j, n) in body.splits) ball(viewProj, p[n], JOINT_R[j] * 0.92f)
        // The waist between chest and pelvis.
        if (!body.waistCut) limb(viewProj, Ragdoll.CHEST, Ragdoll.PELVIS, 0.08f)
        // The visor and the chest light: glowing blue (dimmer when it is knocked out, dark once its head is off).
        val awake = if (body.headOff) 0f else if (body.state == Ragdoll.State.OUT) 0.25f else 1f
        pr.f3("uBase", 0.02f, 0.05f, 0.08f); pr.f3("uBase2", 0.02f, 0.05f, 0.08f); pr.f1("uSpec", 0.9f); pr.f1("uShine", 60f)
        pr.f3("uGlow", 0.2f * awake, 0.75f * awake, 1f * awake)
        draw(box, viewProj, headC - hBack * 0.085f + hUp * 0.015f, hX, hUp, hBack, 0.075f, 0.03f, 0.03f)
        draw(sphere, viewProj, chestC - back * 0.1f + up * 0.04f, right, up, back, 0.03f, 0.03f, 0.012f)
        pr.f3("uGlow", 0f, 0f, 0f)
        // Cuts: raw red on both sides; blood marks where it was struck.
        pr.f3("uBase", 0.45f, 0.02f, 0.03f); pr.f3("uBase2", 0.45f, 0.02f, 0.03f); pr.f1("uSpec", 0.7f); pr.f1("uShine", 40f)
        if (body.headOff) {
            stump(viewProj, p[Ragdoll.NECK], p[Ragdoll.NECK] - p[Ragdoll.CHEST], 0.04f)
            draw(sphere, viewProj, headC - hUp * 0.105f, hX, hUp, hBack, 0.05f, 0.012f, 0.05f)
        }
        for ((j, n) in body.splits) {
            val trunk = if (j == Ragdoll.L_HIP || j == Ragdoll.R_HIP || j == Ragdoll.L_KNEE || j == Ragdoll.R_KNEE) Ragdoll.PELVIS else Ragdoll.CHEST
            stump(viewProj, p[j], p[j] - p[trunk], JOINT_R[j] * 0.85f)
            val far = farOf(n)
            if (far >= 0) stump(viewProj, p[n], p[n] - p[far], JOINT_R[j] * 0.8f)
        }
        if (body.waistCut) {
            stump(viewProj, p[Ragdoll.CHEST] - up * 0.06f, -up, 0.08f)
            stump(viewProj, p[Ragdoll.PELVIS] + hipUp * 0.07f, hipUp, 0.08f)
        }
        pr.f3("uBase", 0.42f, 0.0f, 0.02f); pr.f3("uBase2", 0.42f, 0.0f, 0.02f); pr.f1("uSpec", 0.9f); pr.f1("uShine", 60f)
        for (w in wounds) {
            if (w.part >= body.count) continue
            val d = right * w.dir.x + up * w.dir.y + back * w.dir.z
            val r = body.radius[w.part]
            val dx = (if (kotlin.math.abs(d.y) < 0.9f) Vec3(0f, 1f, 0f) else Vec3(1f, 0f, 0f)).cross(d).normalized()
            draw(sphere, viewProj, p[w.part] + d * (r * 0.98f), dx, d, dx.cross(d), w.size, 0.004f, w.size * 0.8f)
        }
        drawSword(pr, viewProj)
        drawBlood(pr, viewProj)
    }

    /** The sword: a bright steel blade, a gold guard and pommel, a dark grip; on its stand, a soft blue ring below. */
    private fun drawSword(pr: Program, viewProj: FloatArray) {
        val s = sword
        val at = s.pos
        // Blade: a long thin rounded slab from the guard to the tip; red with what it has cut.
        val k = bladeBlood * 0.75f
        val br = 0.78f + (0.45f - 0.78f) * k; val bg = 0.81f + (0.03f - 0.81f) * k; val bb = 0.86f + (0.04f - 0.86f) * k
        pr.f3("uBase", br, bg, bb); pr.f3("uBase2", br, bg, bb); pr.f1("uSpec", 1.1f); pr.f1("uShine", 90f)
        val mid = (Sword.GUARD + Sword.TIP) / 2f; val half = (Sword.TIP - Sword.GUARD) / 2f
        draw(box, viewProj, at + s.y * mid, s.x, s.y, s.z, 0.006f, half, 0.024f)
        // Guard and pommel: gold.
        pr.f3("uBase", 0.86f, 0.66f, 0.28f); pr.f3("uBase2", 0.86f, 0.66f, 0.28f); pr.f1("uSpec", 0.9f); pr.f1("uShine", 50f)
        draw(box, viewProj, at + s.y * (Sword.GUARD - 0.008f), s.x, s.y, s.z, 0.02f, 0.012f, 0.1f)
        draw(sphere, viewProj, at + s.y * Sword.POMMEL, s.x, s.y, s.z, 0.022f, 0.022f, 0.022f)
        // Grip: dark wrapped leather.
        pr.f3("uBase", 0.12f, 0.08f, 0.06f); pr.f3("uBase2", 0.12f, 0.08f, 0.06f); pr.f1("uSpec", 0.2f); pr.f1("uShine", 12f)
        draw(tube, viewProj, at + s.y * Sword.GRIP_LOW, s.x, s.y, s.z, 0.016f, Sword.GRIP_HIGH - Sword.GRIP_LOW, 0.016f)
        // Its stand: a glowing ring floating under it.
        if (s.state == Sword.State.RESTING) {
            pr.f3("uBase", 0.02f, 0.05f, 0.08f); pr.f3("uBase2", 0.02f, 0.05f, 0.08f); pr.f1("uSpec", 0.5f)
            pr.f3("uGlow", 0.2f, 0.7f, 1f)
            draw(sphere, viewProj, at + Vec3(0f, Sword.POMMEL - 0.05f, 0f), Vec3(1f, 0f, 0f), Vec3(0f, 1f, 0f), Vec3(0f, 0f, 1f), 0.07f, 0.006f, 0.07f)
            pr.f3("uGlow", 0f, 0f, 0f)
        }
    }

    /** A raw red disc at [at] facing [out] (the end of a cut limb). */
    private fun stump(viewProj: FloatArray, at: Vec3, out: Vec3, r: Float) {
        val o = out.normalized()
        val x = (if (kotlin.math.abs(o.y) < 0.9f) Vec3(0f, 1f, 0f) else Vec3(1f, 0f, 0f)).cross(o).normalized()
        draw(sphere, viewProj, at + o * 0.012f, x, o, x.cross(o), r, 0.01f, r)
    }

    /** The point a cut piece's new joint [n] is joined to (its bone's other end), or −1. */
    private fun farOf(n: Int): Int {
        val st = body.sticks
        for (i in st.indices step 2) {
            if (!body.boneHolds(i / 2)) continue
            if (st[i] == n) return st[i + 1]
            if (st[i + 1] == n) return st[i]
        }
        return -1
    }

    private fun plate(pr: Program) {
        pr.f3("uBase", 0.86f, 0.88f, 0.92f); pr.f3("uBase2", 0.86f, 0.88f, 0.92f); pr.f1("uSpec", 0.55f); pr.f1("uShine", 40f)
    }

    private fun drawBlood(pr: Program, viewProj: FloatArray) {
        if (drops.isEmpty() && stains.isEmpty()) return
        // Drops in the air: deep red and wet, drawn out along the way they fly.
        pr.f3("uBase", 0.5f, 0.01f, 0.02f); pr.f3("uBase2", 0.5f, 0.01f, 0.02f); pr.f1("uSpec", 1.0f); pr.f1("uShine", 70f)
        for (d in drops) {
            val sp = d.vel.length()
            val y = if (sp > 1e-3f) d.vel * (1f / sp) else Vec3(0f, 1f, 0f)
            val x = (if (kotlin.math.abs(y.y) < 0.9f) Vec3(0f, 1f, 0f) else Vec3(1f, 0f, 0f)).cross(y).normalized()
            draw(blob, viewProj, d.pos, x, y, x.cross(y), d.size, d.size * (1f + sp * 0.35f).coerceAtMost(3.5f), d.size)
        }
        // On the floor: splats and pools, bright when fresh, darker as they dry, fading at the end.
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)
        val up = Vec3(0f, 1f, 0f)
        for (s in stains) {
            val a = (1f - ((s.age - STAIN_S + 6f) / 6f).coerceIn(0f, 1f)) * 0.95f
            if (a <= 0.01f) continue
            val dry = (s.age / DRY_S).coerceIn(0f, 1f)
            pr.f3("uBase", 0.46f - 0.24f * dry, 0.012f - 0.008f * dry, 0.02f - 0.008f * dry)
            pr.f3("uBase2", 0.46f - 0.24f * dry, 0.012f - 0.008f * dry, 0.02f - 0.008f * dry)
            pr.f1("uSpec", 0.9f - 0.6f * dry); pr.f1("uShine", 60f)
            pr.f1("uAlpha", a)
            val c = cos(s.angle); val sn = sin(s.angle)
            draw(blob, viewProj, s.pos, Vec3(c, 0f, sn), up, Vec3(-sn, 0f, c), s.radius * s.stretch, 0.0012f, s.radius)
        }
        pr.f1("uAlpha", 1f)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun limb(viewProj: FloatArray, a: Int, b: Int, r: Float) {
        val pa = body.pos[a]; val pb = body.pos[b]
        val d = pb - pa
        val len = d.length()
        if (len < 1e-4f) return
        val y = d * (1f / len)
        val x = (if (kotlin.math.abs(y.y) < 0.9f) Vec3(0f, 1f, 0f) else Vec3(1f, 0f, 0f)).cross(y).normalized()
        val z = x.cross(y)
        draw(tube, viewProj, pa, x, y, z, r, len, r)
    }

    private fun ball(viewProj: FloatArray, at: Vec3, r: Float) =
        draw(sphere, viewProj, at, Vec3(1f, 0f, 0f), Vec3(0f, 1f, 0f), Vec3(0f, 0f, 1f), r, r, r)

    /** [mesh] at [at] with axes [x], [y], [z] scaled by [sx], [sy], [sz]. */
    private fun draw(mesh: Mesh?, viewProj: FloatArray, at: Vec3, x: Vec3, y: Vec3, z: Vec3, sx: Float, sy: Float, sz: Float) {
        val m = mesh ?: return
        val pr = prog ?: return
        model[0] = x.x * sx; model[1] = x.y * sx; model[2] = x.z * sx; model[3] = 0f
        model[4] = y.x * sy; model[5] = y.y * sy; model[6] = y.z * sy; model[7] = 0f
        model[8] = z.x * sz; model[9] = z.y * sz; model[10] = z.z * sz; model[11] = 0f
        model[12] = at.x; model[13] = at.y; model[14] = at.z; model[15] = 1f
        Mat4.mul(mvp, viewProj, model)
        pr.mat4("uMvp", mvp)
        pr.mat4("uModel", model)
        m.draw()
    }

    private fun initGl() {
        prog = lib().program("chess", listOf("chess.vert"), listOf("common.glsl", "chess.frag"))
        sphere = Mesh(Shapes.sphere(), Shapes.STRIDE, listOf(0 to 3, 1 to 3))
        tube = Mesh(Shapes.tube(), Shapes.STRIDE, listOf(0 to 3, 1 to 3))
        box = Mesh(Shapes.roundBox(), Shapes.STRIDE, listOf(0 to 3, 1 to 3))
        blob = Mesh(Shapes.sphere(6, 8), Shapes.STRIDE, listOf(0 to 3, 1 to 3))
    }

    override fun glRelease() {
        sphere?.release(); tube?.release(); box?.release(); blob?.release()
        sphere = null; tube = null; box = null; blob = null; prog = null
    }

    /** How many blood marks are on the robot (tests). */
    val woundCount get() = wounds.size

    /** How many drops are in the air and stains on the floor (tests). */
    val dropCount get() = drops.size
    val stainCount get() = stains.size

    companion object {
        /** Hand points that land a hit: the palm, the knuckles and the fingertips. */
        private val HIT_POINTS = intArrayOf(HandMath.MIDDLE_MCP, HandMath.INDEX_MCP, HandMath.PINKY_MCP, HandMath.INDEX_TIP,
            HandMath.WRIST)
        /** A hand point this near a part's surface touches it (the camera's guess of distance is rough). */
        const val HIT_REACH = 0.06f
        const val GRAB_REACH = 0.07f
        /** A hand's speed passed on to a hit. */
        const val HIT_GAIN = 1.15f
        /** One hit per hand per punch. */
        const val HIT_GAP_S = 0.28f
        /** A hand this near the sword's grip takes it. */
        const val SWORD_REACH = 0.1f
        /** The blade's tip this fast (m/s) cuts and strikes; slower, it only touches. */
        const val CUT_SPEED = 1.3f
        /** Steps a swing between two frames is checked in. */
        private const val STEPS = 6
        /** The blade's own half thickness, added to a bone's when testing a cut. */
        const val BLADE_THICK = 0.012f
        /** Without its arms but standing, a whole robot comes back after this long. */
        const val ARMLESS_S = 12f
        /** A punch bleeds less than a blade. */
        const val PUNCH_BLOOD = 0.6f
        const val MAX_WOUNDS = 60
        /** A blade's blow is harder than a fist's. */
        const val BLADE_GAIN = 1.4f
        /** After the head came off, a whole robot stands again after this long (seconds). */
        const val RESPAWN_S = 6f
        /** Blood from the neck this long after the cut. */
        const val FOUNTAIN_S = 4.5f
        /** The beat of a cut's spurts (per second). */
        const val BEAT = 1.6f
        const val MAX_DROPS = 260
        const val MAX_STAINS = 160
        /** A wound drips this long after the blow, this often. */
        const val WOUND_DRIP_S = 6f
        const val DRIPS_PER_S = 2.5f
        /** How far the robot and the sword's stand are: in reach (no walking), or a step away (walking). */
        const val ROBOT_REACH_M = 0.55f
        const val ROBOT_STEP_M = 0.9f
        const val SWORD_REACH_M = 0.42f
        const val SWORD_STEP_M = 0.6f
        /** The sword's grip floats this far below your eyes (hand height). */
        const val SWORD_DROP_M = 0.38f
        /** A cut drips this long after it stops spurting, this often; a bloody blade drips up to this often. */
        const val STUMP_DRIP_S = 14f
        const val STUMP_DRIPS_PER_S = 3f
        const val BLADE_DRIPS_PER_S = 5f
        /** A bloody blade is clean again after this long (seconds). */
        const val BLADE_DRY_S = 45f
        /** How fast a pool spreads (m/s). */
        const val POOL_GROW = 0.03f
        /** Blood darkens as it dries over this long. */
        const val DRY_S = 25f
        /** How long a stain stays (seconds), and the largest a pool grows. */
        const val STAIN_S = 60f
        const val POOL_MAX = 0.38f
        /** The limbs drawn as plates: (body end, far end) and how thick, with the bone each is (its index in STICKS). */
        private val LIMBS = intArrayOf(
            Ragdoll.L_SHOULDER, Ragdoll.L_ELBOW, 47, Ragdoll.R_SHOULDER, Ragdoll.R_ELBOW, 47,
            Ragdoll.L_ELBOW, Ragdoll.L_HAND, 42, Ragdoll.R_ELBOW, Ragdoll.R_HAND, 42,
            Ragdoll.L_HIP, Ragdoll.L_KNEE, 62, Ragdoll.R_HIP, Ragdoll.R_KNEE, 62,
            Ragdoll.L_KNEE, Ragdoll.L_FOOT, 52, Ragdoll.R_KNEE, Ragdoll.R_FOOT, 52,
        )
        private val LIMB_R = FloatArray(LIMBS.size / 3) { LIMBS[it * 3 + 2] / 1000f }
        private fun stickOf(a: Int, b: Int): Int {
            for (i in Ragdoll.STICKS.indices step 2) if (Ragdoll.STICKS[i] == a && Ragdoll.STICKS[i + 1] == b) return i / 2
            error("no bone $a-$b")
        }
        private val LIMB_STICK = IntArray(LIMBS.size / 3) { stickOf(LIMBS[it * 3], LIMBS[it * 3 + 1]) }
        private val SHIN_L = stickOf(Ragdoll.L_KNEE, Ragdoll.L_FOOT)
        private val SHIN_R = stickOf(Ragdoll.R_KNEE, Ragdoll.R_FOOT)
        private val JOINT_R = FloatArray(Ragdoll.COUNT) { 0.05f }.also {
            it[Ragdoll.NECK] = 0.045f; it[Ragdoll.L_SHOULDER] = 0.062f; it[Ragdoll.R_SHOULDER] = 0.062f
            it[Ragdoll.L_HIP] = 0.065f; it[Ragdoll.R_HIP] = 0.065f; it[Ragdoll.L_KNEE] = 0.058f; it[Ragdoll.R_KNEE] = 0.058f
        }
    }
}

/** Simple shapes for the robot (position and normal per vertex, triangles, outward). */
object Shapes {
    const val STRIDE = 6

    /** A unit ball. */
    fun sphere(rings: Int = 12, sides: Int = 18): FloatArray = surface(rings, sides) { u, v ->
        val th = v * PI.toFloat(); val ph = u * 2f * PI.toFloat()
        val n = Vec3(sin(th) * cos(ph), cos(th), sin(th) * sin(ph))
        n to n
    }

    /** A rounded block (a "squircle" ball): flat faces, soft edges, half-size 1 each way. */
    fun roundBox(rings: Int = 14, sides: Int = 20, p: Float = 4f): FloatArray = surface(rings, sides) { u, v ->
        val th = v * PI.toFloat(); val ph = u * 2f * PI.toFloat()
        val d = Vec3(sin(th) * cos(ph), cos(th), sin(th) * sin(ph))
        val norm = Math.pow((pow(d.x, p) + pow(d.y, p) + pow(d.z, p)).toDouble(), 1.0 / p).toFloat()
        val q = d * (1f / norm)
        val g = Vec3(sign(q.x) * pow(q.x, p - 1f), sign(q.y) * pow(q.y, p - 1f), sign(q.z) * pow(q.z, p - 1f)).normalized()
        q to g
    }

    /** An open tube along y from 0 to 1, radius 1. */
    fun tube(sides: Int = 18): FloatArray {
        val out = ArrayList<Float>()
        fun vert(a: Float, y: Float) { val c = cos(a); val s = sin(a); out.addAll(listOf(c, y, s, c, 0f, s)) }
        for (i in 0 until sides) {
            val a0 = i * 2f * PI.toFloat() / sides; val a1 = (i + 1) * 2f * PI.toFloat() / sides
            vert(a0, 0f); vert(a1, 1f); vert(a1, 0f)
            vert(a0, 0f); vert(a0, 1f); vert(a1, 1f)
        }
        return out.toFloatArray()
    }

    private fun pow(x: Float, p: Float) = Math.pow(kotlin.math.abs(x).toDouble(), p.toDouble()).toFloat()
    private fun sign(x: Float) = if (x < 0f) -1f else 1f

    /** Triangles over (u, v) in 0..1 from [at] (point, normal), wound to face outward. */
    private fun surface(rings: Int, sides: Int, at: (Float, Float) -> Pair<Vec3, Vec3>): FloatArray {
        val out = ArrayList<Float>(rings * sides * 36)
        fun put(u: Float, v: Float) { val (p, n) = at(u, v); out.addAll(listOf(p.x, p.y, p.z, n.x, n.y, n.z)) }
        for (r in 0 until rings) for (s in 0 until sides) {
            val u0 = s.toFloat() / sides; val u1 = (s + 1).toFloat() / sides
            val v0 = r.toFloat() / rings; val v1 = (r + 1).toFloat() / rings
            put(u0, v0); put(u1, v0); put(u1, v1)
            put(u0, v0); put(u1, v1); put(u0, v1)
        }
        return out.toFloatArray()
    }

    /** Length of a vector of floats (tests). */
    fun length(x: Float, y: Float, z: Float) = sqrt(x * x + y * y + z * z)
}
