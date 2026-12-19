package com.staros.vr

import com.staros.vr.input.*
import com.staros.vr.vr.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class FastMotionTest {
    private fun time(i: Int) = 2_000_000_000L + i*1_000_000L
    private fun hand(x: Float, right: Boolean, ms: Int = 0, angle: Float = 0f): HandPose {
        val h = HandPose(right)
        h.timeNs = time(ms)
        val q = Quat.axisAngle(0f,0f,1f,angle)
        for (i in 0..20) {
            val col = if (i == 0) 0f else (i-1)/4 - 2.5f
            val dx = col * if (right) .019f else -.019f
            val y = if (i == 0) -.08f else (i-1)%4*.024f
            h.points[i].set(q.rotate(Vec3(dx,y,0f)) + Vec3(x,0f,-.44f))
        }
        return h
    }

    @Test fun rejectBadSamplesAndHysteresisExpiresWithoutStrongEvidence() {
        val g = HandConfidence()
        val p = Vec3(0f,0f,-.4f)
        assertEquals(HandConfidence.Use.REJECT, g.accept(.62f,p,time(0),0f))
        assertEquals(HandConfidence.Use.FULL, g.accept(.92f,p,time(33),0f))
        assertEquals(HandConfidence.Use.REJECT, g.accept(.44f,p,time(64),.1f))
        assertEquals(HandConfidence.Use.POSITION, g.accept(.44f,p,time(65),1.5f))
        assertEquals(HandConfidence.Use.REJECT, g.accept(.96f,Vec3(.7f,0f,-.4f),time(98),1.5f))
        assertEquals(HandConfidence.Use.POSITION, g.accept(.6f,p,time(190),1.5f))
        assertEquals(HandConfidence.Use.REJECT, g.accept(.6f,p,time(225),1.5f))
        assertEquals(HandConfidence.Use.FULL, g.accept(.99f,p,time(256),1f))
        assertEquals(HandConfidence.Use.REJECT, g.accept(.99f,p,time(250),1f))
        assertEquals(HandConfidence.Use.REJECT, g.accept(Float.NaN,p,time(289),1f))
    }

    @Test fun noGhostAfterFastLabelFlipsOrReversalsAt15Hz() {
        val tracks = HandSides.Tracks()
        for ((i,x) in listOf(-.30f,-.12f,.06f,.24f,.08f,-.10f,-.28f,-.10f).withIndex()) {
            val ids = tracks.match(listOf(hand(x,true).points),listOf(i==0),
                time(67*i),floatArrayOf(.91f),floatArrayOf(.57f))
            assertEquals("step $i", 1,ids[0])
        }
        assertEquals(0, tracks.match(listOf(hand(.31f,false).points),listOf(false),time(1500))[0])
    }

    @Test fun twoRapidHandsCrossRotateAndReverseOrderWithOneSideBrieflyHidden() {
        val tracks = HandSides.Tracks()
        for (i in 0..48) {
            val x = .22f * sin(i*.32f-1.1f)
            val a = hand(x,false, angle = .85f*sin(i*.16f))
            val b = hand(-x,true, angle = -.70f*sin(i*.14f))
            val both = if (i%2==0) listOf(a,b) else listOf(b,a)
            val shown = if (i in 12..13 || i == 33) listOf(a) else both
            val labels = shown.map { it.right xor (i in 3..5 || i in 31..34 || i%9==2) }
            val ids = tracks.match(shown.map { it.points }, labels,time(i*33),certainty=floatArrayOf(.63f,.66f))
            assertArrayEquals("frame $i", shown.map { if (it.right) 1 else 0 }.toIntArray(),ids)
        }
    }

    @Test fun preferReliableTwinAndDoNotMergeOpposingPalms() {
        val tracks = HandSides.Tracks()
        val twin = hand(.004f,true)
        val h = hand(.0f,true)
        assertArrayEquals(intArrayOf(-1,1), tracks.match(listOf(twin.points,h.points),listOf(true,true),
            time(0),floatArrayOf(.53f,.96f)))
        assertArrayEquals(intArrayOf(1,0),tracks.match(listOf(h.points,hand(.0f,false).points),
            listOf(true,false),time(34)))
    }

    @Test fun gapBetweenRendersAndPartiallyVisiblePinchCannotPress() {
        val p = Pointer(Pointer.Kind.RIGHT_HAND)
        val input = HandInput(Pointer(Pointer.Kind.LEFT_HAND),p) { _,_ -> null }
        val stream = HandStream()
        fun push(i: Int, pinched: Boolean, reliable: Boolean = true) {
            val list = listOf(hand(.1f,true,i).apply { pinchGap = if (pinched) .009f else .065f; this.reliable = reliable })
            stream.record(list,time(i))
            input.advance(list, Vec3(), Quat(), .016f,time(i+15))
        }
        push(0,false); push(33,false); push(66,true)
        stream.record(emptyList(),time(99)) // GL missed the empty result
        push(132,true)
        assertFalse(p.pressed)
        assertEquals(1L,stream.dropouts)
        assertEquals(33f,stream.lastRecoveryMs,.001f)
        for (i in 166..365 step 33) { push(i,true,false); assertFalse(p.pressed) }
        for (i in 400..550 step 33) { push(i,true); assertFalse(p.pressed) }
        assertEquals(0,p.pressesBegun)
        push(600,false); push(633,false); push(666,true); push(699,true)
        assertTrue(p.pressed)
    }

    @Test fun measurePerSideGapsWhileTheOtherHandNeverLeaves() {
        val s = HandStream()
        val l = hand(-.1f,false)
        val r = hand(.1f,true)
        s.record(listOf(l,r),time(0))
        s.record(listOf(r),time(33))
        s.record(listOf(r),time(66))
        s.record(listOf(r,l),time(99))
        assertEquals(1L,s.dropouts)
        assertEquals(1L,s.recovered)
        assertEquals(2L,s.missedResults)
        assertEquals(66f,s.lastRecoveryMs,0f)
        assertEquals(1L,l.segment)
        assertEquals(0L,r.segment)
    }

    @Test fun oneIsolatedDetectionNeverBecomesAnOpaqueGhost() {
        val p = Pointer(Pointer.Kind.RIGHT_HAND)
        val input = HandInput(Pointer(Pointer.Kind.LEFT_HAND),p) { _,_ -> null }
        val x = listOf(hand(0f,true))
        for (m in 0..300 step 16) {
            input.advance(if (m<32) x else emptyList(),Vec3(),Quat(),.016f,time(m))
            assertTrue((input.visible.firstOrNull()?.alpha ?: 0f) <= .4f)
            assertFalse(p.pressed)
        }
        assertTrue(input.visible.isEmpty())
    }

    @Test fun naturalFadeIsMonotoneAndReentryCannotSpikeAlpha() {
        val input = HandInput(Pointer(Pointer.Kind.LEFT_HAND),Pointer(Pointer.Kind.RIGHT_HAND)) { _,_ -> null }
        var prev = 0f
        for (m in 0..1120 step 16) {
            val x = if (m<160 || m>=660) listOf(hand(.1f,true,m)) else emptyList()
            input.advance(x,Vec3(),Quat(),.016f,time(m))
            val a = input.visible.firstOrNull()?.alpha ?: 0f
            if (m in 180..659) assertTrue(a <= prev)
            if (m in 190..360) assertEquals(1f,a,0f)
            assertTrue(abs(a-prev) <= .32f)
            prev = a
        }
        assertEquals(1f,prev,0f)
    }

    @Test fun oneWorkerFailureNeverDemotesTheDelegate() {
        val d = DelegateHealth()
        repeat(4) { assertFalse(d.failed(true)); d.completed() }
        assertFalse(d.failed(true))
        assertTrue(d.failed(true))
        repeat(4) { assertFalse(d.failed(false)) }
    }

    @Test fun validateOddPaddedAndTruncatedYuvPlanes() {
        assertTrue(validYuv(5,3,8,8,2,21,13,13))
        assertFalse(validYuv(5,3,8,8,2,21,13,12))
        assertFalse(validYuv(5,3,8,8,2,20,13,13))
        assertFalse(validYuv(640,480,640,320,2,640*480,320*240,320*240))
        assertTrue(validYuv(640,480,640,640,2,640*480,640*240-1,640*240-1))
    }

    @Test fun paceWithJitterAndAvoidABurstOnRecovery() {
        val p = FramePacer()
        for (i in 0..149) {
            val stamp = time(0)+i*33_333_333L + (if (i%2==0) 3_500_000 else -3_500_000)
            assertTrue("frame $i",p.accept(stamp,30))
            assertFalse(p.accept(stamp,30))
        }
        assertTrue(p.accept(time(5280),30))
        assertFalse(p.accept(time(5296),30))
        val high = FramePacer()
        assertEquals(60,(0..119).count { high.accept(time(0)+it*16_666_667L,30) })
    }

    @Test fun useOnlyExposureMatchingTheActualYuvFrame() {
        val h = ExposureHistory()
        h.add(time(12),8_000_000L)
        h.add(time(45),16_000_000L)
        assertEquals(8_000_000L,h.forFrame(time(12)))
        assertEquals(0L,h.forFrame(time(13)))
    }

    @Test fun exposureRequiresRepeatedBrightMotionAndRestoresInTheDark() {
        val m = MotionExposure(.33f,-6)
        fun request(i: Int, light: Int = 125, hot: Boolean = false, shutter: Long = 15_000_000L) =
            m.update(time(i),shutter,400,light,true,hot)
        repeat(8) { assertNull(request(33*it,light=75)) }
        repeat(8) { assertNull(request(300+33*it,hot=true)) }
        repeat(8) { assertNull(request(600+33*it,shutter=6_000_000L)) }
        assertNull(request(1000)); assertNull(request(1033))
        assertEquals(-1,request(1066))
        assertNull(request(1100))
        assertEquals(0,request(1133,light=60))
        repeat(10) { assertNull(request(1200+it*33)) }
        val noBias = MotionExposure(1f,-6)
        repeat(40) { assertNull(noBias.update(time(33*it),16_000_000L,320,120,true,false)) }
    }

    @Test fun cameraChangingOnlyIsoLosesTheExposureHint() {
        val m = MotionExposure(.25f,-4)
        val changes = (0..180).mapNotNull { m.update(time(it*33),16_000_000L,300,129,true,false) }
        assertEquals(listOf(-1,0),changes)
    }
}
