package com.staros.vr.input

import android.content.Context
import android.graphics.Bitmap
import android.media.Image
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import com.staros.vr.vr.HeadHistory
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3

/** One tracked hand in the world (metres), as last seen by the camera. */
class HandPose(val right: Boolean) {
    val points = Array(HandMath.COUNT) { Vec3() }
    /** Thumb tip to index tip, metres (from MediaPipe's metric points). */
    var pinchGap = 1f
    /** How far each long finger reaches out (see HandMath.fingerReach); open by default. */
    val reach = FloatArray(4) { 2f }
    /** When the camera took the picture (SystemClock.elapsedRealtimeNanos). */
    var timeNs = 0L
    /** The camera's own guess of how far the hand is in this picture (metres), before smoothing: pushes show in it. */
    var rawDepth = 0.45f
    /** How solid it is drawn (0..1): it fades out when the camera loses it for a moment, and in when found. */
    var alpha = 1f
}

/**
 * Camera hand tracking with MediaPipe HandLandmarker (live stream, 2 hands, GPU when it works).
 * Camera pictures are copied into memory, read once, and dropped: nothing is saved or sent.
 * Pictures come from the plain camera or ARCore (whichever owns the camera).
 */
class HandTracker(private val context: Context, private val headAt: (Long, Quat, Vec3) -> Unit) {
    /** Newest hands, replaced as a whole (read by the GL thread). */
    @Volatile var latest: List<HandPose> = emptyList()
        private set
    @Volatile var latestTimeNs = 0L
        private set
    @Volatile var running = false
        private set
    @Volatile var usingGpu = false
        private set
    @Volatile var error: String? = null
        private set
    /** Counters for the settings page (what is happening, so a problem can be named, not guessed). */
    @Volatile var picturesIn = 0L
        private set
    @Volatile var looked = 0L
        private set
    @Volatile var handsFound = 0L
        private set
    /** Hands seen too far away to be yours (someone else's), and so left out. */
    @Volatile var farHands = 0L
        private set
    /** Mean brightness 0..255 of the last picture: near 0 = the camera is covered (headset front) or the room is dark. */
    @Volatile var brightness = -1
        private set
    /** Uptime (ms) a hand was last seen in a picture; 0 = never since start. */
    @Volatile var lastSeenMs = 0L
    /** A hand was seen in the last [ms] milliseconds. */
    fun seenWithin(ms: Long) = lastSeenMs != 0L && SystemClock.uptimeMillis() - lastSeenMs < ms

    /** How much detail the last picture has (spread of its brightness): near 0 = a cover over the lens. */
    @Volatile var spread = -1
    private val stats = IntArray(2)
    private var lastBrightMs = 0L
    /** Pictures per second to look at (15 or 30). */
    @Volatile var rate = 30

    /**
     * One start..stop: its own thread and model. A stopped session closes only its own model, and its
     * late results are dropped, even when a new session has already started (quick pause and resume).
     */
    private class Session(val thread: HandlerThread, val handler: Handler) {
        @Volatile var landmarker: HandLandmarker? = null
        // Worker thread only. Two pictures: the one MediaPipe is reading is never written; the next is converted
        // into the other while it reads, and sent the moment it is done.
        val bitmaps = arrayOfNulls<Bitmap>(2)
        /** Picture MediaPipe is reading (-1: none). */
        var readingSlot = -1
        /** Picture converted and waiting for MediaPipe (-1: none); a newer one replaces it. */
        var waitingSlot = -1
        val waiting = InFlight()
        /** Uptime (ms) the picture being read was sent; 0 = MediaPipe is free. */
        var readingSinceMs = 0L
        var lastTimestamp = 0L
    }
    @Volatile private var session: Session? = null
    /** The worker is converting a picture (its planes must not be overwritten). */
    @Volatile private var converting = false
    private var lastOfferMs = 0L

    // Picture buffers, reused (only touched while not busy).
    private var yBuf = ByteArray(0); private var uBuf = ByteArray(0); private var vBuf = ByteArray(0)
    private var pixels = IntArray(0)
    private class Pending(var w: Int = 0, var h: Int = 0, var yRow: Int = 0, var uvRow: Int = 0, var uvPixel: Int = 0,
                          var upright: Int = 0, var hFov: Float = 1f, var vFov: Float = 1f, var timeNs: Long = 0L,
                          val headQ: Quat = Quat(), val headP: Vec3 = Vec3())
    private val pending = Pending()

