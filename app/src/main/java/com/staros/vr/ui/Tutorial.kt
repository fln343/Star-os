package com.staros.vr.ui

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import com.staros.vr.R
import com.staros.vr.StarSystem
import com.staros.vr.VrWindow
import com.staros.vr.input.Pointer
import com.staros.vr.panel.Panel
import com.staros.vr.panel.PanelGeometry
import com.staros.vr.panel.frost
import com.staros.vr.vr.SolidObject
import com.staros.vr.vr.Vec3

/**
 * The first-run practice, in a made-up place (not the room around you):
 * 1. a short hands lesson, tried on the board itself (pinch to press, a closed hand to take and move it,
 *    two hands to size it, wrists turned in to curve it, palm up for the menu);
 * 2. a cube on the floor in front of you: walk to it, pinch it with both hands and pull them apart or
 *    together to size it, pinch it with one hand to carry it and throw it at a little stack of cubes that
 *    falls over; ask for another one. A cube is taken where you see it under your fingers;
 * 3. turn right and walk to a board that asks "تبدأ؟" (or pull it to you when the phone cannot track
 *    walking); "نعم" opens Star OS. Skippable any time.
 */
class Tutorial(private val sys: StarSystem, private val onDone: () -> Unit) {
    enum class Step { WELCOME, HANDS, SCALE, THROW, ROBOT_ASK, ROBOT, WALK }

    companion object {
        /** The "تبدأ؟" board stands this far to the right of where you first looked (yaw grows to the left). */
        fun startBoardYaw(lookYaw: Float) = lookYaw - 0.85f
        fun startBoardDistance(sixDof: Boolean) = if (sixDof) 3.2f else 2.3f
        /** The robot stands this far to the left of where you first looked (yaw grows to the left) ... */
        const val ROBOT_YAW = 0.6f
        /** ... and the sword's stand a little left of where you first looked. */
        const val SWORD_YAW = 0.3f
        /** The practice board: within reach, touched with a fingertip. */
        const val BOARD_DISTANCE = 0.6f
        /** How far in front the cube waits: a few steps when you can walk to it, in reach when you cannot. */
        fun cubeDistance(sixDof: Boolean) = if (sixDof) 1.3f else 0.7f
        /** Cubes in play at most (the stack and a few of yours). */
        const val MAX_CUBES = 12
        /** Speed (m/s) of a let-go that counts as a throw. */
        const val THROW_SPEED = 1.2f
        /** The cubes of the stack to knock over (metres). */
        const val STACK_CUBE = 0.15f
        /** The hands clip: this far in front of you, this much below your eyes, this much bigger than a hand. */
        const val DEMO_DISTANCE = 0.85f
        const val DEMO_DROP = -0.12f
        const val DEMO_SCALE = 1.4f
    }

    private val ctx = sys.ui
    private val window: VrWindow
    private val title = ctx.label("", 30f, bold = true, lines = 2, gravity = Gravity.CENTER)
    private val body = ctx.label("", 19f, Ui.TEXT2, lines = 10, gravity = Gravity.CENTER)
    private val dots = ctx.hbox(10) { gravity = Gravity.CENTER }
    private val actions = ctx.hbox(12) { gravity = Gravity.CENTER }
    @Volatile private var step = Step.WELCOME
    private var finished = false

    // GL-thread state.
    private class Cube(val body: CubeBody, val solid: SolidObject)
    private val cubes = ArrayList<Cube>()
    // The hands clip (GL thread): where it plays, how long it has played, the part shown on the board.
    private val demo = HandDemo.Frame()
    private val demoWorld = arrayOf(Array(com.staros.vr.input.HandMath.COUNT) { Vec3() }, Array(com.staros.vr.input.HandMath.COUNT) { Vec3() })
    private val demoRingAt = Vec3()
    private var demoAnchor: Vec3? = null
    private var demoYaw = 0f
    private var demoTime = 0f
    private var demoPart: HandDemo.Part? = null
    private var stackBuilt = false
    private val grip = CubeHand()
    private val heldVel = Vec3()
    private val lastHeldPos = Vec3()
    private var scaleDist = 1f
    private var startSize = 0.25f
    private var grewTo = 0f
    private var shrankTo = 9f
    private var scaleSpan0 = 0f
    private var scaleSize0 = 0f
    private var scaling: Cube? = null
    private var held: Cube? = null
    private var heldBy = -1
    /** Per pointer (gaze, left hand, right hand): pressed last frame. */
    private val wasPressed = BooleanArray(3)
    private var thrownAt = -1f
    private var clock = 0f
    private var gazeOnCube = 0f
    private var boardYaw = 0f
    private var startBoard: VrWindow? = null

