package com.staros.vr.panel

import kotlin.math.exp

/**
 * How windows move: everything glides to where it is going instead of jumping. Pure math, so the
 * feel can be tested without a headset.
 */
object Motion {
    /** Buttons, layouts, opening and closing: about a quarter of a second to settle. */
    const val GLIDE_RATE = 11f
    /** A window held by the hand follows it closely but smooths out the hand's shake. */
    const val FOLLOW_RATE = 22f
    /** A window that opens starts this much smaller ... */
    const val POP_SCALE = 0.9f
    /** ... and this many metres further away. */
    const val POP_BACK = 0.22f

    /**
     * Push and pull with the hand: the distance multiplies, so the same hand move does more when
     * the screen is far (20 cm of reach doubles or halves it) and a big screen can go far away.
     */
    const val PUSH_GAIN = 3.5f
    /** A throw keeps the screen going this long at the hand's speed after letting go. */
    const val FLING_TIME = 0.4f
    /** Slower than this (distance doublings per second, roughly) is a let-go, not a throw. */
    const val FLING_MIN_SPEED = 1.1f

    /** Distance after the hand moved [reachDelta] metres away from the eyes (+) or towards them (−). */
    fun pushPull(startDistance: Float, reachDelta: Float) = startDistance * exp(reachDelta * PUSH_GAIN)

    /**
     * Where a screen ends up when let go at [distance] while the hand was moving at [logSpeed]
     * (change of ln(distance) per second): thrown away or pulled in a little further, or left.
     */
    fun fling(distance: Float, logSpeed: Float): Float =
        if (logSpeed > FLING_MIN_SPEED || logSpeed < -FLING_MIN_SPEED) distance * exp(logSpeed * FLING_TIME) else distance

    /** Share of the way to go this frame (frame-rate independent). */
    fun glide(dt: Float) = 1f - exp(-dt * GLIDE_RATE)
    fun follow(dt: Float) = 1f - exp(-dt * FOLLOW_RATE)

    /** Sets [drawn] a little smaller and further than [target] so it glides into place. */
    fun popFrom(drawn: PanelGeometry, target: PanelGeometry) {
        drawn.copyFrom(target)
        drawn.width = target.width * POP_SCALE
        drawn.distance = target.distance + POP_BACK
    }

    /** Where a closing window shrinks to while it fades. */
    fun closeTo(target: PanelGeometry) {
        target.width *= 0.94f
        target.distance += POP_BACK * 0.7f
    }
}
