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
 *   adb shell am broadcast -a com.staros.vr.DEV --ef yaw 10 --ef pitch -5 --ez press true [--ei pressMs 6000]
 *   adb shell am broadcast -a com.staros.vr.DEV --ez stats true   (window redraw counts in logcat)
 *   adb shell am broadcast -a com.staros.vr.DEV --ez alvrtest true (ALVR draws its waiting room into the eyes)
 *   adb shell am broadcast -a com.staros.vr.DEV --ez chess true   (opens 3D chess)
 *   adb shell am broadcast -a com.staros.vr.DEV --ez kbEmoji true (the keyboard on its emoji page)
 *   adb shell am broadcast -a com.staros.vr.DEV --es homeSection PLAY (the apps page at a section)
 *   adb shell am broadcast -a com.staros.vr.DEV --ef lookYaw -4 --ef lookPitch -48 (the whole head, in degrees,
 *     instead of the emulator's sensors; --ez lookOff true gives the sensors back)
 *   adb shell am broadcast -a com.staros.vr.DEV --ez chessHere true  (board in front again)
 *   adb shell am broadcast -a com.staros.vr.DEV --ez chessState true (the position and moves in logcat, tag StarDev)
 *   adb shell am broadcast -a com.staros.vr.DEV --ei hand 1 [--ez pinch true] [--ef handX 0.1 --ef handY -0.1
 *     --ef handZ -0.35 --ef handTilt 30]  (a still right hand in front of the head, as hand tracking would give it,
 *     to see how hands look; --ei hand 0 takes it away)
 *   adb shell am broadcast -a com.staros.vr.DEV --ei bootframes 30 (the start-up animation, frame by frame,
 *     as PNGs in the app's external files folder "boot", drawn by BootView itself)
 *   adb shell am broadcast -a com.staros.vr.DEV --ei helloframes 12 (the "hello" words the same way, folder "hello")
 *   adb shell am broadcast -a com.staros.vr.DEV --ez skipTutorial true
 *   adb shell am broadcast -a com.staros.vr.DEV --es homePage STARVR   (opens a page of the home window)
 *   adb shell am broadcast -a com.staros.vr.DEV --es env cinema        (changes the place)
 *   adb shell am broadcast -a com.staros.vr.DEV --ez panelshot true    (every visible window as a PNG, folder "panels")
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
            if (i.hasExtra("hand")) {
                    val on = i.getIntExtra("hand", 0) != 0
                    val pose = if (!on) null else devHand(sys, i.getBooleanExtra("pinch", false),
                        i.getFloatExtra("handX", 0.1f), i.getFloatExtra("handY", -0.1f), i.getFloatExtra("handZ", -0.35f),
                        i.getFloatExtra("handTilt", 30f))
                    sys.gl { sys.renderer.handInput.devHands = pose?.let { listOf(it) } }
                }
            val fps = i.getIntExtra("bootframes", 0)
            if (fps > 0) Thread { bootFrames(sys.activity, fps) }.start()
            val hfps = i.getIntExtra("helloframes", 0)
            if (hfps > 0) Thread { helloFrames(sys.activity, hfps) }.start()
            if (i.getBooleanExtra("skipTutorial", false)) sys.tutorial?.skip()
            i.getStringExtra("homePage")?.let { p -> sys.showHome(com.staros.vr.ui.HomeWindow.Page.valueOf(p)) }
            i.getStringExtra("env")?.let { e -> sys.setEnvironment(e) }
            i.getStringExtra("webApp")?.let { id -> com.staros.vr.web.WebCatalog.byId(id)?.let { sys.openWebApp(it) } }
            if (i.getBooleanExtra("browser", false)) sys.openBrowser()
            if (i.getBooleanExtra("kbEmoji", false)) { sys.toggleKeyboard(); sys.keyboard.showEmojiPage() }
            i.getStringExtra("homeSection")?.let { s -> sys.bringHome(); sys.home.showSection(com.staros.vr.ui.HomeWindow.Section.valueOf(s)) }
            i.getStringExtra("addSite")?.let { u -> sys.addMySite(u, i.getStringExtra("siteTitle") ?: "") }
            if (i.getBooleanExtra("panelshot", false)) panelShots(sys)
            i.getStringExtra("hideKey")?.let { k -> sys.settings.hiddenAll = sys.settings.hiddenAll.hide(k); sys.home.afterHiddenChanged() }
            if (i.hasExtra("introSlow")) com.staros.vr.ui.StarVrIntro.slow = i.getFloatExtra("introSlow", 1f)
            if (i.hasExtra("editMode")) sys.home.editMode(i.getBooleanExtra("editMode", false))
            if (i.hasExtra("settingsSection")) sys.home.settingsSection(i.getIntExtra("settingsSection", 0))
            if (i.getBooleanExtra("eyeShot", false)) sys.screenshot()
            if (i.getBooleanExtra("press", false)) {
                    sys.gl { sys.renderer.input.gaze.run { pressed = true; pressesBegun++ } }
                    // --ei pressMs 6000 holds it (the 5-second hold that starts taking icons off).
                    val ms = i.getIntExtra("pressMs", 150).toLong()
                    sys.main.postDelayed({ sys.gl { sys.renderer.input.gaze.pressed = false } }, ms)
                }
            }
        }
        val f = IntentFilter(ACTION)
        // Only adb (which holds DUMP) can send it. The flag is ignored before Android 13.
        sys.activity.registerReceiver(r, f, android.Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
    }

    /**
     * An open right hand (palm toward the eyes, fingers up, leaning [tilt] degrees away), at ([x], [y], [z]) metres
     * from the head in the head's frame, fixed in the room where the head is looking now.
     */
    private fun devHand(sys: StarSystem, pinch: Boolean, x: Float, y: Float, z: Float, tilt: Float): com.staros.vr.input.HandPose {
        val p = floatArrayOf(
            0f, 0f,
            0.025f, 0.02f, 0.045f, 0.045f, 0.06f, 0.07f, 0.075f, 0.09f,
            0.03f, 0.09f, 0.035f, 0.13f, 0.038f, 0.155f, 0.04f, 0.175f,
            0.008f, 0.095f, 0.008f, 0.14f, 0.008f, 0.168f, 0.008f, 0.19f,
            -0.013f, 0.09f, -0.016f, 0.13f, -0.018f, 0.155f, -0.02f, 0.175f,
            -0.032f, 0.08f, -0.038f, 0.11f, -0.042f, 0.128f, -0.045f, 0.145f,
        )
        val local = Array(21) { com.staros.vr.vr.Vec3(p[it * 2], p[it * 2 + 1], 0f) }
        if (pinch) {
            // Index curls forward and the thumb tip meets it.
            local[6] = com.staros.vr.vr.Vec3(0.04f, 0.12f, 0.02f)
            local[7] = com.staros.vr.vr.Vec3(0.045f, 0.12f, 0.045f)
            local[8] = com.staros.vr.vr.Vec3(0.05f, 0.105f, 0.055f)
            local[3] = com.staros.vr.vr.Vec3(0.06f, 0.08f, 0.03f)
            local[4] = com.staros.vr.vr.Vec3(0.055f, 0.1f, 0.05f)
        }
        val lean = com.staros.vr.vr.Quat.axisAngle(1f, 0f, 0f, -Math.toRadians(tilt.toDouble()).toFloat())
        val q = sys.tracker.orientation()
        val head = sys.renderer.headPosition
        return com.staros.vr.input.HandPose(right = true).also { h ->
            for (k in 0 until 21) h.points[k].set(head + q.rotate(com.staros.vr.vr.Vec3(x, y, z) + lean.rotate(local[k])))
            h.pinchGap = if (pinch) 0.01f else 0.1f
        }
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

    private fun helloFrames(ctx: Context, fps: Int) {
        val dir = java.io.File(ctx.getExternalFilesDir(null), "hello").apply { deleteRecursively(); mkdirs() }
        val w = 1520; val h = 720
        val v = com.staros.vr.ui.HelloView(ctx) {}
        v.skipHint = ctx.getString(R.string.hello_skip)
        v.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val n = (com.staros.vr.ui.HelloView.TOTAL * fps).toInt()
        for (k in 0..n) {
            v.drawFrame(c, k / fps.toFloat())
            java.io.FileOutputStream(java.io.File(dir, String.format(java.util.Locale.US, "f%03d.png", k))).use {
                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        java.io.File(dir, "done").writeText("$n")
        android.util.Log.i("StarDev", "hello frames: ${n + 1}")
    }

    /** Draws every visible window's content, as the headset gets it, into PNGs (UI thread). */
    private fun panelShots(sys: StarSystem) {
        val dir = java.io.File(sys.activity.filesDir, "panels").apply { deleteRecursively(); mkdirs() }
        var n = 0
        for (w in sys.windows) {
            val p = w.panel
            if (!p.visible || p.closing) continue
            val v = p.host
            if (v.width <= 0 || v.height <= 0) continue
            val bmp = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
            // A window draws itself into its VR texture, so draw what is inside it here instead.
            val c = android.graphics.Canvas(bmp)
            val g = v as android.view.ViewGroup
            for (k in 0 until g.childCount) {
                val ch = g.getChildAt(k)
                if (ch.visibility != android.view.View.VISIBLE) continue
                c.save(); c.translate(ch.left.toFloat(), ch.top.toFloat()); ch.draw(c); c.restore()
            }
            java.io.FileOutputStream(java.io.File(dir, "${p.kind}_${p.id}.png")).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            n++
        }
        java.io.File(dir, "done").writeText("$n")
        android.util.Log.i("StarDev", "panel shots: $n")
    }
}
