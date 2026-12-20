package com.staros.vr.vr

import kotlin.math.sqrt

/**
 * A surface needs two independent axes. An edge-on palm can temporarily
 * lose one. Keep a copy of the last sound mesh transforms per model, never
 * points or input state. Used only while the live hand is already drawn.
 */
internal class PalmSurface {
    private val saved = FloatArray(HandModel.BONES * 16)
    private var valid = false

    fun save(bones: FloatArray) {
        bones.copyInto(saved, endIndex = saved.size)
        valid = true
    }

    fun reset() { valid = false }

    fun restore(wrist: Vec3, out: FloatArray): Boolean {
        if (!valid) return false
        saved.copyInto(out)
        // Bone zero starts at the wrist. Move the entire shape rigidly.
        if (wrist.x.isFinite() && wrist.y.isFinite() && wrist.z.isFinite()) {
            val dx = wrist.x-saved[12]; val dy = wrist.y-saved[13]; val dz = wrist.z-saved[14]
            for (i in 0 until HandModel.BONES) {
                val o = i*16
                out[o+12] += dx; out[o+13] += dy; out[o+14] += dz
            }
        }
        return true
    }

    fun defined(p: Array<Vec3>): Boolean {
        for (j in 0 until HandModel.COUNT) {
            val v = p[j]
            if (!v.x.isFinite() || !v.y.isFinite() || !v.z.isFinite()) return false
        }
        val w = p[0]
        val x = p[9].x-w.x; val y = p[9].y-w.y; val z = p[9].z-w.z
        val len = sqrt(x*x+y*y+z*z)
        if (len < .025f) return false
        // Signed area of the wrist, index and little knuckles, measured
        // perpendicular to the palm's length. An almost singular triangle
        // otherwise turns a millimetre of noise into half a turn of the hand.
        val ax = p[5].x-w.x; val ay = p[5].y-w.y; val az = p[5].z-w.z
        val bx = p[17].x-w.x; val by = p[17].y-w.y; val bz = p[17].z-w.z
        val nx = ay*bz-az*by; val ny = az*bx-ax*bz; val nz = ax*by-ay*bx
        val ux = y*nz-z*ny; val uy = z*nx-x*nz; val uz = x*ny-y*nx
        val threshold = (if (valid) .013f else .018f) * len * len
        if (ux*ux + uy*uy + uz*uz < threshold*threshold) return false
        // A swapped outer knuckle would turn the whole mesh inside out.
        // The inner two knuckles supply an independent transverse direction.
        val dx = p[13].x-p[9].x; val dy = p[13].y-p[9].y; val dz = p[13].z-p[9].z
        return ux*dx + uy*dy + uz*dz <= 0f
    }
}
