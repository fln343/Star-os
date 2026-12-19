package com.staros.vr

import com.staros.vr.input.*
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import kotlin.math.*

/**
 * Identical synthetic landmarks and camera/render clocks for 103, 104 and 105.
 * Scores pointer edges; UI delivery and optical detection are tested separately.
 * Uses metres, 30 Hz captures unless otherwise noted. No real user data.
 */
object InteractionReplay {
    private fun ns(ms: Int) = (10_000L + ms) * 1_000_000L
    class Rig(var surface: Float? = null) {
        val left = Pointer(Pointer.Kind.LEFT_HAND)
        val right = Pointer(Pointer.Kind.RIGHT_HAND)
        val input = HandInput(left, right) { _, _ -> surface }
        var taps = 0
        var downs = 0
        var ups = 0
        var palms = 0
        var firstDown = -1
        var lastNow = -1
        var results: List<HandPose> = emptyList()
        private var held = false
        private var begun = 0
        val edges get() = downs + taps
        init { input.onPalmUp = { palms++ } }

        fun frame(ms: Int, pose: HandPose? = null, repeat: Boolean = false) {
            if (!repeat) results = listOfNotNull(pose)
            input.advance(results, Vec3(), Quat(), if (lastNow == -1) .016f else ((ms-lastNow)/1000f).coerceIn(.001f,.05f), ns(ms))
            lastNow = ms
            when (PressEdge.of(right.pressed, held, right.pressesBegun, begun)) {
                PressEdge.Kind.PRESS -> { downs++; if (firstDown < 0) firstDown = ms }
                PressEdge.Kind.TAP -> { taps++; if (firstDown < 0) firstDown = ms }
                PressEdge.Kind.RELEASE -> ups++
                else -> Unit
            }
            held = right.pressed
            begun = right.pressesBegun
        }
    }
    fun pose(ms: Int, x: Float = 0f, depth: Float = .45f, gap: Float = .074f,
             reach: Float = 1.8f, other: Float = 1.72f, raw: Float = depth, right: Boolean = true): HandPose =
        HandPose(right).apply {
            timeNs = ns(ms)
            pinchGap = gap
            this.reach.fill(other)
            this.reach[0] = reach
            rawDepth = raw
            val sign = if (right) 1 else -1
            for (j in points.indices) {
                val f = (j - 1) / 4
                val k = (j - 1) % 4
                val px = when {
                    j==0 -> 0f
                    f==0 -> -.025f - .012f*k
                    else -> -.029f+.020f*(f-1)
                }
                val py = when {
                    j==0 -> -.14f
                    f==0 -> -.10f + k*.018f
                    else -> -.072f + k*.024f
                }
                points[j].set(Vec3(x+px*sign,py,-depth))
            }
            points[4].x = points[8].x - sign*gap
            points[4].y = points[8].y
        }

