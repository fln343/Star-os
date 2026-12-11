package com.staros.vr.ui

import android.view.View
import com.staros.vr.R
import com.staros.vr.StarSystem
import com.staros.vr.VrWindow
import com.staros.vr.panel.Panel
import com.staros.vr.stream.AlvrHud
import com.staros.vr.stream.SteamVr

/**
 * SteamVR from the PC: the status, the phone's name and address for ALVR, start / stop, the
 * first-time steps and the controls. Opened from the SteamVR and Roblox VR tiles.
 */
class SteamVrWindow(private val sys: StarSystem, val roblox: Boolean) {
    private val ctx = sys.ui
    private val vr = sys.steamVr
    val window: VrWindow
    private val frame = WindowFrame(ctx, ctx.getString(if (roblox) R.string.roblox_tile else R.string.steamvr_title))
    private val status = ctx.label("", 24f, bold = true, lines = 0)
    private val name = ctx.label("", 18f, lines = 0)
    private val address = ctx.label("", 16f, Ui.TEXT2, lines = 0)
    private val problem = ctx.label("", 17f, Ui.DANGER, lines = 0)
    private val buttons = ctx.hbox(10)
    private val step3 = paragraph("")
    private val step4 = paragraph("")
    private val listener: () -> Unit = { refresh() }

