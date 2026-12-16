package com.staros.vr.vr

import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.graphics.ImageFormat
import android.media.Image
import android.media.ImageReader
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.view.Surface
import com.google.ar.core.ArCoreApk
import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import java.util.EnumSet
import kotlin.math.atan

/**
 * Walking in VR (6DoF) with ARCore, when the phone has Google Play Services for AR.
 * While it runs, "بيتي" and hand tracking use the same camera picture as walking.
 *
 * Who runs the camera ([mode]):
 * - SHARED (first choice): we open the camera and set its exposure ourselves, the way the plain camera
 *   did when hands were found on a budget phone; ARCore tracks from those same pictures (ARCore's
 *   shared camera). Left by itself, ARCore kept that phone's pictures too dark to find a hand.
 * - ARCORE: ARCore opens and runs the camera alone. Used when the phone refuses the shared camera,
 *   or it does not come up or stops ([CameraShare.verdict]); [onRestart] then starts us again this way.
 * Camera pictures stay on the phone; nothing is saved or sent.
 *
 * Threads: [check], [requestInstall], [resume] and [pause] on the UI thread; [glUpdate] on the GL thread.
 * The shared camera's own callbacks run on its thread and only hand work to the UI thread.
 */
class ArTracker(private val activity: Activity) : CameraSource {
    /** CHECKING: the phone has not answered yet (its first answer after a launch); ask again shortly. */
    enum class Status { NOT_INSTALLED, UNSUPPORTED, READY, CHECKING }
    enum class Mode { SHARED, ARCORE }

    private var session: Session? = null
    /** [session] was made for the shared camera (it cannot run the camera alone, and the other way round). */
    private var sessionShared = false
    @Volatile var mode = Mode.SHARED
        private set
    /** Times the shared camera failed this run; after [SHARED_TRIES], ARCore runs the camera alone. */
    @Volatile var sharedFailures = 0
        private set
    /** Why the shared camera was last left (for the settings page), or null. */
    @Volatile var sharedProblem: String? = null
        private set
    /** Called on the UI thread after the tracker stopped by itself, to start it again (the other way). */
    @Volatile var onRestart: (() -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    // Shared camera: its thread, device and capture session. Each start or stop bumps [epoch]; a callback
    // from an older start finds a different number and does nothing (or closes what it was handed).
    @Volatile private var epoch = 0
    @Volatile private var camThread: HandlerThread? = null
    @Volatile private var camDevice: CameraDevice? = null
    @Volatile private var capture: CameraCaptureSession? = null
    /**
     * The hands' own pictures in the shared camera: a stream of ours next to ARCore's, as the plain camera gave them
     * (Google's shared-camera sample does the same). Dropped for this run if the phone cannot add the stream; then
     * the hands take ARCore's picture instead.
     */
    @Volatile private var handReader: ImageReader? = null
    @Volatile private var handStreamFailed = false
    /** ARCore is resumed (shared: only once our capture session is active). */
    @Volatile private var arActive = false
    private var startedAtMs = 0L
    @Volatile private var lastFrameMs = 0L
    private var lastFrameTs = 0L
    @Volatile private var lastImageMs = 0L
    /** The GL thread uses the session while the UI thread may pause or close it. */
    private val lock = Any()
    @Volatile var running = false
        private set
    @Volatile var error: String? = null
        private set

    // ---- GL thread
    override var texture = 0
        private set
    @Volatile override var hasFrame = false
        private set
    @Volatile override var hFov = 1.1f
        private set
    @Volatile override var vFov = 0.85f
        private set
    private val uv = FloatArray(16).also { android.opengl.Matrix.setIdentityM(it, 0) }
    private var geometryRotation = -1
    private var geometryW = 1920
    private var geometryH = 1080
    private val ndc = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f)
    private val texCorners = FloatArray(6)

