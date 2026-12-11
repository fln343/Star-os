package com.staros.vr.stream

import android.content.Context
import android.net.wifi.WifiManager
import android.opengl.GLES30
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import com.staros.vr.BuildConfig
import com.staros.vr.R
import com.staros.vr.StarSystem
import com.staros.vr.input.HandMath
import com.staros.vr.input.OneEuro3
import com.staros.vr.vr.EyeFov
import com.staros.vr.vr.Optics
import com.staros.vr.vr.Quat
import com.staros.vr.vr.StreamLayer
import com.staros.vr.vr.Vec3
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * SteamVR from the user's own PC through ALVR (the PC runs ALVR Streamer [ALVR_VERSION] + SteamVR).
 * The head pose goes to the PC, the PC's picture comes back and fills both eyes; a gamepad or the
 * tracked hands act as two Quest Touch controllers. Only the local network is used.
 *
 * UI thread: [start], [stop], key and stick events. GL thread: [glFrame].
 */
class SteamVr(private val sys: StarSystem) : StreamLayer {
    enum class State { OFF, STARTING, WAITING, STREAMING, ERROR }

    @Volatile var state = State.OFF
        private set
    @Volatile var hud = AlvrHud.Hud("", "", AlvrHud.Status.SEARCHING, "")
        private set
    /** What went wrong, already in the user's language, or null. */
    @Volatile var problem: String? = null
        private set
    /** UI thread: state, status or problem changed. */
    var onChange: (() -> Unit)? = null

    @Volatile override var showWindows = false
        private set
    override val flipV = FLIP_V

    /** Tracked hands act as the controllers; off = the gamepad only (gorilla-style games). */
    @Volatile var useHands = sys.settings.steamVrHands

