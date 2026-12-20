package com.staros.vr

import com.staros.vr.vr.HandModel
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Check the rendered mesh only. All measurements below are synthetic inputs in metres. */
class FingerPoseTest {
    private val right = HandModel.load(File("src/main/assets/handmesh/hand.bin").readBytes())
    private val both = listOf(right, right.mirrored())
    private val matrix = FloatArray(320)

    private fun open(m: HandModel) = Array(21) { m.restPoint(it) }

    private fun bend(m: HandModel, hand: Array<Vec3>, finger: Int, amount: Float = 1f) {
        val first = 1 + 4*finger
        for (k in 0..2) {
            val angle = floatArrayOf(1.21f, 2.79f, 3.65f)[k] * amount
            val rotation = Quat.axisAngle(1f, 0f, 0f, -angle)
            val j = first+k
            hand[j+1] = hand[j] + rotation.rotate(m.restPoint(j+1)-m.restPoint(j))
        }
    }

    @Test fun noSnapWhenAHiddenSegmentCrossesTheOldCutoffs() {
        for (m in both) for (joint in 6..8) {
            val original = open(m).also { bend(m, it, 1) }
            var last: Vec3? = null
            for (step in 0..280) {
                val delta = (original[joint]-original[joint-1]) * (step*.01f-1f)
                val pose = Array(21) { if (it >= joint && it <= 8) original[it]+delta else original[it] }
                m.bones(pose,null,matrix)
                val tip = SkinReplay.tip(m,matrix,1)
                last?.let { assertTrue("joint $joint, step $step, jump ${(tip-it).length()}", (tip-it).length() < .004f) }
                last = tip
            }
        }
    }

    @Test fun aMissingJointInAFistDoesNotUncurlTheFinger() {
        for (m in both) {
            val hand = open(m)
            for (finger in 1..4) bend(m,hand,finger)
            m.drawBones(hand,matrix,0f,1_000_000_000L)
            val tips = List(5) { SkinReplay.tip(m,matrix,it) }
            val hidden = Array(21) { hand[it].copy3() }
            for (finger in 1..4) {
                val tip = finger*4+4
                hidden[tip-1].set(hidden[tip-2])
                hidden[tip].set(hidden[tip-2])
            }
            val input = hidden.map { it.copy3() }
            repeat(6) { frame ->
                m.drawBones(hidden,matrix,0f,1_016_666_667L+frame*16_666_667L)
                for (f in 1..4) assertTrue("finger $f", (SkinReplay.tip(m,matrix,f)-tips[f]).length() < .005f)
                assertEquals(input,hidden.toList())
            }
        }
    }

    @Test fun palmRotationIsImmediateEvenWhenTheIndexJumps() {
        for (m in both) {
            val hand = open(m).also { bend(m,it,1) }
            m.drawBones(hand,matrix,0f,1_000_000_000L)
            val start = SkinReplay.tip(m,matrix,1)
            val q = Quat.axisAngle(0f,1f,0f,1.7f)
            val move = Vec3(.12f,-.04f,-.5f)
            val rotated = Array(21) { q.rotate(m.restPoint(it))+move }
            m.drawBones(rotated,matrix,0f,1_016_666_667L)
            val delta = (SkinReplay.tip(m,matrix,1)-(q.rotate(start)+move)).length()
            assertTrue("single frame $delta",delta < .044f)
            assertTrue((SkinReplay.tip(m,matrix,2)-rotated[12]).length()<.0002f)
            m.drawBones(rotated,matrix,0f,2_000_000_000L)
            assertTrue((SkinReplay.tip(m,matrix,1)-rotated[8]).length()<.0002f)
        }
    }

    @Test fun demoCannotChangeTheLiveHandAndNormalCurlNeedsNoExtraFrames() {
        for (m in both) for (step in 0..40) {
            val hand = open(m).also { bend(m,it,1,step/40f) }
            val current = 1_000_000_000L+16_666_667L*step
            m.bones(hand,null,matrix)
            val reference = SkinReplay.tip(m,matrix,1)
            m.bones(open(m),null,matrix)
            m.drawBones(hand,matrix,0f,current)
            assertTrue("delay at $step", (SkinReplay.tip(m,matrix,1)-reference).length()<.0002f)
        }
    }

