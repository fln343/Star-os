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
 *   adb shell am broadcast -a com.staros.vr.DEV --ez recordHands true (20 seconds of the hands into Downloads)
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
    private var handShown = 0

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
            if (i.getBooleanExtra("recordHands", false)) sys.recordHands { android.util.Log.i("StarDev", "record: $it") }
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
                    // A new list each time, as the camera gives: a hand whose pictures stop coming is lost.
                    val n = ++handShown
                    sys.main.post(object : Runnable {
                        override fun run() {
                            if (n != handShown) return
                            sys.renderer.handInput.devHands = pose?.let { listOf(it) }
                            if (pose != null) sys.main.postDelayed(this, 30)
                        }
                    })
                }
            i.getStringExtra("handFeed")?.let { path ->
                    handFeed(sys, path, i.getFloatExtra("feedX", 0.5f), i.getFloatExtra("feedY", 0.6f),
                        i.getFloatExtra("feedScale", 0.5f), i.getFloatExtra("feedGrow", 0f), i.getFloatExtra("feedMoveX", 0f),
                        i.getIntExtra("feedMs", 4000).toLong(), i.getFloatExtra("feedTurn", 0f))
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

    /**
     * Real hand photos through the same path as camera pictures: drawn into a 640x480 picture where
     * the person would see them (upright), turned the way the back camera's sensor delivers it, made
     * YUV 4:2:0 like the camera's, and given to hand tracking with the real turn and angle of view.
     * Each result is logged (tag StarDev): which hand, pinch gap, and the wrist and index tip in head
     * space (x right, y up, -z ahead), so where the hand lands can be checked against where it was drawn.
     * [x],[y] = centre of the photo in the upright picture (0..1), [scale] = its height share,
     * [grow] = scale change per second (coming closer), [moveX] = x change per second.
     */
    private fun handFeed(sys: StarSystem, path: String, x: Float, y: Float, scale: Float, grow: Float, moveX: Float,
                         ms: Long, turnDeg: Float) {
        val photo = android.graphics.BitmapFactory.decodeFile(path) ?: run { android.util.Log.w("StarDev", "no photo $path"); return }
        val hands = sys.hands
        val sensor = if (sys.camera.running) sys.camera.sensorOrientation else com.staros.vr.vr.CameraFeed.backSensorOrientation(sys.activity)
        val up = com.staros.vr.vr.CameraFeed.uprightDegrees(sensor, sys.renderer.displayDegrees)
        val hFov = sys.camera.imageHFov; val vFov = sys.camera.imageVFov
        android.util.Log.i("StarDev", "feed $path sensor=$sensor display=${sys.renderer.displayDegrees} upright=$up " +
            "fov=${Math.toDegrees(hFov.toDouble()).toInt()}x${Math.toDegrees(vFov.toDouble()).toInt()} running=${hands.running}")
        hands.testFeed = true
        hands.onResultDebug = { out ->
            val q = sys.tracker.orientation(); val head = sys.renderer.headPosition
            val inv = q.conjugate()
            val txt = out.joinToString(" | ") { h ->
                val w = inv.rotate(h.points[0] - head); val t = inv.rotate(h.points[8] - head)
                "%s gap=%.3f wrist=(%.2f,%.2f,%.2f) tip=(%.2f,%.2f,%.2f)".format(if (h.right) "R" else "L", h.pinchGap,
                    w.x, w.y, w.z, t.x, t.y, t.z)
            }
            android.util.Log.i("StarDev", "hands: ${if (out.isEmpty()) "none" else txt}")
        }
        Thread {
            val turned = up == 90 || up == 270
            val uw = if (turned) 480 else 640; val uh = if (turned) 640 else 480
            val upright = android.graphics.Bitmap.createBitmap(uw, uh, android.graphics.Bitmap.Config.ARGB_8888)
            val sensorBm = android.graphics.Bitmap.createBitmap(640, 480, android.graphics.Bitmap.Config.ARGB_8888)
            val cu = android.graphics.Canvas(upright); val cs = android.graphics.Canvas(sensorBm)
            val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
            val px = IntArray(640 * 480)
            val yb = java.nio.ByteBuffer.allocateDirect(640 * 480); val ub = java.nio.ByteBuffer.allocateDirect(320 * 240)
            val vb = java.nio.ByteBuffer.allocateDirect(320 * 240)
            val start = android.os.SystemClock.uptimeMillis()
            var sent = 0
            while (android.os.SystemClock.uptimeMillis() - start < ms) {
                val t = (android.os.SystemClock.uptimeMillis() - start) / 1000f
                cu.drawColor(0xFF8A8F96.toInt())
                val hgt = uh * (scale + grow * t)
                val wid = hgt * photo.width / photo.height
                val cx = uw * (x + moveX * t); val cy = uh * y
                cu.save(); cu.rotate(turnDeg, cx, cy)
                cu.drawBitmap(photo, null, android.graphics.RectF(cx - wid / 2, cy - hgt / 2, cx + wid / 2, cy + hgt / 2), paint)
                cu.restore()
                // The sensor's picture is the upright one turned back (counter-clockwise by "up").
                cs.save()
                cs.translate(320f, 240f); cs.rotate(-up.toFloat()); cs.translate(-uw / 2f, -uh / 2f)
                cs.drawBitmap(upright, 0f, 0f, null)
                cs.restore()
                sensorBm.getPixels(px, 0, 640, 0, 0, 640, 480)
                yb.clear(); ub.clear(); vb.clear()
                for (r in 0 until 480) for (c in 0 until 640) {
                    val p = px[r * 640 + c]
                    val R = (p shr 16) and 255; val G = (p shr 8) and 255; val B = p and 255
                    yb.put((0.299f * R + 0.587f * G + 0.114f * B).toInt().coerceIn(0, 255).toByte())
                    if (r % 2 == 0 && c % 2 == 0) {
                        ub.put((-0.169f * R - 0.331f * G + 0.5f * B + 128f).toInt().coerceIn(0, 255).toByte())
                        vb.put((0.5f * R - 0.419f * G - 0.081f * B + 128f).toInt().coerceIn(0, 255).toByte())
                    }
                }
                yb.flip(); ub.flip(); vb.flip()
                if (hands.offerPlanes(yb, ub, vb, 640, 480, 640, 320, 1, up, hFov, vFov)) sent++
                Thread.sleep(60)
            }
            android.util.Log.i("StarDev", "feed done, pictures taken: $sent")
            hands.testFeed = false
        }.start()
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
