package com.staros.vr

import com.staros.vr.input.HandMath
import com.staros.vr.vr.HandModel
import com.staros.vr.vr.Vec3
import java.io.File
import kotlin.math.PI
import kotlin.math.abs

/** CPU reference of the rig. Measures model-to-observation difference, never physical hand accuracy. */
object SkinReplay {
    fun tip(m: HandModel, bones: FloatArray, finger: Int): Vec3 {
        val o = 16*(7+3*finger)
        val p = m.restPoint(4+4*finger)
        fun coord(i: Int) = bones[o+i]*p.x+bones[o+i+4]*p.y+bones[o+i+8]*p.z+bones[o+i+12]
        return Vec3(coord(0),coord(1),coord(2))
    }

    fun evaluate(m: HandModel, pose: Array<Vec3>): FloatArray {
        val matrix = FloatArray(HandModel.BONES*16)
        m.bones(pose,null,matrix)
        val errors = FloatArray(5) { (tip(m,matrix,it)-pose[4+4*it]).length()*1000f }
        val vertices = Array(m.vertexCount) { m.skinned(it,matrix,Vec3()) }
        val orig = Array(m.vertexCount) { i -> val p = i*HandModel.STRIDE
            Vec3(m.vertices[p], m.vertices[p+1], m.vertices[p+2]) }
        val edges = FloatArray(m.indices.size)
        var worst = 0f
        for (i in edges.indices) {
            val a = m.indices[i].toInt()
            val b = m.indices[if (i%3 == 2) i-2 else i+1].toInt()
            val length = (vertices[a]-vertices[b]).length()
            worst = maxOf(worst,length*1000f)
            edges[i] = abs(length-(orig[a]-orig[b]).length())*1000f
        }
        edges.sort()
        return errors + floatArrayOf(edges[edges.size*99/100], edges.last(), worst)
    }

    @JvmStatic fun main(args: Array<String>) {
        val right = HandModel.load(File(args.first()).readBytes())
        val samples = RealHandsTest().hands.map { s ->
            val model = if (s.label == "Right") right else right.mirrored()
            val pose = Array(21) { Vec3() }
            HandMath.handPoints(s.img,s.world,(66*PI/180).toFloat(),(51*PI/180).toFloat(),pose)
            evaluate(model,pose).also { println(s.photo+" "+it.joinToString { x -> "%.2f".format(x) }) }
        }
        val avg = (0..7).map { i -> samples.map { it[i] }.average() }
        println("mean mm thumb/index/middle/ring/little/edge99/edgeMax/longest "+avg.joinToString { "%.2f".format(it) })
    }
}
