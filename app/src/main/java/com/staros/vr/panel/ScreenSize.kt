package com.staros.vr.panel

import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A screen's size the way TVs are sold: the diagonal in inches. */
object ScreenSize {
    private const val METRES_PER_INCH = 0.0254f

    /** Diagonal in inches of a picture [widthM] metres wide whose height is [aspect] × its width. */
    fun inches(widthM: Float, aspect: Float): Int {
        if (widthM <= 0f) return 0
        val a = if (aspect > 0f) aspect else 0f
        return (widthM * sqrt(1f + a * a) / METRES_PER_INCH).roundToInt()
    }

    /** The width in metres that gives a diagonal of [inches]. */
    fun widthFor(inches: Float, aspect: Float): Float {
        val a = if (aspect > 0f) aspect else 0f
        return inches * METRES_PER_INCH / sqrt(1f + a * a)
    }
}
