package com.staros.vr

import com.staros.vr.InteractionReplay.Rig
import com.staros.vr.InteractionReplay.pose
import com.staros.vr.input.HandMath
import com.staros.vr.vr.Vec3
import kotlin.math.*

/** Deterministic additional paths. The score includes reversals and recovery, even when
 * the renderer has only stale positions. Blank frames are reported independently. */
object MotionReplay {
    fun run(): Map<String, Number> {
        val report = linkedMapOf<String,Number>()
        fun series(name: String,hz:Int,delay:Int,missing:Boolean,x:(Int)->Float) {
            val r = Rig()
            var next = 0
            var last = Float.NaN
            val errors = ArrayList<Float>()
            val steps = ArrayList<Float>()
            var blank = 0
            var total = 0
            var lastMiss = false
            var dropped = 0
            var gaps = 0
            var gapStart = -1
            var recovered = 0
            var longest = 0
            var flicker = 0
            var alpha = 0f
            var peak = 0f
            for (frame in 0..600) {
                val now = (1000.0*frame/60).roundToInt()
                val capture = (1000.0*next/hz).roundToInt()
                if (capture + delay <= now) {
                    val miss = missing && (capture%2500 in 810..885 || capture%2500 in 1740..1895)
                    if (miss && !lastMiss) { gaps++; gapStart = now }
                    if (!miss && lastMiss) {
                        val elapsed = now-gapStart
                        recovered += elapsed
                        longest = maxOf(elapsed,longest)
                    }
                    if (miss) dropped++
                    lastMiss = miss
                    total++
                    val noise = .0013f*sin(next*2.32f)+.0009f*sin(next*1.334f)
                    r.frame(now, if (miss) null else pose(capture,x=x(capture)+noise))
                    next++
                } else r.frame(now,repeat=true)
                if (now<500) continue
                val hand = r.input.visible.firstOrNull()
                val a = hand?.alpha ?: 0f
                if (now>510 && abs(a-alpha)>.35f) flicker++
                alpha = a
                if (hand==null) { blank++; continue }
                val current = hand.points[0].x
                if (last.isFinite()) steps += 1000*abs(current-last)
                last = current
                peak = maxOf(peak,abs(current))
                errors += abs(current-x(now))*1000
            }
            report[name+"MaeMm"]=errors.average()
            report[name+"P95Mm"]=errors.sorted()[(errors.size*.95).toInt()]
            report[name+"MaxStepMm"]=steps.maxOrNull() ?: 0f
            report[name+"Blank"]=blank
            report[name+"Flicker"]=flicker
            report[name+"Edges"]=r.edges
            report[name+"PeakMm"]=peak*1000
            if (missing) {
                report[name+"Frames"]=total
                report[name+"Misses"]=dropped
                report[name+"Gaps"]=gaps
                report[name+"ObservationRecoveryMs"]=recovered/gaps.toFloat()
                report[name+"LongestGapMs"]=longest
            }
        }
        for (hz in intArrayOf(15,24,30)) {
            series("rest$hz",hz,55,false) { 0f }
            series("smooth$hz",hz,55,false) { .184f*sin(it*.00687f)+.036f*sin(it*.0179f) }
            series("turn$hz",hz,35,false) { .21f-abs((it % 600) - 300)*.0014f }
            series("lost$hz",hz,65,true) { .185f*sin(it*.0115f) }
        }
        for (moving in listOf(false,true)) {
            val f = HandMath.DepthFilter()
            val errors = mutableListOf<Float>()
            for (i in 1..300) {
                val actual = if (moving) .44f+.11f*sin(i*.215f) else .44f
                val measured = actual + .010f*sin(i*2.3f)+.006f*sin(i*1.06f)
                val filtered = f.filter(measured,i*33_333_333L)
                if (i>10) errors.add(1000*abs(filtered-actual))
            }
            report[if (moving) "depthMoveMm" else "depthRestMm"] = errors.average()
        }
        for (hz in intArrayOf(15,30)) {
            val r = Rig()
            var prev = 0f
            var travel = 0f
            var peak = 0f
            var x0 = 0f
            var lastDown = false
            fun run(sample:Int) {
                val ms = (sample*1000.0/hz).roundToInt()
                val closed = ms%1000 in 250..739
                val gap = if (closed) .012f else .069f
                r.frame(ms,pose(ms,gap=gap,reach=if(closed)1.47f else 1.8f))
                if (r.right.pressed) {
                    val at = -r.right.dir.x/r.right.dir.z*450f
                    if (!lastDown) { x0 = at; prev = at }
                    travel += abs(at-prev)
                    peak = maxOf(peak,abs(at-x0))
                    prev = at
                }
                lastDown = r.right.pressed
            }
            for (i in 0..5*hz) run(i)
            report["heldDriftMm$hz"]=peak
            report["heldTravelMm$hz"]=travel
            report["starts$hz"]=r.edges
        }
        return report
    }
}
