package com.staros.vr.vr

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.SystemClock
import android.media.Image
import android.media.ImageReader
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Range
import android.view.Surface
import kotlin.math.abs
import kotlin.math.atan

/**
 * The phone's back camera, shown in VR ("بيتي") and, later, read for hand tracking.
 * Frames stay in memory on the phone: nothing is saved or sent anywhere.
 */
class CameraFeed internal constructor(private val context: Context, private val gate: CameraGate) : CameraSource {
    // ---- GL thread
    override var texture = 0
        private set
    private var surfaceTexture: SurfaceTexture? = null
    private var surface: Surface? = null
    val texMatrix = FloatArray(16).also { android.opengl.Matrix.setIdentityM(it, 0) }
    @Volatile private var frameWaiting = false
    @Volatile override var hasFrame = false
        private set

    // ---- camera facts (valid after start)
    @Volatile private var rawHFov = 1.2f
    @Volatile private var rawVFov = 0.75f
    @Volatile override var hFov = 1.2f
        private set
    @Volatile override var vFov = 0.75f
        private set
    @Volatile var sensorOrientation = 90
        private set

    /** Low-resolution YUV frames for hand tracking go here. */
    @Volatile var imageListener: ((Image, Long) -> Unit)? = null
    var motionHint: () -> Boolean = { false }
    var frameLuma: () -> Int = { -1 }
    var economical: () -> Boolean = { false }
    @Volatile var exposureMs = -1f
        private set
    @Volatile var iso = -1
        private set
    @Volatile var sensorMs = -1f
        private set
    @Volatile var aeBias = 0
        private set
    /** Ask the camera for those frames too (read at [start]). */
    @Volatile var wantImages = false
    @Volatile var requestedImages = false
        private set
    /** Angle of view of those small frames (4:3, so it differs from the preview's). */
    @Volatile var imageHFov = 1.1f
        private set
    @Volatile var imageVFov = 0.85f
        private set
    /** True when the running camera also delivers small frames for hand tracking. */
    val deliversImages get() = running && reader != null

    @Volatile private var generation = 0
    @Volatile var activeId: String? = null
        private set
    @Volatile var realtime = false
        private set
    var onFailure: (() -> Unit)? = null
    private val main = Handler(android.os.Looper.getMainLooper())
    private var attempt = 0
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    @Volatile private var reader: ImageReader? = null
    @Volatile var running = false
        private set
    @Volatile var error: String? = null
        private set
    /** Which way the camera that is open now faces, read from the phone itself (LENS_FACING_*), or -1. */
    @Volatile var openFacing = -1
        private set