    init {
        for (i in Step.values().indices) dots.addView(View(ctx).apply { background = round(0x40FFFFFF, dp(5).toFloat()) }, lp(ctx.dp(10), ctx.dp(10)))
        val board = ctx.vbox(14) {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(44), dp(32), dp(44), dp(26))
            background = ctx.glass(36f, Ui.BG, Ui.BAR)
            frost(dp(36).toFloat())
            addView(ImageView(ctx).apply { setImageDrawable(Glyph(Glyph.Kind.STAR)) }, lp(dp(48), dp(48)))
            addView(title, lp(Ui.MATCH, Ui.WRAP))
            addView(body, lp(Ui.MATCH, Ui.WRAP))
            addView(View(ctx), lp(1, 0, 1f))
            addView(actions, lp(Ui.MATCH, dp(62)))
            addView(dots, lp(Ui.MATCH, dp(20)))
        }
        val root = FrameLayout(ctx).apply {
            addView(board, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            addView(ctx.label(ctx.getString(R.string.tut_skip), 16f, Ui.TEXT2, gravity = Gravity.CENTER).apply {
                setPadding(dp(18), dp(8), dp(18), dp(8))
                background = ctx.pressable(18f, normal = android.graphics.Color.TRANSPARENT)
                isClickable = true; isFocusable = true
                setOnClickListener { finish() }
            }, FrameLayout.LayoutParams(Ui.WRAP, ctx.dp(48), Gravity.TOP or Gravity.END).apply { setMargins(ctx.dp(16), ctx.dp(16), ctx.dp(16), 0) })
        }
        val q = sys.renderer.headPose
        boardYaw = PanelGeometry.yawPitchOf(q.rotate(Vec3(0f, 0f, -1f))).first
        window = sys.open(Panel.Kind.TUTORIAL, root, 900, 640,
            PanelGeometry(yaw = boardYaw, pitch = 0.12f, distance = BOARD_DISTANCE, width = 1.25f * BOARD_DISTANCE / 1.7f, aspect = 640f / 900f))
        // Hands are the main way to use Star OS: ask for the camera now (with the reason shown first).
        if (sys.settings.hands && !sys.camera.hasPermission()) sys.applyHands(ask = true)
        show(Step.WELCOME)
    }

    // ------------------------------------------------------------------ the robot (GL thread)
    /** The robot game, only if you said yes to it (it is bloody): on your left, to box, grab, throw and cut apart. */
    private var robot: RobotScene? = null
    /** Placed once (UI thread). */
    private var robotAsked = false

    private fun placeRobot() {
        if (robotAsked) return
        robotAsked = true
        val blood = sys.settings.robotBlood
        sys.gl {
            val r = RobotScene({ sys.renderer.lib }, sys.renderer.floorY) { hard, cut ->
                sys.main.post { if (cut) sys.sounds.slash() else sys.sounds.punch(hard) }
            }
            r.blood = blood
            // The sword floats on its stand between you and the robot, its grip at hand height, in reach.
            r.placeNear(sys.renderer.headPosition, sys.renderer.positionTracked, boardYaw + ROBOT_YAW, boardYaw + SWORD_YAW)
            sys.renderer.layers.add(r)
            robot = r
        }
    }

    /** Blood on or off (settings), now. */
    fun setBlood(on: Boolean) = sys.gl { robot?.blood = on }

