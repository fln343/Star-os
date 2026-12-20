package com.staros.vr

import com.staros.vr.InteractionReplay.Rig
import com.staros.vr.InteractionReplay.pose
import com.staros.vr.input.*
import com.staros.vr.vr.*
import org.junit.Assert.*
import org.junit.Test

class TrackingContinuityTest {
    @Test fun foldingIntoAGripWithHiddenThumbDoesNotPressAButton() {
        for (profile in HandResponse.entries) for (step in listOf(16,33,50,67,100)) {
            val r=Rig()
            r.input.response=profile
            var grabs=0
            for (m in 0..1750 step step) {
                val p=when(m) {
                    in 350..469 -> pose(m,gap=.012f,reach=1.21f,other=.89f)
                    in 470..1230 -> pose(m,gap=.011f,reach=.85f,other=.83f)
                    else -> pose(m)
                }
                r.frame(m,p)
                if(r.right.fist) grabs++
                assertFalse("pinch while making a fist at $m/$step",r.right.pressed && !r.right.fist)
            }
            assertTrue(grabs>0)
            assertEquals(1,r.edges)
            assertEquals(1,r.ups)
        }
    }

    @Test fun contactBounceAndWithdrawalHaveExactlyOneEdgePerApproach() {
        for (profile in HandResponse.entries) for (hz in listOf(10,15,20,25,30,60)) {
            val r=Rig(.42f)
            r.input.response=profile
            for (i in 0..hz*10) {
                val m = i*1000/hz
                val d = when(m%1000) {
                    in 250..449 -> minOf(.449f,.36f+((m%1000)-249)*.0017f)
                    in 450..699 -> if(i%2==0) .415f else .428f
                    else -> .36f
                }
                r.frame(m,pose(m,depth=d))
            }
            assertEquals("contacts $profile at $hz",10,r.edges)
            assertEquals("releases $profile at $hz",10,r.ups)
        }
    }

    @Test fun quickMeasuredReachIsDifferentFromAJitterSpikeOrSweep() {
        for (profile in HandResponse.entries) for (step in listOf(16, 33, 67)) for (sideways in listOf(false,true)) {
            val r=Rig(.42f)
            r.input.response=profile
            for(i in 0..30) r.frame(i*step,pose(i*step,depth=.36f))
            for(i in 31..55) r.frame(i*step,pose(i*step,depth=.449f,x=if(sideways).09f else 0f))
            // 89 mm in 16 ms is a depth discontinuity. In 67 ms it is a brisk reach.
            assertEquals(if(!sideways && step>=33)1 else 0,r.edges)
        }
    }

    @Test fun interruptPendingContactAndPinchAtEveryPhase() {
        for (profile in HandResponse.entries) for (pinch in listOf(false,true)) for (step in listOf(16,33,67)) {
            val r=Rig(if (pinch) null else .42f)
            r.input.response=profile
            fun active(m:Int)=if(pinch)pose(m,gap=.01f,reach=1.38f) else pose(m,depth=.458f)
            for(i in 0..30) r.frame(i*step,pose(i*step,depth=if(pinch).45f else .36f))
            r.frame(31*step,active(31*step))
            r.frame(32*step)
            for(i in 33..53) r.frame(i*step,active(i*step))
            assertEquals("missing sample $profile $pinch $step",0,r.edges)
            for(i in 54..72) r.frame(i*step,pose(i*step,depth=if(pinch).45f else .36f))
            for(i in 73..90) r.frame(i*step, if(pinch)active(i*step) else
                pose(i*step,depth=minOf(.458f,.36f+(i-72)*step*.00165f)))
            assertEquals("re-arm $profile $pinch $step",1,r.edges)
        }
    }

    @Test fun noTapFromDepthChangeWhileEnteringPoint() {
        for (profile in HandResponse.entries) {
            val r = Rig()
            r.input.response = profile
            for (m in 0..400 step 20) r.frame(m,pose(m))
            for (m in 420..860 step 20)
                r.frame(m,pose(m,other=.93f, raw=if (m <= 440) .44f else .49f))
            assertEquals(profile.name,0,r.edges)
        }
    }

    @Test fun rotatingPalmDoesNotAuthorizeApparentPinch() {
        val r = Rig()
        for (m in 0..300 step 30) r.frame(m,pose(m))
        for (m in 330..480 step 30) {
            val p=pose(m,gap=.01f,reach=1.39f)
            val centre=HandMath.palmCentre(p.points)
            val turn=Quat.axisAngle(0f,1f,0f,(m-300)*.025f)
            p.points.forEach { it.set(centre+turn.rotate(it-centre)) }
            r.frame(m,p)
        }
        assertEquals(0,r.edges)
    }

    @Test fun stalledRendererCannotResumeAnExpiredClick() {
        val r=Rig()
        for (m in 0..300 step 30) r.frame(m,if (m<210) pose(m) else pose(m,gap=.012f,reach=1.35f))
        assertTrue(r.right.pressed)
        r.right.wasPressed=true
        r.right.mode=Pointer.Mode.TOUCH
        r.frame(560,pose(560,gap=.012f,reach=1.35f))
        assertTrue(r.right.cancelled)
        assertFalse(r.right.pressed)
        assertEquals(1,r.edges)
    }

    @Test fun alternatingMissesDoNotKeepRestartingFadeIn() {
        val r=Rig()
        for (m in 0..900 step 30) {
            r.frame(m,if(m%60==0) pose(m) else null)
            if(m>=180) assertEquals(1f,r.input.visible.single().alpha,.001f)
        }
        assertEquals(0,r.edges)
    }

