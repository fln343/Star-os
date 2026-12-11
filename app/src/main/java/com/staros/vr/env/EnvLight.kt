package com.staros.vr.env

import kotlin.math.exp
import kotlin.math.max

/**
 * Light from the place: windows and hands take a little of the room's colour (warm in the palace,
 * green in the forest, blue at night), so they sit in the room instead of floating on top of it.
 * Windows stay readable: they take only the hue, and only a little of it.
 */
object EnvLight {
    /** How much of the room's hue the windows take. */
    const val PANEL = 0.12f
    /** Hands are objects in the room: more of its hue, and darker in a dark room. */
    const val HAND = 0.35f
    const val DARK_HANDS = 0.7f

    fun panels(r: Float, g: Float, b: Float) = hue(r, g, b, PANEL)

    fun hands(r: Float, g: Float, b: Float): FloatArray {
        val c = hue(r, g, b, HAND)
        val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val shade = DARK_HANDS + (1f - DARK_HANDS) * (lum / 0.45f).coerceIn(0f, 1f)
        for (i in 0..2) c[i] *= shade
        return c
    }

    /** Moves [cur] toward [target], most of the way in about half a second. */
    fun ease(cur: FloatArray, target: FloatArray, dt: Float) {
        val k = 1f - exp(-dt * 5f)
        for (i in 0..2) cur[i] += (target[i] - cur[i]) * k
    }

    private fun hue(r: Float, g: Float, b: Float, strength: Float): FloatArray {
        val m = max(r, max(g, b))
        if (m < 1e-3f) return floatArrayOf(1f, 1f, 1f)
        return floatArrayOf(1f - strength * (1f - r / m), 1f - strength * (1f - g / m), 1f - strength * (1f - b / m))
    }
}
