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
 * 2. a cube on the floor in front of you: walk to it, size it with two hands, take it in your hand,
 *    carry it and throw it; ask for another one;
 * 3. turn right and walk to a board that asks "تبدأ؟" (or pull it to you when the phone cannot track
 *    walking); "نعم" opens Star OS. Skippable any time.
 */
class Tutorial(private val sys: StarSystem, private val onDone: () -> Unit) {
    enum class Step { WELCOME, HANDS, SCALE, THROW, WALK }

    companion object {
        /** The "تبدأ؟" board stands this far to the right of where you first looked (yaw grows to the left). */
        fun startBoardYaw(lookYaw: Float) = lookYaw - 0.85f
        fun startBoardDistance(sixDof: Boolean) = if (sixDof) 3.2f else 2.3f
        /** How far in front the cube waits: a few steps when you can walk to it, in reach when you cannot. */
        fun cubeDistance(sixDof: Boolean) = if (sixDof) 1.3f else 0.7f
        /** Speed (m/s) of a let-go that counts as a throw. */
        const val THROW_SPEED = 1.2f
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
    private var startSize = 0.25f
    private var grewTo = 0f
    private var shrankTo = 9f
    private var scaleSpan0 = 0f
    private var scaleSize0 = 0f
    private var scaling: Cube? = null
    private var held: Cube? = null
    private var heldBy = -1
    private val heldOffset = Vec3()
    private val lastHand = arrayOfNulls<Vec3>(2)
    private val handVel = arrayOf(Vec3(), Vec3())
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
            PanelGeometry(yaw = boardYaw, pitch = 0.12f, distance = 1.7f, width = 1.25f, aspect = 640f / 900f))
        // Hands are the main way to use Star OS: ask for the camera now (with the reason shown first).
        if (sys.settings.hands && !sys.camera.hasPermission()) sys.applyHands(ask = true)
        show(Step.WELCOME)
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
                body.text = ctx.getString(R.string.tut_hands_body)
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
                title.text = ctx.getString(R.string.tut_throw_title)
                body.text = ctx.getString(if (hands) R.string.tut_throw_hands else R.string.tut_hit_look)
                actions.addView(ctx.pill(ctx.getString(R.string.tut_btn_another), Glyph.Kind.PLUS) { sys.gl { addCube() } })
                actions.addView(ctx.pill(ctx.getString(R.string.about_next), Glyph.Kind.PLAY) { next(Step.THROW, Step.WALK) })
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
        while (cubes.size > 6) {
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
            t.distance = 1.5f; t.pitch = 0.08f
        }
    }

    /** Ends the practice now (its "تخطي", or a developer skipping it). */
    fun skip() = finish()

    private fun finish() {
        if (finished) return
        finished = true
        sys.gl {
            for (c in cubes) sys.renderer.solids.remove(c.solid)
            cubes.clear(); held = null; scaling = null
            sys.renderer.dwellProgress = 0f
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

    private fun touching(p: Vec3, margin: Float): Cube? =
        cubes.filter { it.body.touches(p, margin) }.minByOrNull { (it.body.pos - p).length() }

    /** Called every frame on the GL thread. */
    fun glFrame(dt: Float) {
        clock += dt
        val input = sys.renderer.input
        if (cubes.isEmpty()) { for ((i, p) in input.pointers.withIndex()) wasPressed[i] = p.pressed; return }
        val st = step
        val hand = arrayOf(input.left, input.right)

        // How fast each hand moves (for throws), smoothed a little.
        for (i in 0..1) {
            val pos = hand[i].pinchPoint
            val prev = lastHand[i]
            if (hand[i].active && pos != null && prev != null && dt > 0f)
                handVel[i].set(handVel[i].lerp((pos - prev) * (1f / dt), 0.5f))
            else handVel[i].set(Vec3())
            lastHand[i] = if (hand[i].active) pos?.copy3() else null
        }

        val lp = input.left.pinchPoint; val rp = input.right.pinchPoint
        val both = input.left.active && input.right.active && input.left.pressed && input.right.pressed && lp != null && rp != null
        // Two hands holding a cube: pull apart to grow it, together to shrink it; it sits between them.
        if (both) {
            val sc = scaling ?: held ?: touching(lp!!, 0.2f) ?: touching(rp!!, 0.2f)
            if (sc != null) {
                if (scaling == null) {
                    scaling = sc; scaleSpan0 = maxOf((lp!! - rp!!).length(), 0.05f); scaleSize0 = sc.body.size
                    sc.body.hold(); held = null
                }
                sc.body.scaleTo(scaleSize0 * (lp!! - rp!!).length() / scaleSpan0)
                sc.body.moveTo((lp + rp) * 0.5f)
                noteSize(sc.body.size)
            }
        } else scaling?.let { c ->
            // One hand let go: the other keeps it, or both did and it drops.
            scaling = null
            val keep = (0..1).firstOrNull { hand[it].active && hand[it].pressed && hand[it].pinchPoint != null }
            if (keep != null) take(c, keep) else c.body.letGo(Vec3())
        }

        // One hand: a closed hand (or a fresh pinch right on it) takes a cube; it goes where the hand goes; let go to throw.
        if (scaling == null) {
            val h = held
            if (h == null) {
                for (i in 0..1) {
                    val p = hand[i]; val pos = p.pinchPoint ?: continue
                    if (!p.active || !p.pressed) continue
                    if (!p.fist && (wasPressed[i + 1] || p.hoverPanel != null)) continue
                    val c = touching(pos, if (p.fist) 0.12f else 0.06f) ?: continue
                    take(c, i); break
                }
            } else {
                val p = hand[heldBy]; val pos = p.pinchPoint
                if (p.active && p.pressed && pos != null) h.body.moveTo(pos + heldOffset)
                else {
                    val v = handVel[heldBy] * 1.25f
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

        for (c in cubes) {
            val b = c.body
            b.floorY = sys.renderer.floorY
            b.step(dt)
            c.solid.position.set(b.pos); c.solid.size = b.size; c.solid.rotation = b.rot
            c.solid.glow = if (b.held) 0.45f else c.solid.glow * 0.92f
        }

        if (st == Step.THROW && thrownAt > 0f && clock - thrownAt > 1.6f) {
            thrownAt = -1f
            step = Step.WALK
            sys.main.post { show(Step.WALK) }
        }
    }

    private fun take(c: Cube, by: Int) {
        val pos = (if (by == 0) sys.renderer.input.left else sys.renderer.input.right).pinchPoint ?: return
        held = c; heldBy = by
        heldOffset.set(c.body.pos - pos)
        // Pulled in to the hand a little so it does not hang far off the fingers.
        val most = c.body.size * 0.4f
        if (heldOffset.length() > most) heldOffset.set(heldOffset.normalized() * most)
        c.body.hold()
        c.solid.glow = 0.6f
    }

    private fun thrown() {
        if (step == Step.THROW && thrownAt < 0f) thrownAt = clock
    }
}