    private fun dropRobot() {
        val r = robot ?: return
        robot = null
        sys.renderer.layers.remove(r)
        r.glRelease()
    }

    // ------------------------------------------------------------------ board (UI thread)
    private fun show(s: Step) {
        step = s
        val hands = sys.renderer.input.handsActive || sys.handsInUse()
        val six = sys.renderer.positionTracked
        actions.removeAllViews()
        // Only while learning: the board can be taken, moved, sized and curved like any window.
        val practice = s == Step.HANDS
        sys.gl { window.panel.grabbable = practice; window.panel.resizable = practice }
        when (s) {
            Step.WELCOME -> {
                title.text = ctx.getString(R.string.tut_welcome_title)
                body.text = ctx.getString(R.string.tut_welcome_body)
                actions.addView(ctx.pill(ctx.getString(R.string.tut_btn_go), Glyph.Kind.PLAY, primary = true) { show(Step.HANDS) })
                if (sys.settings.hands && !sys.camera.hasPermission())
                    actions.addView(ctx.pill(ctx.getString(R.string.tut_btn_hands), Glyph.Kind.HAND) { sys.applyHands(ask = true) })
            }
            Step.HANDS -> {
                title.text = ctx.getString(R.string.tut_hands_title)
                // A clip shows each gesture (glFrame plays it); the board says it in a few words.
                body.text = ctx.getString(R.string.demo_tap)
                actions.addView(ctx.pill(ctx.getString(R.string.tut_btn_cube), Glyph.Kind.PLAY, primary = true) { spawnCube() })
            }
            Step.SCALE -> {
                title.text = ctx.getString(R.string.tut_scale_title)
                body.text = ctx.getString(when {
                    !hands -> R.string.tut_scale_buttons
                    six -> R.string.tut_scale_hands
                    else -> R.string.tut_scale_hands_3dof
                })
                actions.addView(ctx.pill(ctx.getString(R.string.win_smaller), Glyph.Kind.MINUS) { sys.gl { scaleBy(1f / 1.25f) } })
                actions.addView(ctx.pill(ctx.getString(R.string.win_bigger), Glyph.Kind.PLUS) { sys.gl { scaleBy(1.25f) } })
                // Never stuck on a step: the next one is always one press away.
                actions.addView(ctx.pill(ctx.getString(R.string.about_next), Glyph.Kind.PLAY) { next(Step.SCALE, Step.THROW) })
            }
            Step.THROW -> {
                sys.gl { buildStack() }
                title.text = ctx.getString(R.string.tut_throw_title)
                body.text = ctx.getString(if (hands) R.string.tut_throw_hands else R.string.tut_hit_look)
                actions.addView(ctx.pill(ctx.getString(R.string.tut_btn_another), Glyph.Kind.PLUS) { sys.gl { addCube() } })
                actions.addView(ctx.pill(ctx.getString(R.string.about_next), Glyph.Kind.PLAY) { next(Step.THROW, Step.ROBOT_ASK) })
            }
            Step.ROBOT_ASK -> {
                // The robot game is bloody: asked first, with a warning; no means it never shows.
                title.text = ctx.getString(R.string.tut_robot_ask_title)
                body.text = ctx.getString(R.string.tut_robot_ask_body)
                actions.addView(ctx.pill(ctx.getString(R.string.tut_robot_yes), Glyph.Kind.PLAY, primary = true) {
                    placeRobot(); next(Step.ROBOT_ASK, Step.ROBOT)
                })
                actions.addView(ctx.pill(ctx.getString(R.string.tut_robot_no), Glyph.Kind.CLOSE) { next(Step.ROBOT_ASK, Step.WALK) })
            }
            Step.ROBOT -> {
                title.text = ctx.getString(R.string.tut_robot_title)
                body.text = ctx.getString(R.string.tut_robot_body)
                actions.addView(ctx.pill(ctx.getString(R.string.about_next), Glyph.Kind.PLAY, primary = true) { next(Step.ROBOT, Step.WALK) })
            }
            Step.WALK -> {
                title.text = ctx.getString(R.string.tut_walk_title)
                body.text = ctx.getString(if (six) R.string.tut_walk_body else R.string.tut_walk_3dof)
                actions.addView(ctx.pill(ctx.getString(R.string.tut_btn_another), Glyph.Kind.PLUS) { sys.gl { addCube() } })
                actions.addView(ctx.pill(ctx.getString(R.string.tut_btn_bring), Glyph.Kind.NEAR, primary = !six) { bringBoard() })
                openStartBoard(six)
            }
        }
        for (i in 0 until dots.childCount) dots.getChildAt(i).background =
            round(if (i <= s.ordinal) Ui.ACCENT else 0x40FFFFFF, ctx.dp(5).toFloat())
    }

