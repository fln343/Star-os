package com.staros.vr.panel

/**
 * Focus mode: one screen stays lit and everything else goes dark, so nothing pulls the eye away.
 * Off, the room and the other windows look normal.
 */
object FocusMode {
    /** How bright the room (camera view or place) stays: just enough to not feel lost. */
    const val PLACE_DIM = 0.08f
    /** How bright the other windows stay. */
    const val OTHER_WINDOW_DIM = 0.2f

    /** Brightness for a window of [kind]; the keyboard, dialogs and notices stay readable. */
    fun panelDim(active: Boolean, isFocusWindow: Boolean, kind: Panel.Kind): Float = when {
        !active || isFocusWindow -> 1f
        kind == Panel.Kind.KEYBOARD || kind == Panel.Kind.DIALOG || kind == Panel.Kind.TOAST || kind == Panel.Kind.CONTROLS -> 1f
        else -> OTHER_WINDOW_DIM
    }
}
