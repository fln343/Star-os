package com.staros.vr.stream

import android.view.KeyEvent
import com.staros.vr.stream.AlvrNative.Button
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * A Bluetooth gamepad as two Quest Touch controllers for SteamVR games:
 * A B on the right, X Y on the left, L1/R1 grip, L2/R2 trigger, the sticks, stick clicks, Start =
 * menu. Select is handled by [SteamVr] (tap = SteamVR dashboard, hold = back to Star OS).
 * Keeps the state and hands out only what changed since the last call.
 */
class TouchMapper {
    private val now = FloatArray(Button.COUNT)
    private val sent = FloatArray(Button.COUNT) { Float.NaN }
    private val triggerKey = FloatArray(2)
    private val triggerAxis = FloatArray(2)
    private val gripKey = FloatArray(2)
    private val handTrigger = FloatArray(2)
    private val handGrip = FloatArray(2)
    private val stick = FloatArray(4)
    private val clicks = BooleanArray(Button.COUNT)

    init { derive() }

    /** True when the key belongs to the controllers. */
    fun key(code: Int, down: Boolean): Boolean {
        val v = if (down) 1f else 0f
        when (code) {
            KeyEvent.KEYCODE_BUTTON_A -> press(Button.RIGHT_A, down)
            KeyEvent.KEYCODE_BUTTON_B -> press(Button.RIGHT_B, down)
            KeyEvent.KEYCODE_BUTTON_X -> press(Button.LEFT_X, down)
            KeyEvent.KEYCODE_BUTTON_Y -> press(Button.LEFT_Y, down)
            KeyEvent.KEYCODE_BUTTON_L1 -> gripKey[0] = v
            KeyEvent.KEYCODE_BUTTON_R1 -> gripKey[1] = v
            KeyEvent.KEYCODE_BUTTON_L2 -> triggerKey[0] = v
            KeyEvent.KEYCODE_BUTTON_R2 -> triggerKey[1] = v
            KeyEvent.KEYCODE_BUTTON_THUMBL -> press(Button.LEFT_STICK_CLICK, down)
            KeyEvent.KEYCODE_BUTTON_THUMBR -> press(Button.RIGHT_STICK_CLICK, down)
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU -> press(Button.LEFT_MENU, down)
            else -> return false
        }
        derive()
        return true
    }

    /** Stick axes as Android reports them (down is +1) and trigger axes 0..1. */
    fun axes(leftX: Float, leftY: Float, rightX: Float, rightY: Float, leftTrigger: Float, rightTrigger: Float) {
        stick[0] = dead(leftX); stick[1] = 0f - dead(leftY)
        stick[2] = dead(rightX); stick[3] = 0f - dead(rightY)
        triggerAxis[0] = leftTrigger.coerceIn(0f, 1f)
        triggerAxis[1] = rightTrigger.coerceIn(0f, 1f)
        derive()
    }

    /** A tracked hand: pinch strength as the trigger, a closed fist as the grip (0..1). */
    fun hand(right: Boolean, trigger: Float, grip: Float) {
        val i = if (right) 1 else 0
        handTrigger[i] = trigger.coerceIn(0f, 1f); handGrip[i] = grip.coerceIn(0f, 1f)
        derive()
    }

    /** Pressing the Quest "system" button (opens the SteamVR dashboard). */
    fun system(down: Boolean) { press(Button.RIGHT_SYSTEM, down); derive() }

    /** Everything released (the stream stopped, or the gamepad went away). */
    fun releaseAll() {
        now.fill(0f); clicks.fill(false); triggerKey.fill(0f); triggerAxis.fill(0f); stick.fill(0f)
        gripKey.fill(0f); handTrigger.fill(0f); handGrip.fill(0f)
        derive()
    }

    /** Send everything again next time (a new stream started). */
    fun resend() = sent.fill(Float.NaN)

    /** What changed since the last call, or null. */
    fun changes(): Pair<IntArray, FloatArray>? {
        var n = 0
        for (i in 0 until Button.COUNT) if (now[i] != sent[i]) n++
        if (n == 0) return null
        val ids = IntArray(n); val values = FloatArray(n)
        var k = 0
        for (i in 0 until Button.COUNT) if (now[i] != sent[i]) {
            ids[k] = i; values[k] = now[i]; k++
            sent[i] = now[i]
        }
        return ids to values
    }

    fun value(id: Int) = now[id]

    private fun press(id: Int, down: Boolean) { clicks[id] = down; now[id] = if (down) 1f else 0f }

    /** Touch sensors and combined values follow from the presses and axes. */
    private fun derive() {
        now[Button.LEFT_TRIGGER] = max(max(triggerKey[0], triggerAxis[0]), handTrigger[0])
        now[Button.RIGHT_TRIGGER] = max(max(triggerKey[1], triggerAxis[1]), handTrigger[1])
        now[Button.LEFT_GRIP] = max(gripKey[0], handGrip[0])
        now[Button.RIGHT_GRIP] = max(gripKey[1], handGrip[1])
        now[Button.LEFT_TRIGGER_TOUCH] = if (now[Button.LEFT_TRIGGER] > 0.05f) 1f else 0f
        now[Button.RIGHT_TRIGGER_TOUCH] = if (now[Button.RIGHT_TRIGGER] > 0.05f) 1f else 0f
        now[Button.LEFT_STICK_X] = stick[0]; now[Button.LEFT_STICK_Y] = stick[1]
        now[Button.RIGHT_STICK_X] = stick[2]; now[Button.RIGHT_STICK_Y] = stick[3]
        val leftStick = clicks[Button.LEFT_STICK_CLICK] || len(stick[0], stick[1]) > 0.1f
        val rightStick = clicks[Button.RIGHT_STICK_CLICK] || len(stick[2], stick[3]) > 0.1f
        now[Button.LEFT_STICK_TOUCH] = if (leftStick) 1f else 0f
        now[Button.RIGHT_STICK_TOUCH] = if (rightStick) 1f else 0f
        now[Button.LEFT_X_TOUCH] = if (clicks[Button.LEFT_X]) 1f else 0f
        now[Button.LEFT_Y_TOUCH] = if (clicks[Button.LEFT_Y]) 1f else 0f
        now[Button.RIGHT_A_TOUCH] = if (clicks[Button.RIGHT_A]) 1f else 0f
        now[Button.RIGHT_B_TOUCH] = if (clicks[Button.RIGHT_B]) 1f else 0f
        // The thumb rests when it is not on a button or stick (games use this for the hand pose).
        val leftThumb = leftStick || clicks[Button.LEFT_X] || clicks[Button.LEFT_Y]
        val rightThumb = rightStick || clicks[Button.RIGHT_A] || clicks[Button.RIGHT_B]
        now[Button.LEFT_THUMBREST] = if (leftThumb) 0f else 1f
        now[Button.RIGHT_THUMBREST] = if (rightThumb) 0f else 1f
    }

    companion object {
        const val DEAD = 0.12f
        fun dead(v: Float): Float {
            val a = abs(v)
            if (a < DEAD) return 0f
            return (if (v < 0) -1f else 1f) * ((a - DEAD) / (1f - DEAD)).coerceAtMost(1f)
        }
        private fun len(x: Float, y: Float) = sqrt(x * x + y * y)
    }
}