    /** The board's "next": from [from] (if still there) to [to], on both threads' terms. */
    private fun next(from: Step, to: Step) {
        sys.gl {
            if (step != from) return@gl
            step = to
            thrownAt = -1f
            sys.main.post { show(to) }
        }
    }

    private fun spawnCube() {
        if (step != Step.HANDS) return
        sys.gl {
            addCube()
            cubes.firstOrNull()?.let { startSize = it.body.size; grewTo = startSize; shrankTo = startSize }
        }
        show(Step.SCALE)
    }

    /** A cube on the floor in front of you (GL thread); more sit a little to the sides. */
    private fun addCube() {
        val q = sys.renderer.headPose
        val f = q.rotate(Vec3(0f, 0f, -1f)).let { Vec3(it.x, 0f, it.z).normalized() }
        val n = cubes.size
        val side = Vec3(-f.z, 0f, f.x) * (0.35f * ((n + 1) / 2) * if (n % 2 == 0) 1f else -1f)
        val six = sys.renderer.positionTracked
        val head = sys.renderer.headPosition
        val c = CubeBody(head + f * cubeDistance(six) + side, 0.25f, sys.renderer.floorY)
        // Walking: it waits on the real floor for you to walk up and pick it up. Not walking: in reach.
        c.restsOnFloor = six
        c.pos.y = if (six) c.floorY + c.size / 2f else head.y - 0.42f
        val colours = listOf(floatArrayOf(0.55f, 0.78f, 1f, 1f), floatArrayOf(1f, 0.72f, 0.45f, 1f), floatArrayOf(0.6f, 0.95f, 0.7f, 1f))
        val o = SolidObject(c.pos.copy3(), c.size, colours[n % colours.size])
        cubes.add(Cube(c, o))
        sys.renderer.solids.add(o)
        while (cubes.size > MAX_CUBES) {
            val old = cubes.removeAt(0)
            sys.renderer.solids.remove(old.solid)
            if (held === old) held = null
            if (scaling === old) scaling = null
        }
    }