    fun start() {
        if (running) return
        val t = HandlerThread("star-hands").also { it.start() }
        val s = Session(t, Handler(t.looper))
        session = s
        running = true
        s.handler.post { create(s, gpu = true) }
    }

    fun stop() {
        running = false
        val s = session ?: return
        session = null
        s.handler.post {
            try { s.landmarker?.close() } catch (_: Throwable) {}
            s.landmarker = null
            for (i in s.bitmaps.indices) { s.bitmaps[i]?.recycle(); s.bitmaps[i] = null }
        }
        s.thread.quitSafely()
        latest = emptyList()
        converting = false
    }

    /** Worker thread of [s]. */
    private fun create(s: Session, gpu: Boolean) {
        try { s.landmarker?.close() } catch (_: Throwable) {}
        s.landmarker = null
        if (session !== s) return
        try {
            val base = BaseOptions.builder()
                .setModelAssetPath(MODEL)
                .setDelegate(if (gpu) Delegate.GPU else Delegate.CPU)
                .build()
            val opts = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(base)
                .setRunningMode(RunningMode.LIVE_STREAM)
                // Two: with more, the hand finder would run on every picture (it runs while fewer hands than this
                // are followed), which costs pictures a second and made the hands stutter. A hand too far to be yours
                // is dropped in onResult.
                .setNumHands(2)
                .setMinHandDetectionConfidence(0.5f)
                // Keep a hand through a fast, blurred move instead of losing it for a moment.
                .setMinHandPresenceConfidence(0.35f)
                .setMinTrackingConfidence(0.35f)
                .setResultListener { r, _ -> if (session === s) { onResult(r); readDone(s) } }
                .setErrorListener { e ->
                    Log.w(TAG, "hands: ${e.message}")
                    if (session !== s) return@setErrorListener
                    readDone(s)
                    // A GPU that cannot run the model: try again on the CPU.
                    if (usingGpu) s.handler.post { create(s, gpu = false) }
                }
                .build()
            val lm = HandLandmarker.createFromOptions(context, opts)
            if (session !== s) { try { lm.close() } catch (_: Throwable) {}; return }
            s.landmarker = lm
            usingGpu = gpu
            error = null
        } catch (t: Throwable) {
            Log.w(TAG, "hand model (${if (gpu) "GPU" else "CPU"}): ${t.message}")
            if (gpu) create(s, gpu = false) else if (session === s) { error = t.message ?: "hand model"; running = false }
        }
    }

    /**
     * A camera picture (YUV_420_888). Copied now if the tracker is ready for one, then closed.
     * [upright] = clockwise degrees that make it upright; [hFov]/[vFov] = its angle of view as taken.
     * Any thread.
     */
    fun offer(img: Image, upright: Int, hFov: Float, vFov: Float) {
        try {
            if (testFeed) return
            val planes = img.planes
            if (planes.size < 3) return
            val yP = planes[0]; val uP = planes[1]; val vP = planes[2]
            offerPlanes(yP.buffer, uP.buffer, vP.buffer, img.width, img.height, yP.rowStride, uP.rowStride, uP.pixelStride,
                upright, hFov, vFov, HeadHistory.pictureTime(img.timestamp, SystemClock.elapsedRealtimeNanos()))
        } catch (t: Throwable) {
            Log.w(TAG, "camera picture: ${t.message}")
        } finally {
            img.close()
        }
    }

    /** Debug builds: pictures come from a test feed (hand photos), not the camera. */
    @Volatile var testFeed = false

