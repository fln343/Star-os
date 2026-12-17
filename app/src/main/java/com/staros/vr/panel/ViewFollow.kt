package com.staros.vr.panel

import com.staros.vr.vr.VrMath
import kotlin.math.abs

/**
 * Your screens come to where you look. While you look at one of them (or near its edge), nothing moves. Look for a
 * moment where none is (a screen on your right, one behind you, or lying down and looking up) and the screens that
 * come with you glide round so that the nearest of them is right in front of you, keeping how they sit around each
 * other. A screen you put somewhere yourself stays there ([Screen.moves] false). A glance away changes nothing, nor
 * does anything while you hold a window.
 */
class ViewFollow {
    /** A screen as seen from you: its middle's direction and half its size (radians). */
    data class Screen(val yaw: Float, val pitch: Float, val halfWidth: Float, val halfHeight: Float, val moves: Boolean = true)

    private var away = 0f

    /** The head's view now; returns how far to turn every screen (yaw, pitch; radians), or null to leave them. */
    fun update(headYaw: Float, headPitch: Float, screens: List<Screen>, dt: Float, holding: Boolean): Pair<Float, Float>? {
        if (holding || screens.isEmpty() || screens.any { seen(it, headYaw, headPitch) }) { away = 0f; return null }
        away += dt
        if (away < WAIT_S) return null
        away = 0f
        val want = headPitch.coerceIn(-MAX_PITCH, MAX_PITCH)
        val near = screens.filter { it.moves }.minByOrNull { s ->
            val dy = VrMath.angleDiff(headYaw, s.yaw); val dp = want - s.pitch
            dy * dy + dp * dp
        } ?: return null
        return VrMath.angleDiff(headYaw, near.yaw) to (want - near.pitch)
    }

    private fun seen(s: Screen, headYaw: Float, headPitch: Float) =
        abs(VrMath.angleDiff(headYaw, s.yaw)) < s.halfWidth + MARGIN && abs(headPitch - s.pitch) < s.halfHeight + MARGIN

    companion object {
        /** Looking this far past a screen's edge still counts as looking at it (about 12 degrees). */
        const val MARGIN = 0.21f
        const val WAIT_S = 1.0f
        /** Never quite overhead (or underfoot), where a screen would face you edge on. */
        const val MAX_PITCH = 1.25f
    }
}