    /** Head (camera) pose in ARCore's world, from the newest frame. GL thread. */
    val cameraRotation = Quat()
    val cameraPosition = Vec3()
    @Volatile var tracking = false
        private set
    /** Why ARCore is not tracking now, in its own words (TrackingFailureReason), or null. */
    @Volatile var failure: String? = null
        private set
    /** Uptime (ms) since ARCore has been running without tracking; 0 while it tracks or is off. */
    @Volatile var lostSinceMs = 0L
        private set
    /** Sensor turn of the camera ARCore really opened (its pictures come that way), or -1. */
    @Volatile var sensorOrientation = -1
        private set
    /** True once ARCore has given at least one camera picture since it was started. */
    @Volatile var gotFrame = false
        private set
    /** Lowest floor-like surface height in ARCore's world (NaN until one is found). */
    @Volatile var floorY = Float.NaN
        private set
    private var lastPlaneScan = 0L

    /** CPU pictures (YUV, about 640x480) for hand tracking, at most [imageEveryMs] apart. GL thread. */
    @Volatile var imageListener: ((Image) -> Unit)? = null
    @Volatile var imageEveryMs = 33L
    private var lastImage = 0L
    /** Angle of view of those CPU pictures, as taken (sensor orientation). */
    @Volatile var imageHFov = 1.1f
        private set
    @Volatile var imageVFov = 0.85f
        private set

    /** True when ARCore's open camera is the back one, false when front, null when not running. */
    val usesBackCamera: Boolean? get() = synchronized(lock) {
        if (!running) null else try {
            session?.cameraConfig?.facingDirection?.let { it == CameraConfig.FacingDirection.BACK }
        } catch (_: Throwable) { null }
    }

    /** Is ARCore here, without asking the network: only a look at the installed apps. */
    fun check(): Status {
        val installed = try {
            activity.packageManager.getPackageInfo(ARCORE_PACKAGE, 0); true
        } catch (_: PackageManager.NameNotFoundException) { false } catch (_: Throwable) { false }
        if (!installed) return Status.NOT_INSTALLED
        return try {
            val a = ArCoreApk.getInstance().checkAvailability(activity)
            when {
                a.isTransient -> Status.CHECKING
                a.isSupported -> Status.READY
                a == ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE -> Status.UNSUPPORTED
                else -> Status.NOT_INSTALLED
            }
        } catch (t: Throwable) { Status.UNSUPPORTED }
    }

    /** Opens the store page for Google Play Services for AR (the person asked for it). */
    fun requestInstall(): Boolean = try {
        ArCoreApk.getInstance().requestInstall(activity, true) == ArCoreApk.InstallStatus.INSTALLED
    } catch (t: Throwable) { error = t.message; false }

    /** UI thread. Needs the camera permission. Returns false if ARCore could not start. */
    fun resume(): Boolean = synchronized(lock) { resumeLocked() }

