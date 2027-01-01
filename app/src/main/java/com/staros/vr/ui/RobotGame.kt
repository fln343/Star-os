package com.staros.vr.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import com.staros.vr.R
import com.staros.vr.StarSystem
import com.staros.vr.VrWindow
import com.staros.vr.panel.Panel
import com.staros.vr.panel.PanelGeometry

/**
 * The robot arena, from the games section: the practice robot (and its sword) in front of you, wherever you are, with
 * a small board on your left: a new robot, blood on or off, and leave. The same robot as in the first-run place
 * ([RobotScene]): box it, grab and throw it, take the sword and cut it apart.
 */
class RobotGame(private val sys: StarSystem) {
    private val ctx = sys.ui
    val window: VrWindow
    /** GL thread. */
    private var scene: RobotScene? = null
    private val bloodToggle: Toggle

    init {
        val frame = WindowFrame(ctx, ctx.getString(R.string.robot_tile))
        bloodToggle = Toggle(ctx, sys.settings.robotBlood) { on -> sys.settings.robotBlood = on; setBlood(on) }
        val col = ctx.vbox(14) {
            setPadding(dp(28), dp(18), dp(28), dp(20))
            addView(ctx.label(ctx.getString(R.string.robot_how), 19f, Ui.TEXT2, lines = 4), lp(Ui.MATCH, Ui.WRAP))
            addView(ctx.hbox(14) {
                gravity = Gravity.CENTER_VERTICAL
                addView(ctx.label(ctx.getString(R.string.robot_blood), 19f), lp(0, Ui.WRAP, 1f))
                addView(bloodToggle)
            }, lp(Ui.MATCH, dp(56)))
            addView(ctx.hbox(12) {
                addView(ctx.pill(ctx.getString(R.string.robot_new), Glyph.Kind.PLUS, primary = true) { fresh() }, lp(0, dp(58), 1f))
                addView(ctx.pill(ctx.getString(R.string.robot_leave), Glyph.Kind.CLOSE) { window.close() }, lp(0, dp(58), 1f))
            }, lp(Ui.MATCH, dp(58)))
        }
        frame.content.addView(col)
        // On your left, a little down: the robot has the view in front of you.
        val geo = sys.inFront(0.42f, 330f / 620f, 0.6f).apply { yaw += BOARD_YAW; pitch -= 0.08f }
        window = sys.open(Panel.Kind.WINDOW, frame, 620, 330, geo)
        window.frame = frame
        window.panel.userPlaced = true // it does not come after your eyes onto the robot
        frame.curved = geo.curved
        frame.actions = window.actions { window.close() }
        window.onClosed = {
            sys.gl {
                scene?.let { sys.renderer.layers.remove(it); it.glRelease() }
                scene = null
            }
            sys.onRobotClosed(this)
        }
        val blood = sys.settings.robotBlood
        sys.gl {
            val r = RobotScene({ sys.renderer.lib }, sys.renderer.floorY) { hard, cut ->
                sys.main.post { if (cut) sys.sounds.slash() else sys.sounds.punch(hard) }
            }
            r.blood = blood
            val look = PanelGeometry.yawPitchOf(sys.renderer.headPose.rotate(com.staros.vr.vr.Vec3(0f, 0f, -1f))).first
            // The robot straight ahead; the sword's stand in front of you, a little to your right.
            r.placeNear(sys.renderer.headPosition, sys.renderer.positionTracked, look, look - SWORD_YAW)
            sys.renderer.layers.add(r)
            scene = r
        }
    }

    /** GL thread, every frame: your hands on the robot and the sword. */
    fun glFrame(dt: Float) {
        val r = scene ?: return
        val input = sys.renderer.input
        r.update(dt, sys.renderer.handInput.visible, input.left, input.right, sys.renderer.headPosition)
    }

    /** A whole new robot, a clean floor, the sword back on its stand. */
    fun fresh() = sys.gl { scene?.fresh() }

    fun setBlood(on: Boolean) {
        if (bloodToggle.on != on) bloodToggle.set(on, notify = false)
        sys.gl { scene?.blood = on }
    }

    /** The board comes back in front of you (the game is open already). */
    fun bringToFront() {
        val g = sys.inFront(0.42f, 330f / 620f, 0.6f).apply { yaw += BOARD_YAW; pitch -= 0.08f }
        window.gl { p -> p.target.copyFrom(g); p.visible = true }
    }

    companion object {
        /** The board stands this far to your left; the sword's stand this far to your right (radians). */
        const val BOARD_YAW = 0.85f
        const val SWORD_YAW = 0.42f

        /** The games section's tile: our own little robot head with its blue visor, on deep red. */
        fun icon(ctx: Context, px: Int): Bitmap {
            val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val f = px.toFloat()
            p.shader = LinearGradient(0f, 0f, f, f, 0xFF8E1B22.toInt(), 0xFF2A0B10.toInt(), Shader.TileMode.CLAMP)
            c.drawRoundRect(RectF(0f, 0f, f, f), f * 0.22f, f * 0.22f, p)
            p.shader = null
            // The head.
            p.color = 0xFFE9ECF2.toInt()
            c.drawRoundRect(RectF(f * 0.24f, f * 0.2f, f * 0.76f, f * 0.74f), f * 0.14f, f * 0.14f, p)
            // The visor, glowing.
            p.color = 0xFF1E2A38.toInt()
            c.drawRoundRect(RectF(f * 0.31f, f * 0.36f, f * 0.69f, f * 0.5f), f * 0.07f, f * 0.07f, p)
            p.color = 0xFF55D2FF.toInt()
            c.drawRoundRect(RectF(f * 0.34f, f * 0.39f, f * 0.66f, f * 0.47f), f * 0.04f, f * 0.04f, p)
            // A drop of blood running down its cheek.
            p.color = 0xFFC0141E.toInt()
            c.drawOval(RectF(f * 0.6f, f * 0.56f, f * 0.67f, f * 0.66f), p)
            c.drawRect(RectF(f * 0.615f, f * 0.5f, f * 0.655f, f * 0.6f), p)
            // The neck.
            p.color = 0xFF2B3140.toInt()
            c.drawRoundRect(RectF(f * 0.42f, f * 0.74f, f * 0.58f, f * 0.82f), f * 0.03f, f * 0.03f, p)
            return b
        }
    }
}
