package com.staros.vr

import com.staros.vr.InteractionReplay.Rig
import com.staros.vr.InteractionReplay.pose
import com.staros.vr.input.HandResponse
import org.junit.Assert.*
import org.junit.Test

class ButtonReachTest {
    private fun trial(surface:Float?, other:Float, gap:Float, step:Int,
                      response:HandResponse, end:Float=.495f, noisy:Boolean=false): Rig {
        val r=Rig(surface)
        r.input.response=response
        for (m in 0..1150 step step) {
            val progress=minOf((m-375)/120f,(860-m)/140f).coerceIn(0f,1f)
            val d=.45f+(end-.45f)*progress
            val noise=if(noisy && m<140) -.012f else 0f
            r.frame(m,pose(m,depth=d,gap=gap,other=other,raw=d+noise))
        }
        return r
    }

    @Test fun shortForwardPressWorksWhenDepthFallsShortOfButton() {
        for(profile in HandResponse.entries) for(step in listOf(16,33,50,67,100)) {
            val r=trial(.535f,.91f,.069f,step,profile)
            assertEquals("$profile $step",1,r.edges)
            assertFalse(r.right.pressed)
        }
    }

    @Test fun indexCanPointWithRelaxedOtherFingersAndThumb() {
        for(profile in HandResponse.entries) for(step in listOf(16,33,50,67)) {
            val r=trial(null,1.36f,.035f,step,profile)
            assertEquals("$profile $step",1,r.edges)
        }
    }

    @Test fun earlyDepthNoiseDoesNotDisableTheNextDeliberatePush() {
        for(step in listOf(16,33,50,67)) {
            val r=trial(null,.91f,.07f,step,HandResponse.COMFORTABLE,noisy=true)
            assertEquals("step $step",1,r.edges)
        }
    }

    @Test fun slightDepthUnderestimateStillAllowsTouchAndRelease() {
        for(step in listOf(16,33,50,67)) {
            val r=trial(.48f,1.72f,.07f,step,HandResponse.COMFORTABLE,end=.474f)
            assertEquals(1,r.downs)
            assertEquals(1,r.ups)
            assertEquals(0,r.taps)
        }
    }

    @Test fun noClickFromSimplyHoveringOrOneBadDepthSample() {
        for (surface in listOf(.478f,.53f,null)) {
            val r=Rig(surface)
            for (m in 0..1500 step 25)
                r.frame(m,pose(m,depth=.45f,raw=if (m==500) .54f else .45f,other=1.35f))
            assertEquals(0,r.edges)
        }
    }

    @Test fun aSingleSpuriousDepthAtAnyPhaseCannotPressAtLowFrameRates() {
        for(step in listOf(50,67,100)) for (bad in 0..12) for (spike in listOf(.526f,.37f)) {
            val r=Rig()
            for(i in 0..23) r.frame(i*step,pose(i*step,raw=if(i==bad) spike else .45f,other=.9f))
            assertEquals("step=$step bad=$bad",0,r.edges)
        }
    }

    @Test fun aPushThenContactMustNotMakeAnotherPress() {
        val r=Rig(.55f)
        for(m in 0..1600 step 20) {
            val depth=when {
                m<350 -> .45f
                m<500 -> .45f+(m-350)*.00035f
                m<830 -> .503f
                m<1050 -> .503f+(m-830)*.0003f
                m<1280 -> .569f
                else -> .45f
            }
            r.frame(m,pose(m,depth=depth,other=.91f))
        }
        assertTrue("press should arrive before reaching the surface",r.firstDown in 350..740)
        assertEquals(1,r.edges)
    }
}