    private fun resumeLocked(): Boolean {
        if (running) return true
        if (activity.checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return false
        if (sharedFailures < SHARED_TRIES) {
            try {
                startSharedLocked()
                return true
            } catch (t: Throwable) {
                leaveSharedLocked("start: ${t.javaClass.simpleName} ${t.message}")
            }
        }
        mode = Mode.ARCORE
        try {
            val s = session?.takeIf { !sessionShared } ?: newSession(shared = false)
            if (texture != 0) s.setCameraTextureName(texture)
            s.resume()
            startedLocked()
            arActive = true
            return true
        } catch (t: Throwable) {
            Log.w(TAG, "ARCore start: ${t.javaClass.simpleName} ${t.message}")
            error = t.javaClass.simpleName
            running = false
            return false
        }
    }

    /** A configured session: the back camera at 30 a second (a picture may take up to 1/30 s, not 1/60), no depth sensor. */
    private fun newSession(shared: Boolean): Session {
        closeSessionLater()
        val s = if (shared) Session(activity, EnumSet.of(Session.Feature.SHARED_CAMERA)) else Session(activity)
        fun filter() = CameraConfigFilter(s)
            .setDepthSensorUsage(EnumSet.of(CameraConfig.DepthSensorUsage.DO_NOT_USE))
            .setFacingDirection(CameraConfig.FacingDirection.BACK)
        val pick = s.getSupportedCameraConfigs(filter().setTargetFps(EnumSet.of(CameraConfig.TargetFps.TARGET_FPS_30))).firstOrNull()
            ?: s.getSupportedCameraConfigs(filter()).firstOrNull()
        if (pick != null) s.cameraConfig = pick
        val c = Config(s).apply {
            updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
            planeFindingMode = Config.PlaneFindingMode.HORIZONTAL
            focusMode = Config.FocusMode.AUTO
            lightEstimationMode = Config.LightEstimationMode.DISABLED
            depthMode = Config.DepthMode.DISABLED
            instantPlacementMode = Config.InstantPlacementMode.DISABLED
            cloudAnchorMode = Config.CloudAnchorMode.DISABLED
            geospatialMode = Config.GeospatialMode.DISABLED
        }
        s.configure(c)
        session = s
        sessionShared = shared
        sensorOrientation = try {
            cameraManager().getCameraCharacteristics(s.cameraConfig.cameraId).get(CameraCharacteristics.SENSOR_ORIENTATION) ?: -1
        } catch (_: Throwable) { -1 }
        return s
    }

    private fun cameraManager() = activity.getSystemService(android.content.Context.CAMERA_SERVICE) as CameraManager

    /** Fresh start of the counters behind the settings page and the watchdog. */
    private fun startedLocked() {
        val now = SystemClock.uptimeMillis()
        lostSinceMs = now; failure = null; gotFrame = false
        startedAtMs = now; lastFrameMs = now; lastFrameTs = 0L; lastImageMs = 0L
        running = true
        error = null
        geometryRotation = -1
    }

    // ---- shared camera (UI thread unless said otherwise)

    @SuppressLint("MissingPermission")
    private fun startSharedLocked() {
        mode = Mode.SHARED
        val s = session?.takeIf { sessionShared } ?: newSession(shared = true)
        val shared = s.sharedCamera
        val id = s.cameraConfig.cameraId
        val cm = cameraManager()
        val ch = cm.getCameraCharacteristics(id)
        val upper = try { s.cameraConfig.fpsRange.upper } catch (_: Throwable) { 30 }
        val fps = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.map { it.lower to it.upper }?.let { CameraShare.fps(it, upper) }
        val af = ch.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
            ?.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO) == true
        val my = ++epoch
        val th = HandlerThread("star-ar-camera").also { it.start() }
        camThread = th
        val h = Handler(th.looper)
        handReader = null
        if (imageListener != null && !handStreamFailed) {
            val r = ImageReader.newInstance(CameraFeed.IMAGE_W, CameraFeed.IMAGE_H, ImageFormat.YUV_420_888, 2)
            r.setOnImageAvailableListener({ rd ->
                val img = try { rd.acquireLatestImage() } catch (_: Throwable) { null } ?: return@setOnImageAvailableListener
                val l = imageListener
                if (l != null && epoch == my) { lastImageMs = SystemClock.uptimeMillis(); l(img) } else img.close()
            }, h)
            val focal = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
            val phys = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            if (focal != null && phys != null) {
                val f = CameraFeed.fovFor(phys.width, phys.height, focal, CameraFeed.IMAGE_W.toFloat() / CameraFeed.IMAGE_H)
                imageHFov = f.first; imageVFov = f.second
            }
            shared.setAppSurfaces(id, listOf(r.surface))
            handReader = r
        } else try { shared.setAppSurfaces(id, emptyList()) } catch (_: Throwable) {}
        startedLocked()
        arActive = false
        val deviceCb = object : CameraDevice.StateCallback() {
            override fun onOpened(d: CameraDevice) {
                // Kept first, checked after: a stop in between then closes it either way.
                camDevice = d
                if (epoch != my) { if (camDevice === d) camDevice = null; try { d.close() } catch (_: Throwable) {}; return }
                main.post { makeCapture(my, d, h, fps, af, 0) }
            }
            override fun onDisconnected(d: CameraDevice) {
                try { d.close() } catch (_: Throwable) {}
                main.post { failShared(my, "camera taken") }
            }
            override fun onError(d: CameraDevice, e: Int) {
                try { d.close() } catch (_: Throwable) {}
                main.post { failShared(my, "camera error $e") }
            }
        }
        cm.openCamera(id, shared.createARDeviceStateCallback(deviceCb, h), h)
        main.postDelayed(watchdog, 1000)
    }

