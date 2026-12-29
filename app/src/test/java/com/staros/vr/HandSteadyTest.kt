package com.staros.vr

import com.staros.vr.input.HandSteady
import com.staros.vr.vr.HandModel
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random
import kotlin.math.exp

/**
 * The drawn hand while it moves, as the owner sees it: 20 shaky camera pictures a second (a few simply wrong), drawn
 * at 60 through the real mesh. The way before (each joint smoothed alone) against [HandSteady].
 */
class HandSteadyTest {
    private val bytes = File("src/main/assets/handmesh/hand.bin").readBytes()
    private val bend = floatArrayOf(1.21f, 2.79f, 3.65f)

    private fun pose(m: HandModel, curl: (Int) -> Float, thumb: Float): Array<Vec3> {
        val h = Array(21) { m.restPoint(it) }
        for (f in 1..4) for (k in 0..2) {
            val j = 1 + 4 * f + k
            h[j + 1] = h[j] + Quat.axisAngle(1f, 0f, 0f, -bend[k] * curl(f)).rotate(m.restPoint(j + 1) - m.restPoint(j))
        }
        val t = arrayOf(Vec3(-.048f, .05f, -.024f), Vec3(-.047f, .076f, -.043f), Vec3(-.040f, .095f, -.059f))
        for (k in 0..2) h[2 + k] = m.restPoint(2 + k).lerp(t[k], thumb)
        return h
    }

    /** Open .. closed .. open, a second each, with a half-second hold. */
    private fun wave(t: Float): Float {
        val u = t % 3f
        val x = when { u < 1f -> u; u < 1.5f -> 1f; u < 2.5f -> 2.5f - u; else -> 0f }
        return x * x * (3 - 2 * x)
    }

    private fun turned(h: Array<Vec3>, x: Float, y: Float, z: Float, a: Float): Array<Vec3> {
        val q = Quat.axisAngle(x, y, z, a); return Array(21) { q.rotate(h[it]) }
    }

    private val moves = linkedMapOf<String, (HandModel, Float) -> Array<Vec3>>(
        "still" to { m, _ -> pose(m, { .15f }, .1f) },
        "fist" to { m, t -> pose(m, { wave(t) }, wave(t) * .6f) },
        "point" to { m, t -> pose(m, { if (it == 1) .08f else wave(t) }, wave(t) * .8f) },
        "pinch" to { m, t -> pose(m, { if (it == 1) .52f * wave(t) else .15f }, wave(t)) },
        "turn" to { m, t -> turned(pose(m, { .15f }, .1f), 0f, 1f, 0f, wave(t) * 2.6f) },
        "wave" to { m, t -> turned(pose(m, { .1f }, 0f), 0f, 0f, 1f, wave(t * 2f) * 1.0f - .5f) },
    )

    private class Result(val shake: Float, val worst: Float, val behind: Float)

    private fun run(move: (HandModel, Float) -> Array<Vec3>, steady: Boolean, wrong: Boolean): Result {
        val rnd = Random(4); val m = HandModel.load(bytes); val truth = HandModel.load(bytes)
        val b = FloatArray(320); val tb = FloatArray(320); val filter = HandSteady()
        val rel = Array(21) { Vec3() }; var seen = Array(21) { Vec3() }; val zero = Vec3()
        val n = 540; val vs = 0 until m.vertexCount step 23
        val hist = Array(3) { Array(m.vertexCount) { Vec3() } }; val p = Vec3()
        var shake = 0.0; var worst = 0f; var behind = 0.0; var c = 0; var stamp = 0L
        for (i in 0 until n) {
            val t = i / 60f; val now = 1_000_000_000L + i * 16_666_667L
            val real = move(m, t)
            if (i % 3 == 0) {
                stamp = now
                val bad = wrong && i > 30 && rnd.nextFloat() < .06f
                val lost = 2 + 4 * rnd.nextInt(5)
                seen = Array(21) {
                    val q = real[it] + Vec3(rnd.nextGaussian().toFloat() * .002f, rnd.nextGaussian().toFloat() * .002f, rnd.nextGaussian().toFloat() * .004f)
                    // A wrong picture: one finger thrown far off its place.
                    if (bad && it in lost..lost + 2) q + Vec3(.03f, -.05f, .045f) else q
                }
            }
            if (steady) filter.update(seen, zero, stamp, now, 1 / 60f, rel)
            else for (j in 0 until 21) {
                val e = seen[j] - rel[j]
                val tau = .05f + (.008f - .05f) * (e.length() / .018f).coerceIn(0f, 1f)
                rel[j].set(rel[j] + e * (if (i == 0) 1f else 1f - exp(-1 / 60f / tau)))
            }
            m.drawBones(rel, b, 0f, now); truth.drawBones(real, tb, 0f, now)
            val a = hist[i % 3]; val a1 = hist[(i + 2) % 3]; val a2 = hist[(i + 1) % 3]
            for (v in vs) {
                m.skinned(v, b, a[v]); truth.skinned(v, tb, p)
                if (i < 30) continue
                val j = (a[v] - a1[v] * 2f + a2[v]).length()
                shake += j * j; worst = maxOf(worst, j); val e = (a[v] - p).length(); behind += e * e; c++
            }
        }
        return Result(kotlin.math.sqrt(shake / c).toFloat() * 1000, worst * 1000, kotlin.math.sqrt(behind / c).toFloat() * 1000)
    }

