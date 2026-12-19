package com.staros.vr.vr

import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.util.Log
import com.staros.vr.env.Ambience
import com.staros.vr.env.EnvDef
import com.staros.vr.env.EnvKind
import com.staros.vr.env.EnvironmentRenderer
import com.staros.vr.gl.Fbo
import com.staros.vr.gl.Mesh
import com.staros.vr.gl.Program
import com.staros.vr.gl.ShaderLib
import com.staros.vr.input.InputRouter
import com.staros.vr.input.Pointer
import com.staros.vr.panel.Desktop
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.min

/** Comfort and quality values the GL thread reads every frame (written from the UI thread). */
class RenderSettings {
    @Volatile var profile: ViewerProfile = ViewerProfile.VR_BOX
    @Volatile var ipdMm = 63f
    @Volatile var renderScale = 1f
    @Volatile var msaa = 2
    @Volatile var brightness = 1f
    @Volatile var nightShift = 0f
    @Volatile var vignette = 0.25f
    @Volatile var sharpness = 2
    @Volatile var throttle = 1f
    /** Windows and hands take a little of the place's colour (EnvLight). */
    @Volatile var envLight = true
}

/** A simple shaded box in the scene (tutorial cube, buttons). */
class SolidObject(var position: Vec3, var size: Float, var color: FloatArray) {
    var rotation = Quat()
    var visible = true
    var glow = 0f
}

/** Something 3D drawn into the scene after the place and before the windows (the chess table). GL thread. */
interface SceneLayer {
    fun glDraw(viewProj: FloatArray, eye: Vec3, dim: Float, light: FloatArray)
    /** Frees its GL objects (it was taken out of the scene). */
    fun glRelease()
}

/** A full-view picture shown instead of the place (SteamVR streaming). Called on the GL thread. */
interface StreamLayer {
    /** Once a frame before the eyes are drawn: the two eye textures to show, or null for the normal scene. */
    fun glFrame(head: Quat, position: Vec3, floorY: Float, fovs: Array<EyeFov?>, ipdMm: Float): IntArray?
    /** Star OS windows are drawn over the picture (its menu is open). */
    val showWindows: Boolean
    /** The picture's first row is its top (flip when sampling). */
    val flipV: Boolean
}

/**
 * Draws the VR view: the place, the windows and the pointer, once per eye, then bends each eye's
 * image for the headset lenses. Runs on the GL thread.
 */
