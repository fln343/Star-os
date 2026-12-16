package com.staros.vr.input

/**
 * What a pointer's press did since the last frame. A screen tap or a button press is counted when
 * it begins, so one that also ended before the next frame (a quick tap while a frame ran long) is
 * still a tap instead of being lost. Hand pinches are read every frame and have no count.
 */
object PressEdge {
    enum class Kind { NONE, PRESS, HOLD, RELEASE, TAP }

    fun of(pressed: Boolean, wasPressed: Boolean, begun: Int, seen: Int): Kind = when {
        pressed && !wasPressed -> Kind.PRESS
        pressed -> Kind.HOLD
        wasPressed -> Kind.RELEASE
        begun != seen -> Kind.TAP
        else -> Kind.NONE
    }
}
