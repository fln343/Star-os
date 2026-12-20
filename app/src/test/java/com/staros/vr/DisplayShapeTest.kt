package com.staros.vr

import com.staros.vr.InteractionReplay.Rig
import com.staros.vr.InteractionReplay.pose
import com.staros.vr.input.HandMath
import com.staros.vr.vr.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class DisplayShapeTest {
    private fun turned(m:Int,angle:Float) = pose(m).also { h ->
        val origin=HandMath.palmCentre(h.points)
        val rotation=Quat.axisAngle(0f,1f,0f,angle)
        for(p in h.points) p.set(origin+rotation.rotate(p-origin))
    }

    @Test fun oneInvertedPalmAndACollapsedPalmDoNotBreakTheHand() {
        val r=Rig()
        for(m in 0..780 step 30) {
            val p=turned(m,if(m==300)3.12f else 0f)
            if(m==510) for(i in 1..20)p.points[i].x=0f
            r.frame(m,p)
            val pts=r.input.visible.single().points
            assertTrue("knuckle order at $m",pts[17].x-pts[5].x>.045f)
        }
        assertEquals(0,r.edges)
    }

    @Test fun realTurnUsesARigidPalmInsteadOfShrinkingThroughTheCentre() {
        val r=Rig()
        var previous:Vec3?=null
        for(m in 0..790 step 10) {
            if(m%50==0) r.frame(m,turned(m,if(m<300)0f else 2.72f)) else r.frame(m,repeat=true)
            val pts=r.input.visible.single().points
            val axis=pts[17]-pts[5]
            assertEquals(.06f,axis.length(),.004f)
            if(previous!=null) assertTrue("single step at $m",previous.dot(axis.normalized())>.94f)
            previous=axis.normalized()
        }
        assertTrue(previous!!.x < -.83f)
        assertEquals(0,r.edges)
    }

    @Test fun repeatedRedrawsDoNotAccumulateFingerPrediction() {
        val r=Rig()
        for (m in 0..300 step 30) r.frame(m,pose(m))
        val hand=pose(330)
        hand.points[8].x+=.026f
        val measured=hand.points[8].x
        r.frame(330,hand)
        for (m in 335..560 step 5) {
            r.frame(m,repeat=true)
            val tip=r.input.visible.single().points[8]
            assertTrue("overshoot at $m: ${tip.x-measured}",tip.x-measured<=.01201f)
        }
        assertEquals(0,r.edges)
    }

    @Test fun thumbAndIndexFollowWithoutFiringWhenThePalmStops() {
        for(display in listOf(60,90)) for(hz in listOf(15,30)) {
            val r=Rig()
            var last=0f
            var biggest=0f
            var stopped=0
            var next=0
            for(frame in 0..display*9) {
                val now=(frame*1000.0/display).roundToInt()
                val capture=(next*1000.0/hz).roundToInt()
                fun x(m:Int)=.038f*sin(m*.011f)
                if(capture+55<=now) {
                    val p=pose(capture)
                    val noise=.0013f*sin(next*2.32f)+.0009f*sin(next*1.334f)
                    p.points[8].x+=x(capture)+noise
                    r.frame(now,p);next++
                } else r.frame(now,repeat=true)
                val tip=r.input.visible.firstOrNull()?.points?.get(8)?.x ?: continue
                if(now>500) {
                    biggest=max(biggest,abs(tip-last))
                    if(abs(x(now)-x(((frame-1)*1000.0/display).roundToInt()))>.003f && abs(tip-last)<.0005f)stopped++
                }
                last=tip
            }
            println("finger display=$display hz=$hz stopped=$stopped biggest=$biggest")
            assertTrue("stalls $stopped at $hz/$display",stopped < if(display==60) 40 else 65)
            assertTrue("finger jumped $biggest at $hz/$display",biggest < .022f)
            assertEquals(0,r.edges)
        }
    }
}
