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
                if (i.getBooleanExtra("checkHands", false)) HandUiReplay(
                    sys, i.getIntExtra("response",sys.settings.handResponse),
                    i.getBooleanExtra("slowDelivery",false)
                ).run()
                if (i.hasExtra("handCeiling")) sys.hands.budget.ceiling = i.getIntExtra("handCeiling",30).coerceIn(10,30)
                if (i.hasExtra("cpuOnly") && sys.hands.running) {
                    sys.hands.stop()
                    sys.hands.start(preferGpu = !i.getBooleanExtra("cpuOnly",false))
                }
                if (i.getBooleanExtra("stats", false)) sys.gl {
                for (p in sys.renderer.desktop.panels) android.util.Log.i("StarDev",
                    "${p.kind} draws=${p.host.draws} frames=${p.texture?.frames} pending=${p.next?.frames} error=${p.host.lastDrawError} tex=${p.texture?.width}x${p.texture?.height} scale=${p.scale} visible=${p.visible}")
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
            if (i.hasExtra("hand")) HandStudy.set(sys, i)
            if (i.getBooleanExtra("handSnapshot",false)) sys.gl {
                val now = android.os.SystemClock.elapsedRealtimeNanos()
                val samples = sys.renderer.handInput.visible.joinToString { h ->
                    "right=${h.right} ageMs=${(now-h.timeNs)/1e6f} alpha=${h.alpha} tip=${h.points[8]}"
                }
                val p=sys.renderer.input.right
                val home=sys.renderer.desktop.panels.firstOrNull { it.kind.name=="HOME" }
                val target=home?.target
                android.util.Log.i("StarQa","study page=${sys.home.page} panel=${p.hoverPanel?.kind} " +
                    "uv=${p.hoverU},${p.hoverV} touch=${p.touching} pressed=${p.pressed} " +
                    "mode=${p.mode} last=${p.lastPressMs} yaw=${target?.yaw} pitch=${target?.pitch} " +
                    "width=${target?.width} distance=${target?.distance} held=${home?.held} $samples")
            }
            i.getStringExtra("handFeed")?.let { path ->
                    handFeed(sys, path, i.getFloatExtra("feedX", 0.5f), i.getFloatExtra("feedY", 0.6f),
                        i.getFloatExtra("feedScale", 0.5f), i.getFloatExtra("feedGrow", 0f), i.getFloatExtra("feedMoveX", 0f),
                        i.getIntExtra("feedMs", 4000).toLong(), i.getFloatExtra("feedTurn", 0f),
                        i.getStringExtra("feedCase").orEmpty())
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
     * Real hand photos through the same path as camera pictures: drawn into a 640x480 picture where
     * the person would see them (upright), turned the way the back camera's sensor delivers it, made
     * YUV 4:2:0 like the camera's, and given to hand tracking with the real turn and angle of view.
     * Each result is logged (tag StarDev): which hand, pinch gap, and the wrist and index tip in head
     * space (x right, y up, -z ahead), so where the hand lands can be checked against where it was drawn.
     * [x],[y] = centre of the photo in the upright picture (0..1), [scale] = its height share,
     * [grow] = scale change per second (coming closer), [moveX] = x change per second.
     */
    private fun handFeed(sys: StarSystem, path: String, x: Float, y: Float, scale: Float, grow: Float, moveX: Float,
                         ms: Long, turnDeg: Float, trial: String) {
        val photo = android.graphics.BitmapFactory.decodeFile(path) ?: run { android.util.Log.w("StarDev", "no photo $path"); return }
        val hands = sys.hands
        if (hands.testFeed) return
        val sensor = if (sys.camera.running) sys.camera.sensorOrientation else com.staros.vr.vr.CameraFeed.backSensorOrientation(sys.activity)
        val up = com.staros.vr.vr.CameraFeed.uprightDegrees(sensor, sys.renderer.displayDegrees)
        val hFov = sys.camera.imageHFov; val vFov = sys.camera.imageVFov
        android.util.Log.i("StarDev", "feed $path sensor=$sensor display=${sys.renderer.displayDegrees} upright=$up " +
            "fov=${Math.toDegrees(hFov.toDouble()).toInt()}x${Math.toDegrees(vFov.toDouble()).toInt()} running=${hands.running}")
        hands.testFeed = true
        val bench = if (trial.isEmpty()) null else OpticalReplay(sys,trial,hFov)
        hands.onResultDebug = if (bench != null) bench::record else { out ->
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
            try {
            val turned = up == 90 || up == 270
            val uw = if (turned) 480 else 640; val uh = if (turned) 640 else 480
            val upright = android.graphics.Bitmap.createBitmap(uw, uh, android.graphics.Bitmap.Config.ARGB_8888)
            val sensorBm = android.graphics.Bitmap.createBitmap(640, 480, android.graphics.Bitmap.Config.ARGB_8888)
            val cu = android.graphics.Canvas(upright); val cs = android.graphics.Canvas(sensorBm)
            val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
            val px = IntArray(640 * 480)
            val yPlane = ByteArray(640 * 480)
            val u = ByteArray(320 * 240)
            val v = ByteArray(320 * 240)
            val yb = java.nio.ByteBuffer.wrap(yPlane)
            val ub = java.nio.ByteBuffer.wrap(u)
            val vb = java.nio.ByteBuffer.wrap(v)
            var generationNs = 0L
            var generated = 0
            val start = android.os.SystemClock.uptimeMillis()
            var sent = 0
            while (android.os.SystemClock.uptimeMillis() - start < ms) {
                val frameMs = android.os.SystemClock.uptimeMillis()
                val t = (frameMs - start) / 1000f
                val stamp = android.os.SystemClock.elapsedRealtimeNanos()
                cu.drawColor(0xFF8A8F96.toInt())
                val hgt = uh * (scale + grow * t) * (bench?.zoom(t) ?: 1f)
                val wid = hgt * photo.width / photo.height
                val cx = uw * (x + moveX * t + (bench?.offset(t) ?: 0f)); val cy = uh * y
                val angle = turnDeg+(bench?.angle(t) ?: 0f)
                cu.save(); cu.rotate(angle, cx, cy)
                cu.drawBitmap(photo, null, android.graphics.RectF(cx - wid / 2, cy - hgt / 2, cx + wid / 2, cy + hgt / 2), paint)
                cu.restore()
                bench?.mask(cu,cx,cy,wid,hgt,t)
                // The sensor's picture is the upright one turned back (counter-clockwise by "up").
                cs.save()
                cs.translate(320f, 240f); cs.rotate(-up.toFloat()); cs.translate(-uw / 2f, -uh / 2f)
                cs.drawBitmap(upright, 0f, 0f, null)
                cs.restore()
                sensorBm.getPixels(px, 0, 640, 0, 0, 640, 480)
                bench?.blur(px,t)
                // Avoid hundreds of thousands of per-byte calls into a direct
                // buffer on emulators. Time this work as part of capture age.
                var luma = 0
                var chroma = 0
                for (r in 0 until 480) for (c in 0 until 640) {
                    val p = px[r * 640 + c]
                    val R = (p shr 16) and 255; val G = (p shr 8) and 255; val B = p and 255
                    yPlane[luma++] = (0.299f * R + 0.587f * G + 0.114f * B).toInt().coerceIn(0, 255).toByte()
                    if (r % 2 == 0 && c % 2 == 0) {
                        u[chroma] = (-0.169f * R - 0.331f * G + 0.5f * B + 128f).toInt().coerceIn(0, 255).toByte()
                        v[chroma++] = (0.5f * R - 0.419f * G - 0.081f * B + 128f).toInt().coerceIn(0, 255).toByte()
                    }
                }
                yb.rewind(); ub.rewind(); vb.rewind()
                generationNs += android.os.SystemClock.elapsedRealtimeNanos()-stamp
                generated++
                if (bench == null) {
                    if (hands.offerPlanes(yb, ub, vb, 640, 480, 640, 320, 1, up, hFov, vFov)) sent++
                    Thread.sleep(60)
                } else {
                    bench.offered(stamp,t)
                    if (hands.offerPlanes(yb,ub,vb,640,480,640,320,1,up,hFov,vFov,stamp,true)) sent++
                    val interval = if (trial=="sparse") 80L else 33L
                    Thread.sleep((interval-(android.os.SystemClock.uptimeMillis()-frameMs)).coerceAtLeast(1L))
                }
            }
            Thread.sleep(150L)
            android.util.Log.i("StarQa","generation case=$trial meanMs=${generationNs / 1e6f / generated.coerceAtLeast(1)}")
            bench?.report(sent)
            android.util.Log.i("StarDev", "feed done, pictures taken: $sent")
            } finally {
                hands.onResultDebug = null
                hands.testFeed = false
                bench?.buttons?.finish()
                photo.recycle()
            }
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
