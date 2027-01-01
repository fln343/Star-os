package com.staros.vr

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import com.staros.vr.data.Settings
import com.staros.vr.env.Environments
import com.staros.vr.env.PhotoPlace
import com.staros.vr.env.EnvKind
import com.staros.vr.input.Injector
import com.staros.vr.panel.Panel
import com.staros.vr.panel.PanelGeometry
import com.staros.vr.panel.PanelHost
import com.staros.vr.ui.BootWindow
import com.staros.vr.ui.Dock
import com.staros.vr.ui.HomeWindow
import com.staros.vr.ui.StarVrIntro
import com.staros.vr.ui.KeyboardWindow
import com.staros.vr.ui.TextTarget
import com.staros.vr.ui.Toasts
import com.staros.vr.panel.FocusMode
import com.staros.vr.panel.ScreenSize
import com.staros.vr.ui.Tutorial
import com.staros.vr.ui.WindowActions
import com.staros.vr.ui.WindowFrame
import com.staros.vr.vr.HeadPredictor
import com.staros.vr.vr.HeadTracker
import com.staros.vr.vr.Quat
import com.staros.vr.vr.RenderSettings
import com.staros.vr.vr.Vec3
import com.staros.vr.vr.ViewerProfile
import com.staros.vr.vr.VrRenderer
import com.staros.vr.web.MySites
import com.staros.vr.web.WebApp
import com.staros.vr.web.WebWindow
import com.staros.vr.apps.AppRepository
import com.staros.vr.apps.IconCache
import java.util.Locale
import kotlin.math.abs

/** A window as the UI thread sees it. */
class VrWindow(val system: StarSystem, val panel: Panel, val host: PanelHost) {
    var onClosed: (() -> Unit)? = null
    var frame: WindowFrame? = null
    val isOpen get() = !panel.closing

    fun gl(block: (Panel) -> Unit) = system.gl { block(panel) }

    fun close() {
        if (system.focusWindow === this) system.setFocusMode(this, false)
        system.sounds.close()
        system.windows.remove(this)
        system.gl { system.renderer.input.forget(panel); system.renderer.desktop.close(panel) }
        onClosed?.invoke()
    }

    fun setVisible(v: Boolean) = gl { it.visible = v }

    /** Standard buttons under this window. */
    fun actions(onClose: () -> Unit = { close() }) = object : WindowActions {
        override fun smaller() = system.gl { system.renderer.input.adjust(panel, 1f / SIZE_STEP, 0f) }
        override fun bigger() = system.gl { system.renderer.input.adjust(panel, SIZE_STEP, 0f) }
        override fun closer() = system.gl { system.renderer.input.adjust(panel, 1f, 1f / DISTANCE_STEP) }
        override fun farther() = system.gl { system.renderer.input.adjust(panel, 1f, DISTANCE_STEP) }
        override fun toggleCurve() {
            val f = frame
            val next = !(f?.curved ?: panel.target.curved)
            f?.curved = next
            system.gl {
                panel.target.curved = next
                panel.target.curvature = system.settings.curvature
                panel.geometry.curvature = if (next) 0.02f else panel.geometry.curvature
            }
        }
        override fun close() = onClose()
        override fun inches(): Int = inchesNow()
        override fun toggleFocus(): Boolean { system.setFocusMode(this@VrWindow, !focusOn()); return focusOn() }
        override fun focusOn() = system.focusWindow === this@VrWindow
    }

    /** The page's diagonal in inches at the size it is going to (read on the UI thread). */
    fun inchesNow(): Int {
        val f = frame
        val w = panel.target.width * (f?.widthShare ?: 1f)
        val aspect = f?.contentAspect ?: panel.target.aspect
        return ScreenSize.inches(w, aspect)
    }

    companion object {
        /** Each "bigger" press (only without tracked hands). */
        const val SIZE_STEP = 1.15f
        /** Each "nearer" / "further" press: this many times further. */
        const val DISTANCE_STEP = 1.3f
    }
}

/**
 * Star OS itself while in VR: owns the renderer, every window, the keyboard, the place and all
 * input from the phone screen and gamepad. Lives on the UI thread.
 */
class StarSystem(val activity: Activity, val settings: Settings, val glView: GLSurfaceView, val container: FrameLayout) {
    val main = Handler(Looper.getMainLooper())
    val tracker = HeadTracker(activity).also { it.predictor.aheadS = if (settings.headPredict) HeadPredictor.DEFAULT_AHEAD_S else 0f }
    val renderSettings = RenderSettings()
    val renderer = VrRenderer(activity, tracker, renderSettings) { r -> main.post(r) }
    val windows = ArrayList<VrWindow>()
    private var nextId = 1

    /** Context for Star OS's own screens: fixed 2x density so windows look the same on every phone. */
    val ui: Context = makeUiContext(activity, settings.language)
    val deviceDensity: Float = activity.resources.displayMetrics.density

    lateinit var home: HomeWindow; private set
    lateinit var dock: Dock; private set
    lateinit var keyboard: KeyboardWindow; private set
    val toasts = Toasts(this)
    val webWindows = ArrayList<WebWindow>()
    val apps = AppRepository(activity)
    val icons = IconCache(activity)
    val sounds = com.staros.vr.ui.UiSounds(activity).also { it.enabled = settings.uiSounds }
    val rumble = com.staros.vr.input.GamepadRumble()
    /** When a gamepad was last used: clicks tick on the gamepad only while it is in use. */
    private var padUsedAt = 0L
    var tutorial: Tutorial? = null
    private var boot: BootWindow? = null
    private var starVrIntro: StarVrIntro? = null
    var onPassthroughChanged: ((Boolean) -> Unit)? = null
    val perf = PerfMonitor(this)
    private val cameraGate = com.staros.vr.vr.CameraGate()
    val camera = com.staros.vr.vr.CameraFeed(activity, cameraGate).also {
        it.onFailure = { updateCamera() }
    }
    /** ARCore walking (6DoF); it owns the camera while it runs (we run it for ARCore when the phone lets us). */
    val ar = com.staros.vr.vr.ArTracker(activity, cameraGate).also { t ->
        // The shared camera stopped by itself: start walking again (the other way if it keeps failing).
        t.onRestart = { main.post {
            hands.resetSource()
            updateCamera()
        } }
        t.onUnavailable = { main.post {
            if (resumed && settings.sixDof) {
                arFailed = true
                updateCamera()
            }
        } }
    }
    @Volatile var arStatus = com.staros.vr.vr.ArTracker.Status.NOT_INSTALLED
        private set
    /** ARCore would not start on this phone this time: stay 3DoF. */
    @Volatile var arFailed = false
        private set
    private var arTries = 0
    /** Camera hand tracking: on when the setting is on and the camera is allowed. */
    val hands = com.staros.vr.input.HandTracker(activity) { timeNs, q, p ->
        // The head when the picture was taken; before the first drawn frame, the head of now.
        if (!renderer.headAt(timeNs, q, p)) {
            val h = renderer.headPose; q.x = h.x; q.y = h.y; q.z = h.z; q.w = h.w
            p.set(renderer.headPosition)
        }
    }
    /** SteamVR streamed from the person's own PC (ALVR). */
    val steamVr = com.staros.vr.stream.SteamVr(this)
    private var steamVrWindow: com.staros.vr.ui.SteamVrWindow? = null
    /** 3D chess: made the first time it opens, kept while Star OS runs (read on the GL thread too). */
    @Volatile var chess: com.staros.vr.chess.ChessController? = null; private set
    private var chessBar: com.staros.vr.ui.ChessBar? = null
    /** Hand tracking wants camera pictures. */
    @Volatile var handsWantCamera = false
        private set
    private var resumed = false
    private var pendingCameraEnv: String? = null

    // Gamepad state (read on the GL thread).
    @Volatile private var stickX = 0f
    @Volatile private var stickY = 0f
    @Volatile private var turnX = 0f
    private var turnArmed = true
    private var scrollAcc = 0f

    /** The place shown now (may differ from the saved one, e.g. "بيتي" from the dock). */
    @Volatile var currentEnvironment = settings.environment
        private set