    @Test fun pinchAndReleaseDoNotDistortAdjacentFingers() {
        for ((index,m) in both.withIndex()) {
            val sign = if (index==0) 1f else -1f
            val pinch = open(m)
            pinch[2] = Vec3(-.048f*sign,.05f,-.024f)
            pinch[3] = Vec3(-.047f*sign,.076f,-.043f)
            pinch[4] = Vec3(-.040f*sign,.095f,-.059f)
            pinch[6] = Vec3(-.032f*sign,.123f,-.023f)
            pinch[7] = Vec3(-.035f*sign,.119f,-.047f)
            pinch[8] = Vec3(-.037f*sign,.104f,-.058f)
            for (i in 0..40) {
                val t = 1f-kotlin.math.abs(i-20)/20f
                val p = Array(21) { m.restPoint(it)+(pinch[it]-m.restPoint(it))*t }
                val original = p.map { it.copy3() }
                m.drawBones(p,matrix,0f,1_000_000_000L+i*16_666_667L)
                assertEquals(original,p.toList())
                for (finger in 2..4) assertTrue((SkinReplay.tip(m,matrix,finger)-p[(finger+1)*4]).length()<.0002f)
                if (i==20) {
                    val gap = (SkinReplay.tip(m,matrix,1)-SkinReplay.tip(m,matrix,0)).length()
                    assertTrue("pad separation $gap", gap in .011f.. .015f)
                    assertTrue((SkinReplay.tip(m,matrix,1)-p[8]).length() < .001f)
                }
                if (i==40) assertTrue((SkinReplay.tip(m,matrix,1)-p[8]).length()<.0002f)
            }
        }
    }

    @Test fun occludedThumbDoesNotReverseWhenThePinchCloses() {
        for (m in both) {
            val hand = open(m)
            m.drawBones(hand,matrix,0f,1_000_000_000L)
            val start = SkinReplay.tip(m,matrix,0)
            hand[4] = hand[3]+(hand[3]-hand[4])
            m.drawBones(hand,matrix,0f,1_016_666_667L)
            assertTrue((start-SkinReplay.tip(m,matrix,0)).length() < .009f)
        }
    }

    @Test fun foldingAHandDoesNotCreateSpikesInTheMesh() {
        for (m in both) for (step in 0..18) {
            val hand = open(m)
            for (f in 1..4) bend(m,hand,f,step/18f)
            m.drawBones(hand,matrix,0f,1_000_000_000L+step*33_333_333L)
            val vertices = Array(m.vertexCount) { m.skinned(it,matrix,Vec3()) }
            var longest = 0f
            for (i in m.indices.indices) {
                val a = vertices[m.indices[i].toInt()]
                val b = vertices[m.indices[if (i%3 == 2) i-2 else i+1].toInt()]
                longest = maxOf(longest,(a-b).length())
            }
            assertTrue("edge $longest at $step",longest < .015f)
        }
    }

    @Test fun oneStretchedSegmentDoesNotPullTheWholeIndexWithIt() {
        for (m in both) {
            val hand = open(m)
            for ((k,a) in floatArrayOf(.70f,2.29f,3.26f).withIndex()) {
                val turn = Quat.axisAngle(1f,0f,0f,-a)
                hand[k+6] = hand[k+5]+turn.rotate(m.restPoint(k+6)-m.restPoint(k+5))
            }
            m.drawBones(hand,matrix,0f,1_000_000_000L)
            val tip = SkinReplay.tip(m,matrix,1)
            val offset = (hand[7]-hand[6])*1.16f
            hand[7] = hand[7]+offset
            hand[8] = hand[8]+offset
            m.drawBones(hand,matrix,0f,1_016_666_667L)
            val jump = (SkinReplay.tip(m,matrix,1)-tip).length()
            assertTrue("index jump $jump",jump < .010f)
        }
    }

    @Test fun aFoldedFingerCannotTurnItsTipAllTheWayBackThroughItself() {
        for (m in both) {
            val hand = open(m)
            bend(m,hand,1,1.35f)
            m.bones(hand,null,matrix)
            val p = m.restPoint(7)
            val o = 10*16
            fun coord(i: Int) = matrix[o+i]*p.x+matrix[o+i+4]*p.y+matrix[o+i+8]*p.z+matrix[o+i+12]
            val tip = SkinReplay.tip(m,matrix,1)
            assertTrue("tip turned back past the knuckle", tip.y < coord(1))
        }
    }
}
