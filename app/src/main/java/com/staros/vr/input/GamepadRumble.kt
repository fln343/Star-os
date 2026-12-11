package com.staros.vr.input

import android.os.Build
import android.os.CombinedVibration
import android.os.VibrationEffect
import android.view.InputDevice
import android.util.Log

/**
 * Short vibrations on the Bluetooth gamepad: a light tick on clicks, and SteamVR games' own
 * controller haptics. Does nothing when there is no gamepad or it has no motor.
 */
class GamepadRumble {
    /** The gamepad that sent input last (UI thread). */
    @Volatile var deviceId = -1

    /** [side]: 0 left motor, 1 right motor, -1 both. [amplitude] 0..1. */
    fun pulse(ms: Long, amplitude: Float, side: Int = -1) {
        if (ms <= 0 || amplitude <= 0f) return
        val dev = device() ?: return
        val effect = VibrationEffect.createOneShot(ms.coerceIn(1, 2000), (amplitude * 255).toInt().coerceIn(1, 255))
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = dev.vibratorManager
                val ids = vm.vibratorIds
                if (ids.isEmpty()) return
                if (side >= 0 && ids.size >= 2) vm.getVibrator(ids[side.coerceAtMost(ids.size - 1)]).vibrate(effect)
                else vm.vibrate(CombinedVibration.createParallel(effect))
            } else {
                @Suppress("DEPRECATION") val v = dev.vibrator
                if (v.hasVibrator()) v.vibrate(effect)
            }
        } catch (t: Throwable) {
            Log.w("GamepadRumble", "vibrate failed", t)
        }
    }

    private fun device(): InputDevice? {
        InputDevice.getDevice(deviceId)?.let { if (isPad(it)) return it }
        for (id in InputDevice.getDeviceIds()) {
            val d = InputDevice.getDevice(id) ?: continue
            if (isPad(d)) { deviceId = id; return d }
        }
        return null
    }

    private fun isPad(d: InputDevice) = !d.isVirtual &&
        (d.sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
}
