package com.staros.vr.vr

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Star OS's own hand: a smooth grey hand shaped like a real one (made by tools/gen_hand_mesh.py, our own work), bent
 * to your tracked hand every frame. The shape never changes on the phone: 20 bones (the palm, its four long bones,
 * three per finger) follow the 21 tracked points, and each vertex moves with the bones nearest it (on the GPU, see
 * hand.vert). A finger bends at its joints like yours; the palm stretches to where your knuckles are.
 *
 * [vertices]: [STRIDE] floats each = position (3), normal (3), crease shade (1), fade (1), bones (3), weights (3).
 * The template is a right hand; [mirrored] makes the left one.
 */
class HandModel private constructor(val vertices: FloatArray, val indices: ShortArray, private val rest: FloatArray) {
    val vertexCount get() = vertices.size / STRIDE
    private val restFrames = FloatArray(BONES * FRAME).also { frames(rest, it) }
    private val now = FloatArray(BONES * FRAME)
    private val pts = FloatArray(COUNT * 3)

    /** The rest points (metres), the hand the shape was made around. */
    fun restPoint(i: Int) = Vec3(rest[i * 3], rest[i * 3 + 1], rest[i * 3 + 2])

    /** The rest points as x, y, z in a row (for the shader's fingertip profiles). Do not change. */
    val restFlat: FloatArray get() = rest

    /** The left hand: this one seen in a mirror (across x), its triangles turned so they still face outward. */
    fun mirrored(): HandModel {
        val v = vertices.copyOf()
        for (i in 0 until vertexCount) { v[i * STRIDE] = -v[i * STRIDE]; v[i * STRIDE + 3] = -v[i * STRIDE + 3] }
        val idx = indices.copyOf()
        var t = 0
        while (t + 2 < idx.size) { val a = idx[t + 1]; idx[t + 1] = idx[t + 2]; idx[t + 2] = a; t += 3 }
        val r = rest.copyOf()
        for (i in 0 until COUNT) r[i * 3] = -r[i * 3]
        return HandModel(v, idx, r)
    }

    /**
     * The bones' matrices (column-major 4x4 each, [BONES] of them, into [out]) that carry this shape onto the tracked
     * [points] (metres, MediaPipe order), moved by [shift] (null = not moved). Allocates nothing: GL thread, per frame.
     */
    fun bones(points: Array<Vec3>, shift: Vec3?, out: FloatArray) {
        for (i in 0 until COUNT) { pts[i * 3] = points[i].x; pts[i * 3 + 1] = points[i].y; pts[i * 3 + 2] = points[i].z }
        frames(pts, now)
        val sx = shift?.x ?: 0f; val sy = shift?.y ?: 0f; val sz = shift?.z ?: 0f
        for (b in 0 until BONES) {
            val f0 = b * FRAME; val o = b * 16
            // Along the bone it stretches to the tracked length (within reason); across it keeps its shape.
            val s = if (b == 0) 1f else (now[f0 + 12] / restFrames[f0 + 12]).let { if (it.isNaN()) 1f else it.coerceIn(0.5f, 2f) }
            // A = x1 x0ᵀ + s y1 y0ᵀ + n1 n0ᵀ  (now's axes times rest's axes, transposed).
            for (c in 0 until 3) for (r in 0 until 3) {
                out[o + c * 4 + r] = now[f0 + r] * restFrames[f0 + c] +
                    s * now[f0 + 3 + r] * restFrames[f0 + 3 + c] +
                    now[f0 + 6 + r] * restFrames[f0 + 6 + c]
            }
            out[o + 3] = 0f; out[o + 7] = 0f; out[o + 11] = 0f; out[o + 15] = 1f
            // Translation: the rest origin lands on the tracked one.
            val ox = restFrames[f0 + 9]; val oy = restFrames[f0 + 10]; val oz = restFrames[f0 + 11]
            out[o + 12] = now[f0 + 9] + sx - (out[o] * ox + out[o + 4] * oy + out[o + 8] * oz)
            out[o + 13] = now[f0 + 10] + sy - (out[o + 1] * ox + out[o + 5] * oy + out[o + 9] * oz)
            out[o + 14] = now[f0 + 11] + sz - (out[o + 2] * ox + out[o + 6] * oy + out[o + 10] * oz)
        }
    }

