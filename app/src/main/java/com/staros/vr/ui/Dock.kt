package com.staros.vr.ui

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.staros.vr.R
import com.staros.vr.StarSystem
import com.staros.vr.VrWindow
import com.staros.vr.env.Environments
import com.staros.vr.panel.Panel
import com.staros.vr.panel.PanelGeometry
import com.staros.vr.panel.frost
import com.staros.vr.web.WebCatalog

/**
 * The dock under the home window: one curved strip of frosted glass that bends around you, with
 * the places to go (home, apps, watch, play, Xbox, VR, places, settings), each a circle with its
 * name under it; the page you are on is a white circle. A round "new screen" button sits on one
 * side; "tools" (keyboard, your room, arrange, recenter, screenshot) comes in on the other while
 * you point at the dock: tools swap the strip's buttons in place, and "back" swaps them back.
 */
class Dock(private val sys: StarSystem) {
    private val ctx = sys.ui
    val window: VrWindow
    private enum class Go { HOME, APPS, WATCH, PLAY, XBOX, VR, PLACES, SETTINGS }
    private val items = LinkedHashMap<Go, LinearLayout>()
    private val nav = ctx.hbox(4) { gravity = Gravity.CENTER }
    private val tools = ctx.hbox(4) { gravity = Gravity.CENTER; visibility = View.GONE }
    private val room: LinearLayout
    private val toolsBtn: FrameLayout
    private val hideTools = Runnable {
        if (tools.visibility == View.VISIBLE) return@Runnable
        toolsBtn.animate().alpha(0f).setDuration(220).withEndAction { toolsBtn.visibility = View.INVISIBLE }.start()
    }