    fun run(): Map<String, Number> {
        val out = linkedMapOf<String, Number>()
        fun trial(name: String, r: Rig = Rig(), build: Rig.()-> Unit) {
            r.build()
            out[name] = r.edges
        }
        trial("briefCurl280ms") {
            for (m in 0..660 step 20) frame(m, if (m in 200..460) pose(m,reach=.82f,other=.84f) else pose(m))
        }
        trial("curlThenSilent180ms") {
            for (m in 0..340 step 20) frame(m, if (m>=200) pose(m,reach=.82f,other=.84f) else pose(m))
            for (m in 360..520 step 20) frame(m,repeat=true)
        }
        trial("singleFramePinch") {
            for (m in 0..660 step 33) frame(m,if(m==330) pose(m,gap=.012f,reach=1.5f) else pose(m))
        }
        trial("pinchBadOpenFrame") {
            for (m in 0..990 step 33) frame(m,if(m in 264..726 && m!=462) pose(m,gap=.013f,reach=1.45f) else pose(m))
        }
        trial("lostClosedReentry") {
            for (m in 0..1452 step 33) frame(m,when(m) {
                in 297..990 -> null
                in 991..1254 -> pose(m,gap=.011f,reach=1.4f)
                else -> pose(m)
            })
        }
        trial("startBehindSurface",Rig(.44f)) {
            for (m in 0..495 step 33) frame(m,pose(m,depth=.45f))
        }
        trial("predictedOnlyContact",Rig(.47f)) {
            for (m in 0..231 step 33) frame(m,pose(m,depth=.348f,raw=.35f))
            for (i in 1..3) frame(231+i*33,pose(231+i*33,depth=.348f+i*.038f,raw=.35f))
            for (m in 341..517 step 11) frame(m,repeat=true)
        }
        trial("openHandReach") {
            for (m in 0..627 step 33) frame(m,pose(m,depth=.43f+((m-198)/330f).coerceIn(0f,1f)*.095f))
        }
        trial("straightenOnceFromFist") {
            for (m in 0..660 step 33) frame(m,when(m) {
                in 231..330 -> pose(m,reach=.92f,other=.94f)
                in 331..528 -> pose(m,other=.94f)
                else -> pose(m)
            })
        }
        trial("lateNewPinch") {
            for(m in 0..330 step 33) frame(m,pose(m))
            frame(528,pose(363,gap=.011f,reach=1.34f))
            frame(561,pose(396,gap=.011f,reach=1.34f))
        }
        trial("deliberatePush") {
            for(m in 0..891 step 33) frame(m,pose(m,depth=.45f+((m-330)/132f).coerceIn(0f,1f)*.059f,other=.94f))
        }
        trial("deliberateFlick") {
            for (m in 0..825 step 33) frame(m,pose(m,reach=if(m in 297..396) 1.05f else 1.8f,other=.89f))
        }
        trial("deliberateTouch",Rig(.47f)) {
            for(m in 0..1155 step 33) {
                val d = (.395f + .108f*minOf(1f,(m-231)/231f,(1056-m)/198f).coerceAtLeast(0f))
                frame(m,pose(m,depth=d,other=.96f))
            }
        }
        val grab = Rig()
        for (m in 0..1200 step 20) grab.frame(m,if(m in 300..880) pose(m, reach=.91f,other=.95f) else pose(m))
        out["sustainedGrab"] = grab.edges
        out["grabLatencyMs"] = grab.firstDown - 300
        for (hz in listOf(10,15,20,25,30)) {
            val r = Rig()
            for (i in 0..(hz*10)) {
                val m = (i*1000.0/hz).roundToInt()
                val closed = m%1000 in 300..559
                r.frame(m,if (closed) pose(m,gap=.014f,reach=1.47f) else pose(m))
            }
            out["pinchesAt"+hz] = r.edges
            out["releasesAt"+hz] = r.ups
            out["firstPinchMsAt"+hz] = r.firstDown-300
        }
        // 30 Hz time-stamped measurements, shown at 60 Hz with ~50 ms pipeline delay.
        fun motion(name: String, x: (Int)->Float) {
            val r = Rig()
            val errors = ArrayList<Float>()
            var lost=0
            var flickers=0
            var before=0f
            var blur=0
            for(i in 0..360) {
                val now=(i*1000.0/60).roundToInt()
                val t=now-50
                val miss = t in 1020..1170 || t in 1990..2305 || t in 3570..3750
                if(i%2==0) {
                    if(miss) blur++
                    r.frame(now,if(miss) null else pose(t,x=x(t)))
                } else r.frame(now,repeat=true)
                val p = r.input.visible.firstOrNull()
                if (now>=300) {
                    if (p==null) lost++
                    val a=p?.alpha?:0f
                    if(abs(before-a)>.35f && now>320) flickers++
                    if(p!=null && !miss && t !in 1171..1310 && t !in 2306..2460 && t !in 3751..3900)
                        errors+=abs(p.points[0].x-(if (name=="stationary") 0f else x(now)))*1000
                    before=a
                }
            }
            out[name+"InputMissFrames"]=blur
            out[name+"BlankRenders"]=lost
            out[name+"AlphaJumps"]=flickers
            out[name+"MeanAbsErrorMm"]=errors.average()
            out[name+"P95ErrorMm"]=errors.sorted()[(errors.size*.95).toInt()]
            out[name+"SpuriousEdges"]=r.edges
        }
        motion("rapid") { .193f*sin(it*.0098f) }
        motion("stationary") { if(it%67<34) .002f else -.002f }
        return out
    }
    @JvmStatic fun main(args: Array<String>) { (run()+MotionReplay.run()).forEach { (k,v) -> println("$k=$v") } }
}