    /**
     * A YUV 4:2:0 picture as planes (what the camera gives). Copied now if the tracker is ready. [timeNs] = when the
     * hand was where the picture shows it ([SystemClock.elapsedRealtimeNanos]; unknown: a usual picture age). Any thread.
     */
    fun offerPlanes(y: java.nio.ByteBuffer, u: java.nio.ByteBuffer, v: java.nio.ByteBuffer, w: Int, ht: Int,
                    yRow: Int, uvRow: Int, uvPixel: Int, upright: Int, hFov: Float, vFov: Float,
                    timeNs: Long = SystemClock.elapsedRealtimeNanos() - HeadHistory.TYPICAL_PICTURE_AGE_NS): Boolean {
        // Counted and measured before anything else, so the settings page can tell "no pictures" from "no hands".
        picturesIn++
        val t = SystemClock.uptimeMillis()
        if (t - lastBrightMs > 400) { lastBrightMs = t; HandMath.lumaStats(y, w, ht, yRow, stats); brightness = stats[0]; spread = stats[1] }
        val s = session ?: return false
        if (!running || s.landmarker == null) return false
        val now = SystemClock.uptimeMillis()
        // Taken while MediaPipe reads the last one (converted meanwhile), but not while the last is being converted.
        if (converting) return false
        if (now - lastOfferMs < 1000L / rate.coerceIn(10, 30) - 3) return false
        val yLen = y.remaining(); val uLen = u.remaining(); val vLen = v.remaining()
        if (yBuf.size < yLen) yBuf = ByteArray(yLen)
        if (uBuf.size < uLen) uBuf = ByteArray(uLen)
        if (vBuf.size < vLen) vBuf = ByteArray(vLen)
        y.get(yBuf, 0, yLen); u.get(uBuf, 0, uLen); v.get(vBuf, 0, vLen)
        pending.w = w; pending.h = ht; pending.yRow = yRow; pending.uvRow = uvRow; pending.uvPixel = uvPixel
        pending.upright = upright; pending.hFov = hFov; pending.vFov = vFov
        pending.timeNs = timeNs
        // The head as it was when the picture was taken: with the head of now, turning it swings the hand along.
        headAt(timeNs, pending.headQ, pending.headP)
        lastOfferMs = now
        converting = true
        s.handler.post { convert(s) }
        return true
    }

    // ---- worker thread
    /** The copied planes into the picture MediaPipe is not reading; then sent, now or when MediaPipe is free. */
    private fun convert(s: Session) {
        try {
            if (s.landmarker == null) return
            val p = pending
            val n = p.w * p.h
            if (pixels.size != n) pixels = IntArray(n)
            HandMath.yuvToArgb(yBuf, uBuf, vBuf, p.w, p.h, p.yRow, p.uvRow, p.uvPixel, pixels, gain = HandMath.liftFor(brightness))
            val slot = if (s.readingSlot == 0) 1 else 0
            var bm = s.bitmaps[slot]
            if (bm == null || bm.width != p.w || bm.height != p.h) {
                bm?.recycle()
                bm = Bitmap.createBitmap(p.w, p.h, Bitmap.Config.ARGB_8888)
                s.bitmaps[slot] = bm
            }
            bm!!.setPixels(pixels, 0, p.w, 0, 0, p.w, p.h)
            s.waiting.copyFrom(p)
            s.waitingSlot = slot
        } catch (t: Throwable) {
            Log.w(TAG, "convert: ${t.message}")
        } finally {
            converting = false
        }
        sendWaiting(s)
    }

    /** The waiting picture to MediaPipe, if it is free (or has not answered for [STUCK_MS]). */
    private fun sendWaiting(s: Session) {
        val lm = s.landmarker ?: return
        val slot = s.waitingSlot
        if (slot < 0) return
        val now = SystemClock.uptimeMillis()
        if (s.readingSinceMs != 0L && now - s.readingSinceMs < STUCK_MS) return
        val bm = s.bitmaps[slot] ?: return
        s.waitingSlot = -1
        s.readingSlot = slot
        s.readingSinceMs = now
        frameInFlight.copyFrom(s.waiting)
        try {
            val ts = maxOf(now, s.lastTimestamp + 1)
            s.lastTimestamp = ts
            lm.detectAsync(BitmapImageBuilder(bm).build(), ts)
        } catch (t: Throwable) {
            Log.w(TAG, "detect: ${t.message}")
            s.readingSlot = -1; s.readingSinceMs = 0L
        }
    }

    /** MediaPipe has answered (or failed): free, and the waiting picture goes in at once. Any thread. */
    private fun readDone(s: Session) {
        s.handler.post {
            s.readingSlot = -1; s.readingSinceMs = 0L
            sendWaiting(s)
        }
    }

    /** Facts of the picture being looked at (results arrive later, on MediaPipe's thread). */
    private class InFlight {
        var upright = 0; var hFov = 1f; var vFov = 1f; var timeNs = 0L
        val headQ = Quat(); val headP = Vec3()
        fun copyFrom(p: Pending) {
            upright = p.upright; hFov = p.hFov; vFov = p.vFov; timeNs = p.timeNs
            headQ.x = p.headQ.x; headQ.y = p.headQ.y; headQ.z = p.headQ.z; headQ.w = p.headQ.w; headP.set(p.headP)
        }
        fun copyFrom(p: InFlight) {
            upright = p.upright; hFov = p.hFov; vFov = p.vFov; timeNs = p.timeNs
            headQ.x = p.headQ.x; headQ.y = p.headQ.y; headQ.z = p.headQ.z; headQ.w = p.headQ.w; headP.set(p.headP)
        }
    }
    private val frameInFlight = InFlight()
    private val img = FloatArray(HandMath.COUNT * 2)
    private val world = FloatArray(HandMath.COUNT * 3)
    private val tmp = FloatArray(2)
    private val cam = Array(HandMath.COUNT) { Vec3() }
    private val depthLeft = HandMath.DepthFilter()
    private val depthRight = HandMath.DepthFilter()

