package com.staros.vr

import com.staros.vr.input.HandSides
import com.staros.vr.vr.HandModel
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class HandStudyTest {
    private val model = HandModel.load(File("src/main/assets/handmesh/hand.bin").readBytes())

    private fun sample(name: String, yaw: Int, x: Float, z: Float, left: Boolean = false): Array<Vec3> {
        val q = Quat.axisAngle(0f,1f,0f,Math.toRadians(yaw.toDouble()).toFloat())
        return HandStudy.build(model,name).map {
            q.rotate(if (left) Vec3(-it.x,it.y,it.z) else it) + Vec3(x,-.08f,z)
        }.toTypedArray()
    }

    @Test fun centreAfterTwoHandsAndWristTurnKeepsThePointingSide() {
        val left = sample("spread",-10,-.102f,-.335f,true)
        val right = sample("relaxed",10,.102f,-.335f)
        for (ms in listOf(16,33,50,67,95)) for (angle in listOf(90,130,143,155,175)) {
            val pointing = sample("point",angle,0f,-.24f)
            val tracks = HandSides.Tracks()
            for (i in 0..35) {
                val both = i < 15
                val ids = tracks.match(if (both) listOf(left,right) else listOf(pointing),
                    if (both) listOf(false,true) else listOf(true),1_000_000_000L+i*ms*1_000_000L,
                    certainty=floatArrayOf(.96f,.96f))
                if (both) assertArrayEquals(intArrayOf(0,1),ids)
                else if (i > 16 || ids[0] != HandSides.DROP)
                    assertEquals("angle=$angle i=$i dt=$ms",HandSides.RIGHT,ids.first())
            }
        }
    }

    @Test fun pinchingPadsAndFingertipEmphasisAgree() {
        val pinch = HandStudy.build(model,"pinch")
        val bones = FloatArray(320)
        model.bones(pinch,null,bones)
        val distance = (SkinReplay.tip(model,bones,0)-SkinReplay.tip(model,bones,1)).length()
        assertTrue("centre gap $distance",distance in .012f.. .017f)
    }

    @Test fun poseChangesHaveNoDetachedTriangles() {
        for (name in listOf("point","pinch","spread","thumb","fist","relaxed")) {
            val pose = HandStudy.build(model,name)
            val errors = SkinReplay.evaluate(model,pose)
            println("$name ${errors.joinToString()}")
            assertTrue("$name stretched edge ${errors.last()}",errors.last() < 12f)
        }
    }
}
