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
    var captureMeasured = false
}

/**
 * Camera hand tracking with MediaPipe HandLandmarker (timestamped video, 2 hands, GPU when it works).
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
    val budget = TrackingBudget()
    @Volatile var dropped = 0L
        private set
    @Volatile var skipped = 0L
        private set
    @Volatile var inferenceMs = 0f
        private set
    @Volatile var frameAgeMs = -1f
        private set
    @Volatile var firstRenderMs = -1f
        private set
    private var lastDrawnNs = 0L

    /** Capture to first render submission. Scan-out and display latency are outside this measurement. */
    fun rendered(captureNs: Long, measured: Boolean) {
        if (captureNs <= lastDrawnNs) return
        lastDrawnNs = captureNs
        firstRenderMs = if (measured) (SystemClock.elapsedRealtimeNanos() - captureNs) / 1e6f else -1f
    }

    @Volatile var queueMs = 0f
        private set
    @Volatile var interruptions = 0L
        private set
    @Volatile var inputSize = ""
        private set

    /** Camera buffers are returned immediately. The worker owns one frame and at most one newer
     * frame waits, in YUV. Replacing it costs no colour conversion or extra worker messages. */
    private class Frame {
        var y = ByteArray(0)
        var u = ByteArray(0)
        var v = ByteArray(0)
        var width = 0
        var height = 0
        var yRow = 0
        var uvRow = 0
        var uvPixel = 0
        var upright = 0
        var hFov = 1f
        var vFov = 1f
        var timeNs = 0L
        var receivedNs = 0L
        var measured = false
        var gain = 1f
        var source = 0L

        fun copy(buffer: java.nio.ByteBuffer, previous: ByteArray): ByteArray {
            val length = buffer.remaining()
            val bytes = if (previous.size >= length) previous else ByteArray(length)
            buffer.get(bytes, 0, length)
            return bytes
        }
    }

    private class Session(val thread: HandlerThread) {
        val handler = Handler(thread.looper)
        @Volatile var model: HandLandmarker? = null
        var gpu = false
        var bitmap: Bitmap? = null
        var image: com.google.mediapipe.framework.image.MPImage? = null
        var pixels = IntArray(0)
        var pending = Frame()
        var processing = Frame()
        var queued = false
        var lastTimestamp = 0L
        var source = -1L
        var orientation = -1
        var poses = HandResolver()
        var lastFound = 0L
    }

    @Volatile private var session: Session? = null
    private var source = 0L
    private var pacer = FramePacer()

    @Synchronized fun start() {
        if (running) return
        val s = Session(HandlerThread("star-hands").also { it.start() })
        session = s
        running = true
        resetSource()
        s.handler.post { create(s, gpu = true) }
    }

    @Synchronized fun resetSource() {
        source++
        pacer = FramePacer()
        latest = emptyList()
        latestTimeNs = 0L
        lastSeenMs = 0L
        lastBrightMs = 0L
        brightness = -1
        spread = -1
        inferenceMs = 0f
        queueMs = 0f
        inputSize = ""
        frameAgeMs = -1f
        firstRenderMs = -1f
    }

    @Synchronized fun stop() {
        running = false
        val s = session ?: return
        session = null
        resetSource()
        s.handler.post {
            runCatching { s.model?.close() }
            s.image?.close()
        }
        s.thread.quitSafely()
    }

    /** GPU initialization, inference and teardown all run on the same thread. */
    private fun create(s: Session, gpu: Boolean) {
        val previous = s.model
        s.model = null
        runCatching { previous?.close() }
        if (session !== s) return
        try {
            val base = BaseOptions.builder()
                .setModelAssetPath(MODEL)
                .setDelegate(if (gpu) Delegate.GPU else Delegate.CPU)
                .build()
            val opts = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(base)
                .setRunningMode(RunningMode.VIDEO)
                .setNumHands(2)
                .setMinHandDetectionConfidence(0.5f)
                .setMinHandPresenceConfidence(0.35f)
                .setMinTrackingConfidence(0.35f)
                .build()
            val model = HandLandmarker.createFromOptions(context, opts)
            synchronized(this) {
                if (session === s) {
                    s.gpu = gpu
                    usingGpu = gpu
                    s.model = model
                    error = null
                    return
                }
            }
            model.close()
        } catch (e: Throwable) {
            Log.w(TAG, "hand model (gpu=$gpu): ${e.message}")
            if (gpu) create(s, false) else synchronized(this) {
                if (session === s) {
                    error = e.message ?: "hand model"
                    stop()
                }
            }
        }
    }

    /** Avoid acquiring ARCore CPU images during model startup. */
    fun canAccept() = running && session?.model != null && !testFeed

    fun offer(img: Image, upright: Int, hFov: Float, vFov: Float, realtime: Boolean) {
        try {
            if (testFeed) return
            val now = SystemClock.elapsedRealtimeNanos()
            val stamp = img.timestamp
            val measured = realtime && stamp in 1L..now
            val planes = img.planes
            if (planes.size < 3) return
            val y = planes[0]
            val u = planes[1]
            val v = planes[2]
            offerPlanes(y.buffer, u.buffer, v.buffer, img.width, img.height, y.rowStride, u.rowStride,
                u.pixelStride, upright, hFov, vFov, HeadHistory.captureTime(stamp, now, realtime), measured, now)
        } catch (e: Exception) {
            Log.w(TAG, "camera picture: ${e.message}")
        } finally {
            img.close()
        }
    }

    @Volatile var testFeed = false

    @Synchronized fun offerPlanes(y: java.nio.ByteBuffer, u: java.nio.ByteBuffer, v: java.nio.ByteBuffer,
                    w: Int, ht: Int, yRow: Int, uvRow: Int, uvPixel: Int, upright: Int, hFov: Float, vFov: Float,
                    timeNs: Long = SystemClock.elapsedRealtimeNanos() - HeadHistory.TYPICAL_PICTURE_AGE_NS,
                    measured: Boolean = false, receivedNs: Long = SystemClock.elapsedRealtimeNanos()): Boolean {
        val s = session ?: return false
        picturesIn++
        val t = SystemClock.uptimeMillis()
        if (t - lastBrightMs > 400) {
            lastBrightMs = t
            HandMath.lumaStats(y, w, ht, yRow, stats)
            brightness = stats[0]
            spread = stats[1]
        }
        if (receivedNs - timeNs > HeadHistory.MAX_PICTURE_AGE_NS) {
            dropped++
            return false
        }
        if (s.model == null || !pacer.accept(timeNs, budget.rate)) {
            skipped++
            return false
        }
        val frame = s.pending
        frame.width = w
        frame.height = ht
        frame.yRow = yRow
        frame.uvRow = uvRow
        frame.uvPixel = uvPixel
        frame.y = frame.copy(y, frame.y)
        frame.u = frame.copy(u, frame.u)
        frame.v = frame.copy(v, frame.v)
        frame.upright = upright
        frame.hFov = hFov
        frame.vFov = vFov
        frame.timeNs = timeNs
        frame.receivedNs = receivedNs
        frame.measured = measured
        frame.gain = HandMath.liftFor(brightness)
        frame.source = source
        if (s.queued) dropped++ else s.queued = s.handler.post { consume(s) }
        return s.queued
    }

    private fun consume(s: Session) {
        val frame = synchronized(this) {
            if (session !== s) return
            s.queued = false
            val next = s.pending
            s.pending = s.processing
            s.processing = next
            if (next.source != source || SystemClock.elapsedRealtimeNanos() - next.timeNs > HeadHistory.MAX_PICTURE_AGE_NS) {
                dropped++
                return
            }
            next
        }
        val model = s.model ?: return
        val start = SystemClock.elapsedRealtimeNanos()
        try {
            val step = budget.step(frame.width, frame.height, s.gpu)
            val turn = frame.upright % 180 != 0
            val w = (if (turn) frame.height else frame.width) / step
            val h = (if (turn) frame.width else frame.height) / step
            if (s.bitmap?.width != w || s.bitmap?.height != h) {
                s.image?.close()
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                s.bitmap = bitmap
                s.image = BitmapImageBuilder(bitmap).build()
                s.pixels = IntArray(w * h)
                inputSize = "${w}x$h"
            }
            if (inputSize.isEmpty()) inputSize = "${w}x$h"
            HandMath.yuvToArgb(frame.y, frame.u, frame.v, frame.width, frame.height, frame.yRow,
                frame.uvRow, frame.uvPixel, s.pixels, step, frame.gain, frame.upright)
            s.bitmap!!.setPixels(s.pixels, 0, w, 0, 0, w, h)
            val timestamp = maxOf(frame.timeNs / 1_000_000L, s.lastTimestamp + 1)
            s.lastTimestamp = timestamp
            val begin = SystemClock.elapsedRealtimeNanos()
            val result = model.detectForVideo(s.image!!, timestamp)
            val end = SystemClock.elapsedRealtimeNanos()
            if (s.source != frame.source || s.orientation != frame.upright) {
                s.orientation = frame.upright
                s.poses = HandResolver()
                s.source = frame.source
                s.lastFound = 0L
            }
            // Look up camera-time pose after inference so the AR sample has had time to arrive.
            headAt(frame.timeNs, s.poses.rotation, s.poses.position)
            val hf = if (turn) frame.vFov else frame.hFov
            val vf = if (turn) frame.hFov else frame.vFov
            recorder?.let { r -> runCatching { record(r, result, frame.timeNs, hf, vf, s.poses) } }
            val hands = s.poses.resolve(result, hf, vf, frame.timeNs)
            val done = SystemClock.elapsedRealtimeNanos()
            synchronized(this) {
                if (session !== s || source != frame.source) return
                looked++
                farHands += s.poses.rejected
                inferenceMs = (end - begin) / 1e6f
                frameAgeMs = if (frame.measured) (done - frame.timeNs) / 1e6f else -1f
                queueMs = (start - frame.receivedNs) / 1e6f
                budget.observe((done - start) / 1e6f)
                if (done - frame.timeNs > HeadHistory.MAX_PICTURE_AGE_NS) {
                    dropped++
                    return
                }
                if (hands.isNotEmpty()) {
                    handsFound++
                    lastSeenMs = SystemClock.uptimeMillis()
                    s.lastFound = frame.timeNs
                } else if (s.lastFound != 0L && frame.timeNs - s.lastFound > 200_000_000L) {
                    interruptions++
                    s.lastFound = 0L
                }
                for (hand in hands) hand.captureMeasured = frame.measured
                latest = hands
                latestTimeNs = frame.timeNs
                error = null
            }
            onResultDebug?.invoke(hands)
        } catch (e: Throwable) {
            synchronized(this) {
                if (session !== s) return
                error = e.message ?: "inference"
                dropped++
                interruptions++
            }
            Log.w(TAG, "hands: ${e.message}")
            if (s.gpu) create(s, gpu = false)
        }
    }

    /** Set while the person records their hands (settings, "record my hand"). */
    @Volatile var recorder: HandRecorder? = null

    private fun record(r: HandRecorder, result: com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult,
                       timeNs: Long, hf: Float, vf: Float, at: HandResolver) {
        val seen = result.landmarks().indices.filter { result.landmarks()[it].size >= HandMath.COUNT && (result.worldLandmarks().getOrNull(it)?.size ?: 0) >= HandMath.COUNT }
        r.picture(timeNs, SystemClock.elapsedRealtimeNanos(), hf, vf, at.rotation, at.position, seen.size)
        for (k in seen) {
            val label = result.handedness().getOrNull(k)?.firstOrNull()
            val img = result.landmarks()[k]; val world = result.worldLandmarks()[k]
            r.hand(label != null && HandMath.isRightHand(label.categoryName()), label?.score() ?: 0f,
                FloatArray(HandMath.COUNT * 2) { if (it % 2 == 0) img[it / 2].x() else img[it / 2].y() },
                FloatArray(HandMath.COUNT * 3) { when (it % 3) { 0 -> world[it / 3].x(); 1 -> world[it / 3].y(); else -> world[it / 3].z() } })
        }
    }

    @Volatile var onResultDebug: ((List<HandPose>) -> Unit)? = null

    companion object {
        private const val TAG = "StarHands"
        const val MODEL = "hands/hand_landmarker.task"
        val CAMERA_IN_HEAD = Vec3(0f, 0f, -0.09f)
    }
}