    /** The board on your right: "تبدأ؟" and a big "نعم". */
    private fun openStartBoard(six: Boolean) {
        if (startBoard != null) return
        val box = ctx.vbox(14) {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(40), dp(34), dp(40), dp(30))
            background = ctx.glass(36f, Ui.BG, Ui.BAR)
            frost(dp(36).toFloat())
            addView(ImageView(ctx).apply { setImageDrawable(Glyph(Glyph.Kind.STAR)) }, lp(dp(50), dp(50)))
            addView(ctx.label(ctx.getString(R.string.tut_start_title), 46f, bold = true, gravity = Gravity.CENTER), lp(Ui.MATCH, Ui.WRAP))
            addView(ctx.label(ctx.getString(R.string.tut_start_body), 19f, Ui.TEXT2, lines = 3, gravity = Gravity.CENTER), lp(Ui.MATCH, Ui.WRAP))
            addView(View(ctx), lp(1, 0, 1f))
            addView(ctx.pill(ctx.getString(R.string.tut_btn_yes), Glyph.Kind.CHECK, primary = true) { finish() }.apply {
                layoutParams = lp(dp(220), dp(64))
            })
        }
        startBoard = sys.open(Panel.Kind.TUTORIAL, box, 640, 420,
            PanelGeometry(yaw = startBoardYaw(boardYaw), pitch = 0.05f, distance = startBoardDistance(six), width = 1.05f, aspect = 420f / 640f))
        // The practice board turns a little towards it, pointing the way.
        sys.gl { window.panel.target.yaw = boardYaw - 0.25f }
    }

    private fun bringBoard() {
        val b = startBoard ?: return
        sys.gl {
            val t = b.panel.target
            t.width *= BOARD_DISTANCE / t.distance; t.distance = BOARD_DISTANCE; t.pitch = 0.08f
        }
    }

    /** Ends the practice now (its "تخطي", or a developer skipping it). */
    fun skip() = finish()

    private fun finish() {
        if (finished) return
        finished = true
        sys.gl {
            dropRobot()
            for (c in cubes) sys.renderer.solids.remove(c.solid)
            cubes.clear(); held = null; scaling = null
            sys.renderer.dwellProgress = 0f
            sys.renderer.demoHands.clear(); sys.renderer.demoRing = null
        }
        window.close()
        startBoard?.close()
        onDone()
    }

    // ------------------------------------------------------------------ cubes (GL thread)
    private fun scaleBy(f: Float) {
        val c = cubes.firstOrNull()?.body ?: return
        c.scaleTo(c.size * f)
        noteSize(c.size)
    }

    private fun noteSize(s: Float) {
        if (s > grewTo) grewTo = s
        if (s < shrankTo) shrankTo = s
        if (step == Step.SCALE && grewTo >= startSize * 1.35f && shrankTo <= startSize * 0.8f) {
            step = Step.THROW
            sys.main.post { show(Step.THROW) }
        }
    }

    /** The cube under [p]'s fingers as you see them (nearest first), unless a window is in front of it. */
    private fun under(p: Pointer): Pair<Cube, Float>? {
        var best: Cube? = null; var bestT = Float.MAX_VALUE
        for (c in cubes) {
            val t = c.body.rayHit(p.origin, p.dir, CubeHand.PICK_MARGIN) ?: continue
            if (t < bestT) { best = c; bestT = t }
        }
        val b = best ?: return null
        if (p.hoverPanel != null && p.hitT < bestT) return null
        return b to bestT
    }

    /**
     * A little stack of six cubes a few steps in front of you, to knock over with a throw (GL thread, once).
     * Three on the ground, two on them, one on top.
     */
    private fun buildStack() {
        if (stackBuilt) return
        stackBuilt = true
        val q = sys.renderer.headPose
        val f = q.rotate(Vec3(0f, 0f, -1f)).let { Vec3(it.x, 0f, it.z).normalized() }
        val side = Vec3(-f.z, 0f, f.x)
        val head = sys.renderer.headPosition
        val floor = sys.renderer.floorY
        val s = STACK_CUBE
        val base = head + f * (cubeDistance(sys.renderer.positionTracked) + 1.1f)
        val colours = listOf(floatArrayOf(0.85f, 0.88f, 0.95f, 1f), floatArrayOf(0.55f, 0.78f, 1f, 1f), floatArrayOf(0.7f, 0.62f, 1f, 1f))
        val rows = listOf(listOf(-1f, 0f, 1f), listOf(-0.5f, 0.5f), listOf(0f))
        for ((row, xs) in rows.withIndex()) for (x in xs) {
            val at = base + side * (x * s)
            at.y = floor + s / 2f + row * s
            val c = CubeBody(at, s, floor)
            c.rest()
            val o = SolidObject(c.pos.copy3(), s, colours[row % colours.size])
            cubes.add(Cube(c, o))
            sys.renderer.solids.add(o)
        }
    }

    /** The hands clip while the hands lesson is up: in front of you, a little low, between you and the board. GL thread. */
    private fun playDemo(dt: Float) {
        val r = sys.renderer
        if (step != Step.HANDS) {
            if (demoAnchor != null) { demoAnchor = null; demoPart = null; r.demoHands.clear(); r.demoRing = null }
            return
        }
        val anchor = demoAnchor ?: run {
            val (yaw, _) = PanelGeometry.yawPitchOf(r.headPose.rotate(Vec3(0f, 0f, -1f)))
            demoYaw = yaw; demoTime = 0f
            (r.headPosition + Vec3(-kotlin.math.sin(yaw), 0f, -kotlin.math.cos(yaw)) * DEMO_DISTANCE + Vec3(0f, DEMO_DROP, 0f)).also { demoAnchor = it }
        }
        demoTime += dt
        HandDemo.frame(demoTime, demo)
        // The clip's own frame (x right, y up, z toward you) turned to face you.
        val right = Vec3(kotlin.math.cos(demoYaw), 0f, -kotlin.math.sin(demoYaw))
        val back = Vec3(kotlin.math.sin(demoYaw), 0f, kotlin.math.cos(demoYaw))
        fun place(p: Vec3, out: Vec3) = out.set(anchor + right * (p.x * DEMO_SCALE) + Vec3(0f, p.y * DEMO_SCALE, 0f) + back * (p.z * DEMO_SCALE))
        r.demoHands.clear()
        for (h in 0 until demo.count) {
            for (i in demo.hands[h].indices) place(demo.hands[h][i], demoWorld[h][i])
            r.demoHands.add(demoWorld[h])
        }
        r.demoRing = if (demo.ring) place(demo.ringAt, demoRingAt) else null
        if (demo.part != demoPart) {
            demoPart = demo.part
            val words = when (demo.part) {
                HandDemo.Part.TAP -> R.string.demo_tap
                HandDemo.Part.SCROLL -> R.string.demo_scroll
                HandDemo.Part.SIZE -> R.string.demo_size
                HandDemo.Part.BIN -> R.string.demo_bin
            }
            sys.main.post { if (step == Step.HANDS) body.text = ctx.getString(words) }
        }
    }

    /** Called every frame on the GL thread. */
    fun glFrame(dt: Float) {
        clock += dt
        playDemo(dt)
        robot?.let { r ->
            val input = sys.renderer.input
            r.update(dt, sys.renderer.handInput.visible, input.left, input.right, sys.renderer.headPosition)
        }
        val input = sys.renderer.input
        if (cubes.isEmpty()) { for ((i, p) in input.pointers.withIndex()) wasPressed[i] = p.pressed; return }
        val st = step
        val hand = arrayOf(input.left, input.right)
        // A fresh pinch (or closed hand) this frame, per hand.
        val fresh = BooleanArray(2) { hand[it].active && hand[it].pressed && !wasPressed[it + 1] }

        // Two hands pinching one cube: apart to grow it, together to shrink it, by how far apart you see them.
        val l = input.left; val r = input.right
        val lp = l.pinchPoint; val rp = r.pinchPoint
        val both = l.active && r.active && l.pressed && r.pressed && lp != null && rp != null
        val eye = l.origin.takeIf { l.active } ?: r.origin
        if (both) {
            val sc = scaling ?: run {
                // The cube one hand holds, or the one both hands pinch on.
                val onL = under(l)?.first; val onR = under(r)?.first
                held?.takeIf { (fresh[0] && onL === it) || (fresh[1] && onR === it) }
                    ?: onL?.takeIf { it === onR && (fresh[0] || fresh[1]) }
            }
            if (sc != null) {
                if (scaling == null) {
                    scaling = sc
                    scaleSpan0 = maxOf(com.staros.vr.input.TwoHands.span(eye, lp!!, rp!!), 0.05f)
                    scaleSize0 = sc.body.size
                    scaleDist = (sc.body.pos - eye).length()
                    sc.body.hold(); held = null
                }
                sc.body.scaleTo(CubeHand.scaled(scaleSize0, scaleSpan0, com.staros.vr.input.TwoHands.span(eye, lp!!, rp!!)))
                // It stays between your hands as you see them, as far away as it was.
                sc.body.moveTo(eye + (l.dir + r.dir).normalized() * scaleDist)
                noteSize(sc.body.size)
            }
        } else scaling?.let { c ->
            // One hand let go: the other keeps it, or both did and it drops.
            scaling = null
            val keep = (0..1).firstOrNull { hand[it].active && hand[it].pressed && hand[it].pinchPoint != null }
            if (keep != null) take(c, keep) else c.body.letGo(Vec3())
        }

        // One hand: pinch (or close your hand on) a cube to take it; it stays under your fingers; let go to throw.
        if (scaling == null) {
            val h = held
            if (h == null) {
                for (i in 0..1) {
                    val p = hand[i]
                    if (!fresh[i] || p.pinchPoint == null) continue
                    val c = under(p)?.first ?: continue
                    take(c, i); break
                }
            } else {
                val p = hand[heldBy]; val pos = p.pinchPoint
                if (p.active && p.pressed && pos != null) {
                    h.body.moveTo(grip.place(p.origin, pos))
                    if (dt > 0f) heldVel.set(heldVel.lerp((h.body.pos - lastHeldPos) * (1f / dt), 0.5f))
                    lastHeldPos.set(h.body.pos)
                } else {
                    // Let go: it flies on as fast as you saw it move.
                    val v = heldVel.copy3()
                    h.body.letGo(v)
                    held = null
                    if (v.length() > THROW_SPEED) thrown()
                }
            }
        }

        // Without hands: look at a cube and press (or keep looking) to knock it.
        var aimed: Cube? = null
        for ((i, p) in input.pointers.withIndex()) {
            if (p.kind != Pointer.Kind.GAZE || !p.active || p.hoverPanel != null) continue
            val c = cubes.firstOrNull { !it.body.held && it.body.rayHit(p.origin, p.dir) != null } ?: continue
            aimed = c
            if (p.pressed && !wasPressed[i]) { c.body.hit(p.dir, speed = 3.4f); thrown(); aimed = null }
        }
        val dwell = aimed != null && sys.settings.dwell && !sys.handsInUse() && (st == Step.THROW || st == Step.WALK)
        gazeOnCube = if (dwell) gazeOnCube + dt else 0f
        sys.renderer.dwellProgress = if (gazeOnCube > 0f) (gazeOnCube / sys.settings.dwellSeconds).coerceAtMost(1f) else 0f
        if (aimed != null && gazeOnCube >= sys.settings.dwellSeconds) {
            gazeOnCube = 0f; sys.renderer.dwellProgress = 0f
            aimed.body.hit(input.gaze.dir, speed = 3.4f); thrown()
        }
        for ((i, p) in input.pointers.withIndex()) wasPressed[i] = p.pressed

        // The cubes your fingers are over light up a little, so you know a pinch will take them.
        val hovered = (0..1).mapNotNull { i -> hand[i].takeIf { it.active && !it.pressed }?.let { under(it)?.first } }
        val floor = sys.renderer.floorY
        for (c in cubes) c.body.floorY = floor
        CubeWorld.step(cubes.map { it.body }, dt)
        for (c in cubes) {
            val b = c.body
            c.solid.position.set(b.pos); c.solid.size = b.size; c.solid.rotation = b.rot
            c.solid.glow = when {
                b.held -> 0.6f
                c in hovered -> maxOf(c.solid.glow * 0.9f, 0.25f)
                else -> c.solid.glow * 0.92f
            }
        }

        // A throw done: on to the next step (the question about the robot game).
        if (st == Step.THROW && thrownAt > 0f && clock - thrownAt > 1.6f) {
            thrownAt = -1f
            step = Step.ROBOT_ASK
            sys.main.post { show(Step.ROBOT_ASK) }
        }
    }

    private fun take(c: Cube, by: Int) {
        val p = if (by == 0) sys.renderer.input.left else sys.renderer.input.right
        val pos = p.pinchPoint ?: return
        held = c; heldBy = by
        grip.start(p.origin, pos, c.body.pos)
        lastHeldPos.set(c.body.pos); heldVel.set(Vec3())
        c.body.hold()
        c.solid.glow = 0.6f
    }

    private fun thrown() {
        if (step == Step.THROW && thrownAt < 0f) thrownAt = clock
    }
}
