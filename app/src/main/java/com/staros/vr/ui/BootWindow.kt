package com.staros.vr.ui

import android.view.Gravity
import android.widget.FrameLayout
import com.staros.vr.StarSystem
import com.staros.vr.VrWindow
import com.staros.vr.panel.Panel
import com.staros.vr.panel.PanelGeometry
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3

/** The start-up animation shown inside the headset, floating in front of your eyes. */
class BootWindow(private val sys: StarSystem, onDone: () -> Unit) {
    val window: VrWindow

    init {
        val root = FrameLayout(sys.ui)
        window = sys.open(Panel.Kind.BOOT, root, 900, 600,
            PanelGeometry(distance = 2.4f, width = 1.5f, aspect = 600f / 900f).apply {
                fixedPosition = Vec3(0f, 0f, -2.4f); fixedRotation = Quat()
            })
        sys.gl { window.panel.grabbable = false; window.panel.resizable = false }
        root.addView(BootView(sys.ui, solidBackground = false) {
            window.close()
            onDone()
        }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH, Gravity.CENTER))
    }

    /** GL thread: keeps the logo in front of the head. */
    fun follow(head: Quat) {
        val g = window.panel.geometry
        g.fixedRotation = head
        g.fixedPosition = head.rotate(Vec3(0f, 0f, -2.4f))
    }
}

/** Short messages that float a little below your view for a moment. */
class Toasts(private val sys: StarSystem) {
    private var window: VrWindow? = null
    private val text by lazy { sys.ui.label("", 18f, Ui.TEXT, lines = 2, gravity = Gravity.CENTER) }
    private val hide = Runnable { window?.setVisible(false) }

    fun show(message: String, seconds: Float = 2.6f) {
        val w = window ?: run {
            val box = FrameLayout(sys.ui).apply {
                background = round(0xF0181C24.toInt(), dp(30).toFloat())
                setPadding(dp(24), dp(10), dp(24), dp(10))
                addView(text, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            }
            sys.open(Panel.Kind.TOAST, box, 520, 76, PanelGeometry(distance = 1.5f, width = 0.62f, aspect = 76f / 520f), visible = false)
                .also { win -> sys.gl { win.panel.grabbable = false; win.panel.resizable = false }; window = win }
        }
        text.text = message
        val q = sys.renderer.headPose
        val (yaw, pitch) = PanelGeometry.yawPitchOf(q.rotate(Vec3(0f, 0f, -1f)))
        sys.gl {
            val g = w.panel.target
            g.yaw = yaw; g.pitch = (pitch - 0.32f).coerceIn(-1.2f, 1f)
            w.panel.geometry.copyFrom(g)
            w.panel.visible = true
        }
        sys.main.removeCallbacks(hide)
        sys.main.postDelayed(hide, (seconds * 1000).toLong())
    }
}