    init {
        com.staros.vr.panel.PanelHost.onTap = {
            sounds.click()
            if (settings.padRumble && SystemClock.uptimeMillis() - padUsedAt < PAD_FRESH_MS) rumble.pulse(18, 0.3f)
        }
        applySettingsToRenderer()
        applyRefreshRate()
        renderer.ambience.volume = settings.ambienceVolume
        renderer.camera = camera
        renderer.ar = ar
        renderer.handStyle = settings.handStyle
        renderer.onPalmUp = { main.post { onPalmUp() } }
        camera.imageListener = { img ->
            hands.offer(img, cameraUpright(camera.sensorOrientation),
                camera.imageHFov, camera.imageVFov, camera.realtime)
        }
        renderer.boundaryOn = settings.boundaryOn
        renderer.cameraTurn = settings.cameraTurn
        renderer.windowsFollow = settings.windowsFollow
        renderer.boundaryRadius = settings.boundaryRadius
        trackDisplayRotation()
        renderer.onReady = { main.post { onGlReady() } }
        renderer.inputSetup = { input ->
            input.onMoved = { p -> onPanelMoved(p) }
            // Bending a window with both hands curves or flattens it (no numbers pop up while resizing).
            input.onBend = { p, curved ->
                windows.firstOrNull { it.panel === p }?.let { w ->
                    if ((w.frame?.curved ?: p.target.curved) != curved) { w.actions().toggleCurve(); sounds.open() }
                }
            }
            input.onFocus = { p -> onPanelFocused(p) }
            input.onGaze = { p, x, y -> dwell(p, x, y) }
            input.onGrabMove = { p -> trashMove(p) }
            input.onGrabEnd = { p -> trashEnd(p) }
        }
        // Rare: the GPU dropped the GL context. Start over cleanly rather than show an empty world.
        renderer.onContextLost = { main.post { if (!activity.isFinishing) activity.recreate() } }
        renderer.onFrame = { dt -> glFrame(dt) }
        glView.setEGLContextClientVersion(3)
        glView.setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        glView.preserveEGLContextOnPause = true
        glView.setRenderer(renderer)
        glView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        val m = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") activity.windowManager.defaultDisplay.getRealMetrics(m)
        renderer.screen = screenGeometry(m)
    }

    /** Runs [block] on the GL thread, after the scene exists (GLSurfaceView can run events before onSurfaceCreated). */
    fun gl(block: () -> Unit) = glView.queueEvent { renderer.runWhenReady(block) }

    /** The VR windows exist (built once GL is ready); input before that is ignored. */
    private val uiReady get() = ::home.isInitialized