    init {
        item(nav, Go.HOME, Glyph.Kind.HOME, R.string.dock_home) { sys.showHome(HomeWindow.Page.HOME) }
        item(nav, Go.APPS, Glyph.Kind.GRID, R.string.dock_apps) { sys.showHome(HomeWindow.Page.LIBRARY) }
        item(nav, Go.WATCH, Glyph.Kind.FILM, R.string.tab_watch) { sys.bringHome(); sys.home.showSection(HomeWindow.Section.WATCH) }
        item(nav, Go.PLAY, Glyph.Kind.GAMEPAD, R.string.tab_play) { sys.bringHome(); sys.home.showSection(HomeWindow.Section.PLAY) }
        item(nav, Go.XBOX, Glyph.Kind.CLOUD, R.string.dock_xbox) { WebCatalog.byId("xbox")?.let { sys.openWebApp(it) } }
        item(nav, Go.VR, Glyph.Kind.VR, R.string.dock_vr) { sys.showHome(HomeWindow.Page.STARVR) }
        item(nav, Go.PLACES, Glyph.Kind.PLACE, R.string.menu_places) { sys.showHome(HomeWindow.Page.PLACES) }
        item(nav, Go.SETTINGS, Glyph.Kind.GEAR, R.string.menu_settings) { sys.showHome(HomeWindow.Page.SETTINGS) }

        item(tools, null, Glyph.Kind.BACK, R.string.dock_back) { showTools(false) }
        item(tools, null, Glyph.Kind.KEYBOARD, R.string.dock_keyboard) { sys.toggleKeyboard() }
        room = item(tools, null, Glyph.Kind.ROOM, R.string.dock_room) { sys.togglePassthrough() }
        item(tools, null, Glyph.Kind.TABS, R.string.dock_arrange) { sys.arrangeWindows() }
        item(tools, null, Glyph.Kind.RECENTER, R.string.dock_recenter) { sys.recenter() }
        item(tools, null, Glyph.Kind.CAMERA, R.string.dock_screenshot) { sys.screenshot() }
        item(tools, null, Glyph.Kind.GLOBE, R.string.web_browser) { sys.openBrowser() }

        val strip = FrameLayout(ctx).apply {
            background = ctx.glass(52f)
            frost(dp(52).toFloat())
            setPadding(dp(18), 0, dp(18), 0)
            addView(nav, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            addView(tools, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        }
        toolsBtn = side(Glyph.Kind.MORE, R.string.dock_tools) { showTools(tools.visibility != View.VISIBLE) }.apply {
            alpha = 0f; visibility = View.INVISIBLE
        }
        val row = object : LinearLayout(ctx) {
            // "Tools" comes in while you point at the dock (the approved look has only the
            // new-screen circle), and goes away a moment after.
            override fun dispatchHoverEvent(event: android.view.MotionEvent): Boolean {
                removeCallbacks(hideTools)
                if (event.actionMasked == android.view.MotionEvent.ACTION_HOVER_EXIT) postDelayed(hideTools, 1500)
                else if (toolsBtn.visibility != View.VISIBLE) {
                    toolsBtn.animate().cancel(); toolsBtn.visibility = View.VISIBLE
                    toolsBtn.animate().alpha(1f).setDuration(160).start()
                }
                return super.dispatchHoverEvent(event)
            }
        }.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            // As in the approved look: the new-screen circle at the dock's end (left in Arabic),
            // "tools" at its start, shown only while you point at the dock.
            addView(toolsBtn, lp(dp(96), dp(96)))
            addView(strip, lp(0, dp(112), 1f) { marginStart = dp(16); marginEnd = dp(16) })
            addView(side(Glyph.Kind.NEW_SCREEN, R.string.quick_new_screen) { sys.newScreen() }, lp(dp(96), dp(96)))
        }
        // Curved: the strip bends around you like the windows do.
        window = sys.open(Panel.Kind.DOCK, row, 1180, 120,
            PanelGeometry(yaw = 0f, pitch = PITCH, distance = DISTANCE, width = WIDTH, aspect = 120f / 1180f, curved = true, curvature = 0.9f),
            visible = false)
        sys.home.onPageChanged = { refresh() }
        refresh()
    }

    /** A circle with a glyph and the name under it. */
    private fun item(into: LinearLayout, go: Go?, g: Glyph.Kind, label: Int, onClick: () -> Unit): LinearLayout {
        val circle = ctx.roundIcon().apply {
            background = round(android.graphics.Color.TRANSPARENT, 9999f)
            foreground = null
            (getChildAt(0) as android.widget.ImageView).apply {
                setImageDrawable(Glyph(g))
                val p = ctx.dp(14.5f); setPadding(p, p, p, p)
            }
        }
        val v = ctx.vbox(2) {
            gravity = Gravity.CENTER
            background = ctx.pressable(24f, normal = android.graphics.Color.TRANSPARENT, selected = android.graphics.Color.TRANSPARENT)
            isClickable = true; isFocusable = true
            contentDescription = ctx.getString(label)
            addView(circle, lp(dp(58), dp(58)))
            addView(ctx.label(ctx.getString(label), 16f, bold = true, lines = 1, gravity = Gravity.CENTER), lp(Ui.MATCH, Ui.WRAP))
            setOnClickListener { onClick() }
        }
        into.addView(v, lp(0, Ui.MATCH, 1f))
        if (go != null) items[go] = v
        return v
    }

    private fun circleOf(v: LinearLayout) = v.getChildAt(0) as FrameLayout

    /** The round buttons on the dock's two sides. */
    private fun side(g: Glyph.Kind, label: Int, onClick: () -> Unit) = FrameLayout(ctx).apply {
        background = ctx.pressable(48f, normal = Ui.GLASS, hover = Ui.CARD_PRESS)
        foreground = round(android.graphics.Color.TRANSPARENT, ctx.dp(48).toFloat(), ctx.dp(1), Ui.GLASS_EDGE)
        frost(ctx.dp(48).toFloat())
        isClickable = true; isFocusable = true
        contentDescription = ctx.getString(label)
        addView(ctx.glyphView(g, 34), FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
        setOnClickListener { onClick() }
    }

    private fun showTools(on: Boolean) {
        val (inV, outV) = if (on) tools to nav else nav to tools
        if (inV.visibility == View.VISIBLE) return
        outV.animate().alpha(0f).translationY(ctx.dp(10).toFloat()).setDuration(140).withEndAction {
            outV.visibility = View.GONE
            inV.alpha = 0f; inV.translationY = ctx.dp(10).toFloat(); inV.visibility = View.VISIBLE
            inV.animate().alpha(1f).translationY(0f).setDuration(180).start()
        }.start()
    }

    /** Which page is lit (white circle), and whether "your room" is on. */
    fun refresh() {
        val home = sys.home
        val at: Go? = when (home.page) {
            HomeWindow.Page.HOME -> Go.HOME
            HomeWindow.Page.LIBRARY -> when (home.section) {
                HomeWindow.Section.WATCH -> Go.WATCH
                HomeWindow.Section.PLAY -> Go.PLAY
                else -> Go.APPS
            }
            HomeWindow.Page.STARVR -> Go.VR
            HomeWindow.Page.PLACES -> Go.PLACES
            HomeWindow.Page.SETTINGS, HomeWindow.Page.ABOUT -> Go.SETTINGS
            HomeWindow.Page.WEB -> Go.APPS
        }
        for ((go, v) in items) {
            val on = go == at
            val circle = circleOf(v)
            circle.background = round(if (on) 0xF2FFFFFF.toInt() else android.graphics.Color.TRANSPARENT, 9999f)
            (circle.getChildAt(0) as android.widget.ImageView).setImageDrawable(Glyph(glyphOf(go), if (on) Ui.INK else Ui.TEXT))
        }
        room.isSelected = sys.currentEnvironment == Environments.HOME.id
        circleOf(room).background = round(if (room.isSelected) 0xF2FFFFFF.toInt() else android.graphics.Color.TRANSPARENT, 9999f)
        (circleOf(room).getChildAt(0) as android.widget.ImageView).setImageDrawable(Glyph(Glyph.Kind.ROOM, if (room.isSelected) Ui.INK else Ui.TEXT))
        home.refreshStatus()
    }

    private fun glyphOf(go: Go) = when (go) {
        Go.HOME -> Glyph.Kind.HOME; Go.APPS -> Glyph.Kind.GRID; Go.WATCH -> Glyph.Kind.FILM; Go.PLAY -> Glyph.Kind.GAMEPAD
        Go.XBOX -> Glyph.Kind.CLOUD; Go.VR -> Glyph.Kind.VR; Go.PLACES -> Glyph.Kind.PLACE; Go.SETTINGS -> Glyph.Kind.GEAR
    }

    companion object {
        const val PITCH = -0.5f
        /** Within reach of a hand (was 1.7 m). */
        /** Within reach, below the home, to touch (as big to the eye as before). */
        const val DISTANCE = 0.5f
        const val WIDTH = 0.44f

        /**
         * Where the dock waits while a film plays on a screen at [screenYaw]: about 60° to your left,
         * low and smaller, still in reach of your hand. Yaw, pitch, distance, width.
         */
        fun besideFilm(screenYaw: Float) = Aside(screenYaw + 1.05f, -0.42f, 0.45f, 0.36f)
    }

    data class Aside(val yaw: Float, val pitch: Float, val distance: Float, val width: Float)
}
