package com.staros.vr.ui

import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** The tutorial cube: sits on the floor until taken or hit; carried in a hand; thrown, it flies, spins, bounces and settles. */
class CubeBody(val pos: Vec3, size: Float, var floorY: Float = -1.6f) {
    var size = size
        private set
    val vel = Vec3()
    var rot = Quat()
        private set
    private var spinAxis = Vec3(1f, 0f, 0f)
    private var spin = 0f
    var flying = false
        private set
    var landed = false
        private set
    /** In a hand: it goes where the hand takes it. */
    var held = false
        private set
    /** Resting cubes sit on the floor (6DoF, where the floor is real), not in the air. */
    var restsOnFloor = false

    fun scaleTo(s: Float) { size = s.coerceIn(MIN_SIZE, MAX_SIZE) }

    /** Knock the cube along [dir] (normalised inside); [speed] in m/s. */
    fun hit(dir: Vec3, speed: Float = 3.2f) {
        val d = dir.normalized()
        vel.set(d * speed + Vec3(0f, 2.2f, 0f))
        val axis = d.cross(Vec3(0f, 1f, 0f))
        spinAxis = if (axis.length() > 1e-3f) axis.normalized() else Vec3(1f, 0f, 0f)
        spin = -9f
        flying = true
        landed = false
    }

    /** Taken in a hand. */
    fun hold() { held = true; flying = false; vel.set(Vec3()); spin = 0f }

    /** Carried: follows the hand, never into the floor. */
    fun moveTo(p: Vec3) {
        pos.set(p)
        if (pos.y - size / 2f < floorY) pos.y = floorY + size / 2f
    }

    /** Let go with the hand's speed [v] (m/s): a throw, or just a drop. */
    fun letGo(v: Vec3) {
        held = false
        val speed = v.length()
        vel.set(if (speed > MAX_THROW) v * (MAX_THROW / speed) else v)
        val axis = v.cross(Vec3(0f, 1f, 0f))
        spinAxis = if (axis.length() > 1e-3f) axis.normalized() else Vec3(1f, 0f, 0f)
        spin = -2.5f * min(speed, MAX_THROW)
        flying = true
        landed = false
    }

    fun step(dt: Float) {
        if (held) return
        if (!flying) {
            if (restsOnFloor) pos.y = floorY + size / 2f
            return
        }
        vel.y -= GRAVITY * dt
        pos.x += vel.x * dt; pos.y += vel.y * dt; pos.z += vel.z * dt
        val half = size / 2f
        if (pos.y - half < floorY) {
            pos.y = floorY + half
            if (vel.y < 0f) vel.y = -vel.y * 0.42f
            vel.x *= 0.78f; vel.z *= 0.78f
            spin *= 0.6f
            landed = true
            if (abs(vel.y) < 0.35f) vel.y = 0f
        }
        // Soft walls so the cube never leaves the play space.
        val r = sqrt(pos.x * pos.x + pos.z * pos.z)
        if (r > ROOM_RADIUS) {
            val nx = pos.x / r; val nz = pos.z / r
            pos.x = nx * ROOM_RADIUS; pos.z = nz * ROOM_RADIUS
            val out = vel.x * nx + vel.z * nz
            if (out > 0f) { vel.x -= 1.6f * out * nx; vel.z -= 1.6f * out * nz }
        }
        if (abs(spin) > 1e-3f) rot = (rot * Quat.axisAngle(spinAxis.x, spinAxis.y, spinAxis.z, spin * dt)).normalized()
        val onFloor = pos.y - half <= floorY + 1e-4f
        if (onFloor) {
            // Rolling friction.
            val k = max(0f, 1f - 3.5f * dt)
            vel.x *= k; vel.z *= k; spin *= k
            if (vel.length() < 0.06f) { vel.set(Vec3()); spin = 0f; flying = false }
        }
    }

    /** Distance along the ray to the cube (its bounding box, a little generous), or null. */
    fun rayHit(origin: Vec3, dir: Vec3): Float? {
        val h = size / 2f
        var tMin = 0f; var tMax = Float.MAX_VALUE
        val o = floatArrayOf(origin.x, origin.y, origin.z)
        val d = floatArrayOf(dir.x, dir.y, dir.z)
        val c = floatArrayOf(pos.x, pos.y, pos.z)
        for (i in 0..2) {
            if (abs(d[i]) < 1e-6f) {
                if (o[i] < c[i] - h || o[i] > c[i] + h) return null
            } else {
                var t1 = (c[i] - h - o[i]) / d[i]
                var t2 = (c[i] + h - o[i]) / d[i]
                if (t1 > t2) { val t = t1; t1 = t2; t2 = t }
                tMin = max(tMin, t1); tMax = min(tMax, t2)
                if (tMin > tMax) return null
            }
        }
        return tMin
    }

    /** Is a point (a hand) touching the cube? */
    fun touches(p: Vec3, margin: Float = 0.06f): Boolean {
        val h = size / 2f + margin
        return abs(p.x - pos.x) <= h && abs(p.y - pos.y) <= h && abs(p.z - pos.z) <= h
    }

    companion object {
        const val GRAVITY = 6.5f
        const val MIN_SIZE = 0.08f
        const val MAX_SIZE = 0.9f
        const val ROOM_RADIUS = 4f
        /** A hard throw, not a jump across the house when tracking glitches. */
        const val MAX_THROW = 7f
    }
}