    @Test fun movesWithoutGlitches() {
        var log = ""; val bad = ArrayList<String>()
        for (wrong in listOf(false, true)) for ((name, move) in moves) {
            val o = run(move, false, wrong); val s = run(move, true, wrong)
            log += "%-6s wrong=%-5s shake %.2f -> %.2f  worst %.1f -> %.1f  off %.1f -> %.1f mm\n".format(name, wrong, o.shake, s.shake, o.worst, s.worst, o.behind, s.behind)
            // Far steadier than each joint alone, and not left behind the real hand by more than half a
            // centimetre more. Turning quicker snapped on real footage, and came no closer to the hand there.
            if (s.shake > o.shake * .7f || s.worst > (if (wrong) 25f else 15f) || s.behind > o.behind + 6f) bad += "$name $wrong"
        }
        println(log)
        assertTrue("$bad\n$log", bad.isEmpty())
    }

    /** Feeds a hand picture by picture (20 a second), drawing three frames each; keeps what the eye would see. */
    private inner class Eye(val f: HandSteady = HandSteady()) {
        val m = HandModel.load(bytes); val out = Array(21) { Vec3() }; var now = 1_000_000_000L; var stamp = now
        var leap = 0f; var shown = 0f
        private var last: Array<Vec3>? = null
        fun see(p: Array<Vec3>?, pictures: Int, trusted: Boolean = true, other: Vec3? = null) = repeat(pictures) {
            if (p != null) stamp = now
            repeat(3) {
                f.update(p ?: kept, Vec3(), stamp, now, 1 / 60f, out, trusted, other)
                val l = last
                if (l != null && f.alpha > .1f) for (i in 0 until 21) leap = maxOf(leap, (out[i] - l[i]).length())
                last = Array(21) { out[it].copy3() }; shown = maxOf(shown, f.alpha); now += 16_666_667L
            }
            if (p != null) kept = p
        }
        private var kept = Array(21) { Vec3() }
        fun off(p: Array<Vec3>) = (0 until 21).maxOf { (out[it] - p[it]).length() }
    }
    private val model = HandModel.load(bytes)
    private val open = pose(model, { .1f }, 0f)
    private val fist = pose(model, { 1f }, .6f)

    /** Pictures read as the other hand (bent the wrong way) do not bend the drawn one; a lasting change is followed. */
    @Test fun aHandReadAsTheOtherKeepsItsShape() {
        val back = turned(open, 0f, 1f, 0f, 3f); val e = Eye()
        e.see(open, 9); e.see(back, 12, trusted = false)
        assertTrue("${e.off(open)}", e.off(open) < .008f)
        e.see(back, 14)
        assertTrue("${e.off(back)}", e.off(back) < .009f)
    }

    /** Lost for a moment and found with another shape: before, it snapped to it in one frame (the biggest glitch). */
    @Test fun aHandFoundAgainNeverSnaps() {
        for (gap in 1..12) {
            val e = Eye(); e.see(open, 8); e.leap = 0f
            e.see(null, gap); e.see(fist, 14)
            assertTrue("gap $gap: ${e.leap}", e.leap < .035f)
            assertTrue("gap $gap: ${e.off(fist)}", e.off(fist) < .006f && e.f.alpha > .99f)
        }
    }