    /** UI thread: the capture session with ARCore's surfaces and our exposure, once the picture texture exists. */
    private fun makeCapture(my: Int, d: CameraDevice, h: Handler, fps: Pair<Int, Int>?, af: Boolean, tries: Int): Unit = synchronized(lock) {
        if (epoch != my || !running) return@synchronized
        val s = session ?: return@synchronized
        if (texture == 0) {
            // The GL picture texture is made when the view is; ARCore's surfaces need it first.
            if (tries < 100) main.postDelayed({ makeCapture(my, d, h, fps, af, tries + 1) }, 50)
            else failShared(my, "no picture texture")
            return@synchronized
        }
        try {
            s.setCameraTextureName(texture)
            val shared = s.sharedCamera
            val targets = ArrayList(shared.arCoreSurfaces)
            handReader?.let { targets.add(it.surface) }
            val req = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                targets.forEach { addTarget(it) }
                if (fps != null) set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(fps.first, fps.second))
                if (af) set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                // A stabilised (cropped, shifting) picture would not match ARCore's lens numbers.
                set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            }.build()
            val sessionCb = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(cs: CameraCaptureSession) {
                    capture = cs
                    if (epoch != my) { if (capture === cs) capture = null; try { cs.close() } catch (_: Throwable) {}; return }
                    try { cs.setRepeatingRequest(req, null, h) }
                    catch (t: Throwable) { main.post { failShared(my, "request: ${t.javaClass.simpleName}", final = true) } }
                }
                override fun onConfigureFailed(cs: CameraCaptureSession) {
                    // One stream too many for this camera: try again without the hands' own (they take ARCore's).
                    val withHands = handReader != null
                    main.post {
                        if (withHands) { handStreamFailed = true; failShared(my, "configure with the hands' stream") }
                        else failShared(my, "configure", final = true)
                    }
                }
                override fun onActive(cs: CameraCaptureSession) { main.post { resumeShared(my) } }
            }
            @Suppress("DEPRECATION")
            d.createCaptureSession(targets, shared.createARSessionStateCallback(sessionCb, h), h)
        } catch (t: Throwable) {
            failShared(my, "capture: ${t.javaClass.simpleName} ${t.message}", final = true)
        }
    }

    /** UI thread: our capture session runs; now ARCore can track from it. */
    private fun resumeShared(my: Int): Unit = synchronized(lock) {
        if (epoch != my || !running || arActive) return@synchronized
        try {
            session?.resume()
            arActive = true
            lostSinceMs = SystemClock.uptimeMillis()
        } catch (t: Throwable) {
            failShared(my, "resume: ${t.javaClass.simpleName} ${t.message}")
        }
    }

    /** Once a second while shared: leave it if ARCore did not come up, pictures stopped, or the hands get none. */
    private val watchdog = object : Runnable {
        override fun run() {
            synchronized(lock) {
                if (!running || mode != Mode.SHARED) return
                val now = SystemClock.uptimeMillis()
                val since = if (lastImageMs == 0L) now - startedAtMs else now - lastImageMs
                val why = CameraShare.verdict(now - startedAtMs, arActive, now - lastFrameMs, imageListener != null, since)
                // Not a passing hitch: trying the same way again would only cost the same wait.
                if (why != null) { failShared(epoch, why, final = true); return }
            }
            main.postDelayed(this, 1000)
        }
    }

    /**
     * UI thread: the shared camera failed; stop it and let [onRestart] start us again (ARCore alone
     * after [SHARED_TRIES], or at once when [final]).
     */
    private fun failShared(my: Int, why: String, final: Boolean = false) {
        synchronized(lock) {
            if (epoch != my || !running || mode != Mode.SHARED) return
            leaveSharedLocked(why)
            if (final) sharedFailures = SHARED_TRIES
            running = false; tracking = false; hasFrame = false; lostSinceMs = 0L
        }
        // Let the camera and its old session close before the camera is opened again.
        main.postDelayed({ onRestart?.invoke() }, RESTART_DELAY_MS)
    }

    private fun leaveSharedLocked(why: String) {
        sharedFailures++
        sharedProblem = why
        Log.w(TAG, "shared camera: $why (failure $sharedFailures of $SHARED_TRIES)")
        epoch++
        arActive = false
        try { session?.pause() } catch (_: Throwable) {}
        val opened = camThread != null
        closeSharedCamera()
        // A shared-camera session cannot run the camera alone: start afresh next time.
        closeSessionLater(wait = opened)
    }

    /**
     * Closes [session] once the camera it shared has had time to close: the camera's closing
     * callback still reports to the session, so it must not be gone by then.
     */
    private fun closeSessionLater(wait: Boolean = sessionShared) {
        val old = session ?: return
        session = null
        sessionShared = false
        if (wait) main.postDelayed({ try { old.close() } catch (_: Throwable) {} }, SESSION_CLOSE_DELAY_MS)
        else try { old.close() } catch (_: Throwable) {}
    }

    private fun closeSharedCamera() {
        main.removeCallbacks(watchdog)
        try { capture?.close() } catch (_: Throwable) {}
        capture = null
        try { camDevice?.close() } catch (_: Throwable) {}
        camDevice = null
        // Let the camera's closing callbacks (and its last pictures) go before its thread and the hands' stream do.
        val t = camThread; val r = handReader
        camThread = null; handReader = null
        if (t != null || r != null) main.postDelayed({
            try { r?.close() } catch (_: Throwable) {}
            t?.quitSafely()
        }, 1000)
    }

    /** UI thread: frees the camera (app in the background, or walking turned off). */
    fun pause() = synchronized(lock) {
        epoch++
        running = false
        arActive = false
        tracking = false
        hasFrame = false
        lostSinceMs = 0L; failure = null
        try { session?.pause() } catch (_: Throwable) {}
        if (sessionShared) closeSharedCamera()
    }

    /** UI thread: gone for good (or walking turned off). */
    fun close() = synchronized(lock) {
        pause()
        closeSessionLater()
        floorY = Float.NaN
    }

    /** GL thread: makes the camera texture (again after the GL context is rebuilt). */
    fun glInit() {
        val t = IntArray(1)
        GLES30.glGenTextures(1, t, 0)
        texture = t[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        try { session?.setCameraTextureName(texture) } catch (_: Throwable) {}
        hasFrame = false
    }

    /** GL thread, every frame: newest camera picture and pose. [displayDegrees] = 90 or 270 in landscape. */
    fun glUpdate(displayDegrees: Int) = synchronized(lock) { glUpdateLocked(displayDegrees) }

    private fun glUpdateLocked(displayDegrees: Int) {
        val s = session ?: return
        if (!running || !arActive || texture == 0) return
        val rotation = when (displayDegrees) { 0 -> Surface.ROTATION_0; 180 -> Surface.ROTATION_180; 270 -> Surface.ROTATION_270; else -> Surface.ROTATION_90 }
        if (rotation != geometryRotation) {
            geometryRotation = rotation
            s.setDisplayGeometry(rotation, geometryW, geometryH)
        }
        val frame = try { s.update() } catch (t: Throwable) {
            // Camera taken by another app, or the session was paused: try again next frame.
            tracking = false
            failure = t.javaClass.simpleName
            if (lostSinceMs == 0L) lostSinceMs = android.os.SystemClock.uptimeMillis()
            return
        }
        val cam = frame.camera
        if (frame.timestamp == 0L) return
        if (frame.timestamp != lastFrameTs) { lastFrameTs = frame.timestamp; lastFrameMs = SystemClock.uptimeMillis() }
        // Picture size and angle of view (the view has the picture's own shape, so nothing is cut off).
        val intr = cam.textureIntrinsics
        val dims = intr.imageDimensions
        val focal = intr.focalLength
        if (dims[0] > 0 && dims[1] > 0 && focal[0] > 0f) {
            val landscape = displayDegrees == 90 || displayDegrees == 270
            val w = if (landscape) dims[0] else dims[1]
            val h = if (landscape) dims[1] else dims[0]
            if (w != geometryW || h != geometryH) {
                geometryW = w; geometryH = h
                s.setDisplayGeometry(rotation, w, h)
            }
            val fw = if (landscape) focal[0] else focal[1]
            val fh = if (landscape) focal[1] else focal[0]
            hFov = 2f * atan(w / 2f / fw)
            vFov = 2f * atan(h / 2f / fh)
        }
        if (frame.hasDisplayGeometryChanged() || !hasFrame) {
            frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, ndc,
                Coordinates2d.TEXTURE_NORMALIZED, texCorners)
            PoseFusion.affineUv(texCorners, uv)
        }
        hasFrame = true

        gotFrame = true
        tracking = cam.trackingState == TrackingState.TRACKING
        if (tracking) { lostSinceMs = 0L; failure = null }
        else {
            if (lostSinceMs == 0L) lostSinceMs = android.os.SystemClock.uptimeMillis()
            failure = try { cam.trackingFailureReason.name } catch (_: Throwable) { null }
        }
        if (tracking) {
            val p = cam.displayOrientedPose
            cameraPosition.x = p.tx(); cameraPosition.y = p.ty(); cameraPosition.z = p.tz()
            cameraRotation.x = p.qx(); cameraRotation.y = p.qy(); cameraRotation.z = p.qz(); cameraRotation.w = p.qw()
        }

        val now = System.currentTimeMillis()
        if (now - lastPlaneScan > 500) {
            lastPlaneScan = now
            val heights = s.getAllTrackables(Plane::class.java)
                .filter { it.trackingState == TrackingState.TRACKING && it.subsumedBy == null && it.type == Plane.Type.HORIZONTAL_UPWARD_FACING }
                .map { it.centerPose.ty() }
            val f = PoseFusion.floorPlane(heights, cameraPosition.y)
            if (f != null) floorY = f
        }

        val l = imageListener
        if (l != null && handReader == null && now - lastImage >= imageEveryMs) {
            val ii = cam.imageIntrinsics
            val idim = ii.imageDimensions; val ifo = ii.focalLength
            if (idim[0] > 0 && ifo[0] > 0f) {
                imageHFov = 2f * atan(idim[0] / 2f / ifo[0])
                imageVFov = 2f * atan(idim[1] / 2f / ifo[1])
            }
            val img = try { frame.acquireCameraImage() } catch (_: Throwable) { null }
            if (img != null) { lastImage = now; lastImageMs = SystemClock.uptimeMillis(); l(img) }
        }
    }

    override fun uvMatrix(displayDegrees: Int): FloatArray = uv

    /** GL thread. */
    fun glRelease() {
        if (texture != 0) GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
        texture = 0
        hasFrame = false
    }

    companion object {
        private const val TAG = "StarAR"
        /** Shared-camera failures in one run before ARCore runs the camera alone. */
        const val SHARED_TRIES = 2
        // Camera closed (well under a second), then its old session, then the new start.
        private const val SESSION_CLOSE_DELAY_MS = 1_200L
        private const val RESTART_DELAY_MS = 1_600L
        const val ARCORE_PACKAGE = "com.google.ar.core"
    }
}
