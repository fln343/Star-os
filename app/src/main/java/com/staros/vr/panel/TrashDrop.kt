package com.staros.vr.panel

/**
 * Closing a screen by throwing it away: hold it and bring it well down, a bin comes up under it; bring it all the way
 * down onto the bin and let go, and it is gone. Pitches in radians (as a window's), below the eyes negative.
 */
object TrashDrop {
    /** About 25 degrees down: the bin comes up. */
    const val SHOW_PITCH = -0.44f
    /** About 40 degrees down: over the bin. */
    const val DROP_PITCH = -0.70f
    /** Where the bin sits (about 50 degrees down), and how far. */
    const val BIN_PITCH = -0.88f
    const val BIN_DISTANCE = 1.3f

    fun shows(pitch: Float) = pitch < SHOW_PITCH
    fun over(pitch: Float) = pitch < DROP_PITCH
}
