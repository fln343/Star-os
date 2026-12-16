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
    /** The top of whatever is under it (another cube), set each frame by [CubeWorld]; NaN = only the floor. */
    var supportY = Float.NaN

    /** What it lands on and rests on: the floor, or a cube under it. */
    val groundY get() = if (supportY.isNaN()) floorY else max(floorY, supportY)

    /** It sits where it is, on whatever is under it, and falls if that goes. */
    fun rest() { landed = true }

    /** Knocked by something with velocity [v] (m/s): it starts moving. */
    fun push(v: Vec3) {
        if (held) return
        vel.set(vel + v)
        if (!flying) {
            val axis = v.cross(Vec3(0f, 1f, 0f))
            spinAxis = if (axis.length() > 1e-3f) axis.normalized() else Vec3(1f, 0f, 0f)
            spin = -1.5f * min(v.length(), MAX_THROW)
        }
        flying = true
    }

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
        val ground = groundY
        if (!flying) {
            if (restsOnFloor) pos.y = ground + size / 2f
            // What it rested on was taken away or knocked off: it falls.
            else if (landed && pos.y - size / 2f > ground + 0.01f) { flying = true; vel.set(Vec3()) }
            if (!flying) return
        }
        vel.y -= GRAVITY * dt
        pos.x += vel.x * dt; pos.y += vel.y * dt; pos.z += vel.z * dt
        val half = size / 2f
        if (pos.y - half < ground) {
            pos.y = ground + half
            // A real landing bounces and loses some speed; sliding along the ground only meets friction (below).
            if (vel.y < -IMPACT) {
                vel.y = -vel.y * 0.42f
                vel.x *= 0.78f; vel.z *= 0.78f
                spin *= 0.6f
            } else if (vel.y < 0f) vel.y = 0f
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
        val onFloor = pos.y - half <= ground + 1e-4f
        if (onFloor) {
            // Rolling friction.
            val k = max(0f, 1f - 3.5f * dt)
            vel.x *= k; vel.z *= k; spin *= k
            if (vel.length() < 0.06f) {
                vel.set(Vec3()); spin = 0f; flying = false
                // Settles flat on a face (a cube looks the same on any face): only its turn about the vertical stays.
                val f = rot.rotate(Vec3(0f, 0f, -1f))
                rot = Quat.axisAngle(0f, 1f, 0f, kotlin.math.atan2(-f.x, -f.z))
            }
        }
    }

    /** Distance along the ray to the cube (its bounding box, made [margin] bigger each way), or null. */
    fun rayHit(origin: Vec3, dir: Vec3, margin: Float = 0f): Float? {
        val h = size / 2f + margin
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
        /** Falling faster than this (m/s) onto the ground is a landing, not sliding along it. */
        const val IMPACT = 0.5f
        const val MIN_SIZE = 0.08f
        const val MAX_SIZE = 0.9f
        const val ROOM_RADIUS = 4f
        /** A hard throw, not a jump across the house when tracking glitches. */
        const val MAX_THROW = 7f
    }
}
