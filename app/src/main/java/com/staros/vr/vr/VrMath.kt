package com.staros.vr.vr

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Small 3D vector. Pure Kotlin so it can be unit tested on the JVM. */
data class Vec3(var x: Float = 0f, var y: Float = 0f, var z: Float = 0f) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
    operator fun unaryMinus() = Vec3(-x, -y, -z)
    fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length() = sqrt(x * x + y * y + z * z)
    fun normalized(): Vec3 {
        val l = length()
        return if (l < 1e-9f) Vec3(0f, 0f, -1f) else Vec3(x / l, y / l, z / l)
    }
    fun set(o: Vec3): Vec3 { x = o.x; y = o.y; z = o.z; return this }
    fun copy3() = Vec3(x, y, z)
    fun lerp(o: Vec3, t: Float) = Vec3(x + (o.x - x) * t, y + (o.y - y) * t, z + (o.z - z) * t)

    companion object {
        val UP get() = Vec3(0f, 1f, 0f)
        val FORWARD get() = Vec3(0f, 0f, -1f)
        val RIGHT get() = Vec3(1f, 0f, 0f)
    }
}

/** Unit quaternion (x, y, z, w). Rotates vectors with q * v * q^-1. */
data class Quat(var x: Float = 0f, var y: Float = 0f, var z: Float = 0f, var w: Float = 1f) {

    operator fun times(b: Quat) = Quat(
        w * b.x + x * b.w + y * b.z - z * b.y,
        w * b.y - x * b.z + y * b.w + z * b.x,
        w * b.z + x * b.y - y * b.x + z * b.w,
        w * b.w - x * b.x - y * b.y - z * b.z,
    )

    fun conjugate() = Quat(-x, -y, -z, w)

    fun normalized(): Quat {
        val l = sqrt(x * x + y * y + z * z + w * w)
        return if (l < 1e-9f) Quat() else Quat(x / l, y / l, z / l, w / l)
    }

    fun rotate(v: Vec3): Vec3 = rotate(v, Vec3())

    fun rotate(v: Vec3, out: Vec3): Vec3 {
        // v' = v + 2w(q x v) + 2 q x (q x v)
        val qx = x; val qy = y; val qz = z
        val tx = 2f * (qy * v.z - qz * v.y)
        val ty = 2f * (qz * v.x - qx * v.z)
        val tz = 2f * (qx * v.y - qy * v.x)
        out.x = v.x + w * tx + (qy * tz - qz * ty)
        out.y = v.y + w * ty + (qz * tx - qx * tz)
        out.z = v.z + w * tz + (qx * ty - qy * tx)
        return out
    }

    /** Heading of the forward (-Z) axis around world Y, radians; 0 = looking at -Z, positive = turned left. */
    fun yaw(): Float {
        val f = rotate(Vec3.FORWARD)
        return atan2(-f.x, -f.z)
    }

    /** Pitch of the forward axis, radians; positive = looking up. */
    fun pitch(): Float {
        val f = rotate(Vec3.FORWARD)
        return atan2(f.y, sqrt(f.x * f.x + f.z * f.z))
    }

    fun slerp(b: Quat, t: Float): Quat {
        var bx = b.x; var by = b.y; var bz = b.z; var bw = b.w
        var d = x * bx + y * by + z * bz + w * bw
        if (d < 0f) { d = -d; bx = -bx; by = -by; bz = -bz; bw = -bw }
        if (d > 0.9995f) {
            return Quat(x + (bx - x) * t, y + (by - y) * t, z + (bz - z) * t, w + (bw - w) * t).normalized()
        }
        val th = acos(d.coerceIn(-1f, 1f))
        val s = sin(th)
        val a = sin((1 - t) * th) / s
        val c = sin(t * th) / s
        return Quat(x * a + bx * c, y * a + by * c, z * a + bz * c, w * a + bw * c)
    }

