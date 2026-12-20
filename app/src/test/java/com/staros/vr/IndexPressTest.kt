package com.staros.vr

import com.staros.vr.InteractionReplay.Rig
import com.staros.vr.InteractionReplay.pose
import com.staros.vr.input.*
import com.staros.vr.vr.Vec3
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class IndexPressTest {
    // Only the index joints advance. Neither the thumb nor the wrist moves.
    private fun index(m:Int,advance:Float,other:Float=.92f,right:Boolean=true) =
        pose(m,depth=.45f,gap=.068f,reach=1.74f,other=other,right=right).also { h ->
            for(i in 6..8) h.points[i].z-=advance*(i-5)/3f
        }

    @Test fun independentIndexCanPressRepeatAndRestOnTheSameButton() {
        var failures=0
        var count=0
        for(step in listOf(16,33,50,67,100)) for(surface in listOf(null,.80f,.54f,.44f))
            for(profile in HandResponse.entries) for(other in listOf(.95f,1.37f)) {
                val r=Rig(surface)
                r.input.response=profile
                for(m in 0..2950 step step) {
                    val t=m%1500
                    val advance=.020f*minOf((t-410)/120f,(1150-t)/100f).coerceIn(0f,1f)
                    r.frame(m,index(m,advance,other))
                }
                count++
                if(r.edges!=2 || r.right.pressed) failures++
            }
        println("index failures=$failures/$count")
        assertEquals(0,failures)
    }

    @Test fun hoverLateralMotionSingleSpikeOpenPalmAndDropoutCannotPress() {
        for (case in 0..6) {
            val r=Rig()
            for (m in 0..1600 step 25) {
                val advance=when(case) {
                    0 -> .004f*sin(m*.02f)
                    1 -> if(m==500).04f else 0f
                    2 -> if(m==375)-.04f else 0f
                    3 -> 0f
                    else -> if(m>=500).021f else 0f
                }
                val h=index(m,advance,if(case==4)1.75f else .95f)
                if(case==3)h.points[8].x+=.039f*sin(m*.02f)
                if(case==5 && m in 475..525) h.reliable=false
                if(case==6 && m>=525)r.frame(m,repeat=true) else r.frame(m,h)
            }
            assertEquals("case $case",0,r.edges)
        }
    }

    @Test fun cursorIsAtIndexAndNotAtTheThumbMidpointForAPoint() {
        val r=Rig()
        for(m in 0..600 step 30) {
            val h=index(m,if(m>360).02f else 0f)
            r.frame(m,h)
            if(m in 240..360 || r.right.pressesBegun>0)
                assertTrue((r.right.dir-Vec3(-.029f,0f,-.45f).normalized()).length()<.009f)
        }
        assertEquals(1,r.taps)
    }
}
