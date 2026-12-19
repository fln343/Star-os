package com.staros.vr

import com.staros.vr.input.*
import com.staros.vr.vr.*
import org.junit.Assert.*
import org.junit.Test

class MotionQualityTest {
    @Test fun filterAndGestureReplayMeetThe103BaselineOnAdditionalMovementPaths() {
        val report = MotionReplay.run()
        fun metric(name: String) = report.getValue(name).toDouble()
        for ((rate, limits) in listOf(15 to listOf(.60,63.87,77.72,132.08),
                                       24 to listOf(.61,44.24,45.81,108.60),
                                       30 to listOf(.68,41.75,42.43,89.92))) {
            for ((index,label) in listOf("rest","smooth","turn","lost").withIndex()) {
                val key = label+rate
                assertTrue("$key mean error",metric(key+"MaeMm") < limits[index])
                assertTrue("$key motion bound",metric(key+"MaxStepMm") <= 100.0)
                for (k in listOf("Blank","Edges","Flicker"))
                    assertEquals(key+k,0.0,metric(key+k),0.0)
            }
        }
        assertTrue(metric("depthRestMm") < .925)
        assertTrue(metric("depthMoveMm") < 15)
        for (hz in listOf(15,30)) {
            assertEquals(5.0,metric("starts$hz"),0.0)
            assertTrue(metric("heldDriftMm$hz") < 1)
        }
    }

    @Test fun accelerationDoesNotRunAwayWhenAFastHandDisappears() {
        val l=HandMath.Lead()
        val start=2_000_000_000L
        val t=33_333_333L
        repeat(6) { i -> l.observe(Vec3(.009f*i*i,i*.005f,-.45f),start+t*i) }
        val early=Vec3()
        val late=Vec3()
        l.offset(start+t*5+81_000_000L,early)
        l.offset(start+t*5+599_000_000L,late)
        assertTrue(early.length() in .03f.. .09001f)
        assertEquals(early,late)
        l.reset()
        l.offset(start+t*20,late)
        assertEquals(Vec3(),late)
    }

    @Test fun staleRecoveryCannotRepressOrCompleteOnADifferentTarget() {
        val r = InteractionReplay.Rig()
        for (ms in 0..450 step 30) r.frame(ms,InteractionReplay.pose(ms,gap=if (ms<200) .071f else .012f,reach=1.5f))
        assertTrue(r.right.pressed)
        r.right.mode=Pointer.Mode.TOUCH
        r.right.wasPressed=true
        for (ms in 480..880 step 30) r.frame(ms)
        assertTrue(r.right.cancelled)
        for (ms in 900..1200 step 30)
            r.frame(ms,InteractionReplay.pose(ms,x=.18f,gap=.011f,reach=1.5f))
        assertEquals(1,r.edges)
        assertFalse(r.right.pressed)
        assertFalse(r.right.active && r.right.touching)
    }

    @Test fun repeatedUnknownClockFramesAndDeliveryStallsCannotPretendToBeFresh() {
        val clock = CaptureClock()
        val now = 20_000_000_000L
        val stamp = 4_000_000_000L
        assertEquals(now-HeadHistory.TYPICAL_PICTURE_AGE_NS,clock.capture(stamp,now,false,0))
        assertEquals(0L,clock.capture(stamp,now+32_000_000L,false,0))
        val arrival = now+250_000_000L
        val queued = clock.capture(stamp+33_000_000L,arrival,false,0)
        assertTrue(arrival-queued > HandInput.INPUT_NS)
        val real = CaptureClock().capture(now-20_000_000L,now,true,12_000_000L)
        assertEquals(now-14_000_000L,real)
    }

    @Test fun actualOcclusionSequenceDoesNotEnterPinchOrBlockGradualClosure() {
        val gate=HandConfidence.FingerEvidence()
        // Depth, index reach and tip separation from the Android CPU cover replay.
        val base=InteractionReplay.pose(0,gap=.0848f,reach=1.794f,other=.82f,raw=.7714f)
        val gaps=floatArrayOf(.0262f,.0234f,.0334f,.0240f,.0188f,.0266f,.0212f)
        val reach=floatArrayOf(1.351f,1.28f,1.43f,1.292f,1.184f,1.330f,1.252f)
        for (i in gaps.indices) {
            val p=InteractionReplay.pose(34*(i+1),gap=gaps[i],reach=reach[i],other=.82f,raw=.791f+.007f*i)
            assertFalse(gate.usable(base,p))
        }
        var last = InteractionReplay.pose(272,gap=.085f,reach=1.8f,other=.84f,raw=.78f)
        assertTrue(gate.usable(base,last))
        val r=InteractionReplay.Rig()
        for (i in 0..16) {
            val step=(i-5).coerceIn(0,6)
            val p=InteractionReplay.pose(305+i*33,gap=.085f-.012f*step,reach=1.8f-.069f*step,other=.84f,raw=.78f)
            p.reliable=gate.usable(last,p)
            assertTrue(p.reliable)
            r.frame(305+i*33,p)
            last=p
        }
        assertTrue(r.right.pressed)
        assertEquals(1,r.edges)
    }

    @Test fun movementInsideAClosedPinchDoesNotImitateScrolling() {
        val r=InteractionReplay.Rig()
        for (ms in 0..300 step 30) r.frame(ms,InteractionReplay.pose(ms))
        var start:Vec3? = null
        for (ms in 330..960 step 30) {
            val p=InteractionReplay.pose(ms,gap=if (ms==630) .060f else .011f,reach=1.4f)
            p.points[8].y += .008f*kotlin.math.sin(ms*.021f)
            r.frame(ms,p)
            if (r.right.pressed) {
                if (start==null) start=r.right.dir.copy3()
                assertEquals(0f,(r.right.dir-start).length(),.00001f)
            }
        }
        assertEquals(1,r.edges)
    }
}
