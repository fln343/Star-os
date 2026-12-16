package com.staros.vr.panel

import com.staros.vr.vr.Vec3
import kotlin.math.exp
import kotlin.math.hypot

/**
 * Your windows come with you (6DoF): step around them freely, but walk off to another spot or
 * room and they glide after you and settle around where you stop. Without walking tracking
 * they sit around the middle again.
 */
class Walkabout {
    /** The middle the windows sit around (only x and z move; height stays as it was set). */
    val center = Vec3()
    var moving = false
        private set

    /**
     * One frame; true when [center] changed. [nearest] = how far you are from the closest window (m):
     * walking up to a window or a board never sends it away, only walking off from all of them does.
     */
    fun update(head: Vec3, tracked: Boolean, on: Boolean, dt: Float, nearest: Float = Float.MAX_VALUE): Boolean {
        val tx = if (tracked && on) head.x else 0f
        val tz = if (tracked && on) head.z else 0f
        val far = hypot(tx - center.x, tz - center.z)
        if (!moving) {
            // Following: start once you have walked well away from the windows; untracked: go home.
            if (tracked && on) { if (far <= START_M || nearest < NEAR_M) return false }
            else if (far <= 0.01f) return false
            moving = true
        }
        val k = 1f - exp(-dt * SPEED)
        center.x += (tx - center.x) * k
        center.z += (tz - center.z) * k
        if (hypot(tx - center.x, tz - center.z) < STOP_M) {
            if (!(tracked && on)) { center.x = tx; center.z = tz }
            moving = false
        }
        return true
    }

    /** Come to where I am now (palm up, the menu button), even after a short step. */
    fun callOver() { moving = true }

    /** Where you stand is the middle again (recentering): windows around you at once. */
    fun reset() { center.set(Vec3()); moving = false }

    companion object {
        /** Further than a window usually is, so walking up to one does not push it away. */
        const val START_M = 2.0f
        /** Within this of a window you are using it (or walking up to it): it stays where it is. */
        const val NEAR_M = 1.6f
        const val STOP_M = 0.08f
        /** About 2 s to catch up: calm, never a jump. */
        const val SPEED = 1.6f
    }
}
