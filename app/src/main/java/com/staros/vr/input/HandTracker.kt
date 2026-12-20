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
    /** Rejoining after a tracking gap, not actual hand velocity. */
    var recovering = false
    /** A missed observation, distinct from a display frame between camera captures. */
    var interrupted = false
    /** Geometry can be rendered through uncertainty without granting input authority. */
    var reliable = true
    var quality = 1f
    /** Changes after a missed or untrusted sample, even when it fell between two renders. */
    var segment = 0L
    var captureMeasured = false
}

/**
 * Camera hand tracking with MediaPipe HandLandmarker (timestamped video, 2 hands, GPU when it works).
 * Camera pictures are copied into memory, read once, and dropped: nothing is saved or sent.
 * Pictures come from the plain camera or ARCore (whichever owns the camera).
 */
class HandTracker(private val context: Context, private val headAt: (Long, Quat, Vec3) -> Unit) {
    /** Publish time, geometry and camera generation atomically to GL and streaming. */
    class Sample(val poses: List<HandPose>, val timeNs: Long, val generation: Long)
    @Volatile var sample = Sample(emptyList(),0L,0L)
        private set
    val latest get() = sample.poses
    val latestTimeNs get() = sample.timeNs
    @Volatile var droppedQuality = 0L
        private set
    @Volatile var weakHands = 0L
        private set
    @Volatile var rawHands = 0L
        private set
    @Volatile var gapCount = 0L
        private set
    @Volatile var recovered = 0L
        private set
    @Volatile var recoveryMs = -1f
        private set
    @Volatile var missingFrames = 0L
        private set
    @Volatile var convertMs = 0f
        private set
    @Volatile var resolveMs = 0f
        private set
    @Volatile var copyMs = 0f
        private set
    @Volatile var lastCadenceMs = 0f
        private set
    @Volatile var fastUntil = 0L
        private set
    @Volatile var fallbackCount = 0L
        private set
    private var previousNs = 0L
    private var lastUpright = -1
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
        var stream = HandStream()
        val delegate = DelegateHealth()
        var lastFound = 0L
    }

    @Volatile private var session: Session? = null
    private var source = 0L
    private var pacer = FramePacer()
    private var clock = CaptureClock()

    // On the Android 10 emulator, starting a native graph during GL
    // initialization can abort in the allocator, even on the CPU delegate.
    // Stagger the two on that emulator only. Real devices start immediately.
    private val legacyEmulator = android.os.Build.VERSION.SDK_INT == 29 &&
        android.os.Build.HARDWARE in listOf("ranchu","goldfish")
    @Volatile private var glFrames = 0
    internal fun displayReady() {
        if (legacyEmulator && glFrames<30) glFrames++
    }

    @Synchronized fun start(preferGpu: Boolean = !legacyEmulator) {
        if (running) return
        val s = Session(HandlerThread("star-hands").also { it.start() })
        session = s
        running = true
        resetSource()
        fun initialize() {
            if (session !== s) return
            // A fixed delay can still overlap a slow first GL startup on API
            // 29 x86_64. Do not initialize the native graph while the first
            // EGL surface is still being created. stop() invalidates the session.
            if (legacyEmulator && glFrames<30) {
                s.handler.postDelayed({ initialize() },100L)
                return
            }
            // An exception is recoverable here. A native driver abort is not. If the process
            // died in GPU initialization, use CPU on the next launch. Disk work runs only
            // at startup on the worker, never on the UI thread or on a camera frame.
            synchronized(modelLock) {
                if (session !== s) return@synchronized
                val preferences = context.getSharedPreferences("hand_runtime",Context.MODE_PRIVATE)
                val previousAbort = preferences.getBoolean("gpu_pending",false)
                if (previousAbort) {
                    avoidGpu = true
                    fallbackCount++
                    preferences.edit().remove("gpu_pending").apply()
                    Log.w(TAG,"previous GPU startup interrupted, using CPU this session")
                }
                val gpu = preferGpu && !avoidGpu
                if (gpu) preferences.edit().putBoolean("gpu_pending",true).commit()
                try { create(s, gpu) }
                finally { if (gpu) preferences.edit().remove("gpu_pending").apply() }
            }
        }
        s.handler.postDelayed({ initialize() }, if (legacyEmulator) 750L else 0L)
    }

    @Synchronized fun resetSource() {
        source++
        pacer = FramePacer()
        clock = CaptureClock()
        sample = Sample(emptyList(), 0L, source)
        previousNs = 0L
        lastUpright = -1
        fastUntil = 0L
        gapCount = 0L
        missingFrames = 0L
        recovered = 0L
        recoveryMs = -1f
        rawHands = 0L
        droppedQuality = 0L
        weakHands = 0L
        lastCadenceMs = 0f
        convertMs = 0f
        resolveMs = 0f
        copyMs = 0f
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
            synchronized(modelLock) {
                runCatching { s.model?.close() }
                s.image?.close()
            }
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
                // Allow a current detection to compete with a drifting crop.
                // Association of two estimates of one hand is resolved in HandSides.
                .setMinTrackingConfidence(0.50f)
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
            if (gpu) { fallbackCount++; avoidGpu = true; create(s, false) } else synchronized(this) {
                if (session === s) {
                    error = e.message ?: "hand model"
                    stop()
                }
            }
        }
    }

    /** Avoid acquiring ARCore CPU images during model startup. */
    fun canAccept() = running && session?.model != null && !testFeed

    @Synchronized fun offer(img: Image, upright: Int, hFov: Float, vFov: Float, realtime: Boolean, exposureNs: Long = 0L) {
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
            if (u.rowStride != v.rowStride || u.pixelStride != v.pixelStride || y.pixelStride != 1) return
            val mid = clock.capture(stamp,now,realtime,exposureNs)
            if (mid <= 0L) { dropped++; return }
            offerPlanes(y.buffer, u.buffer, v.buffer, img.width, img.height, y.rowStride, u.rowStride,
                u.pixelStride, upright, hFov, vFov, mid, measured, now)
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
        if (!validYuv(w,ht,yRow,uvRow,uvPixel,y.remaining(),u.remaining(),v.remaining()) ||
            upright !in 0..270 || upright%90 != 0 || hFov !in .05f..3.14f || vFov !in .05f..3.14f ||
            timeNs !in 1L..receivedNs || receivedNs-timeNs > HeadHistory.MAX_PICTURE_AGE_NS) {
            dropped++
            return false
        }
        if (lastUpright >= 0 && lastUpright != upright) resetSource()
        lastUpright = upright
        if (previousNs > 0 && timeNs > previousNs) lastCadenceMs = (timeNs-previousNs)/1e6f
        previousNs = maxOf(previousNs,timeNs)
        val t = SystemClock.uptimeMillis()
        if (t - lastBrightMs > 400) {
            lastBrightMs = t
            HandMath.lumaStats(y, w, ht, yRow, stats)
            brightness = stats[0]
            spread = stats[1]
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
        copyMs = (SystemClock.elapsedRealtimeNanos()-receivedNs)/1e6f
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
        var inferenceFault = false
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
            val result = try {
                model.detectForVideo(s.image!!, timestamp)
            } catch (failure: Exception) {
                inferenceFault = s.delegate.failed(s.gpu)
                throw failure
            }
            s.delegate.completed()
            val end = SystemClock.elapsedRealtimeNanos()
            if (s.source != frame.source || s.orientation != frame.upright) {
                s.orientation = frame.upright
                s.poses = HandResolver()
                s.stream = HandStream()
                s.source = frame.source
                s.lastFound = 0L
            }
            // Look up camera-time pose after inference so the AR sample has had time to arrive.
            headAt(frame.timeNs, s.poses.rotation, s.poses.position)
            val hf = if (turn) frame.vFov else frame.hFov
            val vf = if (turn) frame.hFov else frame.vFov
            val hands = s.poses.resolve(result, hf, vf, frame.timeNs)
            val done = SystemClock.elapsedRealtimeNanos()
            synchronized(this) {
                if (session !== s || source != frame.source) return
                looked++
                farHands += s.poses.rejected
                convertMs = (begin-start)/1e6f
                inferenceMs = (end - begin) / 1e6f
                resolveMs = (done-end)/1e6f
                rawHands += s.poses.rawCount
                droppedQuality += s.poses.qualityDrops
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
                for (hand in hands) {
                    hand.captureMeasured = frame.measured
                    if (!hand.reliable) weakHands++
                }
                if (s.poses.motion > .65f && hands.isNotEmpty() && !testFeed)
                    fastUntil = done + 420_000_000L
                s.stream.record(hands,frame.timeNs)
                gapCount = s.stream.dropouts
                recovered = s.stream.recovered
                missingFrames = s.stream.missedResults
                recoveryMs = s.stream.lastRecoveryMs
                sample = Sample(hands,frame.timeNs,frame.source)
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
            if (inferenceFault) synchronized(modelLock) {
                if (session === s) { fallbackCount++; avoidGpu = true; create(s, gpu = false) }
            }
        }
    }

    @Volatile var onResultDebug: ((List<HandPose>) -> Unit)? = null

    companion object {
        private val modelLock = Any()
        private var avoidGpu = false
        private const val TAG = "StarHands"
        const val MODEL = "hands/hand_landmarker.task"
        val CAMERA_IN_HEAD = Vec3(0f, 0f, -0.09f)
    }
}