    /** Where vertex [i] goes with [bones] (as the GPU does it): for tests and for checks on the phone. */
    fun skinned(i: Int, bones: FloatArray, out: Vec3): Vec3 {
        val v = i * STRIDE
        val x = vertices[v]; val y = vertices[v + 1]; val z = vertices[v + 2]
        var ax = 0f; var ay = 0f; var az = 0f
        for (k in 0 until 3) {
            val b = vertices[v + 8 + k].toInt(); val w = vertices[v + 11 + k]
            val o = b * 16
            ax += w * (bones[o] * x + bones[o + 4] * y + bones[o + 8] * z + bones[o + 12])
            ay += w * (bones[o + 1] * x + bones[o + 5] * y + bones[o + 9] * z + bones[o + 13])
            az += w * (bones[o + 2] * x + bones[o + 6] * y + bones[o + 10] * z + bones[o + 14])
        }
        out.x = ax; out.y = ay; out.z = az
        return out
    }

    companion object {
        const val STRIDE = 14
        const val BONES = 20
        const val COUNT = 21
        /** Per bone: its axes x, along, n (3 each), its origin (3), its length (1). */
        private const val FRAME = 13

        /**
         * The bones as (from point, to point, parent bone): the palm and forearm (its frame), the palm's long bones to
         * the index, middle, ring and little knuckles, then three per finger, thumb to little finger.
         */
        val SEGS = intArrayOf(
            0, 9, -1, 0, 5, 0, 0, 9, 0, 0, 13, 0, 0, 17, 0,
            1, 2, 0, 2, 3, 5, 3, 4, 6,
            5, 6, 1, 6, 7, 8, 7, 8, 9,
            9, 10, 2, 10, 11, 11, 11, 12, 12,
            13, 14, 3, 14, 15, 14, 15, 16, 15,
            17, 18, 4, 18, 19, 17, 19, 20, 18,
        )

        /** Reads the shape file (assets/handmesh/hand.bin): the right hand. */
        fun load(bytes: ByteArray): HandModel {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(bytes.size > 12 && b.get(0) == 'S'.code.toByte() && b.get(1) == 'H'.code.toByte() &&
                b.get(2) == 'M'.code.toByte() && b.get(3) == '1'.code.toByte()) { "not a hand shape" }
            b.position(4)
            val nv = b.int; val ni = b.int
            require(nv in 1..32767 && ni > 0 && ni % 3 == 0 && bytes.size == 12 + COUNT * 12 + nv * STRIDE * 4 + ni * 2) { "hand shape size" }
            val rest = FloatArray(COUNT * 3) { b.float }
            val v = FloatArray(nv * STRIDE) { b.float }
            val idx = ShortArray(ni) { b.short }
            for (k in idx) require((k.toInt() and 0xFFFF) < nv) { "hand shape index" }
            for (i in 0 until nv) for (k in 0 until 3) require(v[i * STRIDE + 8 + k].toInt() in 0 until BONES) { "hand shape bone" }
            return HandModel(v, idx, rest)
        }

        /** Each bone's frame from 21 points ([p]: x, y, z per point) into [out] ([FRAME] floats per bone). */
        internal fun frames(p: FloatArray, out: FloatArray) {
            // The palm: along from the wrist to the middle knuckle, its normal from the index and little knuckles.
            var yx = p[27] - p[0]; var yy = p[28] - p[1]; var yz = p[29] - p[2]
            val len0 = sqrt(yx * yx + yy * yy + yz * yz)
            if (len0 > 1e-6f) { yx /= len0; yy /= len0; yz /= len0 } else { yx = 0f; yy = 1f; yz = 0f }
            val ax = p[15] - p[0]; val ay = p[16] - p[1]; val az = p[17] - p[2]
            val bx = p[51] - p[0]; val by = p[52] - p[1]; val bz = p[53] - p[2]
            var nx = ay * bz - az * by; var ny = az * bx - ax * bz; var nz = ax * by - ay * bx
            // x = y × n, then n = x × y (square to the palm's line).
            var xx = yy * nz - yz * ny; var xy = yz * nx - yx * nz; var xz = yx * ny - yy * nx
            var xl = sqrt(xx * xx + xy * xy + xz * xz)
            if (xl < 1e-9f) {
                // No palm to speak of (all points together): any square frame round the line.
                val px = if (kotlin.math.abs(yx) < 0.9f) 1f else 0f; val py = 1f - px
                xx = py * yz - 0f * yy; xy = 0f * yx - px * yz; xz = px * yy - py * yx
                xl = sqrt(xx * xx + xy * xy + xz * xz)
            }
            xx /= xl; xy /= xl; xz /= xl
            nx = xy * yz - xz * yy; ny = xz * yx - xx * yz; nz = xx * yy - xy * yx
            out[0] = xx; out[1] = xy; out[2] = xz
            out[3] = yx; out[4] = yy; out[5] = yz
            out[6] = nx; out[7] = ny; out[8] = nz
            out[9] = p[0]; out[10] = p[1]; out[11] = p[2]
            out[12] = maxOf(len0, 1e-4f)
            for (bone in 1 until BONES) {
                val from = SEGS[bone * 3]; val to = SEGS[bone * 3 + 1]; val par = SEGS[bone * 3 + 2]
                val f = bone * FRAME; val pf = par * FRAME
                var dx = p[to * 3] - p[from * 3]; var dy = p[to * 3 + 1] - p[from * 3 + 1]; var dz = p[to * 3 + 2] - p[from * 3 + 2]
                val len = sqrt(dx * dx + dy * dy + dz * dz)
                // The parent's frame turned the least way that points it along this bone.
                val px = out[pf + 3]; val py = out[pf + 4]; val pz = out[pf + 5]
                if (len < 1e-6f) { dx = px; dy = py; dz = pz } else { dx /= len; dy /= len; dz /= len }
                val c = px * dx + py * dy + pz * dz
                val vx = py * dz - pz * dy; val vy = pz * dx - px * dz; val vz = px * dy - py * dx
                for (axis in 0 until 3) {
                    val wx = out[pf + axis * 3]; val wy = out[pf + axis * 3 + 1]; val wz = out[pf + axis * 3 + 2]
                    var rx: Float; var ry: Float; var rz: Float
                    if (c > -0.9999f) {
                        // w + v×w + v×(v×w) / (1 + c)
                        val cx = vy * wz - vz * wy; val cy = vz * wx - vx * wz; val cz = vx * wy - vy * wx
                        val ccx = vy * cz - vz * cy; val ccy = vz * cx - vx * cz; val ccz = vx * cy - vy * cx
                        val k = 1f / (1f + c)
                        rx = wx + cx + ccx * k; ry = wy + cy + ccy * k; rz = wz + cz + ccz * k
                    } else {
                        // Pointing straight back: half a turn about the parent's x axis.
                        val qx = out[pf]; val qy = out[pf + 1]; val qz = out[pf + 2]
                        val d = 2f * (qx * wx + qy * wy + qz * wz)
                        rx = d * qx - wx; ry = d * qy - wy; rz = d * qz - wz
                    }
                    out[f + axis * 3] = rx; out[f + axis * 3 + 1] = ry; out[f + axis * 3 + 2] = rz
                }
                out[f + 9] = p[from * 3]; out[f + 10] = p[from * 3 + 1]; out[f + 11] = p[from * 3 + 2]
                out[f + 12] = maxOf(len, 1e-4f)
            }
        }
    }
}
