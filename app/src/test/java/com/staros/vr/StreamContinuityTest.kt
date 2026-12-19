package com.staros.vr

import com.staros.vr.InteractionReplay.Rig
import com.staros.vr.InteractionReplay.pose
import com.staros.vr.input.HandPose
import com.staros.vr.stream.StreamHand
import com.staros.vr.vr.Vec3
import org.junit.Assert.*
import org.junit.Test

class StreamContinuityTest {
    private val rig = Rig()
    private val stream = StreamHand()
    private fun frame(ms: Int, p: HandPose?, repeat: Boolean = false) {
        rig.frame(ms,p,repeat)
        stream.update(rig.input.visible.singleOrNull(), rig.right, 10_000_000_000L + ms*1_000_000L)
    }
    private fun pinch(ms: Int) = pose(ms,gap=.012f,reach=1.45f)
    private fun closed(ms: Int) = pose(ms,gap=.014f,reach=.83f,other=.8f)

    @Test fun interruptionStopsTriggerAndClosedReturnCannotFireAgain() {
        for (t in 0..120 step 30) frame(t,pose(t))
        frame(150,pinch(150)); frame(180,pinch(180))
        assertEquals(1f,stream.trigger,0f)
        frame(196,null,true)
        assertEquals(1f,stream.trigger,0f)
        frame(210,null)
        assertEquals(0f,stream.trigger,0f)
        for (t in 240..750 step 30) {
            frame(t,pinch(t))
            assertEquals(0f,stream.trigger,0f)
        }
        for (t in 780..990 step 30) frame(t,pose(t))
        frame(1020,pinch(1020)); frame(1050,pinch(1050))
        assertEquals(1f,stream.trigger,0f)
        frame(1250,null,true)
        assertEquals(0f,stream.trigger,0f)
    }

    @Test fun heldGripSurvivesInterruptionAndReleaseIsObserved() {
        for (t in 0..450 step 30) frame(t,closed(t))
        assertEquals(1f,stream.grip,0f)
        for (t in 480..1410 step 30) {
            frame(t,if (t < 1290) null else closed(t))
            assertEquals(1f,stream.grip,0f)
            assertEquals(0f,stream.trigger,0f)
            assertEquals(1f,rig.input.visible.single().alpha,0f)
        }
        for (t in 1440..1650 step 30) frame(t,pose(t))
        assertEquals(0f,stream.grip,0f)
    }

    @Test fun staleGripExpiresAndFallbackDoesNotTeleport() {
        for (t in 0..450 step 30) frame(t,closed(t))
        frame(1840,null)
        assertEquals(0f,stream.grip,0f)
        val pad = Vec3(.5f,0f,0f)
        stream.position(Vec3(),pad,1_000_000_000L)
        assertTrue(stream.position(null,pad,1_016_000_000L).x in .001f.. .06f)
        assertEquals(.5f,stream.position(null,pad,1_180_000_000L).x,.0001f)
    }
}
