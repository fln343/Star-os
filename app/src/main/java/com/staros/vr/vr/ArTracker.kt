package com.staros.vr.vr

import android.app.Activity
import android.content.pm.PackageManager
import android.media.Image
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.util.Log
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
 * While it runs, ARCore owns the back camera, so "بيتي" and hand tracking use its picture.
 * Camera pictures stay on the phone; nothing is saved or sent.
 *
 * Threads: [check], [requestInstall], [resume] and [pause] on the UI thread; [glUpdate] on the GL thread.
 */
class ArTracker(private val activity: Activity) : CameraSource {
    /** CHECKING: the phone has not answered yet (its first answer after a launch); ask again shortly. */
    enum class Status { NOT_INSTALLED, UNSUPPORTED, READY, CHECKING }

    private var session: Session? = null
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
        try {
            val s = session ?: Session(activity).also { s ->
                // 60 fps camera when the phone has it (smoother walking), never a depth sensor.
                val filter = CameraConfigFilter(s)
                    .setDepthSensorUsage(EnumSet.of(CameraConfig.DepthSensorUsage.DO_NOT_USE))
                    .setFacingDirection(CameraConfig.FacingDirection.BACK)
                val fast = s.getSupportedCameraConfigs(CameraConfigFilter(s)
                    .setDepthSensorUsage(EnumSet.of(CameraConfig.DepthSensorUsage.DO_NOT_USE))
                    .setFacingDirection(CameraConfig.FacingDirection.BACK)
                    .setTargetFps(EnumSet.of(CameraConfig.TargetFps.TARGET_FPS_60)))
                val pick = fast.firstOrNull() ?: s.getSupportedCameraConfigs(filter).firstOrNull()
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
                sensorOrientation = try {
                    val cm = activity.getSystemService(android.content.Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
                    cm.getCameraCharacteristics(s.cameraConfig.cameraId).get(android.hardware.camera2.CameraCharacteristics.SENSOR_ORIENTATION) ?: -1
                } catch (_: Throwable) { -1 }
            }
            if (texture != 0) s.setCameraTextureName(texture)
            s.resume()
            lostSinceMs = android.os.SystemClock.uptimeMillis(); failure = null; gotFrame = false
            running = true
            error = null
            geometryRotation = -1
            return true
        } catch (t: Throwable) {
            Log.w(TAG, "ARCore start: ${t.javaClass.simpleName} ${t.message}")
            error = t.javaClass.simpleName
            running = false
            return false
        }
    }

    /** UI thread: frees the camera (app in the background, or walking turned off). */
    fun pause() = synchronized(lock) {
        running = false
        tracking = false
        hasFrame = false
        lostSinceMs = 0L; failure = null
        try { session?.pause() } catch (_: Throwable) {}
    }

    /** UI thread: gone for good (or walking turned off). */
    fun close() = synchronized(lock) {
        pause()
        try { session?.close() } catch (_: Throwable) {}
        session = null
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
        if (!running || texture == 0) return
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
        if (l != null && now - lastImage >= imageEveryMs) {
            val ii = cam.imageIntrinsics
            val idim = ii.imageDimensions; val ifo = ii.focalLength
            if (idim[0] > 0 && ifo[0] > 0f) {
                imageHFov = 2f * atan(idim[0] / 2f / ifo[0])
                imageVFov = 2f * atan(idim[1] / 2f / ifo[1])
            }
            val img = try { frame.acquireCameraImage() } catch (_: Throwable) { null }
            if (img != null) { lastImage = now; l(img) }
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
        const val ARCORE_PACKAGE = "com.google.ar.core"
    }
}
