package com.staros.vr

import com.staros.vr.InteractionReplay.Rig
import com.staros.vr.InteractionReplay.pose
import com.staros.vr.input.*
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import org.junit.Assert.*
import org.junit.Test

class HandIntentTest {
    private fun closed(m:Int, x:Float=0f) = pose(m,x=x,gap=.012f,reach=1.4f)

    @Test fun negativeControlsAndPositiveGestures() {
        val results=InteractionReplay.run()
        for (name in listOf("briefCurl280ms","curlThenSilent180ms","singleFramePinch","lostClosedReentry",
            "startBehindSurface","predictedOnlyContact","openHandReach","straightenOnceFromFist","lateNewPinch",
            "rapidSpuriousEdges","stationarySpuriousEdges")) assertEquals(name,0,results[name])
        for (name in listOf("pinchBadOpenFrame","deliberatePush","deliberateFlick","deliberateTouch","sustainedGrab"))
            assertEquals(name,1,results[name])
        for(hz in listOf(10,15,20,25,30)) {
            assertEquals("press at $hz",10,results["pinchesAt$hz"])
            assertEquals("release at $hz",10,results["releasesAt$hz"])
            assertTrue(results.getValue("firstPinchMsAt$hz").toInt() <= 105)
        }
    }

    @Test fun repeatedOrDelayedResultCannotArmMenuOrClick() {
        val r=Rig()
        for (m in 0..240 step 20) r.frame(m,pose(m))
        r.frame(260,closed(260))
        for (m in 270..1400 step 10) r.frame(m,repeat=true)
        assertEquals(0,r.edges)
        for (m in 1420..1520 step 20) r.frame(m,closed(m-172))
        assertEquals(0,r.edges)
        assertEquals(0,r.palms)
        assertFalse(r.right.active)
    }

    @Test fun rotatingAnOpenPalmDoesNotPressOrOpenAMenuFromAnOldFrame() {
        val r=Rig()
        r.input.palmMs=300L
        fun palm(m:Int) = pose(m).also { p ->
            p.points[4].x-=.025f
            val turn=Quat.axisAngle(1f,0f,0f,1.5707964f)
            p.points.forEach { it.set(turn.rotate(it)) }
        }
        for(m in 0..250 step 25) r.frame(m,palm(m))
        for(m in 260..780 step 10) r.frame(m,repeat=true)
        assertEquals(0,r.palms)
        for (m in 800..1800 step 25) r.frame(m,palm(m))
        assertEquals(1,r.palms)
        assertEquals(0,r.edges)
    }

    @Test fun lostScreenContactCancelsInsteadOfClickingOnRelease() {
        val r=Rig()
        for(m in 0..400 step 20) r.frame(m,if(m<200)pose(m) else closed(m))
        assertTrue(r.right.pressed)
        r.right.mode=Pointer.Mode.TOUCH
        r.right.wasPressed=true
        for(m in 420..640 step 20) r.frame(m)
        assertFalse(r.right.active)
        assertTrue(r.right.cancelled)
        for(m in 660..900 step 20) r.frame(m,closed(m))
        assertFalse(r.right.pressed)
        assertEquals(1,r.downs)
    }

    @Test fun dragRetainsOwnershipOnOneBadLandmarkAndLetsGoOnce() {
        val r=Rig()
        for(m in 0..240 step 20) r.frame(m,pose(m))
        for(m in 260..900 step 20) {
            val x=(m-260)*.00018f
            r.frame(m,if(m==480)pose(m,x) else closed(m,x))
            if(m>=320) assertTrue("drag $m",r.right.pressed)
        }
        assertTrue("drag follows motion",r.right.dir.x>.075f)
        for(m in 920..1200 step 20) r.frame(m,pose(m,.115f))
        assertEquals(1,r.downs)
        assertEquals(1,r.ups)
        assertEquals(0,r.taps)
    }

    @Test fun simultaneousHandsResizeWithoutReclassifyingFingerSamples() {
        val r=Rig()
        var span=0f
        for(m in 0..900 step 30) {
            val x=.08f+maxOf(m-420,0)*.00022f
            val p=listOf(false,true).map { right ->
                pose(m,x=if(right)x else -x, right=right,
                    gap=if(m>=240).013f else .071f,reach=if(m>=240)1.46f else 1.72f)
            }
            r.input.advance(p,Vec3(),Quat(),.03f,p.first().timeNs)
            if(m>=360) {
                assertTrue(r.left.pressed && r.right.pressed)
                assertFalse(r.left.touching || r.right.touching)
                val next=TwoHands.span(Vec3(),r.left.pinchPoint!!,r.right.pinchPoint!!)
                assertTrue(next>=span-.005f)
                span=next
            }
        }
        assertTrue(span>.5f)
    }

    @Test fun unreliableObservationsArentPermissionToClick() {
        val r=Rig()
        for (m in 0..320 step 20) r.frame(m,pose(m))
        for (m in 340..800 step 20) r.frame(m,closed(m).apply { reliable=false })
        assertEquals(0,r.edges)
        assertFalse(r.right.active)
        assertEquals(1,r.input.visible.size)
    }

    @Test fun measuredTouchNeedsApproachAndCannotBeReplayedWhileBehindScreen() {
        val r=Rig(.47f)
        for (m in 0..1400 step 20) {
            val depth=if(m<300) .42f else if(m<530) .42f+(m-300)*.00037f else .505f
            r.frame(m,pose(m,depth=depth,other=.9f))
        }
        assertEquals(1,r.edges)
        assertTrue(r.right.touching && r.right.pressed)
        r.surface=null
        r.frame(1420,pose(1420,depth=.505f,other=.9f))
        assertTrue(r.right.cancelled)
        r.surface=.47f
        for (m in 1440..1860 step 20) r.frame(m,pose(m,depth=.505f,other=.9f))
        assertEquals(1,r.edges)
    }
}
