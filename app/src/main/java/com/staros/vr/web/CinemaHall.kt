package com.staros.vr.web

import kotlin.math.atan
import kotlin.math.tan

/**
 * The cinema hall's screen (env_cinema.glsl) as seen from your seat: 14 m wide, from 1.6 m below your eyes to
 * 6.3 m above, 14.5 m ahead. In the hall your own screen takes its place, exactly over it: one screen, the one you
 * use, not a second big one for show.
 */
object CinemaHall {
    const val SCREEN_Z = 14.5f
    const val HALF_WIDTH = 7f
    const val BOTTOM = -1.6f
    const val TOP = 6.3f
    /** How far your screen is put (the hall is drawn far away; this keeps it easy to reach and to read). */
    const val DISTANCE = 6f

    data class Seat(val pitch: Float, val distance: Float, val width: Float)

    /** Where your screen goes for a picture [aspect] (height / width): as wide as the hall's, or as tall if it is taller. */
    fun seat(aspect: Float): Seat {
        val halfW = atan(HALF_WIDTH / SCREEN_Z)
        val low = atan(BOTTOM / SCREEN_Z); val high = atan(TOP / SCREEN_Z)
        val halfH = (high - low) / 2f
        var width = 2f * DISTANCE * tan(halfW)
        val fitH = 2f * DISTANCE * tan(halfH)
        if (width * aspect > fitH) width = fitH / aspect
        return Seat((low + high) / 2f, DISTANCE, width)
    }
}
