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
import com.staros.vr.vr.SolidObject
import com.staros.vr.vr.Vec3

/**
 * The first-run practice game: press a button and a cube appears; make it bigger and smaller
 * with two hands (or the + / − buttons); hit it; walk to the board (or pull it to you when the
 * phone cannot track walking); press "done" and the home screen opens. Skippable any time.
 */
class Tutorial(private val sys: StarSystem, private val onDone: () -> Unit) {
    enum class Step { WELCOME, SCALE, HIT, WALK, DONE }

    private val ctx = sys.ui
    private val window: VrWindow
    private val title = ctx.label("", 30f, bold = true, lines = 2, gravity = Gravity.CENTER)
    private val body = ctx.label("", 18f, Ui.TEXT2, lines = 6, gravity = Gravity.CENTER)
    private val dots = ctx.hbox(10) { gravity = Gravity.CENTER }
    private val actions = ctx.hbox(12) { gravity = Gravity.CENTER }
    @Volatile private var step = Step.WELCOME
    private var finished = false

    // GL-thread state.
    private var cube: CubeBody? = null
    private var solid: SolidObject? = null
    private var startSize = 0.25f
    private var grewTo = 0f
    private var shrankTo = 9f
    private var scaleSpan0 = 0f
    private var scaleSize0 = 0f
    private val lastHand = arrayOfNulls<Vec3>(2)
    private val wasPressed = BooleanArray(3)
    private var hitAt = -1f
    private var clock = 0f
    private var gazeOnCube = 0f
    private var boardYaw = 0f

    init {
        for (i in Step.values().indices) dots.addView(View(ctx).apply { background = round(0x40FFFFFF, dp(5).toFloat()) }, lp(ctx.dp(10), ctx.dp(10)))
        val board = ctx.vbox(18) {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(48), dp(40), dp(48), dp(32))
            background = round(Ui.BG, dp(36).toFloat())
            addView(ImageView(ctx).apply { setImageDrawable(Glyph(Glyph.Kind.STAR)) }, lp(dp(54), dp(54)))
            addView(title, lp(Ui.MATCH, Ui.WRAP))
            addView(body, lp(Ui.MATCH, Ui.WRAP))
            addView(View(ctx), lp(1, 0, 1f))
            addView(actions, lp(Ui.MATCH, dp(56)))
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
        window = sys.open(Panel.Kind.TUTORIAL, root, 900, 560,
            PanelGeometry(yaw = boardYaw, pitch = 0.16f, distance = 2.1f, width = 1.25f, aspect = 560f / 900f))
        show(Step.WELCOME)
    }

    // ------------------------------------------------------------------ board (UI thread)
    private fun show(s: Step) {
        step = s
        val hands = sys.renderer.input.handsActive
        val six = sys.renderer.positionTracked
        actions.removeAllViews()
        when (s) {
            Step.WELCOME -> {
                title.text = ctx.getString(R.string.tut_welcome_title)
                body.text = ctx.getString(R.string.tut_welcome_body)
                actions.addView(ctx.pill(ctx.getString(R.string.tut_btn_cube), Glyph.Kind.PLAY, primary = true) { spawnCube() })
                // Hands are the main way to use Star OS: offer them here (the camera is asked only on this press).
                if (sys.settings.hands && !sys.camera.hasPermission())
                    actions.addView(ctx.pill(ctx.getString(R.string.tut_btn_hands), Glyph.Kind.HAND) { sys.applyHands(ask = true) })
            }
            Step.SCALE -> {
                title.text = ctx.getString(R.string.tut_scale_title)
                body.text = ctx.getString(if (hands) R.string.tut_scale_hands else R.string.tut_scale_buttons)
                actions.addView(ctx.pill(ctx.getString(R.string.win_smaller), Glyph.Kind.MINUS) { sys.gl { scaleBy(1f / 1.25f) } })
                actions.addView(ctx.pill(ctx.getString(R.string.win_bigger), Glyph.Kind.PLUS) { sys.gl { scaleBy(1.25f) } })
            }
            Step.HIT -> {
                title.text = ctx.getString(R.string.tut_hit_title)
                body.text = ctx.getString(if (hands) R.string.tut_hit_hands else R.string.tut_hit_look)
            }
            Step.WALK -> {
                title.text = ctx.getString(R.string.tut_walk_title)
                body.text = ctx.getString(if (six) R.string.tut_walk_body else R.string.tut_walk_3dof)
                actions.addView(ctx.pill(ctx.getString(R.string.tut_btn_bring), Glyph.Kind.NEAR, primary = !six) { bringBoard() })
                // The board goes ahead of you, a few steps away.
                sys.gl {
                    val t = window.panel.target
                    t.yaw = boardYaw; t.pitch = 0.05f; t.distance = 3.4f
                }
            }
            Step.DONE -> {
                title.text = ctx.getString(R.string.tut_done_title)
                body.text = ctx.getString(R.string.tut_done_body)
                actions.addView(ctx.pill(ctx.getString(R.string.tut_btn_done), Glyph.Kind.CHECK, primary = true) { finish() })
            }
        }
        for (i in 0 until dots.childCount) dots.getChildAt(i).background =
            round(if (i <= s.ordinal) Ui.ACCENT else 0x40FFFFFF, ctx.dp(5).toFloat())
    }

