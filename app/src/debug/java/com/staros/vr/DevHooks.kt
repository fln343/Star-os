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
 *   adb shell am broadcast -a com.staros.vr.DEV --ez chess true   (opens 3D chess)
 *   adb shell am broadcast -a com.staros.vr.DEV --ef lookYaw -4 --ef lookPitch -48 (the whole head, in degrees,
 *     instead of the emulator's sensors; --ez lookOff true gives the sensors back)
 *   adb shell am broadcast -a com.staros.vr.DEV --ez chessHere true  (board in front again)
 *   adb shell am broadcast -a com.staros.vr.DEV --ez chessState true (the position and moves in logcat, tag StarDev)
 *   adb shell am broadcast -a com.staros.vr.DEV --ei bootframes 30 (the start-up animation, frame by frame,
 *     as PNGs in the app's external files folder "boot", drawn by BootView itself)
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
            if (i.getBooleanExtra("chess", false)) sys.openChess()
            if (i.hasExtra("lookYaw") || i.hasExtra("lookPitch")) {
                    val ly = Math.toRadians(i.getFloatExtra("lookYaw", 0f).toDouble()).toFloat()
                    val lp = Math.toRadians(i.getFloatExtra("lookPitch", 0f).toDouble()).toFloat()
                    sys.tracker.devLook = (com.staros.vr.vr.Quat.axisAngle(0f, 1f, 0f, ly) *
                        com.staros.vr.vr.Quat.axisAngle(1f, 0f, 0f, lp)).normalized()
                }
            if (i.getBooleanExtra("lookOff", false)) sys.tracker.devLook = null
            if (i.getBooleanExtra("chessHere", false)) sys.chess?.recenter()
            if (i.getBooleanExtra("chessState", false)) sys.chess?.let { ch ->
                    android.util.Log.i("StarDev", "chess mode=${ch.mode} whiteNear=${ch.whiteNear} fen=${ch.game.position.fen()} " +
                        "result=${ch.game.result} moves=${ch.game.moveList().joinToString(" ")} " +
                        "hover=${ch.scene.hover.let { if (it < 0) "-" else com.staros.vr.chess.Position.squareName(it) }}")
                }
            val fps = i.getIntExtra("bootframes", 0)
            if (fps > 0) Thread { bootFrames(sys.activity, fps) }.start()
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

    private fun bootFrames(ctx: Context, fps: Int) {
        val dir = java.io.File(ctx.getExternalFilesDir(null), "boot").apply { deleteRecursively(); mkdirs() }
        val w = 720; val h = 1520
        val v = com.staros.vr.ui.BootView(ctx, true) {}
        v.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val n = (v.seconds * fps).toInt() + fps / 2
        for (k in 0..n) {
            v.drawFrame(c, k / fps.toFloat())
            java.io.FileOutputStream(java.io.File(dir, String.format(java.util.Locale.US, "f%03d.png", k))).use {
                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        java.io.File(dir, "done").writeText("$n")
        android.util.Log.i("StarDev", "boot frames: ${n + 1}")
    }
}
