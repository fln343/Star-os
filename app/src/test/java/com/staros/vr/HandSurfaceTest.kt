package com.staros.vr

import com.staros.vr.input.HandMath
import com.staros.vr.vr.HandModel
import com.staros.vr.vr.PalmSurface
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import org.junit.Test
import org.junit.Assert.*
import java.io.File
import kotlin.math.PI
import kotlin.math.abs

class HandSurfaceTest {
    private val right = HandModel.load(File("src/main/assets/handmesh/hand.bin").readBytes())
    private val both = listOf(right,right.mirrored())
    private fun open(m: HandModel) = Array(21) { m.restPoint(it) }
    private val b = FloatArray(16*HandModel.BONES)
    private val t = 1_000_000_000L

    @Test fun aSideOnPalmCannotFlipOrDistortTheMeshWhenTheOuterAnchorsCoincide() {
        for (m in both) {
            val hand = open(m)
            m.drawBones(hand,b,0f,t)
            val before = b.copyOf()
            val shift = Vec3(.026f,-.015f,.011f)
            for (k in hand.indices) hand[k] = hand[k]+shift
            hand[17] = hand[5]-(hand[17]-hand[5])*.002f
            val input = hand.map { it.copy3() }
            m.drawBones(hand,b,0f,t+16_666_667)
            assertEquals(input, hand.toList())
            for (i in 0 until m.vertexCount) {
                val expected = m.skinned(i,before,Vec3())+shift
                assertTrue((m.skinned(i,b,Vec3())-expected).length() < .0001f)
            }
            m.drawBones(open(m),b,0f,t+33_333_334)
            assertArrayEquals(before,b,.0001f)
        }
    }

    @Test fun aBadFrameCannotPoisonAnotherHandOrAFreshSession() {
        for (m in both) {
            val offset = Vec3(.4f,-.3f,-.8f)
            m.drawBones(Array(21) { m.restPoint(it)+offset },b,0f,t)
            val bad = open(m).also { it[9].x = Float.NaN }
            m.drawBones(bad,b,0f,t+16_666_667)
            assertTrue(b.all { it.isFinite() })
            m.drawBones(bad,b,0f,t*2)
            assertTrue(b.all { it.isFinite() })
            assertTrue((SkinReplay.tip(m,b,1)-m.restPoint(8)).length()<.0001f)
            m.drawBones(open(m),b,0f,t*2+16_666_667)
            assertTrue(b.all { it.isFinite() })
        }
    }

    @Test fun validPhotoPosesStillHaveIndependentPalmAxes() {
        val guard = PalmSurface()
        for (s in RealHandsTest().hands) {
            val pose = Array(21) { Vec3() }
            HandMath.handPoints(s.img,s.world,(66*PI/180).toFloat(),(51*PI/180).toFloat(),pose)
            assertTrue(s.photo,guard.defined(pose))
        }
    }

    @Test fun aFullTurnInAnyPlaneDoesNotLockThePalmOrItsShading() {
        val centres = FloatArray(18)
        val pivot = Vec3(.1f,-.07f,-.45f)
        for (m in both) for (axis in listOf(Vec3(1f,0f,0f),Vec3(0f,1f,0f),Vec3(0f,0f,1f),Vec3(.4f,-.8f,.23f).normalized())) {
            for (j in 0..120) {
                val turn = Quat.axisAngle(axis.x,axis.y,axis.z,(2*PI*j/120).toFloat())
                val points = Array(21) { turn.rotate(m.restPoint(it))+pivot }
                m.drawBones(points,b,0f,t+16_666_667L*j)
                m.contactCentres(b,centres)
                for (f in 0..4) {
                    val actual = Vec3(centres[f*3],centres[f*3+1],centres[f*3+2])
                    assertTrue((actual-points[(f+1)*4]).length()<.0002f)
                }
                assertTrue(b.all { it.isFinite() })
            }
        }
    }

    @Test fun theOutsideOfABentJointKeepsItsVolume() {
        for (m in both) for (angle in listOf(45,70,90,105)) {
            var samples = 0
            var sum = 0.0
            val turn = Quat.axisAngle(1f,0f,0f,(-angle*PI/180).toFloat())
            for (finger in 1..4) {
                val hand = open(m)
                val j = finger*4+2
                for (i in j+1..j+2) hand[i] = hand[j]+turn.rotate(hand[i]-hand[j])
                m.bones(hand,null,b)
                // Measure the skin around the fitted joint. Test the distance
                // from that joint to the observation separately.
                val o = 16*(6+3*finger)
                val p = m.restPoint(j)
                fun coord(d: Int) = b[o+d]*p.x+b[o+d+4]*p.y+b[o+d+8]*p.z+b[o+d+12]
                val joint = Vec3(coord(0),coord(1),coord(2))
                assertTrue((joint-hand[j]).length() < .0025f)
                for (i in 0 until m.vertexCount) {
                    val offset = i*HandModel.STRIDE
                    val v = Vec3(m.vertices[offset],m.vertices[offset+1],m.vertices[offset+2])
                    val d = v-hand[j]
                    if (d.z < .004f || d.length() > .011f || abs(d.y) > .003f) continue
                    val ratio = (m.skinned(i,b,Vec3())-joint).length()/d.length()
                    assertTrue("joint $j ratio $ratio",ratio in .97f..1.03f)
                    sum += ratio; samples++
                }
            }
            assertTrue(samples>60)
            assertEquals(1.0,sum/samples,.01)
        }
    }
}
