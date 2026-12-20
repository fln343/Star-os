package com.staros.vr

import com.staros.vr.InteractionReplay.Rig
import com.staros.vr.InteractionReplay.pose
import com.staros.vr.input.*
import com.staros.vr.vr.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class DeliveryTest {
    private enum class Motion { PINCH, PUSH, TOUCH, DRAG }
    private fun run(hz:Int,delay:Int,display:Int,motion:Motion):String? {
        val r=Rig(if (motion == Motion.TOUCH) .455f else null)
        var captureIndex=0
        var heldFrames=0
        var active=0
        var travel=0f
        var initial=0f
        var frames=0
        for (i in 0..display*2) {
            val now=(i*1000.0/display).roundToInt()
            val m=(captureIndex*1000.0/hz).roundToInt()
            if(m+delay<=now) {
                val close=m in 500..1399
                val p=when(motion) {
                    Motion.PUSH -> pose(m,depth=.43f+.06f*minOf((m-500)/165f,(1400-m)/160f).coerceIn(0f,1f),other=.94f)
                    Motion.TOUCH -> pose(m,depth=.397f+.09f*minOf((m-500)/175f,(1400-m)/160f).coerceIn(0f,1f))
                    else -> pose(m,x=if(motion==Motion.DRAG) .13f*((m-800)/500f).coerceIn(0f,1f) else 0f,
                        gap=if(close) .012f else .07f,reach=if(close)1.39f else 1.79f)
                }
                r.frame(now,p)
                captureIndex++
            } else r.frame(now,repeat=true)
            if(r.right.pressed) {
                if(heldFrames++==0) initial=r.right.dir.x
                travel=maxOf(travel,r.right.dir.x-initial)
                r.right.wasPressed=true
                r.right.mode=Pointer.Mode.TOUCH
            }
            if(now>400) {
                if (r.right.active) active++
                frames++
            }
        }
        if(r.edges==1 && !r.right.cancelled && !r.right.pressed && active==frames &&
            (motion==Motion.PUSH || r.ups==1) && (motion!=Motion.DRAG || travel>.14f)) return null
        return "$motion $hz Hz delay=$delay display=$display press=${r.edges} release=${r.ups} cancelled=${r.right.cancelled} travel=$travel active=$active/$frames"
    }

    @Test fun freshFramesRemainUsableBetweenCameraDeliveries() {
        val failures=mutableListOf<String>()
        for(display in listOf(60,90)) for(hz in listOf(10,15,20,30)) for(delay in listOf(40,70,90,110,125)) {
            for(m in Motion.entries) run(hz,delay,display,m)?.let { failures.add(it) }
        }
        println("Delivery failures ${failures.size}/160")
        failures.take(10).forEach(::println)
        assertTrue(failures.firstOrNull().orEmpty(),failures.isEmpty())
    }

    @Test fun aPinchAtTheDockMustStartOnTheHoveredButtonAndThenDrag() {
        for (step in listOf(16,33,67,100,115)) {
            val r=Rig(.5f)
            for(i in 0..16) r.frame(i*step,pose(i*step))
            assertTrue(r.right.touching)
            val aim=Vec3().also { it.set(r.right.dir) }
            for(i in 17..26) {
                val m=i*step
                val h=pose(m,gap=.012f,reach=1.34f)
                h.points[4].y-=.055f
                h.points[8].y-=.055f
                r.frame(m,h)
                val shift=(aim-r.right.dir).length()
                assertTrue("aim moved by $shift at $step ms, sample $i",shift<.008f)
            }
            assertTrue(r.right.pressed)
            assertFalse(r.right.touching)
            for(i in 27..40) {
                val m=i*step
                r.frame(m,pose(m,x=(i-26)*.007f,gap=.012f,reach=1.34f))
            }
            assertTrue(r.right.dir.x-aim.x>.13f)
            for(i in 41..50) r.frame(i*step,pose(i*step,x=.1f))
            assertEquals(1,r.edges)
            assertEquals(1,r.ups)
        }
    }

    @Test fun alternateMissesCanConfirmVisibilityButCannotArmAnInput() {
        val r=Rig()
        for(m in 0..1400 step 10) {
            when (m%200) {
                0 -> r.frame(m,if (m<600) pose(m) else pose(m,gap=.01f,reach=1.35f))
                100 -> r.frame(m)
                else -> r.frame(m,repeat=true)
            }
            if (m>=350) assertTrue("dim at $m",r.input.visible.single().alpha>.96f)
        }
        assertEquals(0,r.edges)
    }

    @Test fun anActualCameraStallCancelsAndCannotClickOnReturn() {
        val r=Rig()
        for(m in 0..750 step 50) {
            r.frame(m+105,if(m>=400)pose(m,gap=.012f,reach=1.35f) else pose(m))
            if(r.right.pressed) {r.right.wasPressed=true; r.right.mode=Pointer.Mode.TOUCH}
        }
        assertTrue(r.right.pressed)
        for(m in 870..1100 step 10) r.frame(m,repeat=true)
        assertFalse(r.right.pressed)
        assertTrue(r.right.cancelled)
        for(m in 1100..1650 step 50) r.frame(m+105,pose(m,gap=.012f,reach=1.35f))
        assertEquals(1,r.edges)
    }

    @Test fun aRealRejectedSampleCannotBridgeAPendingPress() {
        val r=Rig()
        for (i in 0..12) {
            val m=i*100
            val p=if(i<4)pose(m) else pose(m,gap=.01f,reach=1.38f)
            if(i==5)p.reliable=false
            r.frame(m+95,p)
            for(j in 1..5)r.frame(m+95+16*j,repeat=true)
        }
        assertEquals(0,r.edges)
    }
}
