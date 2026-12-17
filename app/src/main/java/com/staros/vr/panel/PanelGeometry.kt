package com.staros.vr.panel

import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Where a ray meets a window: u,v in 0..1 (v = 0 at the top), t = distance along the ray. */
data class PanelHit(val u: Float, val v: Float, val t: Float)

/**
 * Shape and place of one window, in metres, around the person (who stands at the origin).
 * A window sits on a sphere around the person ([yaw], [pitch], [distance]) and always faces them.
 * When [curved], it bends around the person like a cylinder; [curvature] 1 = the cylinder's
 * centre is exactly at the person, so every point is equally far away (edges as sharp as the
 * middle); smaller values bend less.
 */
class PanelGeometry(
    var yaw: Float = 0f,
    var pitch: Float = 0f,
    var distance: Float = 2f,
    var width: Float = 1.6f,
    /** height / width */
    var aspect: Float = 0.625f,
    var curved: Boolean = false,
    var curvature: Float = 0.75f,
) {
    /** Middle of the sphere: where the person stood when the windows were set around them (it follows them room to room). */
    val center = Vec3()
    /** When set, the window is placed here instead of on the sphere (e.g. tutorial board). */
    var fixedPosition: Vec3? = null
    var fixedRotation: Quat? = null

    val height get() = width * aspect

    val rotation: Quat get() = fixedRotation ?: Quat.yawPitch(yaw, pitch)

    val position: Vec3 get() = fixedPosition ?: (center + rotation.rotate(Vec3(0f, 0f, -distance)))

    /** Bend radius; 0 when flat. */
    val radius: Float get() {
        if (!curved || curvature < 0.02f) return 0f
        return distance / curvature.coerceAtMost(1f)
    }

    /** Total bend angle across the window in radians; 0 when flat. */
    val arc: Float get() {
        val r = radius
        return if (r <= 0f) 0f else (width / r).coerceAtMost(MAX_ARC)
    }

    /** Point on the window for u,v (v = 0 top) in world space. */
    fun pointAt(u: Float, v: Float): Vec3 = rotation.rotate(localPoint(u, v)) + position

    fun localPoint(u: Float, v: Float): Vec3 {
        val x = u - 0.5f
        val y = (0.5f - v) * height
        val a = arc
        if (a <= 0f) return Vec3(x * width, y, 0f)
        val r = width / a
        val ang = x * a
        return Vec3(sin(ang) * r, y, r - cos(ang) * r)
    }

    /** World-space unit normal (towards the person) at u. */
    fun normalAt(u: Float): Vec3 {
        val a = arc
        val ang = (u - 0.5f) * a
        val n = if (a <= 0f) Vec3(0f, 0f, 1f) else Vec3(-sin(ang), 0f, cos(ang))
        return rotation.rotate(n)
    }

    fun hit(origin: Vec3, dir: Vec3): PanelHit? {
        val inv = rotation.conjugate()
        val o = inv.rotate(origin - position)
        val d = inv.rotate(dir)
        val h = height
        val a = arc
        if (a <= 0f) {
            if (d.z > -1e-6f) return null // parallel or going away from the window's face
            val t = -o.z / d.z
            if (t <= 0f) return null
            val x = o.x + d.x * t
            val y = o.y + d.y * t
            val u = x / width + 0.5f
            val v = 0.5f - y / h
            if (u < 0f || u > 1f || v < 0f || v > 1f) return null
            return PanelHit(u, v, t)
        }
        val r = width / a
        // Cylinder around the vertical axis through (0, *, r).
        val oz = o.z - r
        val qa = d.x * d.x + d.z * d.z
        if (qa < 1e-9f) return null
        val qb = 2f * (o.x * d.x + oz * d.z)
        val qc = o.x * o.x + oz * oz - r * r
        val disc = qb * qb - 4f * qa * qc
        if (disc < 0f) return null
        val sq = sqrt(disc)
        val t0 = (-qb - sq) / (2f * qa)
        val t1 = (-qb + sq) / (2f * qa)
        for (t in floatArrayOf(t0, t1)) {
            if (t <= 0f) continue
            val px = o.x + d.x * t
            val py = o.y + d.y * t
            val pz = o.z + d.z * t
            if (r - pz <= 0f) continue // the back half of the cylinder
            val ang = atan2(px, r - pz)
            val u = ang / a + 0.5f
            val v = 0.5f - py / h
            if (u < 0f || u > 1f || v < 0f || v > 1f) continue
            return PanelHit(u, v, t)
        }
        return null
    }

    /** Angular width seen from the person, radians (used to pick a sharp enough texture). */
    fun angularWidth(): Float {
        val a = arc
        if (a > 0f) {
            // Seen from the centre of a curvature-1 cylinder this equals the arc.
            return (width / distance).coerceAtMost(a.coerceAtLeast(width / distance))
        }
        return 2f * kotlin.math.atan(width / 2f / distance)
    }

    fun copyFrom(o: PanelGeometry) {
        yaw = o.yaw; pitch = o.pitch; distance = o.distance; width = o.width; aspect = o.aspect
        curved = o.curved; curvature = o.curvature
        center.set(o.center)
    }

    companion object {
        const val MAX_ARC = 2.6f
        /** Windows within reach are small (as big to the eye as a big one further away). */
        const val MIN_WIDTH = 0.12f
        /** About 900 inches: as big as anyone asks for (a 300-inch screen is 6.6 m wide). */
        const val MAX_WIDTH = 20f
        const val MIN_DISTANCE = 0.3f
        /** Far enough for the biggest screen to fit in view. */
        const val MAX_DISTANCE = 25f

        /** Yaw and pitch of a direction (the inverse of placing a window there). */
        fun yawPitchOf(dir: Vec3): Pair<Float, Float> {
            val n = dir.normalized()
            val yaw = atan2(-n.x, -n.z)
            val pitch = kotlin.math.asin(n.y.coerceIn(-1f, 1f))
            return yaw to pitch
        }

        fun nearlyEqual(a: Float, b: Float) = abs(a - b) < 1e-3f
    }
}