    /** 120 Hz (or 90) when the phone has it and the setting is on; otherwise 60. */
    fun applyRefreshRate() {
        val win = activity.window ?: return
        @Suppress("DEPRECATION") val display = activity.windowManager.defaultDisplay ?: return
        val cur = display.mode
        val want = if (settings.refresh120) 120f else 60f
        val best = display.supportedModes
            .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight && it.refreshRate <= want + 1f }
            .maxByOrNull { it.refreshRate } ?: return
        val lp = win.attributes
        if (lp.preferredDisplayModeId != best.modeId) { lp.preferredDisplayModeId = best.modeId; win.attributes = lp }
    }

    /**
     * Hand tracking on/off. Turning it on without the camera permission asks for it now, with the reason.
     * [ask] = false only checks (startup): no permission prompt unless the person asked.
     */
    fun applyHands(ask: Boolean = true) {
        val want = settings.hands
        if (want && !camera.hasPermission()) {
            handsWantCamera = false
            if (ask) {
                askCamera("hands", R.string.hands_why)
            }
        } else handsWantCamera = want
        camera.wantImages = handsWantCamera
        hands.budget.ceiling = settings.handRate
        ar.acceptsImage = { hands.canAccept() }
        ar.imageListener = if (handsWantCamera) { img ->
            hands.offer(img, cameraUpright(ar.sensorOrientation), ar.imageHFov, ar.imageVFov, ar.realtime)
        } else null
        if (handsWantCamera && resumed) hands.start() else hands.stop()
        renderer.hands = if (handsWantCamera) hands else null
        val gazeHovers = !handsWantCamera
        gl { renderer.input.gazeHovers = gazeHovers }
        updateCamera()
    }

    /**
     * How far to turn a hand picture to stand it upright: from the phone's own numbers only, as in the first version
     * (whose hands worked on the owner's phone). The turn in settings is for the room picture you see.
     */
    private fun cameraUpright(sensor: Int) = com.staros.vr.vr.CameraFeed.uprightDegrees(sensor, renderer.displayDegrees)

    /** Palm up: bring the menu (home and dock) in front of you. */
    private fun onPalmUp() {
        if (tutorial != null || boot != null) return
        if (steamVr.isStreaming && !steamVr.showWindows) { steamVr.setMenu(true); return }
        bringHome()
    }
    fun ui(block: () -> Unit) { main.post(block) }

    fun applySettingsToRenderer() {
        val s = settings
        val base = ViewerProfile.preset(s.viewer) ?: ViewerProfile.VR_BOX
        renderSettings.profile = base.copy(
            k1 = s.k1.takeUnless { it.isNaN() } ?: base.k1,
            k2 = s.k2.takeUnless { it.isNaN() } ?: base.k2,
            screenToLensMm = s.screenToLens.takeUnless { it.isNaN() } ?: base.screenToLensMm,
            verticalOffsetMm = s.verticalOffset.takeUnless { it.isNaN() } ?: base.verticalOffsetMm,
            lensSeparationMm = s.ipd.coerceIn(52f, 75f),
        )
        renderSettings.ipdMm = s.ipd
        renderSettings.renderScale = s.renderScale
        renderSettings.msaa = s.msaa
        renderSettings.brightness = s.brightness
        renderSettings.nightShift = s.nightShift
        renderSettings.envLight = s.envLight
        renderSettings.vignette = s.vignette
        renderSettings.sharpness = s.textSharpness
    }

    private fun onGlReady() {
        updateCamera()
        if (bin == null) bin = com.staros.vr.ui.TrashBin(this)
        DevHooks.install(this)
        main.post { watchNetwork() }
        // "Auto" quality follows the phone; the GPU name is known only now.
        if (settings.perfPreset == "auto") {
            com.staros.vr.ui.PerfPresets.applyTo(settings, "auto", activity, renderer.gpuName)
            applySettingsToRenderer(); applyRefreshRate()
        }
        // Everything GL now exists; build the windows.
        home = HomeWindow(this)
        dock = Dock(this)
        keyboard = KeyboardWindow(this)
        val bootFirst = settings.tutorialDone
        if (bootFirst) {
            boot = BootWindow(this) { finishBoot() }
            gl { renderer.changeEnvironment(Environments.VOID) }
        } else {
            startTutorial()
        }
        renderer.ambience.start()
    }

    private fun finishBoot() {
        boot = null
        showDesktop()
        setEnvironment(settings.environment)
    }

    fun showDesktop() {
        home.window.setVisible(true)
        dock.window.setVisible(true)
    }

    fun startTutorial() {
        home.window.setVisible(false)
        dock.window.setVisible(false)
        setEnvironment(Environments.FUTURE_CITY.id, save = false)
        renderer.practising = true
        tutorial = Tutorial(this) {
            tutorial = null
            renderer.practising = false
            settings.tutorialDone = true
            showDesktop()
            setEnvironment(settings.environment)
        }
    }

    fun setEnvironment(id: String, save: Boolean = true, force: Boolean = false) {
        // Any other place: the cinema hall's seat is left (the screen goes back, the place faces ahead).
        if (id != com.staros.vr.env.Environments.CINEMA.id) leaveCinemaSeat(stopping = false)
        // "صورتك" with its photo gone (app data cleared) falls back to the default place.
        val def = Environments.byId(id).let { if (it == Environments.MY_PHOTO && !PhotoPlace.exists(activity)) Environments.DEFAULT else it }
        if (def.kind == EnvKind.CAMERA && !camera.hasPermission()) {
            // Ask only now, when the person turns "بيتي" on.
            askCamera(if (save) "save" else "nosave", R.string.cam_why)
            return
        }
        if (save) settings.environment = def.id
        currentEnvironment = def.id
        if (::dock.isInitialized) dock.refresh()
        if (::home.isInitialized) home.onPlaceChanged()
        renderer.ambience.kind = def.ambience
        gl { renderer.changeEnvironment(def, force) }
        onPassthroughChanged?.invoke(def.kind == EnvKind.CAMERA)
        updateCamera()
    }

    /**
     * "حط صورة من جوالك": Android's own photo picker (no storage permission; it shows only the photo
     * picked). It opens on the phone screen, so the reason comes first, in VR.
     */
    fun pickPhoto() {
        toasts.show(ui.getString(R.string.photo_take_out), 7f)
        main.postDelayed({
            if (activity.isFinishing) return@postDelayed
            val pick = if (android.os.Build.VERSION.SDK_INT >= 33) android.content.Intent(android.provider.MediaStore.ACTION_PICK_IMAGES)
            else android.content.Intent(android.content.Intent.ACTION_GET_CONTENT).apply {
                type = "image/*"; addCategory(android.content.Intent.CATEGORY_OPENABLE)
            }
            try {
                @Suppress("DEPRECATION") activity.startActivityForResult(pick, REQ_PHOTO)
            } catch (_: android.content.ActivityNotFoundException) {
                toasts.show(ui.getString(R.string.photo_failed), 5f)
            }
        }, ASK_DELAY_MS)
    }

    fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        if (requestCode != REQ_PHOTO) return
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) return
        toasts.show(ui.getString(R.string.photo_working), 4f)
        Thread({
            val ok = try { PhotoPlace.make(activity, uri) } catch (t: Throwable) { android.util.Log.w("Star", "photo place", t); false }
            main.post {
                if (!ok) { toasts.show(ui.getString(R.string.photo_failed), 5f); return@post }
                toasts.show(ui.getString(R.string.photo_ready), 5f)
                setEnvironment(Environments.MY_PHOTO.id, force = true)
                if (::home.isInitialized) home.onPlacesChanged()
            }
        }, "photo-place").start()
    }

    /** Switches between "بيتي" and the last place (dock button, double-press Y). */
    fun togglePassthrough() {
        if (currentEnvironment == Environments.HOME.id)
            setEnvironment(settings.environment.takeIf { it != Environments.HOME.id } ?: Environments.DEFAULT.id, save = false)
        else setEnvironment(Environments.HOME.id, save = false)
    }

    /**
     * The camera runs only while something needs it and the app is in front.
     * ARCore (walking) and the plain camera never run together: ARCore owns the camera and shares its picture.
     */
    private val retryCamera = Runnable { updateCamera() }

    fun updateCamera() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(retryCamera)
            return
        }
        main.removeCallbacks(retryCamera)
        val perm = camera.hasPermission()
        val wantAr = resumed && perm && settings.sixDof && !arFailed && arStatus == com.staros.vr.vr.ArTracker.Status.READY
        val wantPicture = currentEnvironment == Environments.HOME.id || handsWantCamera
        val wantCam = resumed && perm && !wantAr && wantPicture
        if (!wantCam && camera.running) {
            camera.stop()
            hands.resetSource()
        }
        // Hands need the small pictures: a camera opened without them starts again with them.
        if (wantCam && camera.running && camera.wantImages != camera.requestedImages) camera.stop()
        if (!wantAr && ar.running) {
            ar.pause()
            hands.resetSource()
        }
        // A previous open can still be in flight after stop(). Re-evaluate the current settings
        // when the device closes, including any toggles received during the handoff.
        if ((wantAr && !ar.running || wantCam && !camera.running) && cameraGate.busy()) {
            main.postDelayed(retryCamera, 60)
            return
        }
        if (wantAr && !ar.running) {
            if (ar.resume()) arTries = 0
            else if (++arTries < 3) { main.postDelayed(retryCamera, 700); return }  // camera may still be closing
            else {
                arFailed = true
                toasts.show(ui.getString(R.string.ar_failed), 5f)
                updateCamera()
                return
            }
        }
        if (wantCam && !camera.running) camera.start()
    }

    private var cameraAskAt = 0L

    /**
     * Shows why the camera is needed in VR first, then asks. Android's own question is flat on the
     * phone screen and covers the middle of both eyes, so the reason must be readable before it comes.
     */
    private fun askCamera(pending: String, reason: Int) {
        pendingCameraEnv = pending
        val now = android.os.SystemClock.uptimeMillis()
        if (now - cameraAskAt < 8000) return // already on its way
        cameraAskAt = now
        toasts.show(ui.getString(reason), 7f)
        main.postDelayed({
            if (!activity.isFinishing && !camera.hasPermission())
                activity.requestPermissions(arrayOf(android.Manifest.permission.CAMERA), REQ_CAMERA)
        }, ASK_DELAY_MS)
    }

    /** Walking on/off from settings. Needs the camera permission (asked now, with the reason). */
    fun setSixDof(on: Boolean) {
        if (on && !camera.hasPermission()) {
            askCamera("ar", R.string.ar_why)
            return
        }
        settings.sixDof = on
        arFailed = false; arTries = 0
        if (!on) {
            ar.close()
            hands.resetSource()
        }
        updateCamera()
        if (on) toasts.show(ui.getString(R.string.ar_look_around), 5f)
    }

    /** The person asked to install Google Play Services for AR (opens the store). */
    fun installAr() {
        ar.requestInstall()
        checkAr()
    }

    /**
     * Hands are really in use: tracking is on and a hand was seen in the last few seconds. When the
     * camera sees no hands (dark, covered, or hands down), looking and the screen tap work again.
     */
    fun handsInUse() = handsWantCamera && hands.seenWithin(com.staros.vr.vr.VrRenderer.HANDS_GRACE_MS)

    /** Where the hand pictures come from now: 0 nowhere, 1 ARCore's camera, 2 the plain back camera, 3 our camera shared with ARCore. */
    fun handSource() = when {
        !handsWantCamera -> 0
        ar.running -> if (ar.mode == com.staros.vr.vr.ArTracker.Mode.SHARED) 3 else 1
        camera.deliversImages -> 2
        else -> 0
    }

    /** [handSource] in words (string id). */
    fun handSourceText(): Int = when (handSource()) {
        1 -> R.string.hands_src_ar
        2 -> R.string.hands_src_cam
        3 -> R.string.hands_src_shared
        else -> if (ar.running) R.string.hands_src_ar else R.string.hands_src_none
    }

    /** Which way the camera that is open now faces, as the phone itself says: 1 back, 0 front, -1 none or unknown. */
    fun openCameraFacing(): Int = when {
        ar.running -> when (ar.usesBackCamera) { true -> 1; false -> 0; null -> -1 }
        camera.running -> when (camera.openFacing) {
            android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK -> 1
            android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT -> 0
            else -> -1
        }
        else -> -1
    }

    /**
     * Why walking does not move you right now, as a message to show (string id), or null when it
     * works, is off, or is still starting. Read from ARCore's own answer, not guessed.
     */
    fun walkingProblem(): Int? {
        if (!settings.sixDof) return null
        if (!camera.hasPermission()) return R.string.walk_no_camera
        when (arStatus) {
            com.staros.vr.vr.ArTracker.Status.NOT_INSTALLED -> return R.string.set_ar_missing
            com.staros.vr.vr.ArTracker.Status.UNSUPPORTED -> return R.string.set_ar_unsupported
            com.staros.vr.vr.ArTracker.Status.CHECKING -> return null
            com.staros.vr.vr.ArTracker.Status.READY -> {}
        }
        if (arFailed) return R.string.set_ar_failed
        if (!ar.running || ar.tracking) return null
        val since = ar.lostSinceMs
        if (since == 0L || android.os.SystemClock.uptimeMillis() - since < WALK_PATIENCE_MS) return null
        if (!ar.gotFrame) return R.string.walk_no_frames
        return when (ar.failure) {
            "INSUFFICIENT_LIGHT" -> R.string.walk_dark
            "INSUFFICIENT_FEATURES" -> R.string.walk_blank
            "EXCESSIVE_MOTION" -> R.string.walk_motion
            "CAMERA_UNAVAILABLE", "CameraNotAvailableException" -> R.string.walk_cam_busy
            else -> R.string.walk_lost
        }
    }

    /** Short state of walking for the settings page (string id). */
    fun walkingState(): Int = when {
        !settings.sixDof -> R.string.walk_off
        arStatus == com.staros.vr.vr.ArTracker.Status.CHECKING -> R.string.walk_checking
        ar.running && ar.tracking -> R.string.walk_ok
        else -> walkingProblem() ?: R.string.walk_starting
    }

    /** What the camera side measures now, in one short line (so a photo of a notice says it all). */
    fun cameraFacts(): String = ui.getString(R.string.cam_facts,
        ui.getString(handSourceText()),
        ui.getString(when (openCameraFacing()) { 1 -> R.string.cam_facing_back; 0 -> R.string.cam_facing_front; else -> R.string.cam_facing_unknown }),
        hands.brightness.coerceAtLeast(0), hands.spread.coerceAtLeast(0),
        ar.failure ?: ar.sharedProblem?.let { "shared: $it" } ?: "-")

    private var blockedChecks = 0
    private var walkChecks = 0
    private val toldAt = HashMap<Int, Long>()
    private var lastCameraNoticeAt = 0L

    /**
     * Once a second: when the back camera sees nothing, or walking has stopped, say why in the
     * headset (each message at most once a minute, one message at a time), because hands and
     * walking both need the back camera to see the room.
     */
    /** Said once a run, the first few runs: how to press with hands, as soon as a hand is seen. */
    private var pressHintShown = false

    private var lastSampleMs = 0L
    private var lastResults = 0L

    private fun logTracking() {
        val now = SystemClock.uptimeMillis()
        val count = hands.looked
        val hz = if (lastSampleMs > 0 && now > lastSampleMs) 1000f * (count - lastResults) / (now - lastSampleMs) else 0f
        lastSampleMs = now
        lastResults = count
        if (!settings.sixDof && !handsWantCamera && !camera.running) return
        val id = ar.activeId ?: camera.activeId
        val age = if (hands.latestTimeNs > 0L) (SystemClock.elapsedRealtimeNanos() - hands.latestTimeNs) / 1e6f else -1f
        val facing = when (openCameraFacing()) { 1 -> "BACK"; 0 -> "FRONT"; else -> "unknown" }
        val owner = when { ar.running -> ar.mode.name; camera.running -> "CAMERA2"; else -> "OFF" }
        val p = renderer.headPosition
        val q = renderer.headPose
        android.util.Log.i("StarTracking", "owner=$owner id=$id facing=$facing sensor=${tracker.quality} " +
            "ar=$arStatus/${ar.state} reason=${ar.failure ?: ar.error ?: camera.error} " +
            "position=${renderer.positionTracked} xyz=${p.x},${p.y},${p.z} quaternion=${q.x},${q.y},${q.z},${q.w} " +
            "arLoss=${ar.interruptions} hands=${if (age in 0f..220f) hands.latest.size else 0} resultAgeMs=$age hz=$hz target=${hands.budget.rate} " +
            "gpu=${hands.usingGpu} input=${hands.inputSize} inferenceMs=${hands.inferenceMs} " +
            "workMs=${hands.budget.processingMs} queueMs=${hands.queueMs} ageMs=${hands.frameAgeMs} firstRenderMs=${hands.firstRenderMs} " +
            "dropped=${hands.dropped} skipped=${hands.skipped} handLoss=${hands.interruptions} " +
            "pressure=${hands.budget.pressure} renderMs=${renderer.frameMs} fps=${renderer.fps}")
    }

    private val cameraWatch = object : Runnable {
        override fun run() {
            if (!resumed) return
            logTracking()
            if (!pressHintShown && tutorial == null && handsWantCamera && hands.seenWithin(1500) && settings.pressHints < 5) {
                pressHintShown = true
                settings.pressHints = settings.pressHints + 1
                toasts.show(ui.getString(R.string.hands_press_hint), 8f)
            }
            val blocked = handsWantCamera && handSource() != 0 &&
                com.staros.vr.input.HandMath.cameraBlocked(hands.brightness, hands.spread)
            blockedChecks = if (blocked) blockedChecks + 1 else 0
            val walk = walkingProblem()
            walkChecks = if (walk != null) walkChecks + 1 else 0
            val message = when {
                blockedChecks >= 3 -> R.string.hands_blocked
                walkChecks >= 2 -> walk
                else -> null
            }
            val now = android.os.SystemClock.uptimeMillis()
            if (message != null && now - (toldAt[message] ?: -60_000L) > 60_000 && now - lastCameraNoticeAt > 12_000) {
                toldAt[message] = now
                lastCameraNoticeAt = now
                toasts.show(listOf(ui.getString(message), cameraFacts()).joinToString("\n"), 9f)
            }
            main.postDelayed(this, 1000)
        }
    }

    private var arChecks = 0
    private val arRecheck = Runnable { checkAr(again = true) }

    /**
     * Is ARCore usable? The first answer after a launch is often "still checking": ask again every
     * 300 ms (up to about 15 s) and start walking as soon as the answer comes. Without this, walking
     * never started in a session where no camera question brought the app back to the front.
     */
    private fun checkAr(again: Boolean = false) {
        if (!again) { arChecks = 0; main.removeCallbacks(arRecheck) }
        val st = ar.check()
        val changed = st != arStatus
        arStatus = st
        if (st == com.staros.vr.vr.ArTracker.Status.CHECKING && resumed && ++arChecks < 50) main.postDelayed(arRecheck, 300)
        else if (changed && again) updateCamera()
    }

    fun onPermissionResult(requestCode: Int, granted: Boolean) {
        if (requestCode != REQ_CAMERA) return
        cameraAskAt = 0L
        val p = pendingCameraEnv ?: return
        pendingCameraEnv = null
        if (!granted) {
            toasts.show(ui.getString(if (p == "hands") R.string.hands_denied else R.string.cam_denied), 5f)
            return
        }
        if (p == "ar") setSixDof(true)
        else if (p == "hands") applyHands(ask = false)
        else setEnvironment(Environments.HOME.id, save = p == "save")
    }

    private fun trackDisplayRotation() {
        val dm = activity.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
        fun read() {
            @Suppress("DEPRECATION") val r = activity.windowManager.defaultDisplay?.rotation ?: android.view.Surface.ROTATION_90
            renderer.displayDegrees = when (r) { android.view.Surface.ROTATION_0 -> 0; android.view.Surface.ROTATION_180 -> 180
                android.view.Surface.ROTATION_270 -> 270; else -> 90 }
            // The phone can sit either way round in the headset; the sensors must be read the same way.
            if (tracker.displayRotation != r) {
                tracker.displayRotation = r
                // Quietly face forward again (no toast: this can happen before any window exists).
                main.postDelayed({ tracker.recenter(); renderer.recenterPosition() }, 300)
            }
        }
        read()
        val l = object : android.hardware.display.DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
            override fun onDisplayChanged(displayId: Int) = read()
        }
        dm.registerDisplayListener(l, main)
        displayListener = l
    }
    /** Removed in [onDestroy]: it holds this activity (a language change makes a new one). */
    private var displayListener: android.hardware.display.DisplayManager.DisplayListener? = null

    /**
     * Windows open this much bigger than their designed size so text stays readable on phones with
     * fewer pixels per degree (a 720p phone has about half the S20 Ultra's).
     */
    val uiScale: Float get() = settings.uiScale.takeIf { it > 0f } ?: autoUiScale(renderer.screen.heightPx)

    /** Changes [Settings.uiScale] and resizes the open windows to match. */
    fun setUiScale(value: Float) {
        val before = uiScale
        settings.uiScale = value
        val ratio = uiScale / before
        if (ratio == 1f) return
        // The keyboard follows too, but only up to its own cap.
        val kbRatio = minOf(uiScale, KEYBOARD_MAX_SCALE) / minOf(before, KEYBOARD_MAX_SCALE)
        gl { renderer.desktop.panels.forEach { it.target.width *= if (it.kind == Panel.Kind.KEYBOARD) kbRatio else ratio } }
        main.postDelayed({ if (::keyboard.isInitialized) keyboard.rememberPose() }, 100)
    }

    /** Opens a window. Sizes are in dp of the 2x UI context (1 dp = 2 logical px). */
    fun open(kind: Panel.Kind, content: View, widthDp: Int, heightDp: Int, geometry: PanelGeometry, visible: Boolean = true): VrWindow {
        // The keyboard keeps the size the person gave it; it applies the scale only to its default.
        if (kind != Panel.Kind.KEYBOARD) geometry.width *= uiScale
        val w = widthDp * 2; val h = heightDp * 2
        val host = PanelHost(ui, w, h)
        host.addView(content, FrameLayout.LayoutParams(w, h))
        container.addView(host, FrameLayout.LayoutParams(w, h))
        val panel = Panel(nextId++, kind, host, geometry)
        panel.visible = visible
        val win = VrWindow(this, panel, host)
        windows.add(win)
        if (kind == Panel.Kind.WINDOW && visible && uiReady) sounds.open()
        gl { renderer.desktop.add(panel) }
        return win
    }

    /** Places a new window where the person looks, at a comfortable distance. */
    fun inFront(width: Float, aspect: Float, distance: Float = WINDOW_DISTANCE, pitchOffset: Float = 0f): PanelGeometry {
        val q = renderer.headPose
        val f = q.rotate(Vec3(0f, 0f, -1f))
        val (yaw, pitch) = PanelGeometry.yawPitchOf(f)
        return PanelGeometry(yaw = yaw, pitch = (pitch + pitchOffset).coerceIn(-0.6f, 0.6f) * 0.6f, distance = distance,
            width = width, aspect = aspect, curved = settings.curvedByDefault, curvature = settings.curvature)
    }

    private fun onPanelMoved(p: Panel) {
        if (p.kind == Panel.Kind.KEYBOARD) keyboard.rememberPose()
    }

    private fun onPanelFocused(p: Panel) {
        if (keyboard.isShowing && p.kind != Panel.Kind.KEYBOARD) {
            val web = webWindows.firstOrNull { it.window.panel === p }
            if (web == null || !web.hasEditableFocus) keyboard.hide()
        }
        windows.firstOrNull { it.panel === p }?.host?.requestFocus()
    }

    fun showKeyboard(target: TextTarget, near: Panel?) = keyboard.show(target, near)

    // ---------------------------------------------------------------- look to click (dwell)
    private val dwell = com.staros.vr.input.Dwell()

    private fun dwell(panel: Panel?, x: Float, y: Float) {
        // With hand tracking on nothing is ever pressed by looking at it, even while no hand is seen (the headset
        // taken off and the phone moving about would press things by itself): hands press. The lesson's board is
        // the exception while hands are not seen: it must never leave anyone stuck, whatever the camera sees.
        val tutorialBoard = panel?.kind == Panel.Kind.TUTORIAL && !handsInUse()
        val v = if (handsWantCamera && !tutorialBoard) null else panel?.host?.clickableAt(x, y)
        renderer.reticleActive = v != null
        val click = dwell.update(v, SystemClock.uptimeMillis(), settings.dwell, settings.dwellSeconds)
        renderer.dwellProgress = dwell.progress
        if (click && panel != null) Injector.click(panel.host, x, y)
    }

    // ---------------------------------------------------------------- per-frame (GL thread)
    private fun glFrame(dt: Float) {
        // Head-locked boot logo.
        boot?.follow(renderer.headPose)
        starVrIntro?.follow(renderer.headPose)
        tutorial?.glFrame(dt)
        chess?.glFrame(dt)
        robotGame?.glFrame(dt)
        // Gamepad: left stick scrolls whatever you look at.
        val sy = stickY; val sx = stickX
        if (abs(sy) > 0.22f || abs(sx) > 0.22f) {
            scrollAcc += dt
            if (scrollAcc > 0.045f) {
                scrollAcc = 0f
                renderer.input.scroll(-sx * 1.2f, -sy * 1.6f)
            }
        }
        // Right stick: snap turn.
        val tx = turnX
        if (turnArmed && abs(tx) > 0.7f && settings.snapTurn > 0) {
            turnArmed = false
            tracker.turnYaw += (if (tx > 0) -1f else 1f) * Math.toRadians(settings.snapTurn.toDouble()).toFloat()
        } else if (abs(tx) < 0.3f) turnArmed = true
        perf.glFrame(dt)
    }

    // ---------------------------------------------------------------- phone screen + gamepad
    fun onScreenTouch(e: MotionEvent) {
        if (!uiReady) return
        // A tap during SteamVR brings Star OS over the game.
        if (steamVr.isStreaming && !steamVr.showWindows) { if (e.actionMasked == MotionEvent.ACTION_DOWN) steamVr.setMenu(true); return }
        val playing = webWindows.firstOrNull { it.gameMode }
        if (playing != null) { if (e.actionMasked == MotionEvent.ACTION_DOWN) playing.pauseGame(); return }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> gl { renderer.input.gaze.run { pressed = true; pressesBegun++ } }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> gl { renderer.input.gaze.pressed = false }
        }
    }

    private fun isGamepad(e: KeyEvent) = (e.source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
        (e.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK

    /** Returns true when Star OS used the key. */
    fun onKey(e: KeyEvent): Boolean {
        if (!uiReady) return false
        if (isGamepad(e)) { padUsedAt = SystemClock.uptimeMillis(); rumble.deviceId = e.deviceId }
        // SteamVR playing: the gamepad is the game's controllers.
        if (steamVr.onKey(e)) return true
        // A web game in play mode gets the whole gamepad (Xbox cloud gaming etc.).
        webWindows.firstOrNull { it.gameMode }?.let { w -> if (w.forwardGameKey(e)) return true }
        val down = e.action == KeyEvent.ACTION_DOWN
        val first = down && e.repeatCount == 0
        when (e.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (e.keyCode != KeyEvent.KEYCODE_BUTTON_A && !isGamepad(e) && keyboard.isShowing) {
                    if (first) keyboard.target?.enter(); return true
                }
                if (e.repeatCount == 0) gl { renderer.input.gaze.run { pressed = down; if (down) pressesBegun++ } }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> { if (first) back(); return true }
            KeyEvent.KEYCODE_BUTTON_X -> { if (first) toggleKeyboard(); return true }
            KeyEvent.KEYCODE_BUTTON_Y -> {
                if (first) {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastY < 400) { lastY = 0; togglePassthrough() } else { lastY = now; recenter() }
                }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU -> { if (first) bringHome(); return true }
            KeyEvent.KEYCODE_BUTTON_SELECT -> { if (first) screenshot(); return true }
            KeyEvent.KEYCODE_BUTTON_L1 -> { if (down) gl { renderer.input.adjust(null, 1f / 1.1f, 0f) }; return true }
            KeyEvent.KEYCODE_BUTTON_R1 -> { if (down) gl { renderer.input.adjust(null, 1.1f, 0f) }; return true }
            KeyEvent.KEYCODE_BUTTON_L2 -> { if (down) gl { renderer.input.adjust(null, 1f, 1f / 1.12f) }; return true }
            KeyEvent.KEYCODE_BUTTON_R2 -> { if (down) gl { renderer.input.adjust(null, 1f, 1.12f) }; return true }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                focusedHost()?.dispatchKeyEvent(e); return true
            }
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> return false
        }
        // A real keyboard (Bluetooth) types into the current text target.
        if (down && keyboard.isShowing) {
            val t = keyboard.target
            when (e.keyCode) {
                KeyEvent.KEYCODE_DEL -> { t?.backspace(); return true }
                KeyEvent.KEYCODE_SPACE -> { t?.insert(" "); return true }
            }
            val ch = e.unicodeChar
            if (ch != 0) { t?.insert(String(Character.toChars(ch))); return true }
        }
        return false
    }

    fun onGenericMotion(e: MotionEvent): Boolean {
        if (!uiReady) return false
        if ((e.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) { padUsedAt = SystemClock.uptimeMillis(); rumble.deviceId = e.deviceId }
        if (steamVr.onMotion(e)) return true
        webWindows.firstOrNull { it.gameMode }?.let { w -> if (w.forwardGameMotion(e)) return true }
        if ((e.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK && e.action == MotionEvent.ACTION_MOVE) {
            stickX = dead(e.getAxisValue(MotionEvent.AXIS_X))
            stickY = dead(e.getAxisValue(MotionEvent.AXIS_Y))
            turnX = e.getAxisValue(MotionEvent.AXIS_Z)
            val hatX = e.getAxisValue(MotionEvent.AXIS_HAT_X); val hatY = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
            if (hatX != 0f || hatY != 0f) {
                val code = when {
                    hatX < -0.5f -> KeyEvent.KEYCODE_DPAD_LEFT; hatX > 0.5f -> KeyEvent.KEYCODE_DPAD_RIGHT
                    hatY < -0.5f -> KeyEvent.KEYCODE_DPAD_UP; else -> KeyEvent.KEYCODE_DPAD_DOWN
                }
                if (lastHat != code) {
                    lastHat = code
                    focusedHost()?.let { h ->
                        h.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)); h.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                    }
                }
            } else lastHat = 0
            val lt = e.getAxisValue(MotionEvent.AXIS_LTRIGGER); val rt = e.getAxisValue(MotionEvent.AXIS_RTRIGGER)
            if (lt > 0.6f && !ltDown) { ltDown = true; gl { renderer.input.adjust(null, 1f, 1f / 1.12f) } } else if (lt < 0.3f) ltDown = false
            if (rt > 0.6f && !rtDown) { rtDown = true; gl { renderer.input.adjust(null, 1f, 1.12f) } } else if (rt < 0.3f) rtDown = false
            return true
        }
        return false
    }
    private var lastY = 0L
    private var lastHat = 0
    private var ltDown = false
    private var rtDown = false

    private fun dead(v: Float) = if (abs(v) < 0.15f) 0f else v

    private fun focusedHost(): PanelHost? {
        val p = renderer.input.focused ?: home.window.panel
        return p.host
    }

    fun back() {
        if (keyboard.isShowing) { keyboard.hide(); return }
        tutorial?.let { return }
        val p = renderer.input.focused
        val web = webWindows.firstOrNull { it.window.panel === p }
        if (web != null) { web.back(); return }
        home.back()
    }

    fun toggleKeyboard() {
        if (keyboard.isShowing) { keyboard.hide(); return }
        val p = renderer.input.focused
        val web = webWindows.firstOrNull { it.window.panel === p }
        if (web != null) web.focusTextAndType() else home.focusSearch()
    }

    fun recenter() {
        tracker.recenter()
        renderer.recenterPosition()
        toasts.show(ui.getString(R.string.toast_recentered))
    }

    // ---------------------------------------------------------------- the bin (throw a screen away)
    /** The bin that comes up under a screen you hold and bring down. Made on first use. */
    @Volatile private var bin: com.staros.vr.ui.TrashBin? = null
    /** GL thread: the bin is up / the held screen is over it. */
    private var binUp = false
    private var binOver = false

    /** GL thread: a screen held and moved. Brought well down, the bin comes up under it; over it, the bin turns red. */
    private fun trashMove(p: Panel) {
        if (p.kind != Panel.Kind.WINDOW) return
        val b = bin?.window ?: run { main.post { if (bin == null) bin = com.staros.vr.ui.TrashBin(this) }; return }
        val up = com.staros.vr.panel.TrashDrop.shows(p.target.pitch)
        val over = com.staros.vr.panel.TrashDrop.over(p.target.pitch)
        b.panel.target.yaw = p.target.yaw
        if (up && !binUp) { b.panel.geometry.yaw = p.target.yaw; b.panel.target.pitch = com.staros.vr.panel.TrashDrop.BIN_PITCH }
        if (up != binUp || over != binOver) {
            binUp = up; binOver = over
            b.panel.visible = up
            main.post {
                bin?.showOver(over)
                if (over) sounds.click()
            }
        }
    }

    /** GL thread: a held screen let go. Over the bin: it is closed, as with its close button. */
    private fun trashEnd(p: Panel) {
        val wasOver = binOver && p.kind == Panel.Kind.WINDOW && com.staros.vr.panel.TrashDrop.over(p.target.pitch)
        binUp = false; binOver = false
        bin?.window?.panel?.visible = false
        if (!wasOver) return
        main.post {
            val w = windows.firstOrNull { it.panel === p } ?: return@post
            val f = w.frame
            if (f != null) f.actions.close() else w.close()
        }
    }

    /** Brings the home window (and dock) back in front of you. */
    fun bringHome() {
        if (tutorial != null) return
        home.window.setVisible(true)
        dock.window.setVisible(true)
        val q = renderer.headPose
        val (yaw, look) = PanelGeometry.yawPitchOf(q.rotate(Vec3(0f, 0f, -1f)))
        // Up where you look too (lying down), never quite overhead.
        val up = look.coerceIn(-com.staros.vr.panel.ViewFollow.MAX_PITCH, com.staros.vr.panel.ViewFollow.MAX_PITCH)
        gl {
            // In front of you, at the comfortable distance again, and (walking) right where you are.
            val h = home.window.panel.target
            // They come back to you, and come with you again.
            home.window.panel.userPlaced = false; dock.window.panel.userPlaced = false
            h.yaw = yaw; h.pitch = up - 0.02f
            if (h.distance > HomeWindow.DISTANCE * 1.4f) { h.width *= HomeWindow.DISTANCE / h.distance; h.distance = HomeWindow.DISTANCE }
            val d = dock.window.panel.target
            d.yaw = yaw; d.pitch = up + Dock.PITCH; d.distance = Dock.DISTANCE; d.width = Dock.WIDTH
            renderer.walkabout.callOver()
            renderer.input.setFocused(home.window.panel)
        }
    }

    /** Brings the home back and opens one of its pages (the dock's apps button, Star VR). */
    fun showHome(page: HomeWindow.Page) {
        if (tutorial != null) return
        bringHome()
        home.show(page)
    }

    /** Coming into Star VR: the black wall, the falling star, the welcome. Once at a time. */
    fun playStarVrIntro() {
        if (starVrIntro != null || boot != null || tutorial != null) return
        starVrIntro = StarVrIntro(this) {
            starVrIntro = null
            home.starVrRevealed()
        }
    }

    fun screenshot() = Screenshots.take(this)

    fun openWebApp(app: WebApp): WebWindow {
        stepHomeAside()
        noteOpened("web:${app.id}")
        val w = WebWindow(this, app.url, app.name(settings.language), app.desktop, app.game, app = app)
        webWindows.add(w)
        return w
    }

    /** "مواقعك": sites added from the browser, each opening like an app. */
    val mySites: List<WebApp> get() = MySites.decode(settings.mySites)

    fun addMySite(url: String, pageTitle: String): WebApp? {
        val a = MySites.fromPage(url, pageTitle) ?: return null
        settings.mySites = MySites.encode(MySites.add(mySites, a))
        home.onSitesChanged()
        return a
    }

    fun removeMySite(a: WebApp) {
        settings.mySites = MySites.encode(MySites.remove(mySites, a.url))
        home.onSitesChanged()
    }

    /** What you opened last, newest first (the home's "كمّل من حيث وقفت"). */
    val recentApps: List<com.staros.vr.apps.RecentApps.Entry>
        get() = com.staros.vr.apps.RecentApps.decode(settings.recentApps)

    /** Something was opened: web:<id>, app:<package>, chess, steamvr or roblox. */
    fun noteOpened(key: String) {
        settings.recentApps = com.staros.vr.apps.RecentApps.encode(
            com.staros.vr.apps.RecentApps.opened(recentApps, key, System.currentTimeMillis()))
        if (::home.isInitialized) home.onRecentChanged()
    }

    /** Xbox Cloud games played, newest first. */
    val recentGames: List<com.staros.vr.web.RecentGames.Game>
        get() = com.staros.vr.web.RecentGames.decode(settings.recentGames)

    /** A game was opened in Xbox Cloud Gaming: it joins the games on the home and in Star VR. */
    fun notePlayed(g: com.staros.vr.web.RecentGames.Game) {
        val list = recentGames
        if (list.firstOrNull() == g) return
        settings.recentGames = com.staros.vr.web.RecentGames.encode(com.staros.vr.web.RecentGames.played(list, g))
        if (::home.isInitialized) home.onGamesChanged()
    }

    fun forgetGames() {
        settings.recentGames = ""
        if (::home.isInitialized) home.onGamesChanged()
    }

    /** Straight into a game played before (Xbox Cloud Gaming opens on that game). */
    fun openRecentGame(g: com.staros.vr.web.RecentGames.Game): WebWindow? {
        val app = com.staros.vr.web.WebCatalog.byId("xbox") ?: return null
        stepHomeAside()
        noteOpened("web:xbox")
        val w = WebWindow(this, g.url, g.title, app.desktop, game = true, app = app)
        webWindows.add(w)
        return w
    }

    /** Web video sound follows each window's side, a few times a second (UI thread). */
    private val panTick = object : Runnable {
        override fun run() {
            if (settings.spatialAudio && webWindows.isNotEmpty()) {
                val (headYaw, _) = PanelGeometry.yawPitchOf(renderer.headPose.rotate(Vec3(0f, 0f, -1f)))
                for (w in webWindows) {
                    // Yaw grows to the left; pan -1 is left.
                    val d = wrapAngle(w.window.panel.geometry.yaw - headYaw)
                    w.setPan((-kotlin.math.sin(d) * 0.85f).coerceIn(-0.85f, 0.85f))
                }
            }
            main.postDelayed(this, PAN_EVERY_MS)
        }
    }

    private var layout: com.staros.vr.panel.WindowLayouts.Preset? = null

    /** Dock button: arranges the open windows; each press tries the next layout. */
    fun arrangeWindows() {
        val preset = layout?.let { com.staros.vr.panel.WindowLayouts.next(it) } ?: com.staros.vr.panel.WindowLayouts.Preset.SIDE
        val (headYaw, _) = PanelGeometry.yawPitchOf(renderer.headPose.rotate(Vec3(0f, 0f, -1f)))
        gl {
            val ps = renderer.desktop.panels.filter { it.kind == Panel.Kind.WINDOW && it.visible && !it.closing }
                .sortedByDescending { wrapAngle(it.target.yaw - headYaw) }
            if (ps.isEmpty()) { main.post { toasts.show(ui.getString(R.string.layout_none)) }; return@gl }
            val focus = ps.indexOf(renderer.input.focused)
            val slots = com.staros.vr.panel.WindowLayouts.place(preset, headYaw,
                ps.map { com.staros.vr.panel.WindowLayouts.Window(it.target.width, it.target.aspect) }, focus)
            for ((p, s) in ps.zip(slots)) {
                // The same direction, but the turn nearest to where the window is (no spinning around you).
                p.target.yaw = p.target.yaw + wrapAngle(s.yaw - p.target.yaw)
                p.target.pitch = s.pitch; p.target.distance = s.distance; p.target.width = s.width
            }
            main.post {
                layout = preset
                stepHomeAside()
                toasts.show(ui.getString(when (preset) {
                    com.staros.vr.panel.WindowLayouts.Preset.SIDE -> R.string.layout_side
                    com.staros.vr.panel.WindowLayouts.Preset.CINEMA -> R.string.layout_cinema
                    com.staros.vr.panel.WindowLayouts.Preset.GRID -> R.string.layout_grid
                }))
            }
        }
    }

    private fun wrapAngle(a: Float): Float {
        var x = a
        while (x > Math.PI) x -= (2 * Math.PI).toFloat()
        while (x <= -Math.PI) x += (2 * Math.PI).toFloat()
        return x
    }

    /** The SteamVR window (from the SteamVR or Roblox VR tile); starts looking for the PC. */
    fun openSteamVr(roblox: Boolean = false) {
        stepHomeAside()
        noteOpened(if (roblox) "roblox" else "steamvr")
        val open = steamVrWindow?.takeIf { it.window.isOpen }
        if (open != null && open.roblox == roblox) open.bringToFront()
        else {
            open?.window?.close()
            steamVrWindow = com.staros.vr.ui.SteamVrWindow(this, roblox)
        }
        if (!steamVr.active) steamVr.start()
    }

    /**
     * Records how the hands move for [com.staros.vr.input.HandRecorder.SECONDS] and keeps it in Downloads (numbers only,
     * nothing is sent). [say] tells how it goes, on the UI thread. False when it could not start.
     */
    fun recordHands(say: (String) -> Unit): Boolean {
        if (hands.recorder != null) return false
        if (!hands.running) { say(ui.getString(com.staros.vr.R.string.hand_record_off)); return false }
        val r = com.staros.vr.input.HandRecorder(SystemClock.elapsedRealtimeNanos(),
            "app ${com.staros.vr.BuildConfig.VERSION_NAME} phone ${android.os.Build.MODEL} android ${android.os.Build.VERSION.SDK_INT} " +
                "gpu ${hands.usingGpu} source ${handSource()} rate ${settings.handRate} 6dof ${renderer.positionTracked}")
        hands.recorder = r
        main.post(object : Runnable {
            override fun run() {
                val left = r.left(SystemClock.elapsedRealtimeNanos())
                if (left > 0f) { say(ui.getString(com.staros.vr.R.string.hand_record_now, kotlin.math.ceil(left).toInt())); main.postDelayed(this, 250); return }
                hands.recorder = null
                Thread({
                    val name = com.staros.vr.input.HandRecordings.save(activity, r.finish())
                    main.post {
                        say(when {
                            name == null -> ui.getString(com.staros.vr.R.string.hand_record_failed)
                            r.handsRead == 0 -> ui.getString(com.staros.vr.R.string.hand_record_empty)
                            else -> ui.getString(com.staros.vr.R.string.hand_record_saved, name)
                        })
                        sounds.click()
                    }
                }, "hand-record").start()
            }
        })
        return true
    }

    /** The robot arena (games section): the practice robot and its sword, wherever you are. */
    var robotGame: com.staros.vr.ui.RobotGame? = null
        private set

    fun openRobot() {
        if (tutorial != null) return
        stepHomeAside()
        noteOpened("robot")
        val open = robotGame?.takeIf { it.window.isOpen }
        if (open != null) { open.bringToFront(); return }
        robotGame = com.staros.vr.ui.RobotGame(this)
    }

    internal fun onRobotClosed(g: com.staros.vr.ui.RobotGame) {
        if (robotGame === g) robotGame = null
        if (webWindows.isEmpty() && ::home.isInitialized && tutorial == null && boot == null) home.window.setVisible(true)
    }

    /** 3D chess: the board on a table in front of you, and a small board of buttons on your left. */
    fun openChess() {
        stepHomeAside()
        noteOpened("chess")
        val open = chessBar?.takeIf { it.window.isOpen }
        if (open != null) { dock.window.setVisible(false); open.bringToFront(); return }
        val c = chess ?: com.staros.vr.chess.ChessController(this).also { chess = it }
        chessBar = com.staros.vr.ui.ChessBar(this, c)
        // It would hang over the far half of the board. The palm up, or leaving, brings it back.
        dock.window.setVisible(false)
    }

    internal fun onChessClosed(w: com.staros.vr.ui.ChessBar) {
        if (chessBar === w) chessBar = null
        if (tutorial == null && boot == null) dock.window.setVisible(true)
        if (webWindows.isEmpty() && ::home.isInitialized && tutorial == null && boot == null) home.window.setVisible(true)
    }

    /** SteamVR started, stopped, or its menu opened or closed (UI thread). */
    internal fun onSteamVrChanged() {
        val game = steamVr.isStreaming && !steamVr.showWindows
        // The game brings its own sound.
        renderer.ambience.volume = if (game) 0f else settings.ambienceVolume
        val menu = steamVr.isStreaming && steamVr.showWindows
        if (menu && !steamMenuShown) {
            // Star OS over the game: the SteamVR window in front, with "back to the game".
            val w = steamVrWindow?.takeIf { it.window.isOpen }
            if (w != null) w.bringToFront() else steamVrWindow = com.staros.vr.ui.SteamVrWindow(this, roblox = false)
        }
        steamMenuShown = menu
    }
    private var steamMenuShown = false

    /**
     * "شاشة جديدة": one more browser window to work in, and the open windows step side by side
     * so the new one does not cover the one you were using.
     */
    fun applyHeadPredict() {
        tracker.predictor.aheadS = if (settings.headPredict) HeadPredictor.DEFAULT_AHEAD_S else 0f
    }

    fun newScreen() {
        val others = webWindows.count { it.window.isOpen }
        openBrowser()
        if (others > 0) main.postDelayed({ arrangeSide() }, 120)
    }

    private fun arrangeSide() {
        layout = null
        arrangeWindows()
    }

    // ---------------------------------------------------------------- watching (cinema mode)
    private val watching = HashSet<WebWindow>()
    private var watchedIn: String? = null

    /** A window went into cinema mode: dim the place around it. */
    fun startWatching(w: WebWindow) {
        watching.add(w)
        lastWatched = w
        applyDims()
        dockAside(w.window.panel)
    }

    /** Where the dock was before a film moved it to your side. GL thread. */
    private var dockBeforeFilm: com.staros.vr.panel.PanelGeometry? = null

    /** While a film plays the dock steps to your left, low and small, so the screen has the view to itself. */
    private fun dockAside(screen: com.staros.vr.panel.Panel) {
        if (!::dock.isInitialized) return
        gl {
            val d = dock.window.panel.target
            if (dockBeforeFilm == null) dockBeforeFilm = com.staros.vr.panel.PanelGeometry().also { it.copyFrom(d) }
            val (yaw, pitch, dist, width) = Dock.besideFilm(screen.target.yaw)
            d.yaw = yaw; d.pitch = pitch; d.distance = dist; d.width = width
        }
    }

    private fun dockBack() {
        if (!::dock.isInitialized) return
        gl {
            val was = dockBeforeFilm ?: return@gl
            dockBeforeFilm = null
            val d = dock.window.panel.target
            d.yaw = was.yaw; d.pitch = was.pitch; d.distance = was.distance; d.width = was.width
        }
    }

    /** The place picked to watch in: for this film only (your own place comes back after). */
    fun watchIn(id: String) {
        if (id != settings.environment) watchedIn = id
        setEnvironment(id, save = false)
        applyDims()
        if (id == com.staros.vr.env.Environments.CINEMA.id) seatInCinema() else leaveCinemaSeat(stopping = false)
    }

    /** The film you watch last. */
    private var lastWatched: WebWindow? = null
    /** In the cinema hall: the screen on the hall's screen, and where it was before (to give it back). GL thread. */
    private var cinemaSeat: Pair<WebWindow, com.staros.vr.panel.PanelGeometry>? = null

    /** The cinema hall turns its screen to face you, and your screen goes right onto it: one screen, the one you use. */
    private fun seatInCinema() {
        val w = lastWatched?.takeIf { it in watching } ?: return
        val (yaw, _) = PanelGeometry.yawPitchOf(renderer.headPose.rotate(Vec3(0f, 0f, -1f)))
        gl {
            val t = w.window.panel.target
            if (cinemaSeat?.first !== w) cinemaSeat = w to com.staros.vr.panel.PanelGeometry().also { it.copyFrom(t) }
            val seat = com.staros.vr.web.CinemaHall.seat(t.aspect)
            renderer.env.yaw = yaw
            renderer.cinemaHall = true
            t.yaw = yaw; t.pitch = seat.pitch; t.distance = seat.distance; t.width = seat.width
        }
    }

    /** Out of the hall: the screen goes back to where it was ([stopping]: the film is over too, so its own size). */
    private fun leaveCinemaSeat(stopping: Boolean) {
        gl {
            renderer.cinemaHall = false
            renderer.env.yaw = 0f
            val (w, before) = cinemaSeat ?: return@gl
            cinemaSeat = null
            val t = w.window.panel.target
            t.copyFrom(before)
            // Cinema mode had made it bigger and further; that ends with the film.
            if (stopping) {
                t.width /= WebWindow.CINEMA_GROW * WebWindow.CINEMA_BACK
                t.distance = (t.distance / WebWindow.CINEMA_BACK).coerceAtLeast(PanelGeometry.MIN_DISTANCE)
            }
        }
    }

    fun stopWatching(w: WebWindow) {
        watching.remove(w)
        if (cinemaSeat?.first === w) leaveCinemaSeat(stopping = true)
        if (watching.isNotEmpty()) return
        applyDims()
        dockBack()
        val was = watchedIn ?: return
        watchedIn = null
        com.staros.vr.web.CinemaPlaces.placeAfter(settings.environment, was)?.let { setEnvironment(it, save = false) }
    }

    // ---------------------------------------------------------------- focus mode
    /** The window in focus mode: the room and every other window go dark around it. */
    var focusWindow: VrWindow? = null
        private set

    fun setFocusMode(w: VrWindow, on: Boolean) {
        focusWindow = when {
            on -> w
            focusWindow === w -> null
            else -> focusWindow
        }
        applyDims()
    }

    /** How dark the place and the other windows are, from focus mode and cinema mode. */
    private fun applyDims() {
        val focus = focusWindow?.panel
        val env = when {
            focus != null -> FocusMode.PLACE_DIM
            watching.isNotEmpty() -> com.staros.vr.web.CinemaPlaces.dim(currentEnvironment)
            else -> 1f
        }
        gl {
            renderer.envDim = env
            for (p in renderer.desktop.panels) p.dimTarget = FocusMode.panelDim(focus != null, p === focus, p.kind)
        }
    }

    fun openBrowser(url: String = ""): WebWindow {
        stepHomeAside()
        val w = WebWindow(this, url, ui.getString(R.string.web_browser), desktop = false, game = false, browser = true)
        webWindows.add(w)
        return w
    }

    /**
     * A new window opens where you look, which is usually where the home window is; the home would
     * hide it. So the home steps aside (the dock's home button brings it back), like closing a menu.
     */
    private fun stepHomeAside() {
        if (::home.isInitialized && tutorial == null) home.window.setVisible(false)
    }

    fun onWebClosed(w: WebWindow) {
        webWindows.remove(w)
        // Nothing left to look at: the home comes back where it was.
        if (webWindows.isEmpty() && ::home.isInitialized && tutorial == null && boot == null) home.window.setVisible(true)
    }

    fun changeLanguage(lang: String) {
        settings.language = lang
        activity.recreate()
    }

    fun onResume() {
        resumed = true
        // A quick local look (no network): is Google Play Services for AR installed and usable?
        checkAr()
        applyHands(ask = false)
        tracker.start()
        glView.onResume()
        renderer.ambience.start()
        webWindows.forEach { it.onResume() }
        steamVr.onResume()
        chess?.resume()
        main.removeCallbacks(panTick); main.post(panTick)
        lastSampleMs = SystemClock.uptimeMillis()
        lastResults = hands.looked
        main.removeCallbacks(cameraWatch); main.postDelayed(cameraWatch, 4000)
        perf.start()
        apps.start()
    }

    fun onPause() {
        resumed = false
        main.removeCallbacks(retryCamera)
        main.removeCallbacks(arRecheck)
        main.removeCallbacks(cameraWatch)
        camera.stop()
        ar.pause()
        hands.stop()
        tracker.stop()
        renderer.ambience.stop()
        webWindows.forEach { it.onPause() }
        steamVr.onPause()
        chess?.pause()
        main.removeCallbacks(panTick)
        glView.onPause()
        perf.stop()
        apps.stop()
    }

    /** When the internet comes back: icons and failed pages try again. */
    private val netCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: android.net.Network) {
            main.postDelayed({
                icons.retryMissed()
                webWindows.toList().forEach { it.onNetworkBack() }
            }, 800)
        }
    }
    private var netWatching = false

    private fun watchNetwork() {
        if (netWatching) return
        val cm = activity.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        netWatching = try { cm.registerDefaultNetworkCallback(netCallback); true } catch (_: Throwable) { false }
    }

    fun onDestroy() {
        if (netWatching) {
            try { (activity.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).unregisterNetworkCallback(netCallback) } catch (_: Throwable) {}
            netWatching = false
        }
        displayListener?.let { (activity.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager).unregisterDisplayListener(it) }
        displayListener = null
        webWindows.toList().forEach { it.destroy() }
        ar.close()
        hands.stop()
        steamVr.onDestroy()
        chess?.release(); chess = null
        com.staros.vr.panel.PanelHost.onTap = null
        sounds.release()
        gl { renderer.release() }
    }

    companion object {
        const val REQ_CAMERA = 41
        const val PAD_FRESH_MS = 5000L
        const val PAN_EVERY_MS = 120L
        /** Time to read the reason in VR before Android's permission question covers it. */
        const val ASK_DELAY_MS = 3500L
        /** ARCore gets this long to find the room before walking is said to be stopped. */
        const val WALK_PATIENCE_MS = 5000L
        const val REQ_PHOTO = 42

        /** The phone's own density, with the chosen language and direction (2D screens). */
        fun localeContext(base: Context, lang: String): Context {
            val loc = Locale(lang)
            Locale.setDefault(loc)
            val conf = Configuration(base.resources.configuration)
            conf.setLocale(loc)
            conf.setLayoutDirection(loc)
            return base.createConfigurationContext(conf)
        }

        fun makeUiContext(base: Context, lang: String): Context {
            val loc = Locale(lang)
            val conf = Configuration(base.resources.configuration)
            conf.densityDpi = 320
            conf.setLocale(loc)
            conf.setLayoutDirection(loc)
            conf.fontScale = 1f
            return ContextThemeWrapper(base.createConfigurationContext(conf), R.style.StarTheme)
        }

        /** Window scale for a phone whose short side has [shortSidePx] pixels. */
        /**
         * How much bigger than designed windows open, by the phone's short side. In a VR Box one eye
         * gets half the screen over about 90 degrees, so a 720p phone has about half the pixels per
         * degree of a 1440p one. Windows are designed at about 22 dp per degree; these factors keep
         * 18 sp text at roughly 14 px (1440p, 1080p) and 11 px (720p) in the eye.
         */
        fun autoUiScale(shortSidePx: Int): Float = when {
            shortSidePx >= 1300 -> 1.1f    // 1440p (S20 Ultra at WQHD+)
            shortSidePx >= 1000 -> 1.35f   // 1080p (S20 Ultra's default FHD+)
            else -> 1.6f                   // 720p budget phones
        }

        /** The keyboard sits close; past this it no longer fits under the hands. */
        const val KEYBOARD_MAX_SCALE = 1.3f
        /** A new window opens within reach, to touch with your fingertip ... */
        const val WINDOW_DISTANCE = 0.6f
        /** ... this wide (as big to the eye as 1.75 m at 2.1 m before). */
        const val WINDOW_WIDTH = 0.5f

        fun screenGeometry(m: android.util.DisplayMetrics): com.staros.vr.vr.ScreenGeometry {
            val w = maxOf(m.widthPixels, m.heightPixels); val h = minOf(m.widthPixels, m.heightPixels)
            var dpi = (m.xdpi + m.ydpi) / 2f
            val diag = Math.hypot(w / dpi.toDouble(), h / dpi.toDouble())
            if (diag < 4.0 || diag > 8.5) dpi = m.densityDpi.toFloat() // some phones report odd values
            return com.staros.vr.vr.ScreenGeometry(w, h, w / dpi * 25.4f, h / dpi * 25.4f)
        }
    }
}

