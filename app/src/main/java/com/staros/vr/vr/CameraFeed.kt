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
import android.media.Image
import android.media.ImageReader
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import kotlin.math.abs
import kotlin.math.atan

/**
 * The phone's back camera, shown in VR ("بيتي") and, later, read for hand tracking.
 * Frames stay in memory on the phone: nothing is saved or sent anywhere.
 */
class CameraFeed(private val context: Context) : CameraSource {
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
    @Volatile override var hFov = 1.2f
        private set
    @Volatile override var vFov = 0.75f
        private set
    @Volatile var sensorOrientation = 90
        private set

    /** Low-resolution YUV frames for hand tracking go here. */
    @Volatile var imageListener: ((Image) -> Unit)? = null
    /** Ask the camera for those frames too (read at [start]). */
    @Volatile var wantImages = false
    /** Angle of view of those small frames (4:3, so it differs from the preview's). */
    @Volatile var imageHFov = 1.1f
        private set
    @Volatile var imageVFov = 0.85f
        private set
    /** True when the running camera also delivers small frames for hand tracking. */
    val deliversImages get() = running && reader != null

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    @Volatile var running = false
        private set
    @Volatile var error: String? = null
        private set
    /** Which way the camera that is open now faces, read from the phone itself (LENS_FACING_*), or -1. */
    @Volatile var openFacing = -1
        private set

    fun hasPermission() = context.checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    /** GL thread: makes the texture the camera draws into. */
    fun glInit(fresh: Boolean = false) {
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
        st.setOnFrameAvailableListener { frameWaiting = true }
        surfaceTexture = st
        surface = Surface(st)
    }

    /** GL thread, every frame: takes the newest camera picture. */
    fun glUpdate() {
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

    /** Opens the camera (needs the permission and glInit first). Any thread. */
    @SuppressLint("MissingPermission")
    @Synchronized fun start() {
        if (running || !hasPermission()) return
        val st = surfaceTexture ?: return
        val outSurface = surface ?: return
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = try { backCamera(cm) } catch (t: Throwable) { null } ?: run { error = "no back camera"; return }
        val ch = cm.getCameraCharacteristics(id)
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: run { error = "no stream map"; return }
        val (pw, ph) = choosePreview(map.getOutputSizes(SurfaceTexture::class.java)?.map { it.width to it.height } ?: emptyList())
        val size = Size(pw, ph)
        st.setDefaultBufferSize(size.width, size.height)
        sensorOrientation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        openFacing = ch.get(CameraCharacteristics.LENS_FACING) ?: -1
        computeFov(ch, size)
        val fps = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.map { it.lower to it.upper }?.let { pickFps(it) }?.let { Range(it.first, it.second) }

        val th = HandlerThread("star-camera").also { it.start() }
        thread = th
        val h = Handler(th.looper)
        handler = h
        val r = if (wantImages && imageListener != null) ImageReader.newInstance(IMAGE_W, IMAGE_H, ImageFormat.YUV_420_888, 2).also { ir ->
            ir.setOnImageAvailableListener({ rd ->
                val img = try { rd.acquireLatestImage() } catch (_: Throwable) { null } ?: return@setOnImageAvailableListener
                val l = imageListener
                if (l != null) l(img) else img.close()
            }, h)
        } else null
        reader = r
        running = true
        error = null
        try {
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (!running) { d.close(); return }
                    device = d
                    val targets = listOfNotNull(outSurface, r?.surface)
                    @Suppress("DEPRECATION")
                    d.createCaptureSession(targets, object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            if (!running) { s.close(); return }
                            session = s
                            try {
                                val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                    targets.forEach { addTarget(it) }
                                    if (fps != null) set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps)
                                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                                }
                                s.setRepeatingRequest(req.build(), null, h)
                            } catch (t: Throwable) { fail("request: ${t.message}") }
                        }
                        override fun onConfigureFailed(s: CameraCaptureSession) = fail("session")
                    }, h)
                }
                override fun onDisconnected(d: CameraDevice) { d.close(); if (device === d) device = null; running = false }
                override fun onError(d: CameraDevice, e: Int) { d.close(); if (device === d) device = null; fail("camera error $e") }
            }, h)
        } catch (t: Throwable) { fail("open: ${t.message}") }
    }

    private fun fail(why: String) {
        Log.w(TAG, why)
        error = why
        stop()
    }

    /** Closes the camera (on pause, or when "بيتي" and hands are off). */
    @Synchronized fun stop() {
        running = false
        try { session?.close() } catch (_: Throwable) {}
        try { device?.close() } catch (_: Throwable) {}
        try { reader?.close() } catch (_: Throwable) {}
        session = null; device = null; reader = null
        openFacing = -1
        thread?.quitSafely(); thread = null; handler = null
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

    private fun backCamera(cm: CameraManager): String? = mainBackCamera(cm)

    private fun computeFov(ch: CameraCharacteristics, size: Size) {
        val focal = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return
        val phys = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return
        val f = fovFor(phys.width, phys.height, focal, size.width.toFloat() / size.height)
        hFov = f.first; vFov = f.second
        val g = fovFor(phys.width, phys.height, focal, IMAGE_W.toFloat() / IMAGE_H)
        imageHFov = g.first; imageVFov = g.second
    }

    companion object {
        private const val TAG = "StarCamera"
        const val IMAGE_W = 640
        const val IMAGE_H = 480

        /** The main back camera's sensor turn (90 on most phones). */
        fun backSensorOrientation(context: Context): Int = try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            mainBackCamera(cm)?.let { cm.getCameraCharacteristics(it).get(CameraCharacteristics.SENSOR_ORIENTATION) } ?: 90
        } catch (_: Throwable) { 90 }

        /**
         * The phone's main back camera. Budget phones list extra back cameras too (depth, macro): a
         * depth sensor gives no usable picture, a macro one is blurred past a few centimetres. The
         * main one is an ordinary colour camera with the biggest sensor.
         */
        fun mainBackCamera(cm: CameraManager): String? {
            val found = cm.cameraIdList.mapNotNull { id ->
                try {
                    val ch = cm.getCameraCharacteristics(id)
                    if (ch.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) return@mapNotNull null
                    val caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                    val ordinary = caps == null || caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE)
                    val px = ch.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
                    BackCamera(id, ordinary, (px?.width ?: 0).toLong() * (px?.height ?: 0))
                } catch (_: Throwable) { null }
            }
            return pickMain(found)
        }

        class BackCamera(val id: String, val ordinary: Boolean, val pixels: Long)

        /** Ordinary colour cameras first, then the biggest sensor; the phone's own order breaks ties. */
        fun pickMain(cams: List<BackCamera>): String? =
            (cams.filter { it.ordinary }.ifEmpty { cams }).maxWithOrNull(
                compareBy<BackCamera> { it.pixels }.thenByDescending { cams.indexOf(it) })?.id

        /**
         * Frame rate range for the camera's auto exposure: at most 30 a second, letting it slow down in
         * dim rooms (a longer exposure is a brighter picture, which hands and walking need). A fixed
         * high rate keeps cheap cameras dark indoors.
         */
        fun pickFps(ranges: List<Pair<Int, Int>>): Pair<Int, Int>? {
            val ok = ranges.filter { it.second in 20..30 && it.first >= 10 }
            if (ok.isNotEmpty()) return ok.maxWithOrNull(compareBy<Pair<Int, Int>>({ it.second }, { -it.first }))
            return ranges.filter { it.second <= 60 }.maxWithOrNull(compareBy<Pair<Int, Int>>({ it.second }, { it.first }))
        }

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
