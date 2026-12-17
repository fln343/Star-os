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
 * grab it, drag it about and throw it. With [blood] on, hard hits spray blood that splashes and stays on the floor a
 * while. Our own shapes and colours, drawn with the chess set's lit material. GL thread throughout.
 */
class RobotScene(
    private val lib: () -> ShaderLib,
    floorY: Float,
    /** A hit landed (its speed, m/s), for the thud. */
    private val onHit: (Float) -> Unit,
) : SceneLayer {
    val body = Ragdoll(floorY)
    @Volatile var blood = true
    @Volatile var visible = true

    private var prog: Program? = null
    private var sphere: Mesh? = null
    private var tube: Mesh? = null
    private var box: Mesh? = null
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
    private class Stain(val pos: Vec3, var radius: Float, val grow: Float, var age: Float, val seed: Float)
    private val drops = ArrayList<Drop>()
    private val stains = ArrayList<Stain>()
    private var poolDone = false

    /** Stands it at [at] (on the floor) facing [yaw] (as a window's yaw: it faces you when you look that way). */
    fun place(at: Vec3, yaw: Float) {
        body.stand(at, yaw + PI.toFloat())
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
            if (s.seen) {
                val k = 0.55f
                s.vel.x += ((palm.x - s.last.x) / step - s.vel.x) * k
                s.vel.y += ((palm.y - s.last.y) / step - s.vel.y) * k
                s.vel.z += ((palm.z - s.last.z) / step - s.vel.z) * k
            }
            s.last.set(palm); s.seen = true
            // Grab: a pinch or a closed hand on it takes the part under it; letting go throws it.
            val grabAt = if (ptr.fist) palm else (ptr.pinchPoint ?: palm)
            if (ptr.pressed && !ptr.touching && !s.wasPressed && s.holding < 0) s.holding = body.nearest(grabAt, GRAB_REACH)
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
                    onHit(hard)
                    if (blood && hard >= BLEED_SPEED) bleed(body.pos[part], p, s.vel, hard)
                }
                break
            }
        }
        // A hand gone from view lets go of what it held.
        for (side in 0..1) if (shown.none { (if (it.right) 1 else 0) == side }) {
            val s = hands[side]
            s.seen = false
            if (s.holding >= 0) { s.holding = -1; body.release() }
        }
        accum += step
        var n = 0
        while (accum >= Ragdoll.DT && n < 10) { body.step(); accum -= Ragdoll.DT; n++ }
        if (n == 10) accum = 0f
        stepBlood(step)
    }

    /** A spray from a hard hit at [at] (on the part), toward the side the hand came from and onward with it. */
    private fun bleed(at: Vec3, from: Vec3, vel: Vec3, hard: Float) {
        val count = (hard * 7f).toInt().coerceIn(6, 26)
        val out = (at - from).normalized()
        for (i in 0 until count) {
            if (drops.size >= MAX_DROPS) drops.removeAt(0)
            val spread = Vec3(rnd.nextFloat() - 0.5f, rnd.nextFloat() * 0.8f, rnd.nextFloat() - 0.5f) * 2.2f
            val v = vel * (0.25f + rnd.nextFloat() * 0.25f) + out * (0.6f + rnd.nextFloat()) + spread
            drops.add(Drop(at + out * 0.05f, v, 0.006f + rnd.nextFloat() * 0.012f))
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
                addStain(Vec3(d.pos.x, floor, d.pos.z), d.size * (2.2f + rnd.nextFloat() * 1.6f), 0f)
            }
        }
        // Knocked out and lying still: a pool slowly spreads under its head.
        if (body.state == Ragdoll.State.OUT && blood) {
            if (!poolDone && body.headHeight() < 0.3f) {
                poolDone = true
                val hp = body.pos[Ragdoll.HEAD]
                addStain(Vec3(hp.x, floor, hp.z), 0.03f, 0.05f)
            }
        } else poolDone = false
        val s = stains.iterator()
        while (s.hasNext()) {
            val st = s.next()
            st.age += dt
            if (st.grow > 0f && st.radius < POOL_MAX) st.radius += st.grow * dt
            if (st.age > STAIN_S) s.remove()
        }
    }

    private fun addStain(at: Vec3, radius: Float, grow: Float) {
        if (stains.size >= MAX_STAINS) stains.removeAt(0)
        stains.add(Stain(at, radius, grow, 0f, rnd.nextFloat() * 6.28f))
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
        val right = (p[Ragdoll.R_SHOULDER] - p[Ragdoll.L_SHOULDER]).normalized()
        val up0 = p[Ragdoll.NECK] - p[Ragdoll.PELVIS]
        val up = (up0 - right * up0.dot(right)).normalized()
        val back = right.cross(up)
        // Plates: white, glossy.
        plate(pr)
        val chestC = (p[Ragdoll.CHEST] * 0.6f + p[Ragdoll.NECK] * 0.4f) - up * 0.02f
        draw(box, viewProj, chestC, right, up, back, 0.17f, 0.15f, 0.105f)
        draw(box, viewProj, p[Ragdoll.PELVIS] + up * 0.02f, right, up, back, 0.13f, 0.08f, 0.09f)
        // The head: its own up toward the head point, a little rounded block.
        val hUp0 = p[Ragdoll.HEAD] - p[Ragdoll.NECK]
        val hUp = (hUp0 - right * hUp0.dot(right)).normalized()
        val hBack = right.cross(hUp)
        val headC = p[Ragdoll.HEAD]
        draw(box, viewProj, headC, right, hUp, hBack, 0.095f, 0.11f, 0.1f)
        // Limbs: upper and lower plates.
        limb(viewProj, Ragdoll.L_SHOULDER, Ragdoll.L_ELBOW, 0.047f)
        limb(viewProj, Ragdoll.R_SHOULDER, Ragdoll.R_ELBOW, 0.047f)
        limb(viewProj, Ragdoll.L_ELBOW, Ragdoll.L_HAND, 0.042f)
        limb(viewProj, Ragdoll.R_ELBOW, Ragdoll.R_HAND, 0.042f)
        limb(viewProj, Ragdoll.L_HIP, Ragdoll.L_KNEE, 0.062f)
        limb(viewProj, Ragdoll.R_HIP, Ragdoll.R_KNEE, 0.062f)
        limb(viewProj, Ragdoll.L_KNEE, Ragdoll.L_FOOT, 0.052f)
        limb(viewProj, Ragdoll.R_KNEE, Ragdoll.R_FOOT, 0.052f)
        // Fists and boots.
        ball(viewProj, p[Ragdoll.L_HAND], 0.058f); ball(viewProj, p[Ragdoll.R_HAND], 0.058f)
        for (f in intArrayOf(Ragdoll.L_FOOT, Ragdoll.R_FOOT)) {
            val shin = (p[f] - p[if (f == Ragdoll.L_FOOT) Ragdoll.L_KNEE else Ragdoll.R_KNEE]).normalized()
            val fwd = -back
            val toe = (fwd - shin * fwd.dot(shin)).normalized()
            val side = shin.cross(toe).normalized()
            draw(box, viewProj, p[f] + toe * 0.04f - shin * 0.01f, side, -shin, toe, 0.055f, 0.035f, 0.1f)
        }
        // Joints: dark grey, satin.
        pr.f3("uBase", 0.16f, 0.17f, 0.2f); pr.f3("uBase2", 0.16f, 0.17f, 0.2f); pr.f1("uSpec", 0.35f); pr.f1("uShine", 24f)
        for (j in intArrayOf(Ragdoll.NECK, Ragdoll.L_SHOULDER, Ragdoll.R_SHOULDER, Ragdoll.L_ELBOW, Ragdoll.R_ELBOW,
                Ragdoll.L_HIP, Ragdoll.R_HIP, Ragdoll.L_KNEE, Ragdoll.R_KNEE)) ball(viewProj, p[j], JOINT_R[j])
        // The waist between chest and pelvis.
        limb(viewProj, Ragdoll.CHEST, Ragdoll.PELVIS, 0.08f)
        // The visor and the chest light: glowing blue (dimmer when it is knocked out).
        val awake = if (body.state == Ragdoll.State.OUT) 0.25f else 1f
        pr.f3("uBase", 0.02f, 0.05f, 0.08f); pr.f3("uBase2", 0.02f, 0.05f, 0.08f); pr.f1("uSpec", 0.9f); pr.f1("uShine", 60f)
        pr.f3("uGlow", 0.2f * awake, 0.75f * awake, 1f * awake)
        draw(box, viewProj, headC - hBack * 0.085f + hUp * 0.015f, right, hUp, hBack, 0.075f, 0.03f, 0.03f)
        draw(sphere, viewProj, chestC - back * 0.1f + up * 0.04f, right, up, back, 0.03f, 0.03f, 0.012f)
        pr.f3("uGlow", 0f, 0f, 0f)
        drawBlood(pr, viewProj)
    }

    private fun plate(pr: Program) {
        pr.f3("uBase", 0.86f, 0.88f, 0.92f); pr.f3("uBase2", 0.86f, 0.88f, 0.92f); pr.f1("uSpec", 0.55f); pr.f1("uShine", 40f)
    }

    private fun drawBlood(pr: Program, viewProj: FloatArray) {
        if (drops.isEmpty() && stains.isEmpty()) return
        pr.f3("uBase", 0.42f, 0.01f, 0.02f); pr.f3("uBase2", 0.42f, 0.01f, 0.02f); pr.f1("uSpec", 0.8f); pr.f1("uShine", 50f)
        val x = Vec3(1f, 0f, 0f); val y = Vec3(0f, 1f, 0f); val z = Vec3(0f, 0f, 1f)
        for (d in drops) draw(sphere, viewProj, d.pos, x, y, z, d.size, d.size * 1.3f, d.size)
        // Stains: flat on the floor, fading at the end.
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)
        pr.f3("uBase", 0.3f, 0.0f, 0.01f); pr.f3("uBase2", 0.3f, 0.0f, 0.01f); pr.f1("uSpec", 0.6f)
        for (s in stains) {
            val a = (1f - ((s.age - STAIN_S + 4f) / 4f).coerceIn(0f, 1f)) * 0.92f
            if (a <= 0.01f) continue
            pr.f1("uAlpha", a)
            val c = cos(s.seed); val sn = sin(s.seed)
            draw(sphere, viewProj, s.pos, Vec3(c, 0f, sn), y, Vec3(-sn, 0f, c), s.radius, 0.0012f, s.radius * 0.8f)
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
    }

    override fun glRelease() {
        sphere?.release(); tube?.release(); box?.release()
        sphere = null; tube = null; box = null; prog = null
    }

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
        /** Hits this hard draw blood. */
        const val BLEED_SPEED = 1.1f
        const val MAX_DROPS = 160
        const val MAX_STAINS = 90
        /** How long a stain stays (seconds), and the largest a pool grows. */
        const val STAIN_S = 40f
        const val POOL_MAX = 0.24f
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