    private fun spawnCube() {
        if (step != Step.WELCOME) return
        val q = sys.renderer.headPose
        val f = q.rotate(Vec3(0f, 0f, -1f)).let { Vec3(it.x, 0f, it.z).normalized() }
        sys.gl {
            val start = sys.renderer.headPosition + f * 1.05f + Vec3(0f, -0.32f, 0f)
            val c = CubeBody(start, 0.25f, sys.renderer.floorY)
            val o = SolidObject(start, c.size, floatArrayOf(0.55f, 0.78f, 1f, 1f))
            cube = c; solid = o; startSize = c.size; grewTo = c.size; shrankTo = c.size
            sys.renderer.solids.add(o)
        }
        show(Step.SCALE)
    }

    private fun bringBoard() {
        sys.gl {
            val t = window.panel.target
            t.distance = 1.6f; t.pitch = 0.12f
        }
        sys.main.postDelayed({ if (step == Step.WALK) show(Step.DONE) }, 700)
    }

    private fun finish() {
        if (finished) return
        finished = true
        sys.gl { solid?.let { sys.renderer.solids.remove(it) }; solid = null; cube = null }
        window.close()
        onDone()
    }

    // ------------------------------------------------------------------ cube (GL thread)
    private fun scaleBy(f: Float) {
        val c = cube ?: return
        c.scaleTo(c.size * f)
        noteSize(c.size)
    }

    private fun noteSize(s: Float) {
        if (s > grewTo) grewTo = s
        if (s < shrankTo) shrankTo = s
        if (step == Step.SCALE && grewTo >= startSize * 1.35f && shrankTo <= startSize * 0.8f) {
            step = Step.HIT
            sys.main.post { show(Step.HIT) }
        }
    }

    /** Called every frame on the GL thread. */
    fun glFrame(dt: Float) {
        clock += dt
        val c = cube ?: return
        val o = solid ?: return
        // In 6DoF the real floor is found while you play: the cube lands on it.
        c.floorY = sys.renderer.floorY
        val input = sys.renderer.input
        val st = step

        // Two hands pinching around the cube: pull apart to grow, together to shrink.
        val lp = input.left.pinchPoint; val rp = input.right.pinchPoint
        if (st == Step.SCALE && input.left.active && input.right.active && input.left.pressed && input.right.pressed &&
            lp != null && rp != null && (c.touches(lp, 0.25f) || c.touches(rp, 0.25f))) {
            val span = (lp - rp).length()
            if (scaleSpan0 <= 0f) { scaleSpan0 = maxOf(span, 0.05f); scaleSize0 = c.size }
            c.scaleTo(scaleSize0 * span / scaleSpan0)
            noteSize(c.size)
        } else scaleSpan0 = 0f

        // Hitting: a hand moving fast through the cube, or pointing at it and pressing.
        if (st == Step.HIT && !c.flying) {
            for ((i, p) in listOf(input.left, input.right).withIndex()) {
                val pos = p.pinchPoint
                val prev = lastHand[i]
                if (p.active && pos != null && prev != null && dt > 0f) {
                    val v = (pos - prev) * (1f / dt)
                    if (v.length() > 0.7f && c.touches(pos)) hit(c, v)
                }
                lastHand[i] = pos?.copy3()
            }
            var aimed = false
            for ((i, p) in input.pointers.withIndex()) {
                val edge = p.pressed && !wasPressed[i]
                wasPressed[i] = p.pressed
                if (!p.active || p.hoverPanel != null) continue
                if (c.rayHit(p.origin, p.dir) != null) {
                    if (p.kind == Pointer.Kind.GAZE) aimed = true
                    if (edge) { hit(c, p.dir); break }
                }
            }
            gazeOnCube = if (aimed && sys.settings.dwell && !input.handsActive) gazeOnCube + dt else 0f
            sys.renderer.dwellProgress = if (gazeOnCube > 0f) (gazeOnCube / sys.settings.dwellSeconds).coerceAtMost(1f) else 0f
            if (gazeOnCube >= sys.settings.dwellSeconds) { gazeOnCube = 0f; sys.renderer.dwellProgress = 0f; hit(c, input.gaze.dir) }
            o.glow = if (aimed) 0.35f else 0f
        } else for (i in wasPressed.indices) wasPressed[i] = input.pointers[i].pressed

        c.step(dt)
        o.position.set(c.pos); o.size = c.size; o.rotation = c.rot

        if (st == Step.HIT && hitAt > 0f && clock - hitAt > 1.6f && (!c.flying || clock - hitAt > 4f)) {
            hitAt = -1f
            step = Step.WALK
            sys.main.post { show(Step.WALK) }
        }
        if (st == Step.WALK && sys.renderer.positionTracked) {
            val d = (window.panel.geometry.position - sys.renderer.headPosition).length()
            if (d < 1.1f) { step = Step.DONE; sys.main.post { show(Step.DONE) } }
        }
    }

    private fun hit(c: CubeBody, dir: Vec3) {
        c.hit(dir, speed = 3.4f)
        hitAt = clock
        solid?.glow = 0.8f
    }
}