    /** A short miss must not make the hand blink; a hand that is gone must not stand there. */
    @Test fun aShortMissDoesNotBlinkAndAGoneHandGoes() {
        val e = Eye(); e.see(open, 10)
        e.see(null, 5); assertTrue("${e.f.alpha}", e.f.alpha > .95f)
        e.see(open, 2); assertTrue("${e.f.alpha}", e.f.alpha > .95f)
        e.see(null, 10); assertTrue("${e.f.alpha}", e.f.alpha == 0f)
    }

    /**
     * On the phone a picture is a tenth of a second old when it comes, more on a slow one, and they come unevenly.
     * Counted at the owner's phone's pace, 1.0.120 blinked hundreds of times a minute and jumped a hundred.
     */
    @Test fun aSlowPhoneNeitherBlinksNorJumps() {
        for ((every, late) in listOf(3 to 90, 4 to 120, 6 to 150, 9 to 200)) {
            val rnd = Random(3); val f = HandSteady(); val lead = com.staros.vr.input.HandMath.Lead(); val out = Array(21) { Vec3() }
            val waiting = ArrayDeque<Triple<Long, Long, Array<Vec3>>>(); var pic: Triple<Long, Long, Array<Vec3>>? = null
            val was = ArrayDeque<Vec3>(); val real = ArrayDeque<Vec3>(); var jump = 0f; var dim = 1f; val ahead = Vec3()
            for (i in 0 until 900) {
                val now = 1_000_000_000L + i * 16_666_667L; val t = i / 60f
                val at = Vec3(.12f * kotlin.math.sin(t * 3f), .05f * kotlin.math.sin(t * 5f), -.4f)
                if (i % every == 0 && rnd.nextFloat() > .05f) waiting.addLast(Triple(now, now + (late + rnd.nextInt(50)) * 1_000_000L,
                    Array(21) { open[it] + at + Vec3(rnd.nextGaussian().toFloat() * .002f, rnd.nextGaussian().toFloat() * .002f, rnd.nextGaussian().toFloat() * .004f) }))
                while (waiting.isNotEmpty() && waiting.first().second <= now) { pic = waiting.removeFirst(); lead.observe(com.staros.vr.input.HandMath.palmCentre(pic!!.third), pic!!.first) }
                val p = pic ?: continue
                lead.offset(now, ahead, com.staros.vr.input.HandMath.Lead.DRAWN_LEAD_S)
                f.update(p.third, ahead, p.first, now, 1 / 60f, out)
                was.addLast(out[9].copy3()); real.addLast(at); if (was.size > 5) { was.removeFirst(); real.removeFirst() }
                if (i > 120) {
                    dim = minOf(dim, f.alpha)
                    jump = maxOf(jump, (was[2] - (was[0] + was[4]) * .5f).length())
                }
            }
            assertTrue("every $every late $late: dimmed to $dim", dim > .99f)
            assertTrue("every $every late $late: jumped $jump m", jump < .010f)
        }
    }

    /** Something taken for a hand for a few pictures never shows; nor does one hand read as two. */
    @Test fun passingMistakesNeverShow() {
        val e = Eye(); e.see(open, 3); e.see(null, 8); assertTrue(e.shown == 0f)
        val two = Eye(); val mid = open[9]
        two.see(open, 10, other = mid); assertTrue(two.shown == 0f)
        two.see(open, 14, other = mid); assertTrue("two hands held together do show", two.f.alpha > .99f)
    }

    /** A hand's bones keep their lengths: the shape the camera squeezed is told from any real one. */
    @Test fun aSqueezedHandIsOdd() {
        val flat = Array(21) { Vec3(open[it].x * .25f, open[it].y, open[it].z) }
        assertTrue("${HandSteady.oddness(open)} ${HandSteady.oddness(fist)} ${HandSteady.oddness(flat)}",
            HandSteady.oddness(flat) > HandSteady.oddness(open) + .05f && HandSteady.oddness(flat) > HandSteady.oddness(fist) + .05f)
    }
}
