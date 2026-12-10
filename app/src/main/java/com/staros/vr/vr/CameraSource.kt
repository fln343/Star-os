package com.staros.vr.vr

/** Something that gives the GL thread a live camera picture (plain Camera2, or ARCore's camera). */
interface CameraSource {
    /** OES texture name, 0 when not ready. */
    val texture: Int
    val hasFrame: Boolean
    /** Field of view of the picture, radians. */
    val hFov: Float
    val vFov: Float
    /** Matrix taking quad UV (0..1, v up) to texture coordinates, picture upright. GL thread. */
    fun uvMatrix(displayDegrees: Int): FloatArray
}
