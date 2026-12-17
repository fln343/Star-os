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
    /** ... and this share further away. */
    const val POP_BACK = 0.14f

    /**
     * Push and pull with the hand: the distance multiplies, so the same hand move does more when
     * the screen is far (20 cm of reach doubles or halves it) and a big screen can go far away.
     */
    const val PUSH_GAIN = 3.0f
    /** Hand movements towards or away from you smaller than this (metres) do not move the screen: a still hand keeps it still. */
    const val PUSH_DEAD_ZONE = 0.025f
    /** A throw keeps the screen going this long at the hand's speed after letting go. */
    const val FLING_TIME = 0.3f
    /** Slower than this (ln of distance per second) is a let-go, not a throw. */
    const val FLING_MIN_SPEED = 2.0f
    /** A throw moves a screen at most this many times further (or nearer). */
    const val FLING_MAX = 1.7f
    /** A window may be at most this wide for each metre it is away (about 95 degrees of view). */
    const val WIDEST_PER_METRE = 2.2f

    /** Distance after the hand moved [reachDelta] metres away from the eyes (+) or towards them (−). */
    fun pushPull(startDistance: Float, reachDelta: Float) = startDistance * exp(reachDelta * PUSH_GAIN)

    /** [reachDelta] with the small, shaky part taken off. */
    fun deadZone(reachDelta: Float): Float = when {
        reachDelta > PUSH_DEAD_ZONE -> reachDelta - PUSH_DEAD_ZONE
        reachDelta < -PUSH_DEAD_ZONE -> reachDelta + PUSH_DEAD_ZONE
        else -> 0f
    }

    /** The nearest a window [width] metres wide may come: no screen fills more than about 95 degrees of view. */
    fun nearestFor(width: Float) = maxOf(PanelGeometry.MIN_DISTANCE, width / WIDEST_PER_METRE)

    /**
     * Where a screen ends up when let go at [distance] while the hand was moving at [logSpeed]
     * (change of ln(distance) per second): thrown away or pulled in a little further, or left.
     */
    fun fling(distance: Float, logSpeed: Float): Float {
        if (logSpeed <= FLING_MIN_SPEED && logSpeed >= -FLING_MIN_SPEED) return distance
        val f = exp(logSpeed * FLING_TIME).coerceIn(1f / FLING_MAX, FLING_MAX)
        return distance * f
    }

    /** Share of the way to go this frame (frame-rate independent). */
    fun glide(dt: Float) = 1f - exp(-dt * GLIDE_RATE)
    fun follow(dt: Float) = 1f - exp(-dt * FOLLOW_RATE)

    /** Sets [drawn] a little smaller and further than [target] so it glides into place. */
    fun popFrom(drawn: PanelGeometry, target: PanelGeometry) {
        drawn.copyFrom(target)
        drawn.width = target.width * POP_SCALE
        drawn.distance = target.distance * (1f + POP_BACK)
    }

    /** Where a closing window shrinks to while it fades. */
    fun closeTo(target: PanelGeometry) {
        target.width *= 0.94f
        target.distance *= 1f + POP_BACK * 0.7f
    }
}
