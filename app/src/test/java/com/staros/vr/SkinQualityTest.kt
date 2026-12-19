package com.staros.vr

import com.staros.vr.input.HandMath
import com.staros.vr.vr.HandModel
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.PI

class SkinQualityTest {
    private val right = HandModel.load(File("src/main/assets/handmesh/hand.bin").readBytes())

    @Test fun oneClosedSurfaceWithoutHolesOrStrayParts() {
        val parent = IntArray(right.vertexCount) { it }
        fun root(start: Int): Int {
            var j = start
            while (j != parent[j]) { parent[j] = parent[parent[j]]; j = parent[j] }
            return j
        }
        val uses = HashMap<Int,Int>()
        for (i in right.indices.indices) {
            val a = right.indices[i].toInt()
            val b = right.indices[if (i%3 == 2) i-2 else i+1].toInt()
            assertNotEquals(a,b)
            parent[root(a)] = root(b)
            val key = minOf(a,b)*right.vertexCount+maxOf(a,b)
            uses[key] = (uses[key] ?: 0)+1
        }
        assertTrue(uses.values.all { it == 2 })
        assertTrue(parent.indices.all { root(it) == root(0) })
        assertEquals(2,right.vertexCount-uses.size+right.indices.size/3)
    }

    @Test fun eachDistalChainFoldsIndependentlyOnBothHands() {
        for (model in listOf(right,right.mirrored())) for (finger in 0..4) {
            val pose = Array(21) { model.restPoint(it) }
            val tip = (finger+1)*4
            val centre = pose[tip-2]
            val rotation = Quat.axisAngle(1f,0f,0f,-1.2f)
            for (i in tip-1..tip) pose[i] = centre+rotation.rotate(pose[i]-centre)
            val bones = FloatArray(320)
            model.bones(pose,null,bones)
            val observed = SkinReplay.tip(model,bones,finger)
            assertTrue((observed-pose[tip]).length() < .005f)
            assertTrue((observed-model.restPoint(tip)).length() > .021f)
            for (other in 0..4) if (other != finger) {
                val otherEnd = model.restPoint(4*other+4)
                for (v in 0 until model.vertexCount) {
                    val o = v*HandModel.STRIDE
                    if (model.vertices[o+8].toInt() != 7+other*3) continue
                    val rest = Vec3(model.vertices[o],model.vertices[o+1],model.vertices[o+2])
                    if ((rest-otherEnd).length() < .013f)
                        assertTrue((model.skinned(v,bones,Vec3())-rest).length() < .0003f)
                }
            }
        }
    }

    @Test fun zeroLengthPhalangesDoNotCollapseTheMesh() {
        for (model in listOf(right,right.mirrored())) {
            val pose = Array(21) { model.restPoint(it) }
            val b = FloatArray(320)
            for (i in 0..4) for (k in 2..4) pose[i*4+k].set(pose[i*4+1])
            model.bones(pose,null,b)
            for (finger in 0..4) {
                val d = SkinReplay.tip(model,b,finger) - pose[4*finger+1]
                assertTrue(d.length() in .048f.. .105f)
            }
        }
    }

    @Test fun realPhotoRigAvoidsStretchedEdgesAndPreservesDirectContact() {
        val left = right.mirrored()
        val poses = RealHandsTest().hands
        var mean = 0f
        var edge = 0f
        for (s in poses) {
            val pose = Array(21) { Vec3() }
            HandMath.handPoints(s.img,s.world,(66*PI/180).toFloat(),(51*PI/180).toFloat(),pose)
            val m = if (s.label == "Right") right else left
            val errors = SkinReplay.evaluate(m,pose)
            mean += errors[1]
            edge += errors[5]
            assertTrue(errors.take(5).all { it < 9f })
            assertTrue(errors.last() < 15f)
            val matrix = FloatArray(320)
            val original = pose.map { it.copy3() }
            m.bones(pose,null,matrix,1f)
            assertTrue((SkinReplay.tip(m,matrix,1)-pose[8]).length() < .0001f)
            assertEquals(original,pose.toList())
        }
        assertTrue(mean/poses.size < 1.2f)
        assertTrue(edge/poses.size < 2.20f)
    }
}
