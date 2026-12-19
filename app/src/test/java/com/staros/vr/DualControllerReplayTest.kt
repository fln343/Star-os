package com.staros.vr

import com.staros.vr.InteractionReplay.pose
import com.staros.vr.input.*
import com.staros.vr.stream.StreamHand
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

/** Replay after side assignment. The recognizer and streamed controllers consume the same
 * observations, interspersed with repeated renders. Each tick is 1/60 s of simulated time. */
class DualControllerReplayTest {
    @Test fun alternatingAndSimultaneousCameraGapsAt15Hz() = replay(4)
    @Test fun alternatingAndSimultaneousCameraGapsAt30Hz() = replay(2)

    private fun replay(divisor: Int) {
        val left = Pointer(Pointer.Kind.LEFT_HAND)
        val right = Pointer(Pointer.Kind.RIGHT_HAND)
        val input = HandInput(left,right) { _, _ -> null }
        val a = StreamHand()
        val b = StreamHand()
        val head = Vec3()
        val q = Quat()
        val stream = HandStream()
        var current = emptyList<HandPose>()
        var leftEdges = 0
        var rightEdges = 0
        var lastAlpha = 0f
        var leftDown = false
        var rightDown = false
        var worstStep = 0f
        var prior = 0f
        var visibleChecks = 0
        for (tick in 0 until 3600) {
            val ms = tick*1000/60
            val now = (10000L+ms+35L)*1000000L
            val phase = tick%180
            if (tick%divisor == 0) {
                // Start with a deliberate squeeze on the left and a sustained grip on the right.
                // The left hand stays closed through the first interruption on each cycle.
                val travel = if (phase < 48) 0f else .187f*sin((phase-48)*.19f)
                val l = if (phase in 20..91)
                    pose(ms,-.14f+travel,gap=.009f,reach=1.44f,right=false)
                    else pose(ms,-.14f+travel,right=false)
                val r = pose(ms,.14f-travel,gap=.014f,reach=.83f,other=.8f)
                current = when (phase) {
                    in 56..63 -> listOf(r)
                    in 84..95 -> listOf(l)
                    in 120..127 -> arrayListOf()
                    else -> if ((tick/divisor)%2==0) listOf(l,r) else listOf(r,l)
                }
                stream.record(current,r.timeNs)
            }
            input.advance(current,head,q,1f/60f,now)
            val l = input.visible.singleOrNull { !it.right }
            val r = input.visible.singleOrNull { it.right }
            a.update(l,left,now)
            b.update(r,right,now)
            if (a.trigger > 0f && !leftDown) leftEdges++
            if (b.grip > 0f && !rightDown) rightEdges++
            leftDown = a.trigger > 0f
            rightDown = b.grip > 0f
            val where = "camera=${60/divisor} tick=$tick"
            if (tick>=36) {
                assertNotNull(where,l)
                assertNotNull(where,r)
                assertEquals(where,1f,l!!.alpha,.001f)
                assertEquals(where,1f,r!!.alpha,.001f)
                assertEquals(where,1f,b.grip,0f)
                assertEquals(where,0f,b.trigger,0f)
                assertEquals(where,0f,a.grip,0f)
                if (phase in 56..179 || phase<20) assertEquals(where,0f,a.trigger,0f)
                if (phase in 36..55) assertEquals(where,1f,a.trigger,0f)
                val x = r.points[0].x
                if (tick>36) worstStep = maxOf(worstStep,kotlin.math.abs(x-prior))
                prior=x
                visibleChecks++
            }
            if (r!=null) {
                assertTrue(where,kotlin.math.abs(lastAlpha-r.alpha) <= .33f)
                lastAlpha=r.alpha
            }
        }
        assertTrue(worstStep < .100f)
        assertEquals(20,leftEdges)
        assertEquals(1,rightEdges)
        println("Hz=${60/divisor} bothVisible=$visibleChecks maxStepMm=${1000*worstStep} gripStarts=$rightEdges triggerStarts=$leftEdges")
    }
}