    companion object {
        fun axisAngle(ax: Float, ay: Float, az: Float, angle: Float): Quat {
            val l = sqrt(ax * ax + ay * ay + az * az)
            val s = sin(angle / 2f) / (if (l < 1e-9f) 1f else l)
            return Quat(ax * s, ay * s, az * s, cos(angle / 2f))
        }

        fun yawPitch(yaw: Float, pitch: Float): Quat =
            axisAngle(0f, 1f, 0f, yaw) * axisAngle(1f, 0f, 0f, pitch)

        /** From a row-major 3x3 rotation matrix (m[row*3+col]). */
        fun fromRowMajor3(m: FloatArray): Quat {
            val m00 = m[0]; val m01 = m[1]; val m02 = m[2]
            val m10 = m[3]; val m11 = m[4]; val m12 = m[5]
            val m20 = m[6]; val m21 = m[7]; val m22 = m[8]
            val tr = m00 + m11 + m22
            val q = if (tr > 0f) {
                val s = sqrt(tr + 1f) * 2f
                Quat((m21 - m12) / s, (m02 - m20) / s, (m10 - m01) / s, 0.25f * s)
            } else if (m00 > m11 && m00 > m22) {
                val s = sqrt(1f + m00 - m11 - m22) * 2f
                Quat(0.25f * s, (m01 + m10) / s, (m02 + m20) / s, (m21 - m12) / s)
            } else if (m11 > m22) {
                val s = sqrt(1f + m11 - m00 - m22) * 2f
                Quat((m01 + m10) / s, 0.25f * s, (m12 + m21) / s, (m02 - m20) / s)
            } else {
                val s = sqrt(1f + m22 - m00 - m11) * 2f
                Quat((m02 + m20) / s, (m12 + m21) / s, 0.25f * s, (m10 - m01) / s)
            }
            return q.normalized()
        }

        /** Rotation that turns the -Z axis to look along [dir] with world up kept upright. */
        /** The shortest turn that takes direction [a] to direction [b]. */
        fun fromTo(a: Vec3, b: Vec3): Quat {
            val u = a.normalized(); val v = b.normalized()
            val d = u.dot(v)
            if (d < -0.99999f) {
                // Opposite: turn half way round any axis at right angles to a.
                val axis = (if (abs(u.x) < 0.9f) Vec3(1f, 0f, 0f) else Vec3(0f, 1f, 0f)).cross(u).normalized()
                return Quat(axis.x, axis.y, axis.z, 0f)
            }
            val c = u.cross(v)
            return Quat(c.x, c.y, c.z, 1f + d).normalized()
        }

        fun lookRotation(dir: Vec3): Quat {
            val d = dir.normalized()
            val yaw = atan2(-d.x, -d.z)
            val pitch = atan2(d.y, sqrt(d.x * d.x + d.z * d.z))
            return yawPitch(yaw, pitch)
        }
    }
}

/** Column-major 4x4 matrices as FloatArray(16), same layout OpenGL expects. */
object Mat4 {
    fun identity(out: FloatArray = FloatArray(16)): FloatArray {
        for (i in 0 until 16) out[i] = 0f
        out[0] = 1f; out[5] = 1f; out[10] = 1f; out[15] = 1f
        return out
    }

    /** out = a * b. [out] may not alias a or b. */
    fun mul(out: FloatArray, a: FloatArray, b: FloatArray): FloatArray {
        for (c in 0 until 4) for (r in 0 until 4) {
            var s = 0f
            for (k in 0 until 4) s += a[k * 4 + r] * b[c * 4 + k]
            out[c * 4 + r] = s
        }
        return out
    }

    fun mul(a: FloatArray, b: FloatArray): FloatArray = mul(FloatArray(16), a, b)

    /** Off-axis projection from tangent extents (all positive numbers, left/down measured outward). */
    fun frustumTan(out: FloatArray, tanLeft: Float, tanRight: Float, tanDown: Float, tanUp: Float, near: Float, far: Float): FloatArray {
        val l = -tanLeft * near; val r = tanRight * near
        val b = -tanDown * near; val t = tanUp * near
        identity(out)
        out[0] = 2f * near / (r - l)
        out[5] = 2f * near / (t - b)
        out[8] = (r + l) / (r - l)
        out[9] = (t + b) / (t - b)
        out[10] = -(far + near) / (far - near)
        out[11] = -1f
        out[14] = -2f * far * near / (far - near)
        out[15] = 0f
        return out
    }