    fun hasPermission() = context.checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    /** GL thread: makes the texture the camera draws into. */
    @Synchronized fun glInit(fresh: Boolean = false) {
        if (texture != 0 && !fresh) return
        if (texture != 0) {
            // The GL context was rebuilt: the old texture is gone, start over.
            stop(); surface?.release(); surfaceTexture?.release(); texture = 0
        }
        val t = IntArray(1)
        GLES30.glGenTextures(1, t, 0)
        texture = t[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        val st = SurfaceTexture(texture)
        st.setOnFrameAvailableListener { if (it === surfaceTexture && running) frameWaiting = true }
        surfaceTexture = st
        surface = Surface(st)
    }

    /** GL thread, every frame: takes the newest camera picture. */
    fun glUpdate(displayDegrees: Int) {
        val swap = uprightDegrees(sensorOrientation, displayDegrees) % 180 != 0
        hFov = if (swap) rawVFov else rawHFov
        vFov = if (swap) rawHFov else rawVFov
        val st = surfaceTexture ?: return
        if (!frameWaiting) return
        frameWaiting = false
        try {
            st.updateTexImage()
            st.getTransformMatrix(texMatrix)
            hasFrame = true
        } catch (t: Throwable) { Log.w(TAG, "camera frame: ${t.message}") }
    }

    private val uv = FloatArray(16)
    private val rot = FloatArray(16)

    override fun uvMatrix(displayDegrees: Int): FloatArray {
        // Turn around the picture's centre, then apply the SurfaceTexture's own transform.
        android.opengl.Matrix.setIdentityM(rot, 0)
        android.opengl.Matrix.translateM(rot, 0, 0.5f, 0.5f, 0f)
        android.opengl.Matrix.rotateM(rot, 0, -uprightDegrees(sensorOrientation, displayDegrees).toFloat(), 0f, 0f, 1f)
        android.opengl.Matrix.translateM(rot, 0, -0.5f, -0.5f, 0f)
        android.opengl.Matrix.multiplyMM(uv, 0, texMatrix, 0, rot, 0)
        return uv
    }

    /** UI thread. GL initialization signals readiness through the renderer. */
    @SuppressLint("MissingPermission")
    @Synchronized fun start() {
        if (running || !hasPermission() || gate.busy()) return
        val st = surfaceTexture ?: return
        val output = surface ?: return
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val my = ++generation
        val images = wantImages && imageListener != null
        requestedImages = images
        val options = runCatching {
            val compatible = RearCamera.candidates(cm, images)
            if (images && compatible.isEmpty()) RearCamera.candidates(cm, images = false) else compatible
        }.getOrDefault(emptyList())
        // Give a rejected stream combination a second chance with a smaller preview and default controls.
        val info = options.getOrNull(attempt / 2) ?: run {
            attempt = 0
            error = "no compatible rear stream"
            return
        }
        val conservative = attempt % 2 == 1
        val preview = if (conservative && info.yuv != null) {
            info.characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(SurfaceTexture::class.java)?.minByOrNull { abs(it.width - info.yuv.width) }
                ?: info.preview
        } else info.preview
        val th = HandlerThread("star-camera").also { it.start() }
        val h = Handler(th.looper)
        val ticket = gate.acquire()
        running = true
        error = null
        try {
            st.setDefaultBufferSize(preview.width, preview.height)
            sensorOrientation = info.orientation
            realtime = info.realtime
            val view = info.fov(preview)
            rawHFov = view.first
            rawVFov = view.second
            val history = ExposureHistory()
            val stream = info.yuv?.let { size ->
                val f = info.fov(size)
                imageHFov = f.first
                imageVFov = f.second
                ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2).also { ir ->
                    reader = ir
                    ir.setOnImageAvailableListener({ rd ->
                        val img = runCatching { rd.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                        val listener = imageListener
                        synchronized(this@CameraFeed) {
                            if (my == generation && wantImages && listener != null) listener(img,history.forFrame(img.timestamp)) else img.close()
                        }
                    }, h)
                }
            }
            cm.openCamera(info.id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) = synchronized(this@CameraFeed) {
                    if (my != generation) {
                        d.close()
                        return@synchronized
                    }
                    device = d
                    try {
                        check(d.id == info.id && cm.getCameraCharacteristics(d.id).get(CameraCharacteristics.LENS_FACING) ==
                            CameraCharacteristics.LENS_FACING_BACK)
                        activeId = d.id
                        openFacing = CameraCharacteristics.LENS_FACING_BACK
                        val targets = listOfNotNull(output, stream?.surface)
                        @Suppress("DEPRECATION")
                        d.createCaptureSession(targets, object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession): Unit = synchronized(this@CameraFeed) configured@{
                                if (my != generation) {
                                    s.close()
                                    return@configured
                                }
                                session = s
                                try {
                                    val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                        targets.forEach { addTarget(it) }
                                        if (!conservative) {
                                            val fps = if (images && economical()) info.economicalFps ?: info.fps else info.fps
                                            fps?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(it.first, it.second)) }
                                            if (info.autofocus) set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                                        }
                                    }
                                    val callback = if (stream == null) null else
                                        watchCapture(my,info,h,req,history,conservative)
                                    s.setRepeatingRequest(req.build(), callback, h)
                                    Log.i(TAG, "rear id=${d.id} preview=$preview YUV=${info.yuv} fps=${req.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE)}")
                                } catch (e: Exception) { fail(my, "request: ${e.message}") }
                            }
                            override fun onConfigureFailed(s: CameraCaptureSession) = fail(my, "session")
                        }, h)
                    } catch (e: Exception) { fail(my, "configure: ${e.message}") }
                }
                override fun onDisconnected(d: CameraDevice) { d.close(); fail(my, "disconnected") }
                override fun onError(d: CameraDevice, e: Int) { d.close(); fail(my, "camera error $e") }
                override fun onClosed(d: CameraDevice) {
                    gate.release(ticket)
                    th.quitSafely()
                }
            }, h)
        } catch (e: Exception) {
            gate.release(ticket)
            th.quitSafely()
            fail(my, "open: ${e.message}")
        }
    }

    private fun watchCapture(my: Int, info: RearCamera, handler: Handler, builder: CaptureRequest.Builder,
                             history: ExposureHistory, conservative: Boolean): CameraCaptureSession.CaptureCallback {
        var policy = if (conservative) null else runCatching {
            val ch = info.characteristics
            val range = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
            val step = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
            if (range == null || step == null || !range.contains(0) ||
                !ch.availableCaptureRequestKeys.contains(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION))
                null else MotionExposure(step.toFloat(),range.lower)
        }.getOrNull()
        val original = builder.build()
        return object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                if (generation != my || !running) return
                val ts = result.get(CaptureResult.SENSOR_TIMESTAMP) ?: 0L
                val exposure = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0L
                history.add(ts,exposure)
                iso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: -1
                exposureMs = if (exposure > 0L) exposure/1e6f else -1f
                sensorMs = result.get(CaptureResult.SENSOR_FRAME_DURATION)?.let { it/1e6f } ?: -1f
                val next = policy?.update(SystemClock.elapsedRealtimeNanos(),exposure,iso,frameLuma(),
                    motionHint(),economical()) ?: return
                try {
                    builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,next)
                    session.setRepeatingRequest(if (next == 0) original else builder.build(),this,handler)
                    aeBias = next
                } catch (e: Exception) {
                    // Some devices advertise a control they cannot combine with this stream.
                    // Restore the working request without reopening the camera or detector.
                    policy = null
                    if (generation == my && running) {
                        runCatching { session.setRepeatingRequest(original,this,handler) }
                        aeBias = 0
                        Log.w(TAG,"exposure hint disabled: ${e.message}")
                    }
                }
            }
        }
    }

    @Synchronized private fun fail(my: Int, why: String) {
        if (my != generation) return
        Log.w(TAG, why)
        error = why
        stop(retry = true)
        main.postDelayed({ if (generation == my + 1) onFailure?.invoke() }, 350)
    }

    @Synchronized fun stop(retry: Boolean = false) {
        generation++
        attempt = if (retry) attempt + 1 else 0
        running = false
        runCatching { session?.close() }
        runCatching { device?.close() }
        runCatching { reader?.close() }
        session = null
        device = null
        reader = null
        openFacing = -1
        activeId = null
        aeBias = 0
        iso = -1
        sensorMs = -1f
        exposureMs = -1f
        frameWaiting = false
        hasFrame = false
    }

    /** GL thread. */
    fun release() {
        stop()
        surface?.release(); surface = null
        surfaceTexture?.release(); surfaceTexture = null
        if (texture != 0) GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
        texture = 0
    }

    companion object {
        private const val TAG = "StarCamera"

        fun backSensorOrientation(context: Context): Int = runCatching {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            RearCamera.candidates(manager, images = true).firstOrNull()?.orientation ?: 90
        }.getOrDefault(90)

        /** The first camera in the phone's own list that faces back ([cams] = id to LENS_FACING). */
        fun firstBack(cams: List<Pair<String, Int>>): String? =
            cams.firstOrNull { it.second == CameraCharacteristics.LENS_FACING_BACK }?.first

        /**
         * Frame rate range for the camera's auto exposure, as the first version asked for it: the fastest
         * (up to 60 a second), then the highest floor.
         */
        fun pickFps(ranges: List<Pair<Int, Int>>): Pair<Int, Int>? =
            ranges.filter { it.second <= 60 }.maxWithOrNull(compareBy<Pair<Int, Int>>({ it.second }, { it.first }))

        /** Preview size: about 1280 wide, close to 16:9, so it is quick and sharp enough. */
        fun choosePreview(sizes: List<Pair<Int, Int>>): Pair<Int, Int> {
            if (sizes.isEmpty()) return 1280 to 720
            val good = sizes.filter { it.first in 960..1920 }
            val pool = good.ifEmpty { sizes }
            return pool.minByOrNull { abs(it.first.toFloat() / it.second - 16f / 9f) * 4000f + abs(it.first - 1280) }!!
        }

        /** Horizontal and vertical field of view (radians) of a preview cropped from the sensor. */
        fun fovFor(sensorW: Float, sensorH: Float, focal: Float, previewAspect: Float): Pair<Float, Float> {
            val sensorAspect = sensorW / sensorH
            val w: Float; val h: Float
            if (previewAspect >= sensorAspect) { w = sensorW; h = sensorW / previewAspect } else { h = sensorH; w = sensorH * previewAspect }
            return Pair(2f * atan(w / 2f / focal), 2f * atan(h / 2f / focal))
        }

        /** Degrees to turn the camera picture so it is upright on a screen turned by [displayDegrees]. */
        fun uprightDegrees(sensorOrientation: Int, displayDegrees: Int) = ((sensorOrientation - displayDegrees) % 360 + 360) % 360
    }
}