    init {
        val handsRow = ctx.hbox(14) {
            addView(ctx.vbox(2) {
                addView(ctx.label(ctx.getString(R.string.steamvr_hands), 18f, bold = true))
                addView(ctx.label(ctx.getString(R.string.steamvr_hands_sub), 15f, Ui.TEXT2, lines = 0))
            }, lp(0, Ui.WRAP, 1f))
            addView(Toggle(ctx, sys.settings.steamVrHands) { on -> sys.settings.steamVrHands = on; vr.useHands = on })
        }
        val robloxPart = listOf(
            ctx.sectionTitle(ctx.getString(R.string.steamvr_roblox_title)),
            paragraph(ctx.getString(R.string.steamvr_roblox)),
        )
        val col = ctx.vbox(8) {
            addView(status)
            addView(name)
            addView(address)
            addView(problem)
            addView(buttons, lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(8) })
            addView(handsRow, lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(12) })
            // Opened from the Roblox VR tile: its steps come first.
            if (roblox) robloxPart.forEach { addView(it) }
            addView(ctx.sectionTitle(ctx.getString(R.string.steamvr_steps_title)))
            addView(paragraph(ctx.getString(R.string.steamvr_step1, SteamVr.ALVR_VERSION)))
            addView(paragraph(ctx.getString(R.string.steamvr_step2)))
            addView(step3)
            addView(step4)
            addView(paragraph(ctx.getString(R.string.steamvr_step5)))
            addView(paragraph(ctx.getString(R.string.steamvr_step6)))
            addView(ctx.sectionTitle(ctx.getString(R.string.steamvr_controls_title)))
            addView(paragraph(ctx.getString(R.string.steamvr_controls)))
            if (!roblox) robloxPart.forEach { addView(it) }
            addView(paragraph(ctx.getString(R.string.steamvr_limits), Ui.TEXT2), lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(16) })
        }
        col.setPadding(ctx.dp(28), ctx.dp(20), ctx.dp(28), ctx.dp(28))
        frame.content.addView(ctx.scroll(col))
        frame.setIcon(null)
        val geo = sys.inFront(1.5f, 640f / 900f, 1.9f)
        window = sys.open(Panel.Kind.WINDOW, frame, 900, 640, geo)
        window.frame = frame
        frame.curved = geo.curved
        frame.actions = window.actions()
        window.onClosed = { if (vr.onChange === listener) vr.onChange = null }
        sys.gl { sys.renderer.input.setFocused(window.panel) }
        // The sites' own icons (rule 2): never drawn by us.
        sys.icons.get(if (roblox) "roblox.com" else "store.steampowered.com") { b -> frame.setIcon(b) }
        vr.onChange = listener
        refresh()
    }

    private fun paragraph(text: String, color: Int = Ui.TEXT) = ctx.label(text, 17f, color, lines = 0)

    private fun refresh() {
        val h = vr.hud
        status.text = when (vr.state) {
            SteamVr.State.OFF -> ctx.getString(R.string.steamvr_state_off)
            SteamVr.State.STARTING -> ctx.getString(R.string.steamvr_state_starting)
            SteamVr.State.STREAMING -> ctx.getString(R.string.steamvr_status_streaming)
            SteamVr.State.ERROR -> ctx.getString(R.string.steamvr_state_error)
            SteamVr.State.WAITING -> when (h.status) {
                AlvrHud.Status.SEARCHING -> ctx.getString(R.string.steamvr_status_searching)
                AlvrHud.Status.CONNECTED -> ctx.getString(R.string.steamvr_status_connected)
                AlvrHud.Status.STARTING -> ctx.getString(R.string.steamvr_status_starting)
                AlvrHud.Status.RESTARTING -> ctx.getString(R.string.steamvr_status_restarting)
                AlvrHud.Status.DISCONNECTED -> ctx.getString(R.string.steamvr_status_disconnected)
                AlvrHud.Status.TIMEOUT -> ctx.getString(R.string.steamvr_status_timeout)
                AlvrHud.Status.NETWORK -> ctx.getString(R.string.steamvr_status_network)
                AlvrHud.Status.ERROR -> ctx.getString(R.string.steamvr_status_error, h.detail)
                AlvrHud.Status.OTHER -> h.detail.ifEmpty { ctx.getString(R.string.steamvr_status_searching) }
            }
        }
        status.setTextColor(when (vr.state) {
            SteamVr.State.STREAMING -> Ui.OK
            SteamVr.State.ERROR -> Ui.DANGER
            else -> Ui.TEXT
        })
        val known = vr.active && h.hostname.isNotEmpty()
        name.text = if (known) ctx.getString(R.string.steamvr_name, h.hostname) else ""
        address.text = if (known && h.ip.isNotEmpty()) ctx.getString(R.string.steamvr_ip, h.ip) else ""
        name.visibility = if (known) View.VISIBLE else View.GONE
        address.visibility = if (address.text.isEmpty()) View.GONE else View.VISIBLE
        val p = vr.problem
        problem.text = p ?: ""
        problem.visibility = if (p == null) View.GONE else View.VISIBLE
        step3.text = ctx.getString(R.string.steamvr_step3, h.hostname.ifEmpty { "…" })
        step4.text = ctx.getString(R.string.steamvr_step4, h.ip.ifEmpty { "…" })
        buttons.removeAllViews()
        when {
            vr.isStreaming -> {
                buttons.addView(ctx.pill(ctx.getString(R.string.steamvr_resume_game), Glyph.Kind.PLAY, primary = true) { vr.setMenu(false) })
                buttons.addView(ctx.pill(ctx.getString(R.string.dock_recenter), Glyph.Kind.RECENTER) { sys.recenter() })
                buttons.addView(ctx.pill(ctx.getString(R.string.steamvr_stop), Glyph.Kind.CLOSE) { vr.stop() })
            }
            vr.active -> buttons.addView(ctx.pill(ctx.getString(R.string.steamvr_stop), Glyph.Kind.CLOSE) { vr.stop() })
            else -> buttons.addView(ctx.pill(ctx.getString(R.string.steamvr_start), Glyph.Kind.PC, primary = true) { vr.start() })
        }
    }

    /** Brings the open window back in front of you and listening again. */
    fun bringToFront() {
        val g = sys.inFront(1.5f, 640f / 900f, 1.9f)
        g.width *= sys.uiScale
        window.gl { p -> p.target.copyFrom(g); p.visible = true; sys.renderer.input.setFocused(p) }
        vr.onChange = listener
        refresh()
    }
}