/** Live FPS and phone temperature; lowers quality a step when the phone gets hot. */
class PerfMonitor(private val sys: StarSystem) {
    @Volatile var temperatureC = 0f
    @Volatile var hot = false
    private var running = false
    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            read()
            sys.main.postDelayed(this, 4000)
        }
    }

    fun start() { if (!running) { running = true; sys.main.post(tick) } }
    fun stop() {
        running = false
        sys.main.removeCallbacks(tick)
    }

    private fun read() {
        val i = sys.activity.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        temperatureC = (i?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        var thermal = 0
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val pm = sys.activity.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            thermal = pm.currentThermalStatus
        }
        val nowHot = thermal >= 3 /* SEVERE */ || temperatureC >= 43f
        val cool = thermal <= 1 && temperatureC < 40f
        val manager = sys.activity.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val memory = android.app.ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        sys.hands.budget.lowRam = manager.isLowRamDevice
        val budget = sys.hands.budget
        budget.pressure = nowHot || memory.lowMemory || (budget.pressure && !cool)
        if (sys.settings.autoThrottle && nowHot && !hot) {
            hot = true
            sys.renderSettings.throttle = 0.8f
            sys.toasts.show(sys.ui.getString(R.string.toast_hot))
        } else if (hot && (cool || !sys.settings.autoThrottle)) {
            hot = false
            sys.renderSettings.throttle = 1f
        }
    }

    fun glFrame(dt: Float) {}
}
