package com.staros.vr

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter

/**
 * Debug builds only (release has a no-op twin): lets a developer drive VR from adb on an emulator,
 * where the head cannot be turned. Only senders holding android.permission.DUMP (the adb shell, never
 * a normal app) can reach it.
 *
 *   adb shell am broadcast -a com.staros.vr.DEV --ef yaw 10 --ef pitch -5 --ez press true
 *   adb shell am broadcast -a com.staros.vr.DEV --ez stats true   (window redraw counts in logcat)
 *   adb shell am broadcast -a com.staros.vr.DEV --ez alvrtest true (ALVR draws its waiting room into the eyes)
 */
object DevHooks {
    private const val ACTION = "com.staros.vr.DEV"

    fun install(sys: StarSystem) {
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val yaw = i.getFloatExtra("yaw", 0f)
                if (yaw != 0f) sys.tracker.turnYaw += Math.toRadians(yaw.toDouble()).toFloat()
                val pitch = i.getFloatExtra("pitch", Float.NaN)
                if (!pitch.isNaN()) sys.tracker.devPitch = Math.toRadians(pitch.toDouble()).toFloat()
                if (i.getBooleanExtra("stats", false)) sys.gl {
                for (p in sys.renderer.desktop.panels) android.util.Log.i("StarDev",
                    "${p.kind} draws=${p.host.draws} tex=${p.texture?.width}x${p.texture?.height} scale=${p.scale} visible=${p.visible}")
            }
            if (i.hasExtra("alvrtest")) {
                    val on = i.getBooleanExtra("alvrtest", false)
                    sys.steamVr.selfTest = on
                    sys.renderer.stream = if (on) sys.steamVr else null
                }
            if (i.getBooleanExtra("press", false)) {
                    sys.gl { sys.renderer.input.gaze.pressed = true }
                    sys.main.postDelayed({ sys.gl { sys.renderer.input.gaze.pressed = false } }, 150)
                }
            }
        }
        val f = IntentFilter(ACTION)
        // Only adb (which holds DUMP) can send it. The flag is ignored before Android 13.
        sys.activity.registerReceiver(r, f, android.Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
    }
}