    fun ortho(out: FloatArray, l: Float, r: Float, b: Float, t: Float, n: Float, f: Float): FloatArray {
        identity(out)
        out[0] = 2f / (r - l); out[5] = 2f / (t - b); out[10] = -2f / (f - n)
        out[12] = -(r + l) / (r - l); out[13] = -(t + b) / (t - b); out[14] = -(f + n) / (f - n)
        return out
    }

    /** Translation * rotation * scale. */
    fun trs(out: FloatArray, p: Vec3, q: Quat, sx: Float = 1f, sy: Float = 1f, sz: Float = 1f): FloatArray {
        val x = q.x; val y = q.y; val z = q.z; val w = q.w
        val xx = x * x; val yy = y * y; val zz = z * z
        val xy = x * y; val xz = x * z; val yz = y * z
        val wx = w * x; val wy = w * y; val wz = w * z
        out[0] = (1 - 2 * (yy + zz)) * sx; out[1] = (2 * (xy + wz)) * sx; out[2] = (2 * (xz - wy)) * sx; out[3] = 0f
        out[4] = (2 * (xy - wz)) * sy; out[5] = (1 - 2 * (xx + zz)) * sy; out[6] = (2 * (yz + wx)) * sy; out[7] = 0f
        out[8] = (2 * (xz + wy)) * sz; out[9] = (2 * (yz - wx)) * sz; out[10] = (1 - 2 * (xx + yy)) * sz; out[11] = 0f
        out[12] = p.x; out[13] = p.y; out[14] = p.z; out[15] = 1f
        return out
    }

    /** View matrix (world -> eye) for an eye at [p] with orientation [q]. */
    fun view(out: FloatArray, p: Vec3, q: Quat): FloatArray {
        val inv = q.conjugate()
        trs(out, Vec3(), inv)
        val t = inv.rotate(-p)
        out[12] = t.x; out[13] = t.y; out[14] = t.z
        return out
    }

    fun transformPoint(m: FloatArray, v: Vec3): Vec3 = Vec3(
        m[0] * v.x + m[4] * v.y + m[8] * v.z + m[12],
        m[1] * v.x + m[5] * v.y + m[9] * v.z + m[13],
        m[2] * v.x + m[6] * v.y + m[10] * v.z + m[14],
    )
}

data class Ray(val origin: Vec3, val dir: Vec3) {
    fun at(t: Float) = origin + dir * t
}

object VrMath {
    const val DEG = (Math.PI / 180.0).toFloat()

    /**
     * Converts the phone's rotation matrix (already remapped so X = screen right, Y = screen up,
     * Z = toward the viewer; values in the sensor's East-North-Up world, row-major 3x3)
     * into the head orientation in our GL world (Y up, the starting north is -Z).
     */
    fun sensorToGl(r: FloatArray): Quat {
        // GL = C * ENU, with C rows (1,0,0), (0,0,1), (0,-1,0).
        val m = floatArrayOf(
            r[0], r[1], r[2],
            r[6], r[7], r[8],
            -r[3], -r[4], -r[5],
        )
        return Quat.fromRowMajor3(m)
    }

    /** Removes [yawOffset] (radians) of heading so the recentered direction becomes -Z. */
    fun applyRecenter(q: Quat, yawOffset: Float): Quat =
        (Quat.axisAngle(0f, 1f, 0f, -yawOffset) * q).normalized()

    fun clamp(v: Float, a: Float, b: Float) = if (v < a) a else if (v > b) b else v

    fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = clamp((x - e0) / (e1 - e0), 0f, 1f)
        return t * t * (3 - 2 * t)
    }

    fun easeOutCubic(t: Float): Float { val u = 1 - clamp(t, 0f, 1f); return 1 - u * u * u }
    fun easeInOutCubic(t: Float): Float {
        val x = clamp(t, 0f, 1f)
        return if (x < 0.5f) 4 * x * x * x else 1 - (-2 * x + 2).let { it * it * it } / 2
    }

    fun angleDiff(a: Float, b: Float): Float {
        var d = a - b
        val pi = Math.PI.toFloat()
        while (d > pi) d -= 2 * pi
        while (d < -pi) d += 2 * pi
        return d
    }

    fun approxEq(a: Float, b: Float, eps: Float = 1e-4f) = abs(a - b) <= eps
}
