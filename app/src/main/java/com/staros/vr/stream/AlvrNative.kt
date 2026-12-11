package com.staros.vr.stream

import android.content.Context

/**
 * Star OS's bridge to the ALVR client (native/alvr, ALVR is MIT licensed). Streams SteamVR from the
 * user's own PC on the local network; nothing else goes on the network.
 *
 * Threads: [create], [resume], [send*][sendTracking] on any thread; [pause] and [destroy] block, so
 * never on the UI thread; [pollEvent] and every `gl*` only on the GL thread.
 */
object AlvrNative {
    /** Why the native part is missing (32-bit phones get no library), or null when it loaded. */
    val loadError: Throwable? = try {
        System.loadLibrary("star_alvr"); null
    } catch (t: Throwable) {
        t
    }
    val available get() = loadError == null

    @JvmStatic external fun create(context: Context, eyeWidth: Int, eyeHeight: Int, refreshRates: FloatArray, logs: Boolean): Boolean
    @JvmStatic external fun resume()
    @JvmStatic external fun pause()
    @JvmStatic external fun destroy()

    /** Tangents per eye (left, right, down, up) and eye distance in metres. */
    @JvmStatic external fun sendViews(tangents: FloatArray, ipdM: Float)
    /** 21 floats: head, left, right (x y z w, x y z; standing space). [hands]: bit 0 left, bit 1 right. */
    @JvmStatic external fun sendTracking(timeNs: Long, poses: FloatArray, hands: Int)
    /** [ids] from [Button]. */
    @JvmStatic external fun sendButtons(ids: IntArray, values: FloatArray)

    /** `hud\n…`, `start\nw\nh\nfps`, `stop`, `decoder-error\ncodec`, or null. */
    @JvmStatic external fun pollEvent(): String?
    @JvmStatic external fun glStart(textures: IntArray): Boolean
    /** 0 nothing yet, 1 the last frame again (turned to the head), 2 a new frame. */
    @JvmStatic external fun glRender(head: FloatArray): Int
    @JvmStatic external fun glStop()
    @JvmStatic external fun glRelease()
    @JvmStatic external fun glSelfTest(textures: IntArray, width: Int, height: Int, head: FloatArray): Boolean
    /** Which step of the last failed picture call failed (for the log). */
    @JvmStatic external fun lastFailure(): String?

    /** Quest Touch inputs, numbered as in native/alvr/src/lib.rs (BUTTONS). */
    object Button {
        const val LEFT_X = 0
        const val LEFT_X_TOUCH = 1
        const val LEFT_Y = 2
        const val LEFT_Y_TOUCH = 3
        const val LEFT_MENU = 4
        const val LEFT_GRIP = 5
        const val LEFT_TRIGGER = 6
        const val LEFT_TRIGGER_TOUCH = 7
        const val LEFT_STICK_X = 8
        const val LEFT_STICK_Y = 9
        const val LEFT_STICK_CLICK = 10
        const val LEFT_STICK_TOUCH = 11
        const val LEFT_THUMBREST = 12
        const val RIGHT_A = 13
        const val RIGHT_A_TOUCH = 14
        const val RIGHT_B = 15
        const val RIGHT_B_TOUCH = 16
        const val RIGHT_SYSTEM = 17
        const val RIGHT_GRIP = 18
        const val RIGHT_TRIGGER = 19
        const val RIGHT_TRIGGER_TOUCH = 20
        const val RIGHT_STICK_X = 21
        const val RIGHT_STICK_Y = 22
        const val RIGHT_STICK_CLICK = 23
        const val RIGHT_STICK_TOUCH = 24
        const val RIGHT_THUMBREST = 25
        const val COUNT = 26
    }
}