class VrRenderer(
    private val context: Context,
    val tracker: HeadTracker,
    val settings: RenderSettings,
    private val post: (Runnable) -> Unit,
) : GLSurfaceView.Renderer {
    lateinit var lib: ShaderLib; private set
    lateinit var env: EnvironmentRenderer; private set
    lateinit var desktop: Desktop; private set
    lateinit var input: InputRouter; private set
    val ambience = Ambience()

    /** Runs on the GL thread once everything exists (the app then opens its windows). */
    var onReady: (() -> Unit)? = null
    /** Palm turned up (hand menu). GL thread. */
    var onPalmUp: (() -> Unit)? = null
    /** Runs every frame on the GL thread with dt in seconds. */
    var onFrame: ((Float) -> Unit)? = null
    val solids = ArrayList<SolidObject>()
    /** GL thread only: add and remove with [gl]-posted blocks. */
    val layers = ArrayList<SceneLayer>()

    var screen = ScreenGeometry(2400, 1080, 150f, 68f)
    @Volatile var fps = 0f
    @Volatile var frameMs = 0f
    /** CPU elapsed time, not GPU completion or scan-out. */
    @Volatile var handInputMs = 0f
        private set
    @Volatile var skinMs = 0f
        private set
    @Volatile var routingMs = 0f
        private set
    @Volatile var headPose = Quat()
        private set
    val headPosition = Vec3()
    /** Head poses of the last second, so a camera picture of a hand is placed with the head of its own moment. */
    val headHistory = HeadHistory()
    /** 0..1 dim of the whole view (fades). */
    var fade = 1f
    /** 0..1 dim of the place only (cinema mode darkens the room, not the screen). */
    var envDim = 1f
    private var envDimNow = 1f
    /** Floor height under the person in metres (3DoF: standing eye height 1.6 m; 6DoF: the real floor). */
    @Volatile var floorY = DEFAULT_FLOOR_Y
    /** The back camera, shown instead of a place for "بيتي". */
    var camera: CameraFeed? = null
    /** ARCore walking (6DoF), when the phone has it and it is on. */
    var ar: ArTracker? = null
    private val trackedHead = TrackedHead(MAX_AR_STEP_M)
    private var lastExposure = 0L
    fun headAt(timeNs: Long, q: Quat, p: Vec3): Boolean =
        (positionTracked && trackedHead.history.at(timeNs, q, p)) || headHistory.at(timeNs, q, p)
    @Volatile private var wantRecenterPosition = false
    /** Play-area edge: past it the real room shows through (6DoF only). */
    @Volatile var boundaryOn = false
    @Volatile var boundaryRadius = 1.5f
    /** Camera hand tracking (null when off) and how hands look: 0 ghost, 1 solid, 2 robot, 3 grey shadow. */
    @Volatile var hands: com.staros.vr.input.HandTracker? = null
    @Volatile var handStyle = 0
    @Volatile var handResponse = com.staros.vr.input.HandResponse.COMFORTABLE
    lateinit var handInput: com.staros.vr.input.HandInput
        private set
    /** 0 inside the play area .. 1 at its edge. */
    @Volatile var boundaryFade = 0f
        private set
    /** How the screen is turned (90 or 270 in landscape), to keep the camera picture upright. */
    @Volatile var displayDegrees = 90
    /** The person's extra turn of the camera picture (settings), 0/90/180/270. */
    @Volatile var cameraTurn = 0
    private val turnM = FloatArray(16)
    private val turnedUv = FloatArray(16)
    private var passProg: Program? = null
    @Volatile var dwellProgress = 0f
    /** Look-to-click on a 3D object (the chess board); GL thread. */
    var sceneDwellProgress = 0f
    /** True once something (ARCore) tracks walking; otherwise the head only turns. */
    @Volatile var positionTracked = false
    /** Windows come with you when you walk to another spot (settings). */
    @Volatile var windowsFollow = true
    /** The first-run practice is on: you walk to the cube and the boards, nothing follows you. */
    @Volatile var practising = false
    val walkabout = com.staros.vr.panel.Walkabout()
    /** Your screens come to where you look (turned away from them, or lying down). */
    private val viewFollow = com.staros.vr.panel.ViewFollow()
    private val followScreens = ArrayList<com.staros.vr.panel.ViewFollow.Screen>()
    /** Watching in the cinema hall: when your screens come round to you, the hall comes with them. */
    @Volatile var cinemaHall = false
    /** The GPU's name, for choosing a quality preset. */
    private val panelLight = floatArrayOf(1f, 1f, 1f)
    private val handLight = floatArrayOf(1f, 1f, 1f)
    @Volatile var gpuName = ""
    /** OpenGL ES version (32 = 3.2), 0 until the GL thread has started. */
    @Volatile var glEs = 0
    @Volatile var reticleActive = false

    private lateinit var reticle: Program
    private lateinit var streamProg: Program
    /** SteamVR streaming, when on. */
    @Volatile var stream: StreamLayer? = null
    private var streamTex: IntArray? = null
    private lateinit var distortion: Program
    private lateinit var solid: Program
    private lateinit var quad: Mesh
    /** Frosted glass behind the windows (null until GL is ready, or if it could not be made). */
    private var frost: com.staros.vr.gl.Frost? = null
    /** The eye being drawn (set in drawEye). */
    private var eyePos = Vec3(0f, 0f, 0f)
    private lateinit var box: Mesh
    /** Our own hands ([HandModel]): one fixed shape per side, bent to the tracked hand by its bones on the GPU. */
    private lateinit var handProg: Program
    /** The right hand and the left (its mirror), read once from the app's files. */
    private val handModels: Array<HandModel?> by lazy {
        try {
            val right = HandModel.load(context.assets.open(HAND_MESH).use { it.readBytes() })
            arrayOf(right, right.mirrored())
        } catch (t: Throwable) { Log.w(TAG, "hand shape: ${t.message}"); arrayOf(null, null) }
    }
    /** GPU copies of [handModels]: 0 right, 1 left. */
    private val handMeshes = arrayOfNulls<Mesh>(2)
    /** The first-run clip: hands showing each gesture (world points, the right first), and where it presses. GL thread. */
    val demoHands = ArrayList<Array<Vec3>>(2)
    var demoRing: Vec3? = null
    private var demoBuilt = 0
    /** Bones of up to four hands this frame: 0 and 1 yours, 2 and 3 the clip's. */
    private val handBones = Array(4) { FloatArray(HandModel.BONES * 16) }
    private val handRight = BooleanArray(4)
    /** How solid each of your hands is drawn (it fades when the camera loses it a moment). */
    private val handAlpha = FloatArray(2) { 1f }
    /** Each hand's lit fingertip: x, y, z and how bright (0 = none). */
    private val handGlow = Array(4) { FloatArray(4) }
    private var handsBuilt = 0
    private val handHolding = BooleanArray(2)
    private val meshes = arrayOfNulls<Mesh>(2)
    private val eyes = arrayOfNulls<Fbo>(2)
    private val fovs = arrayOfNulls<EyeFov>(2)
    private var builtFor = ""
    private var surfaceW = 0
    private var surfaceH = 0
    private var lastNs = 0L
    private var fpsFrames = 0
    private var fpsStart = 0L
    private var time = 0f
    private val view = FloatArray(16)
    private val viewRot = FloatArray(16)
    private val proj = FloatArray(16)
    private val viewProj = FloatArray(16)
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)
    private var ready = false

    /** Applied to [input] as soon as it exists (callers can't reach it before the GL surface is up). */
    var inputSetup: ((InputRouter) -> Unit)? = null
    /** Called on the GL thread if the GL context was lost and everything GL had to be rebuilt. */
    var onContextLost: (() -> Unit)? = null
    /** GL-thread work that arrived before the surface existed; runs once it does. GL thread only. */
    private val deferred = ArrayList<() -> Unit>()

    /** GL thread: run [block] now if the scene exists, otherwise as soon as it does. */
    fun runWhenReady(block: () -> Unit) {
        if (ready) block() else deferred.add(block)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        if (ready) {
            // The context was lost (some GPUs drop it on pause): every texture and panel is gone.
            Log.w(TAG, "GL context lost; rebuilding")
            ready = false
            onContextLost?.invoke()
            return
        }
        lib = ShaderLib(context)
        reticle = lib.program("reticle", listOf("reticle.vert"), listOf("reticle.frag"))
        distortion = lib.program("distortion", listOf("distortion.vert"), listOf("distortion.frag"))
        streamProg = lib.program("stream", listOf("stream.vert"), listOf("stream.frag"))
        solid = lib.program("solid", listOf("solid.vert"), listOf("solid.frag"))
        quad = Mesh.quad()
        box = Mesh.towerBox()
        frost = try { com.staros.vr.gl.Frost(lib) } catch (t: Throwable) { Log.w(TAG, "no frosted glass", t); null }
        handProg = lib.program("hand", listOf("hand.vert"), listOf("hand.frag"))
        for (i in 0..1) handMeshes[i] = handModels[i]?.let {
            Mesh(it.vertices, HandModel.STRIDE, listOf(0 to 3, 1 to 3, 2 to 2, 3 to 3, 4 to 3), it.indices)
        }
        env = EnvironmentRenderer(context, lib)
        passProg = lib.oesProgram("passthrough", "passthrough.vert", "passthrough.frag")
        camera?.glInit(fresh = true)
        ar?.glInit()
        desktop = Desktop(lib, post)
        input = InputRouter(desktop, post)
        inputSetup?.invoke(input)
        handInput = com.staros.vr.input.HandInput(input).also { it.onPalmUp = { onPalmUp?.invoke() } }
        builtFor = ""
        lastNs = System.nanoTime()
        fpsStart = lastNs
        ready = true
        gpuName = GLES30.glGetString(GLES30.GL_RENDERER) ?: ""
        val version = GLES30.glGetString(GLES30.GL_VERSION)
        glEs = com.staros.vr.gl.GlInfo.esVersion(version)
        Log.i(TAG, "GL $gpuName $version")
        onReady?.invoke()
        val early = ArrayList(deferred); deferred.clear()
        for (b in early) b()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceW = width; surfaceH = height
        builtFor = ""
    }

    /** Distortion meshes and eye buffers follow the viewer, screen and render scale. */
    private fun rebuildIfNeeded() {
        val s = settings
        val scale = s.renderScale * s.throttle
        val key = "${s.profile}|$surfaceW|$surfaceH|$scale|${s.msaa}|$screen"
        if (key == builtFor) return
        builtFor = key
        val geo = ScreenGeometry(surfaceW, surfaceH,
            screen.widthMm * surfaceW / max(1, screen.widthPx), screen.heightMm * surfaceH / max(1, screen.heightPx))
        val maxSamples = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_MAX_SAMPLES, maxSamples, 0)
        val samples = min(s.msaa, maxSamples[0]).let { if (it < 2) 0 else it }
        val (w, h) = Optics.eyeTextureSize(geo, scale)
        for (e in 0..1) {
            meshes[e]?.release(); eyes[e]?.release()
            val fov = Optics.eyeFov(s.profile, geo, e)
            fovs[e] = fov
            meshes[e] = Mesh(Optics.mesh(s.profile, geo, e, fov), 4, listOf(0 to 2, 1 to 2), Optics.meshIndices())
            eyes[e] = try { Fbo(w, h, samples) } catch (t: Throwable) { Fbo(w, h, 0) }
        }
        val f = fovs[0]!!
        desktop.eyePxPerRad = w / (atan(f.left) + atan(f.right))
    }

    override fun onDrawFrame(gl: GL10?) {
        if (!ready) return
        val now = System.nanoTime()
        val dt = ((now - lastNs) / 1e9f).coerceIn(0f, 0.1f)
        lastNs = now
        time += dt
        fpsFrames++
        if (now - fpsStart > 1_000_000_000L) {
            fps = fpsFrames * 1e9f / (now - fpsStart); fpsFrames = 0; fpsStart = now
        }
        rebuildIfNeeded()
        envDimNow += (envDim - envDimNow) * (1f - kotlin.math.exp(-dt * 4f))
        desktop.sharpness = settings.sharpness

        ar?.takeIf { it.running }?.glUpdate(displayDegrees)
        val q = updateHead(tracker.orientation(), dt)
        headPose = q
        headHistory.record(tracker.poseTimeNanos, q, headPosition)
        if (!practising && walkabout.update(headPosition, positionTracked, windowsFollow, dt, desktop.nearestTo(headPosition)))
            desktop.setCenter(walkabout.center)
        if (!practising && windowsFollow) {
            val (hy, hp) = com.staros.vr.panel.PanelGeometry.yawPitchOf(q.rotate(Vec3(0f, 0f, -1f)))
            followScreens.clear(); desktop.followScreens(followScreens)
            viewFollow.update(hy, hp, followScreens, dt, desktop.panels.any { it.held })?.let { (dy, dp) ->
                desktop.turnAll(dy, dp)
                if (cinemaHall) env.yaw += dy
            }
        }

        input.gaze.origin.set(headPosition)
        input.gaze.dir.set(q.rotate(Vec3(0f, 0f, -1f)))
        onFrame?.invoke(dt)
        env.update(dt)
        val avg = env.average
        val streamOn = streamTex != null
        if (settings.envLight && !streamOn) {
            com.staros.vr.env.EnvLight.ease(panelLight, com.staros.vr.env.EnvLight.panels(avg[0], avg[1], avg[2]), dt)
            com.staros.vr.env.EnvLight.ease(handLight, com.staros.vr.env.EnvLight.hands(avg[0], avg[1], avg[2]), dt)
        } else {
            com.staros.vr.env.EnvLight.ease(panelLight, WHITE, dt)
            com.staros.vr.env.EnvLight.ease(handLight, WHITE, dt)
        }
        if (env.current.kind == EnvKind.CAMERA || camera?.running == true) camera?.glUpdate(displayDegrees)
        desktop.update(dt)
        // The SteamVR picture covers the windows: hands and gaze go to the game, not to hidden windows.
        // An open palm held longer than usual still brings Star OS back.
        val covering = streamTex != null && stream?.showWindows != true
        handInput.response = handResponse
        handInput.palmMs = if (covering) PALM_STREAM_MS else com.staros.vr.input.HandInput.PALM_MS
        val inputBegin = System.nanoTime()
        handInput.update(hands?.takeIf { it.running }, headPosition, q, dt)
        val skinBegin = System.nanoTime()
        buildShadowHands()
        val routeBegin = System.nanoTime()
        if (!covering) input.update() else input.suspendHands()
        // Sample feedback once so both eyes see the same transition.
        feedbackTimeMs = android.os.SystemClock.uptimeMillis()
        for (p in input.pointers) if (p.kind != Pointer.Kind.GAZE) {
            val hover = if (p.active && (p.hoverPanel != null || p.sceneT > 0f)) 1f else 0f
            p.hoverAmount += (hover-p.hoverAmount)*(1f-kotlin.math.exp(-dt/.038f))
        }
        handInputMs = (skinBegin-inputBegin)/1e6f
        skinMs = (routeBegin-skinBegin)/1e6f
        routingMs = (System.nanoTime()-routeBegin)/1e6f
        streamTex = try {
            stream?.glFrame(q, headPosition, floorY, fovs, settings.ipdMm)
        } catch (t: Throwable) {
            Log.w(TAG, "stream frame failed", t); null
        }

        val flash = ambience.flash
        for (e in 0..1) drawEye(e, q, flash)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, surfaceW, surfaceH)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        distortion.use()
        distortion.i1("uEye", 0)
        distortion.f1("uBright", settings.brightness)
        distortion.f1("uWarm", settings.nightShift)
        distortion.f1("uVignette", settings.vignette)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        for (e in 0..1) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, eyes[e]!!.texture)
            meshes[e]!!.draw()
        }
        handInput.visible.maxByOrNull { it.timeNs }?.let { hands?.rendered(it.timeNs, it.captureMeasured) }
        frameMs = (System.nanoTime() - now) / 1e6f
    }

    /** Keep the last position during visual loss. Only fresh AR samples advance the 6DoF filter. */
    private fun updateHead(predicted: Quat, dt: Float): Quat {
        val a = ar
        if (a == null || !a.running) {
            if (lastExposure != 0L) {
                trackedHead.reset()
                headHistory.clear()
                lastExposure = 0L
                floorY = DEFAULT_FLOOR_Y
            }
            positionTracked = false
            boundaryFade = 0f
            val neck = Vec3(0f, 0.075f, -0.08f)
            headPosition.set(predicted.rotate(neck) - neck)
            return predicted
        }
        if (!a.tracking) {
            if (positionTracked) trackedHead.interrupt()
            positionTracked = false
            return trackedHead.orientation(predicted)
        }
        val stamp = a.frameTimeNs
        val recenter = wantRecenterPosition
        if (stamp != lastExposure) {
            if (recenter) {
                wantRecenterPosition = false
                walkabout.reset()
                desktop.setCenter(walkabout.center)
            }
            trackedHead.sample(stamp, tracker.orientationAt(stamp), a.cameraRotation, a.cameraPosition, recenter)
            lastExposure = stamp
        }
        val target = trackedHead.position(android.os.SystemClock.elapsedRealtimeNanos())
        val blend = if (!positionTracked || trackedHead.fusion.discontinuity) 1f else 1f - kotlin.math.exp(-dt / 0.014f)
        headPosition.set(headPosition.lerp(target, blend))
        positionTracked = true
        // Floor and eyes share a stable origin. Crouching must not pull the floor up.
        if (a.floorY.isFinite()) {
            val floor = (a.floorY - trackedHead.fusion.originY()).coerceIn(-2.4f, -0.35f)
            floorY += (floor - floorY) * (1f - kotlin.math.exp(-dt * 3f))
        }
        val r = kotlin.math.hypot(headPosition.x - walkabout.center.x, headPosition.z - walkabout.center.z)
        boundaryFade = if (boundaryOn) PoseFusion.boundaryFade(r, boundaryRadius) else 0f
        return trackedHead.orientation(predicted)
    }

    /** "Recenter" also makes where you stand the middle (6DoF). Any thread. */
    fun recenterPosition() { wantRecenterPosition = true }

    private fun drawEye(e: Int, q: Quat, flash: Float) {
        val fbo = eyes[e]!!
        val fov = fovs[e]!!
        val half = settings.ipdMm / 2000f
        val eye = headPosition + q.rotate(Vec3(if (e == 0) -half else half, 0f, 0f))
        eyePos = eye
        Mat4.view(view, eye, q)
        System.arraycopy(view, 0, viewRot, 0, 16)
        viewRot[12] = 0f; viewRot[13] = 0f; viewRot[14] = 0f
        Mat4.frustumTan(proj, fov.left, fov.right, fov.down, fov.up, 0.05f, 2000f)
        Mat4.mul(viewProj, proj, view)
        val dim = fade
        val st = streamTex
        // Frosted glass: the place alone, small and blurred, for the windows' glass to show.
        val blur = if (st == null && desktop.panels.any { it.isShown }) frost?.let { f ->
            f.begin(e, fbo.width, fbo.height)
            drawPlace(e, dim, flash)
            f.end(e)
        } ?: 0 else 0
        fbo.bind()
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        if (st != null) {
            drawStream(st[e], dim)
            if (stream?.showWindows == true) {
                desktop.draw(viewProj, eye, dim, panelLight)
                drawHands(eye, dim)
                drawDemoHands(eye, dim)
                drawPointers(eye)
            }
            fbo.finish()
            return
        }
        drawPlace(e, dim, flash)
        for (l in layers) l.glDraw(viewProj, eye, dim, panelLight)
        desktop.draw(viewProj, eye, dim, panelLight, blur, fbo.width, fbo.height)
        drawHands(eye, dim)
        drawDemoHands(eye, dim)
        drawPointers(eye)
        fbo.finish()
    }

    /** The place (or the camera) and its solid objects, for the eye whose matrices are set. */
    private fun drawPlace(e: Int, dim: Float, flash: Float) {
        val def: EnvDef = env.current
        if (def.kind == EnvKind.CAMERA) drawPassthrough(e, dim * envDimNow, 1f)
        else {
            env.draw(viewProj, viewRot, proj, eyePos, time, dim * envDimNow, floorY, flash)
            // Walking near the play-area edge: the real room fades in so you do not hit anything.
            val b = boundaryFade
            if (b > 0.01f) drawPassthrough(e, dim, b)
        }
        drawSolids(eyePos, dim)
    }

    /** The SteamVR picture for one eye, filling the view. */
    private fun drawStream(texture: Int, bright: Float) {
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        streamProg.use()
        streamProg.f1("uFlipV", if (stream?.flipV == true) 1f else 0f)
        streamProg.f1("uFade", bright)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        streamProg.i1("uTex", 0)
        quad.draw()
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    /** The camera to show: ARCore's picture while it runs (it owns the camera), else the plain camera. */
    private fun passSource(): CameraSource? {
        val a = ar
        if (a != null && a.running) return a.takeIf { it.hasFrame }
        return camera?.takeIf { it.hasFrame }
    }

    /**
     * The camera picture, fixed in front of the eyes at its real angle of view, 3 m away.
     * [alpha] < 1 blends it over the place (play-area edge).
     */
    private fun drawPassthrough(e: Int, bright: Float, alpha: Float) {
        val src = passSource() ?: return
        val prog = passProg ?: return
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        if (alpha < 1f) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        } else GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(false)
        val d = 3f
        val w = 2f * d * kotlin.math.tan(src.hFov / 2f)
        val h = 2f * d * kotlin.math.tan(src.vFov / 2f)
        val half = settings.ipdMm / 2000f
        // Head-locked: each eye sees the picture from its own side, which gives it depth at 3 m.
        Mat4.trs(model, Vec3(if (e == 0) half else -half, 0f, -d), Quat(), w, h, 1f)
        Mat4.mul(mvp, proj, model)
        prog.use()
        prog.mat4("uMvp", mvp)
        // The person's own turn from settings (for the room picture only; the hands stand theirs up from the phone's numbers).
        prog.mat4("uTexMatrix", turnUv(src.uvMatrix(displayDegrees), cameraTurn % 360))
        prog.f1("uFade", bright)
        prog.f1("uAlpha", alpha)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES, src.texture)
        prog.i1("uTex", 0)
        quad.draw()
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    /** [uv] then a turn of the picture around its middle (the same turn the hands get). */
    private fun turnUv(uv: FloatArray, degrees: Int): FloatArray {
        if (degrees % 360 == 0) return uv
        android.opengl.Matrix.setIdentityM(turnM, 0)
        android.opengl.Matrix.translateM(turnM, 0, 0.5f, 0.5f, 0f)
        android.opengl.Matrix.rotateM(turnM, 0, -degrees.toFloat(), 0f, 0f, 1f)
        android.opengl.Matrix.translateM(turnM, 0, -0.5f, -0.5f, 0f)
        android.opengl.Matrix.multiplyMM(turnedUv, 0, uv, 0, turnM, 0)
        return turnedUv
    }

    private fun drawSolids(eye: Vec3, dim: Float) {
        if (solids.isEmpty()) return
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        solid.use()
        solid.f3("uEye", eye.x, eye.y, eye.z)
        for (o in solids) {
            if (!o.visible) continue
            val s = o.size
            Mat4.trs(model, o.position + o.rotation.rotate(Vec3(0f, -s / 2f, 0f)), o.rotation, s, s, s)
            Mat4.mul(mvp, viewProj, model)
            solid.mat4("uMvp", mvp)
            solid.mat4("uModel", model)
            val c = o.color
            solid.f4("uColor", c[0] * dim, c[1] * dim, c[2] * dim, c[3])
            solid.f1("uRim", 0.35f + o.glow)
            box.draw()
        }
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private val up = Vec3(0f, 1f, 0f)

    /** Once a frame (both eyes use it): each hand's bones from the newest tracked points, and its lit fingertip. */
    private fun buildShadowHands() {
        demoBuilt = 0
        for ((i, pts) in demoHands.withIndex()) {
            if (demoBuilt == 2) break
            val model = handModels[if (i == 0) 0 else 1] ?: break
            model.bones(pts, null, handBones[2 + demoBuilt])
            handRight[2 + demoBuilt] = i == 0
            val g = handGlow[2 + demoBuilt]
            val ring = demoRing
            if (ring != null) { g[0] = ring.x; g[1] = ring.y; g[2] = ring.z; g[3] = 1f } else g[3] = 0f
            demoBuilt++
        }
        handsBuilt = 0
        if (handStyle != HAND_STYLE_SHADOW && handStyle != HAND_STYLE_REAL) return
        for (h in handInput.visible) {
            if (handsBuilt == 2) break
            val model = handModels[if (h.right) 0 else 1] ?: break
            val ptr = if (h.right) input.right else input.left
            model.bones(h.points, null, handBones[handsBuilt], (ptr.touchGlow*2.5f).coerceAtMost(1f))
            handRight[handsBuilt] = h.right
            handAlpha[handsBuilt] = h.alpha
            // Latched objects keep their grip through a gap, but a suspended
            // screen press must not continue to signal successful contact.
            val feedback = !h.interrupted && !h.recovering
            handHolding[handsBuilt] = ptr.pressed && (feedback || ptr.fist)
            // The fingertip lights up near a screen and when it touches; the pinching fingertips while they hold.
            val g = handGlow[handsBuilt]
            val tip = h.points[com.staros.vr.input.HandMath.INDEX_TIP]
            if (!feedback) {
                g[3] = 0f
            } else if (ptr.touchGlow > 0f) {
                g[0] = tip.x; g[1] = tip.y; g[2] = tip.z; g[3] = ptr.touchGlow
            } else if (ptr.pressed && !ptr.fist) {
                val th = h.points[com.staros.vr.input.HandMath.THUMB_TIP]
                g[0] = (tip.x + th.x) * 0.5f; g[1] = (tip.y + th.y) * 0.5f; g[2] = (tip.z + th.z) * 0.5f; g[3] = 0.9f
            } else g[3] = 0f
            handsBuilt++
        }
    }

    /** Draws built hand [slot] (its bones, glow and side). */
    private fun drawHandSlot(slot: Int) {
        val side = if (handRight[slot]) 0 else 1
        val mesh = handMeshes[side] ?: return
        handModels[side]?.let { handProg.f3v("uJ", it.restFlat, HandModel.COUNT) }
        handProg.mat4v("uBones", handBones[slot], HandModel.BONES)
        val g = handGlow[slot]
        handProg.f4("uGlow", g[0], g[1], g[2], g[3])
        mesh.draw()
    }

    /**
     * Our own grey hands ([HandModel]): solid (the default) or see-through. Depth goes in first so each pixel of a
     * hand is coloured once: where fingers cross or the palm is seen through, the see-through hand does not get darker.
     */
    private fun drawShadowHands(eye: Vec3, dim: Float, solid: Boolean = false) {
        val n = handsBuilt
        if (n == 0) return
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        handProg.use()
        handProg.mat4("uViewProj", viewProj)
        handProg.f3("uEye", eye.x, eye.y, eye.z)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        handProg.f3("uLight", handLight[0], handLight[1], handLight[2])
        handProg.f1("uBright", dim)
        handProg.f1("uSmoothEdge", if (settings.msaa == 0) 1f else 0f)
        handProg.f1("uSolid", if (solid) 1f else 0f)
        // A fading hand must not punch an invisible hole in the other hand.
        // Resolve the more opaque hand first, preserving its depth as we
        // composite the fading one. Both meshes still use two draws per eye.
        val first = if (n == 2 && handAlpha[1] > handAlpha[0]) 1 else 0
        for (pass in 0 until n) {
            val i = if (pass == 0) first else 1 - first
            GLES30.glColorMask(false, false, false, false)
            GLES30.glDepthMask(true)
            GLES30.glDepthFunc(GLES30.GL_LESS)
            drawHandSlot(i)
            GLES30.glColorMask(true, true, true, true)
            GLES30.glDepthMask(false)
            GLES30.glDepthFunc(GLES30.GL_LEQUAL)
            // Grey, always (never a skin colour); a holding hand a touch brighter, so you see you have hold.
            val c = if (solid) (if (handHolding[i]) HAND_REAL_HOLD else HAND_REAL)
                else if (handHolding[i]) HAND_GREY_HOLD else HAND_GREY
            handProg.f4("uColor", c[0], c[1], c[2], c[3] * handAlpha[i])
            drawHandSlot(i)
        }
        GLES30.glDepthFunc(GLES30.GL_LESS)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /** The first-run clip's hands: see-through, light blue, so they are never taken for yours. */
    private fun drawDemoHands(eye: Vec3, dim: Float) {
        if (demoBuilt == 0) return
        GLES30.glDepthMask(true)
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        handProg.use()
        handProg.mat4("uViewProj", viewProj)
        handProg.f3("uEye", eye.x, eye.y, eye.z)
        GLES30.glColorMask(false, false, false, false)
        for (i in 0 until demoBuilt) drawHandSlot(2 + i)
        GLES30.glColorMask(true, true, true, true)
        GLES30.glDepthMask(false)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        handProg.f3("uLight", 1f, 1f, 1f)
        handProg.f1("uBright", dim)
        handProg.f1("uSmoothEdge", if (settings.msaa == 0) 1f else 0f)
        handProg.f1("uSolid", 0f)
        handProg.f4("uColor", DEMO_HAND[0], DEMO_HAND[1], DEMO_HAND[2], DEMO_HAND[3])
        for (i in 0 until demoBuilt) drawHandSlot(2 + i)
        GLES30.glDepthFunc(GLES30.GL_LESS)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /**
     * Our own 3D hands from the tracked points: bones and joints in the chosen style. Always in front of windows and
     * places: a real hand is never behind a virtual screen, and the camera's guess of how far the hand is can be off.
     */
    private fun drawHands(eye: Vec3, dim: Float) {
        val style = handStyle
        if (handInput.visible.isEmpty()) return
        GLES30.glDepthMask(true)
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        if (style == HAND_STYLE_SHADOW || style == HAND_STYLE_REAL) { drawShadowHands(eye, dim, solid = style == HAND_STYLE_REAL); return }
        val list = handInput.visible
        if (list.isEmpty()) return
        val ghost = style == 0
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        if (ghost) GLES30.glDepthMask(false)
        solid.use()
        solid.f3("uEye", eye.x, eye.y, eye.z)
        for (h in list) {
            val pts = h.points
            val pressed = (if (h.right) input.right else input.left).pressed
            solid.f1("uHandLoss", 1f-h.alpha)
            val bone = when (style) { 1 -> HAND_SKIN; 2 -> HAND_METAL; else -> HAND_GHOST }
            val joint = when (style) { 1 -> HAND_SKIN_JOINT; 2 -> HAND_CYAN; else -> HAND_GHOST_JOINT }
            val bones = com.staros.vr.input.HandMath.BONES
            solid.f1("uRim", if (ghost) 1.1f else 0.3f)
            solid.f4("uColor", bone[0] * dim * handLight[0], bone[1] * dim * handLight[1], bone[2] * dim * handLight[2], bone[3])
            var i = 0
            while (i < bones.size) {
                val a = pts[bones[i]]; val b = pts[bones[i + 1]]
                val d = b - a
                val len = d.length()
                if (len > 1e-4f) {
                    val w = if (bones[i] == 0 || bones[i + 1] == 0) 0.016f else 0.012f
                    Mat4.trs(model, a, Quat.fromTo(up, d), w, len, w)
                    Mat4.mul(mvp, viewProj, model)
                    solid.mat4("uMvp", mvp); solid.mat4("uModel", model)
                    box.draw()
                }
                i += 2
            }
            for (k in pts.indices) {
                val tipPinch = pressed && (k == com.staros.vr.input.HandMath.THUMB_TIP || k == com.staros.vr.input.HandMath.INDEX_TIP)
                val c = if (tipPinch) HAND_PINCH else joint
                val s = if (k % 4 == 0 && k > 0) 0.016f else 0.014f
                solid.f4("uColor", c[0] * dim * handLight[0], c[1] * dim * handLight[1], c[2] * dim * handLight[2], c[3])
                solid.f1("uRim", if (ghost || tipPinch) 1.2f else 0.4f)
                Mat4.trs(model, pts[k] + Vec3(0f, -s / 2f, 0f), Quat(), s, s, s)
                Mat4.mul(mvp, viewProj, model)
                solid.mat4("uMvp", mvp); solid.mat4("uModel", model)
                box.draw()
            }
        }
        solid.f1("uHandLoss", 0f)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /**
     * The look's dot: always without hand tracking, and while hand tracking sees no hands (so nothing
     * is ever out of reach); with hands in use, only shortly after a screen tap or button press.
     */
    fun gazeDotShown(): Boolean {
        val h = hands ?: return true
        if (input.handsActive) return false
        if (!h.seenWithin(HANDS_GRACE_MS)) return true
        if (input.gaze.hoverPanel?.kind == com.staros.vr.panel.Panel.Kind.TUTORIAL) return true
        return android.os.SystemClock.uptimeMillis() - input.gaze.lastPressMs < GAZE_DOT_MS
    }

    private var feedbackTimeMs = 0L

    private fun drawPointers(eye: Vec3) {
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        reticle.use()
        for (p in input.pointers) {
            if (!p.active) continue
            // With hand tracking on there is no dot in the middle of the view: you point with your hands.
            // It comes back for a while only after a tap on the headset's button or a gamepad press.
            if (p.kind == Pointer.Kind.GAZE && !gazeDotShown()) continue
            val scene = p.sceneT
            val t = if (p.hoverPanel != null) p.hitT else if (scene > 0f) scene else 2.5f
            val at = p.origin + p.dir * (t - 0.01f)
            val hand = p.kind != Pointer.Kind.GAZE
            val drag = p.pressed && (p.mode == Pointer.Mode.SCALE || p.mode == Pointer.Mode.GRAB ||
                (p.mode == Pointer.Mode.TOUCH && p.moving))
            val pulse = if (hand && p.confirmedMs > 0L && !p.pressed)
                (1f-(feedbackTimeMs-p.confirmedMs)/145f).coerceIn(0f,1f) else 0f
            val size = if (!hand) .022f*t else t*(.020f+.004f*p.hoverAmount+
                .006f*pulse+(if (drag) .005f else if (p.pressed) -.003f else 0f))
            Mat4.trs(model, at, Quat.lookRotation(p.dir), size, size, size)
            Mat4.mul(mvp, viewProj, model)
            reticle.mat4("uMvp", mvp)
            val gaze = p.kind == Pointer.Kind.GAZE
            reticle.f1("uProgress", if (gaze) maxOf(dwellProgress, sceneDwellProgress) else 0f)
            reticle.f1("uActive", if (hand) p.hoverAmount else if ((p.hoverPanel != null || scene > 0f) && reticleActive) 1f else 0f)
            reticle.f1("uPressed", if (p.pressed) 1f else pulse)
            reticle.f1("uSoft", 0f)
            val tint = when {
                gaze -> 0f
                drag -> 1f
                p.pressed -> .86f
                else -> maxOf(.32f*p.hoverAmount,pulse)
            }
            reticle.f3("uColor", 1f-.60f*tint, 1f-.18f*tint, 1f)
            quad.draw()
        }
        // A blue ring between the fingers while they pinch (or at the fingertip while it touches), and for a moment
        // after a tap: you see that it was felt.
        for (p in input.pointers) {
            val tapped = p.confirmedMs > 0L && feedbackTimeMs - p.confirmedMs < TAP_RING_MS
            if (p.kind == Pointer.Kind.GAZE || !p.active || p.fist || !(p.pressed || tapped)) continue
            val at = p.pinchPoint ?: continue
            val look = at - eye
            Mat4.trs(model, at, Quat.lookRotation(look.normalized()), PINCH_RING_M, PINCH_RING_M, PINCH_RING_M)
            Mat4.mul(mvp, viewProj, model)
            reticle.mat4("uMvp", mvp)
            reticle.f1("uProgress", 0f)
            reticle.f1("uActive", 1f)
            reticle.f1("uPressed", 0f)
            reticle.f3("uColor", PINCH_RING[0], PINCH_RING[1], PINCH_RING[2])
            quad.draw()
        }
        demoRing?.let { at ->
            Mat4.trs(model, at, Quat.lookRotation((at - eye).normalized()), PINCH_RING_M, PINCH_RING_M, PINCH_RING_M)
            Mat4.mul(mvp, viewProj, model)
            reticle.mat4("uMvp", mvp)
            reticle.f1("uProgress", 0f); reticle.f1("uActive", 1f); reticle.f1("uPressed", 0f)
            reticle.f3("uColor", PINCH_RING[0], PINCH_RING[1], PINCH_RING[2])
            quad.draw()
        }
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    fun changeEnvironment(def: EnvDef, force: Boolean = false) {
        env.request(def, force)
    }

    /** Reads one eye's image (before the lens bend) as RGBA rows, bottom row first. GL thread. */
    fun readEye(e: Int): Triple<java.nio.ByteBuffer, Int, Int>? {
        val f = eyes[e] ?: return null
        val buf = java.nio.ByteBuffer.allocateDirect(f.width * f.height * 4).order(java.nio.ByteOrder.nativeOrder())
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, f.resolvedId())
        GLES30.glReadPixels(0, 0, f.width, f.height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        buf.rewind()
        return Triple(buf, f.width, f.height)
    }

    fun release() {
        if (!ready) return
        ready = false
        ambience.stop()
        desktop.releaseAll(); env.release()
        for (l in layers) l.glRelease()
        layers.clear()
        for (e in 0..1) { meshes[e]?.release(); eyes[e]?.release() }
        reticle.release(); distortion.release(); solid.release(); quad.release(); box.release()
        frost?.release(); frost = null
        handProg.release()
        for (i in 0..1) { handMeshes[i]?.release(); handMeshes[i] = null }
        passProg?.release(); passProg = null
        camera?.release()
        ar?.glRelease()
    }

    companion object {
        private val WHITE = floatArrayOf(1f, 1f, 1f)
        const val TAG = "StarVR"
        const val DEFAULT_FLOOR_Y = -1.6f
        /** While the SteamVR picture covers everything, an open palm must be held this long to bring Star OS back. */
        const val PALM_STREAM_MS = 1500L
        private val HAND_GHOST = floatArrayOf(0.75f, 0.85f, 1f, 0.16f)
        private val HAND_GHOST_JOINT = floatArrayOf(0.9f, 0.95f, 1f, 0.3f)
        private val HAND_SKIN = floatArrayOf(0.86f, 0.68f, 0.56f, 1f)
        private val HAND_SKIN_JOINT = floatArrayOf(0.9f, 0.73f, 0.6f, 1f)
        private val HAND_METAL = floatArrayOf(0.2f, 0.22f, 0.27f, 1f)
        private val HAND_CYAN = floatArrayOf(0.2f, 0.85f, 1f, 1f)
        private val HAND_PINCH = floatArrayOf(0.45f, 0.75f, 1f, 1f)
        const val HAND_STYLE_SHADOW = 3
        /** Our own hand shaped like a real one, solid: the default look. */
        const val HAND_STYLE_REAL = 4
        /** The hand's grey (solid), and a touch brighter while it holds something. */
        private val HAND_REAL = floatArrayOf(0.785f, 0.796f, 0.816f, 1f)
        private val HAND_REAL_HOLD = floatArrayOf(0.804f, 0.837f, 0.868f, 1f)
        /** Our hand's shape (tools/gen_hand_mesh.py). */
        const val HAND_MESH = "handmesh/hand.bin"
        /** How long the look's dot stays after a screen tap when hand tracking is on. */
        const val GAZE_DOT_MS = 8000L
        /** The pinch ring: size (metres) and colour (Star OS blue). */
        const val PINCH_RING_M = 0.022f
        const val TAP_RING_MS = 135L
        private val PINCH_RING = floatArrayOf(0.4f, 0.82f, 1f)
        private val DEMO_HAND = floatArrayOf(0.55f, 0.78f, 1f, 0.72f)
        /** Longer than this between two ARCore poses (about 1/30 s apart) is a tracking jump: 9 m/s. */
        const val MAX_AR_STEP_M = 0.3f
        /** Hands not seen for this long: looking and the screen tap work again, as without hand tracking. */
        const val HANDS_GRACE_MS = 6000L
        /** The grey shadow hand: grey, a little see-through; a touch more solid while pinching. */
        private val HAND_GREY = floatArrayOf(0.6f, 0.62f, 0.66f, 0.55f)
        private val HAND_GREY_HOLD = floatArrayOf(0.68f, 0.7f, 0.74f, 0.7f)
    }
}