    /** Debug builds: ALVR draws its own waiting room into the eyes, to check the picture path. */
    @Volatile var selfTest = false

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "SteamVR") }
    private var multicast: WifiManager.MulticastLock? = null
    private val mapper = TouchMapper()
    @Volatile private var nativeReady = false
    @Volatile private var appResumed = true

    // GL thread.
    private var textures: IntArray? = null
    private var streaming = false
    private var glUsed = false
    private var sentViews = ""
    private val poses = FloatArray(21)
    private val headNow = FloatArray(7)
    private val aim = arrayOf(OneEuro3(1.0f, 0.03f), OneEuro3(1.0f, 0.03f))
    private val aimF = arrayOf(Vec3(), Vec3())
    private val handOn = BooleanArray(2)

    val active get() = state == State.STARTING || state == State.WAITING || state == State.STREAMING
    val isStreaming get() = state == State.STREAMING

    // ---------------------------------------------------------------- UI thread

    fun start() {
        if (active) return
        problem = null
        if (!AlvrNative.available) {
            Log.w(TAG, "native part missing", AlvrNative.loadError)
            fail(sys.ui.getString(R.string.steamvr_unsupported)); return
        }
        val es = sys.renderer.glEs
        if (es in 1 until com.staros.vr.gl.GlInfo.STEAMVR_MIN) {
            fail(sys.ui.getString(R.string.steamvr_gles, com.staros.vr.gl.GlInfo.text(es))); return
        }
        state = State.STARTING
        changed()
        holdMulticast(true)
        val m = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") sys.activity.windowManager.defaultDisplay.getRealMetrics(m)
        val (w, h) = Optics.eyeTextureSize(StarSystem.screenGeometry(m), 1f)
        @Suppress("DEPRECATION")
        val rate = sys.activity.windowManager.defaultDisplay.refreshRate.coerceIn(30f, 144f)
        val context = AlvrContext(sys.activity)
        sys.renderer.stream = this
        worker.execute {
            val ok = try {
                AlvrNative.create(context, w, h, floatArrayOf(rate), BuildConfig.DEBUG)
            } catch (t: Throwable) {
                Log.w(TAG, "create failed", t); false
            }
            if (ok && appResumed) AlvrNative.resume()
            nativeReady = ok
            sys.ui {
                if (state != State.STARTING) return@ui
                if (ok) { state = State.WAITING; changed() } else fail(sys.ui.getString(R.string.steamvr_failed))
            }
        }
    }

    fun stop() {
        val was = state
        state = State.OFF
        showWindows = false
        changed()
        if (was == State.OFF || was == State.ERROR) return
        nativeReady = false
        sys.gl { glCleanup() }
        worker.execute {
            try { AlvrNative.pause(); AlvrNative.destroy() } catch (t: Throwable) { Log.w(TAG, "stop", t) }
        }
        holdMulticast(false)
        synchronized(mapper) { mapper.releaseAll() }
    }

    private fun fail(message: String) {
        if (active) stop()
        problem = message
        state = State.ERROR
        changed()
    }

    fun onPause() {
        appResumed = false
        if (nativeReady) worker.execute { AlvrNative.pause() }
    }

    fun onResume() {
        appResumed = true
        if (nativeReady) worker.execute { AlvrNative.resume() }
    }

    fun onDestroy() {
        stop()
        worker.shutdown()
    }

    /** Star OS windows over the game (screen tap or holding Select), or back to the game. */
    fun setMenu(show: Boolean) {
        if (!isStreaming && show) return
        showWindows = show
        if (show) synchronized(mapper) { mapper.releaseAll() }
        flushButtons()
        changed()
    }

    private var selectDownAt = 0L
    private var selectHeld = false
    private val selectHold = Runnable {
        if (selectDownAt != 0L) { selectHeld = true; setMenu(true) }
    }

    /** True when the key went to the game (or toggled between the game and Star OS). */
    fun onKey(e: KeyEvent): Boolean {
        if (!isStreaming) return false
        val down = e.action == KeyEvent.ACTION_DOWN
        if (showWindows) {
            // Star OS is over the game: Select goes back to the game.
            if (e.keyCode != KeyEvent.KEYCODE_BUTTON_SELECT) return false
            if (!down) {
                // The release of the long press that opened the menu is not a new press.
                if (selectHeld) { selectHeld = false; selectDownAt = 0L } else setMenu(false)
            }
            return true
        }
        if (e.keyCode == KeyEvent.KEYCODE_BACK && !isPad(e)) {
            // The phone's own back key: Star OS over the game.
            if (!down) setMenu(true)
            return true
        }
        if (e.keyCode == KeyEvent.KEYCODE_BUTTON_SELECT || e.keyCode == KeyEvent.KEYCODE_BACK && isPad(e)) {
            // Tap: the SteamVR dashboard. Hold a second: back to Star OS.
            if (down && e.repeatCount == 0) {
                selectDownAt = SystemClock.uptimeMillis(); selectHeld = false
                sys.main.postDelayed(selectHold, HOLD_MS)
            } else if (!down) {
                sys.main.removeCallbacks(selectHold)
                if (!selectHeld && selectDownAt != 0L) {
                    synchronized(mapper) { mapper.system(true) }
                    flushButtons()
                    sys.main.postDelayed({ synchronized(mapper) { mapper.system(false) }; flushButtons() }, 120)
                }
                selectDownAt = 0L
            }
            return true
        }
        val used = synchronized(mapper) { mapper.key(e.keyCode, down) }
        if (used) flushButtons()
        return used
    }

    fun onMotion(e: MotionEvent): Boolean {
        if (!isStreaming || showWindows) return false
        if ((e.source and android.view.InputDevice.SOURCE_JOYSTICK) != android.view.InputDevice.SOURCE_JOYSTICK ||
            e.action != MotionEvent.ACTION_MOVE) return false
        synchronized(mapper) {
            mapper.axes(
                e.getAxisValue(MotionEvent.AXIS_X), e.getAxisValue(MotionEvent.AXIS_Y),
                e.getAxisValue(MotionEvent.AXIS_Z), e.getAxisValue(MotionEvent.AXIS_RZ),
                max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)),
                max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS)),
            )
        }
        flushButtons()
        return true
    }

    private fun isPad(e: KeyEvent) = (e.source and android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD

    private fun flushButtons() {
        if (!nativeReady) return
        val c = synchronized(mapper) { mapper.changes() } ?: return
        try { AlvrNative.sendButtons(c.first, c.second) } catch (t: Throwable) { Log.w(TAG, "buttons", t) }
    }

    private fun changed() = sys.ui { sys.onSteamVrChanged(); onChange?.invoke() }

    /** mDNS discovery: many phones drop multicast Wi-Fi packets unless an app holds this lock. */
    private fun holdMulticast(on: Boolean) {
        try {
            if (on && multicast == null) {
                val wifi = sys.activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                multicast = wifi.createMulticastLock("StarOS-SteamVR").apply { setReferenceCounted(false); acquire() }
            } else if (!on) {
                multicast?.let { if (it.isHeld) it.release() }
                multicast = null
            }
        } catch (t: Throwable) {
            Log.w(TAG, "multicast lock", t)
        }
    }

    // ---------------------------------------------------------------- GL thread

    override fun glFrame(head: Quat, position: Vec3, floorY: Float, fovs: Array<EyeFov?>, ipdMm: Float): IntArray? {
        if (selfTest) return glSelfTest(head, position, floorY, fovs, ipdMm)
        if (state == State.OFF || !nativeReady) {
            if (glUsed) glCleanup()
            return null
        }
        glUsed = true
        while (true) {
            val ev = AlvrNative.pollEvent() ?: break
            onEvent(ev)
        }
        if (!sendViews(fovs, ipdMm)) return null
        writePose(poses, 0, head, position.x, position.y - floorY, position.z)
        controllers(head, position, floorY)
        AlvrNative.sendTracking(System.nanoTime(), poses, 3)
        flushButtons()
        if (!streaming) return null
        System.arraycopy(poses, 0, headNow, 0, 7)
        return if (AlvrNative.glRender(headNow) > 0) textures else null
    }

    private fun sendViews(fovs: Array<EyeFov?>, ipdMm: Float): Boolean {
        val a = fovs[0] ?: return false
        val b = fovs[1] ?: return false
        val key = "$a|$b|$ipdMm"
        if (key != sentViews) {
            sentViews = key
            AlvrNative.sendViews(floatArrayOf(a.left, a.right, a.down, a.up, b.left, b.right, b.down, b.up), ipdMm / 1000f)
        }
        return true
    }

    private fun onEvent(ev: String) {
        val kind = ev.substringBefore('\n')
        val rest = ev.substringAfter('\n', "")
        when (kind) {
            "hud" -> { hud = AlvrHud.parse(rest); changed() }
            "start" -> {
                val t = textures ?: IntArray(2).also { GLES30.glGenTextures(2, it, 0); textures = it }
                if (AlvrNative.glStart(t)) {
                    streaming = true
                    synchronized(mapper) { mapper.resend() }
                    sys.ui { if (active) { state = State.STREAMING; problem = null; showWindows = false; changed() } }
                } else {
                    Log.w(TAG, "pictures failed: ${AlvrNative.lastFailure()}")
                    deleteTextures()
                    sys.ui { fail(sys.ui.getString(R.string.steamvr_gpu)) }
                }
            }
            "stop" -> {
                streaming = false
                AlvrNative.glStop()
                deleteTextures()
                sys.ui { if (state == State.STREAMING) { state = State.WAITING; showWindows = false; changed() } }
            }
            "haptics" -> {
                val f = rest.split('\n')
                val side = f.getOrNull(0)?.toIntOrNull() ?: -1
                val ms = f.getOrNull(1)?.toLongOrNull() ?: 0L
                val amp = f.getOrNull(2)?.toFloatOrNull() ?: 0f
                // Games send many short pulses; a gamepad motor needs about 20 ms to be felt.
                if (sys.settings.padRumble) sys.ui { sys.rumble.pulse(ms.coerceAtLeast(20), amp, side) }
            }
            "decoder-error" -> sys.ui {
                problem = sys.ui.getString(R.string.steamvr_codec, rest.uppercase())
                changed()
            }
        }
    }

    /**
     * Controllers: a tracked hand puts its controller where the hand is (pinch = trigger, fist = grip);
     * otherwise the controller is held low in front and points where you look, which suits a gamepad.
     */
    private fun controllers(head: Quat, position: Vec3, floorY: Float) {
        val yaw = head.yaw()
        val body = Quat.axisAngle(0f, 1f, 0f, yaw)
        val now = SystemClock.elapsedRealtimeNanos()
        val tracked = if (useHands && sys.hands.running) sys.hands.latest else emptyList()
        for (side in 0..1) {
            val right = side == 1
            val hand = tracked.firstOrNull { it.right == right && now - it.timeNs < HAND_FRESH_NS }
            val at = 7 + side * 7
            if (hand != null) {
                val pts = hand.points
                val a = HandMath.aimPoint(pts)
                aim[side].filter(a.x, a.y, a.z, 1f / 60f, aimF[side])
                val p = aimF[side]
                val q = Quat.lookRotation(p - HandMath.shoulder(position, yaw, right))
                writePose(poses, at, q, p.x, p.y - floorY, p.z)
                val trigger = ((PINCH_OPEN_M - hand.pinchGap) / (PINCH_OPEN_M - PINCH_CLOSED_M)).coerceIn(0f, 1f)
                val grip = if (!HandMath.isOpen(pts) && hand.pinchGap > PINCH_OPEN_M * 0.6f) 1f else 0f
                synchronized(mapper) { mapper.hand(right, trigger, grip) }
                handOn[side] = true
            } else {
                if (handOn[side]) { synchronized(mapper) { mapper.hand(right, 0f, 0f) }; handOn[side] = false }
                val p = position + body.rotate(Vec3(if (right) PAD_SIDE_M else -PAD_SIDE_M, PAD_DOWN_M, PAD_FORWARD_M))
                writePose(poses, at, head, p.x, p.y - floorY, p.z)
            }
        }
    }

    private fun glSelfTest(head: Quat, position: Vec3, floorY: Float, fovs: Array<EyeFov?>, ipdMm: Float): IntArray? {
        if (!AlvrNative.available || !sendViews(fovs, ipdMm)) return null
        glUsed = true
        val t = textures ?: IntArray(2).also { GLES30.glGenTextures(2, it, 0); textures = it }
        writePose(headNow, 0, head, position.x, position.y - floorY, position.z)
        val ok = AlvrNative.glSelfTest(t, SELF_TEST_PX, SELF_TEST_PX, headNow)
        if (!ok) { Log.w(TAG, "self test failed: ${AlvrNative.lastFailure()}"); selfTest = false; glCleanup() }
        return if (ok) t else null
    }

    private fun glCleanup() {
        if (!glUsed) return
        glUsed = false
        streaming = false
        sentViews = ""
        try { AlvrNative.glRelease() } catch (t: Throwable) { Log.w(TAG, "release", t) }
        deleteTextures()
        if (state == State.OFF && !selfTest) sys.renderer.stream = null
    }

    private fun deleteTextures() {
        textures?.let { GLES30.glDeleteTextures(2, it, 0) }
        textures = null
    }

    companion object {
        const val TAG = "SteamVr"
        /** The PC must run exactly this ALVR Streamer version. */
        const val ALVR_VERSION = "20.14.1"
        /**
         * ALVR draws for OpenXR GL swapchains, whose first row is the bottom of the picture, like our
         * quad expects: no flip. Checked in the emulator (ES 3.1, ANGLE): its waiting room reads the
         * right way round only with false.
         */
        const val FLIP_V = false
        const val HOLD_MS = 1000L
        const val HAND_FRESH_NS = 250_000_000L
        const val PINCH_OPEN_M = 0.065f
        const val PINCH_CLOSED_M = 0.02f
        const val PAD_SIDE_M = 0.17f
        const val PAD_DOWN_M = -0.38f
        const val PAD_FORWARD_M = -0.30f
        const val SELF_TEST_PX = 768

        fun writePose(out: FloatArray, at: Int, q: Quat, x: Float, y: Float, z: Float) {
            out[at] = q.x; out[at + 1] = q.y; out[at + 2] = q.z; out[at + 3] = q.w
            out[at + 4] = x; out[at + 5] = y; out[at + 6] = z
        }
    }
}