    private fun onResult(r: HandLandmarkerResult) {
        looked++
        if (r.landmarks().isNotEmpty()) { handsFound++; lastSeenMs = SystemClock.uptimeMillis() }
        val f = frameInFlight
        // Stood upright as the first version did (its hands worked on the owner's phone): never turned by guesswork.
        val up = f.upright
        val turned = up == 90 || up == 270
        val hFov = if (turned) f.vFov else f.hFov
        val vFov = if (turned) f.hFov else f.vFov
        val out = ArrayList<HandPose>(2)
        val lms = r.landmarks(); val wls = r.worldLandmarks(); val hs = r.handedness()
        // Nearest first: your own hands are the near ones; one further than an arm's reach is not yours.
        val order = ArrayList<Pair<Int, Float>>(lms.size)
        for (k in lms.indices) {
            val l = lms[k]; val wl = wls.getOrNull(k) ?: continue
            if (l.size < HandMath.COUNT || wl.size < HandMath.COUNT) continue
            for (i in 0 until HandMath.COUNT) {
                HandMath.upright(l[i].x(), l[i].y(), up, tmp)
                img[i * 2] = tmp[0]; img[i * 2 + 1] = tmp[1]
                world[i * 3] = wl[i].x(); world[i * 3 + 1] = wl[i].y(); world[i * 3 + 2] = wl[i].z()
            }
            val far = HandMath.handDepthRaw(img, world, hFov, vFov)
            if (far > HandMath.NOT_YOURS_M) { farHands++; continue }
            order.add(k to far)
        }
        order.sortBy { it.second }
        for ((k, _) in order) {
            if (out.size == 2) break
            val l = lms[k]; val wl = wls[k]
            val label = hs.getOrNull(k)?.firstOrNull()?.categoryName() ?: continue
            val right = HandMath.isRightHand(label)
            // Two hands of the same side means one is wrong: keep the nearer.
            if (out.any { it.right == right }) continue
            val pose = HandPose(right)
            for (i in 0 until HandMath.COUNT) {
                HandMath.upright(l[i].x(), l[i].y(), up, tmp)
                img[i * 2] = tmp[0]; img[i * 2 + 1] = tmp[1]
                world[i * 3] = wl[i].x(); world[i * 3 + 1] = wl[i].y(); world[i * 3 + 2] = wl[i].z()
            }
            val rawDepth = HandMath.handDepth(img, world, hFov, vFov)
            pose.rawDepth = rawDepth
            val depth = (if (right) depthRight else depthLeft).filter(rawDepth, f.timeNs)
            HandMath.handPoints(img, world, hFov, vFov, cam, depth)
            for (i in 0 until HandMath.COUNT) {
                // Camera space -> head (the phone camera sits a little in front of the eyes) -> world.
                pose.points[i].set(f.headP + f.headQ.rotate(cam[i] + CAMERA_IN_HEAD))
            }
            val dx = world[HandMath.THUMB_TIP * 3] - world[HandMath.INDEX_TIP * 3]
            val dy = world[HandMath.THUMB_TIP * 3 + 1] - world[HandMath.INDEX_TIP * 3 + 1]
            val dz = world[HandMath.THUMB_TIP * 3 + 2] - world[HandMath.INDEX_TIP * 3 + 2]
            pose.pinchGap = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
            HandMath.fingerReach(world, pose.reach)
            pose.timeNs = f.timeNs
            out.add(pose)
        }
        latest = out
        latestTimeNs = f.timeNs
        onResultDebug?.invoke(out)
    }

    /** Debug builds: every result, as it comes (logged by the test feed). */
    @Volatile var onResultDebug: ((List<HandPose>) -> Unit)? = null

    companion object {
        private const val TAG = "StarHands"
        const val MODEL = "hands/hand_landmarker.task"
        /** MediaPipe silent this long on a picture: it is taken as lost and the next one is sent. */
        const val STUCK_MS = 600L
        /** Where the phone camera sits relative to the middle of the eyes, metres. */
        val CAMERA_IN_HEAD = Vec3(0f, 0f, -0.09f)
    }
}