    @Test fun aReversalCanDisagreeWithBothPredictionAndHandedness() {
        val t = HandSides.Tracks()
        for ((i,x) in listOf(-.18f,0f,.18f,-.04f,-.22f).withIndex()) {
            val h=pose(i*67,x=x)
            val ids=t.match(listOf(h.points),listOf(i!=3),h.timeNs,certainty=floatArrayOf(.61f))
            assertEquals("wrong hand at $i",HandSides.RIGHT,ids.single())
        }
    }

    @Test fun confidenceSurvivesABriefSlowdownButDoesNotAuthorizeInput() {
        val q=HandConfidence()
        val x=Vec3()
        assertEquals(HandConfidence.Use.FULL,q.accept(1f,x,1_000_000_000L,1.6f))
        assertEquals(HandConfidence.Use.POSITION,q.accept(.44f,x,1_060_000_000L,.05f))
        assertEquals(HandConfidence.Use.REJECT,q.accept(.44f,x,1_140_000_000L,.05f))
    }

    @Test fun transientDoubleDetectionDoesNotStealIdentityButPersistentPairAppears() {
        val tracks=HandSides.Tracks()
        fun match(m:Int,pair:Boolean):IntArray {
            val hand=pose(m)
            val second=pose(m,x=.025f,depth=.49f)
            val obs=if(pair)listOf(hand.points,second.points) else listOf(hand.points)
            return tracks.match(obs,List(obs.size){ true },hand.timeNs)
        }
        assertArrayEquals(intArrayOf(1),match(0,false))
        assertArrayEquals(intArrayOf(1,-1),match(67,true))
        assertArrayEquals(intArrayOf(1),match(134,false))
        assertArrayEquals(intArrayOf(1,-1),match(201,true))
        assertEquals(setOf(0,1),match(268,true).toSet())
        assertEquals(setOf(0,1),match(335,true).toSet())
    }

    @Test fun aMovingCropCannotSpawnASecondHandFromTwoAmbiguousMatches() {
        val tracks=HandSides.Tracks()
        fun frame(i:Int, pair:Boolean=false, opposite:Boolean=false): IntArray {
            val x = when(i) { 0 -> -.2f; 1 -> -.1f; 2 -> 0f; 3 -> .09f; else -> .16f }
            val h=pose(i*80,x=x,depth=.76f)
            if (!pair) return tracks.match(listOf(h.points),listOf(true),h.timeNs)
            val other=pose(i*80,x=x-.057f,depth=.67f,right=!opposite)
            return tracks.match(listOf(other.points,h.points),listOf(i%2==0 && !opposite,true),
                h.timeNs,floatArrayOf(1f,1f),floatArrayOf(.65f,.99f))
        }
        assertArrayEquals(intArrayOf(1),frame(0))
        assertArrayEquals(intArrayOf(1),frame(1))
        assertArrayEquals(intArrayOf(-1,1),frame(2,true))
        assertArrayEquals(intArrayOf(-1,1),frame(3,true))
        assertArrayEquals(intArrayOf(1),frame(4))
        assertArrayEquals(intArrayOf(0,1),frame(5,true,true))
        assertEquals(setOf(0,1),frame(6,true).toSet())
    }

    @Test fun pictureAgreementDistinguishesOpposingPalmsAndSeparateHands() {
        fun image(right:Boolean,offset:Float):FloatArray {
            val p = pose(0,right=right).points
            return FloatArray(42){ if(it%2==0) p[it/2].x+.5f+offset else p[it/2].y+.5f }
        }
        val a=image(true,0f)
        assertTrue(HandSides.sameProjection(a,image(true,.012f)))
        assertFalse(HandSides.sameProjection(a,image(false,0f)))
        assertFalse(HandSides.sameProjection(a,image(true,.04f)))
    }

    @Test fun fasterCameraOutputRequiresRealDurationEvidence() {
        val sizes=listOf(640 to 480, 640 to 360,320 to 240)
        assertEquals(sizes,RearCamera.motionSizes(sizes,false){0L})
        assertEquals(sizes,RearCamera.motionSizes(sizes,false){66_000_000L})
        val selected=RearCamera.motionSizes(sizes,false){if(it.second==480) 66_000_000L else 33_333_333L}
        assertEquals(640 to 360, RearCamera.imageSize(selected))
    }

    @Test fun oneLongExposureDoesNotDisableAWorkingHint() {
        val m=MotionExposure(.33f,-6)
        fun frame(ms:Int,t:Long)=m.update(1_000_000_000L+ms*1_000_000L,t,340,120,true,false)
        frame(0,16_000_000L); frame(33,16_000_000L)
        assertEquals(-1,frame(66,16_000_000L))
        assertNull(frame(1000,16_000_000L))
        assertNull(frame(1033,11_000_000L))
        for(i in 1..3) assertNull(frame(1033+i*33,16_000_000L))
        assertEquals(0,frame(1165,16_000_000L))
    }

    @Test fun ambiguousBackwardJointCannotSnapOpen() {
        for (joint in 0..2) {
            var previous=HandModel.hingeBend(joint,-.2f,-.96f)
            for (i in -199..200) {
                val next=HandModel.hingeBend(joint,i*.001f,-.96f)
                assertTrue(kotlin.math.abs(next-previous)<.02f)
                previous=next
            }
            assertEquals(0f,HandModel.hingeBend(joint,0f,1f),.00001f)
        }
    }
}
