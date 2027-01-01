package com.staros.vr.ui

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.graphics.drawable.GradientDrawable
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.staros.vr.R
import com.staros.vr.StarSystem
import com.staros.vr.data.HiddenTiles
import com.staros.vr.env.Environments
import com.staros.vr.vr.ViewerProfile
import kotlin.math.roundToInt

/** Quality presets for the "performance" section. */
object PerfPresets {
    data class Values(val renderScale: Float, val refresh120: Boolean, val sharpness: Int, val msaa: Int, val handRate: Int)

    val BATTERY = Values(0.75f, false, 1, 0, 15)
    val BALANCED = Values(1.0f, true, 2, 2, 30)
    val QUALITY = Values(1.25f, true, 3, 4, 30)

    fun of(id: String) = when (id) { "battery" -> BATTERY; "quality" -> QUALITY; else -> BALANCED }

    /** Writes a preset into the settings; returns the preset actually used ("auto" resolves to one). */
    fun applyTo(s: com.staros.vr.data.Settings, id: String, context: Context, gpu: String): String {
        val chosen = if (id == "auto") auto(context, gpu) else id
        val v = of(chosen)
        s.perfPreset = id
        s.renderScale = v.renderScale; s.refresh120 = v.refresh120; s.textSharpness = v.sharpness; s.msaa = v.msaa; s.handRate = v.handRate
        return chosen
    }

    /** Picks a preset from how strong the phone is (memory and GPU name). */
    fun auto(context: Context, gpu: String): String {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val gb = mi.totalMem / (1024f * 1024f * 1024f)
        return autoFor(gb, gpu)
    }

    fun autoFor(ramGb: Float, gpu: String): String {
        val g = gpu.lowercase()
        val adreno = Regex("adreno[^0-9]*([0-9]{3})").find(g)?.groupValues?.get(1)?.toIntOrNull()
        val mali = Regex("mali-g([0-9]{2,3})").find(g)?.groupValues?.get(1)?.toIntOrNull()
        val strongGpu = (adreno != null && adreno >= 640) || (mali != null && mali >= 77) || g.contains("xclipse") || g.contains("immortalis")
        val weakGpu = (adreno != null && adreno < 610) || (mali != null && mali < 57) || g.contains("powervr")
        return when {
            ramGb >= 7.5f && strongGpu -> "quality"
            ramGb < 3.5f || weakGpu -> "battery"
            else -> "balanced"
        }
    }
}

/**
 * Everything the person can change: the sections listed down one side, one section shown at a
 * time on the other (no long scroll through everything). Changes apply at once.
 */
class SettingsPage(private val sys: StarSystem) {
    private companion object { const val ON_WHITE = 0xFF15171D.toInt() }
    private val ctx = sys.ui
    private val s = sys.settings
    private val col = ctx.vbox(12)
    private val scroll: ScrollView = ctx.scroll(col).also { col.setPadding(ctx.dp(26), ctx.dp(24), ctx.dp(28), ctx.dp(28)) }
    private val side = ctx.vbox(4)
    /** As in the approved look: the list on the reading side under "الإعدادات", a soft line, the section. */
    val view: View = ctx.hbox(0) {
        gravity = Gravity.TOP
        addView(ctx.vbox(0) {
            setPadding(dp(20), dp(24), dp(20), dp(12))
            addView(ctx.label(ctx.getString(R.string.menu_settings), 28f, bold = true),
                lp(Ui.MATCH, Ui.WRAP) { marginStart = dp(10); bottomMargin = dp(14) })
            addView(ctx.scroll(side), lp(Ui.MATCH, 0, 1f))
        }, lp(dp(280), Ui.MATCH))
        addView(View(ctx).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00FFFFFF, 0x38FFFFFF, 0x38FFFFFF, 0x00FFFFFF))
        }, lp(dp(1), Ui.MATCH) { topMargin = dp(28); bottomMargin = dp(28) })
        addView(scroll, lp(0, Ui.MATCH, 1f))
    }
    private val live = ctx.label("", 16f, Ui.TEXT2)
    private var presetChoices: Choices? = null
    private val manual = ArrayList<() -> Unit>()
    /** A line of the side list: its words and icon turn dark on the white pill when chosen. */
    private class SideItem(val view: View, val text: TextView, val icon: ImageView, val glyph: Glyph.Kind)
    private val sideItems = ArrayList<SideItem>()
    private var current = 0

    private class Section(val title: Int, val glyph: Glyph.Kind, val build: () -> Unit)
    private val sections = listOf(
        Section(R.string.set_perf, Glyph.Kind.STAR) { perfSection() },
        Section(R.string.set_windows, Glyph.Kind.DESKTOP) { windowsSection() },
        Section(R.string.set_cinema, Glyph.Kind.CINEMA) { cinemaSection() },
        Section(R.string.set_viewer, Glyph.Kind.VR) { viewerSection() },
        Section(R.string.set_comfort, Glyph.Kind.SMILE) { comfortSection() },
        Section(R.string.set_room, Glyph.Kind.ROOM) { roomSection() },
        Section(R.string.set_input, Glyph.Kind.HAND) { inputSection() },
        Section(R.string.hidden_title, Glyph.Kind.HIDE) { hiddenSection() },
        Section(R.string.set_general, Glyph.Kind.GEAR) { generalSection() },
    )

    init {
        for ((i, sec) in sections.withIndex()) addSide(ctx.getString(sec.title), sec.glyph) { pick(i) }
        side.addView(View(ctx).apply { setBackgroundColor(0x24FFFFFF) }, lp(Ui.MATCH, ctx.dp(1)) { topMargin = ctx.dp(8); bottomMargin = ctx.dp(8) })
        addSide(ctx.getString(R.string.menu_about), Glyph.Kind.INFO) { sys.home.show(HomeWindow.Page.ABOUT) }
        pick(0)
    }

    private fun addSide(text: String, g: Glyph.Kind, onClick: () -> Unit) {
        val icon = ctx.glyphView(g, 22)
        val words = ctx.label(text, 17f, bold = true)
        val v = ctx.hbox(14) {
            setPadding(dp(18), 0, dp(18), 0)
            background = ctx.pressable(26f, normal = android.graphics.Color.TRANSPARENT, selected = 0xF7FFFFFF.toInt())
            isClickable = true; isFocusable = true
            contentDescription = text
            addView(icon)
            addView(words, lp(0, Ui.WRAP, 1f))
            setOnClickListener { onClick() }
        }
        sideItems.add(SideItem(v, words, icon, g))
        side.addView(v, lp(Ui.MATCH, ctx.dp(52)))
    }

    /** Shows one section (built fresh, so it always shows the settings as they are now). */
    private fun pick(i: Int) {
        current = i
        sideItems.forEachIndexed { k, it ->
            val on = k == i
            it.view.isSelected = on
            val c = if (on) ON_WHITE else Ui.TEXT
            it.text.setTextColor(c)
            it.icon.setImageDrawable(Glyph(it.glyph, c))
        }
        col.removeAllViews()
        manual.clear()
        presetChoices = null
        // The section's name with its icon, then its settings, each on its own glass card.
        col.addView(ctx.hbox(12) {
            setPadding(dp(4), 0, dp(4), dp(8))
            addView(ctx.glyphView(sections[i].glyph, 26))
            addView(ctx.label(ctx.getString(sections[i].title), 26f, bold = true))
        }, lp(Ui.MATCH, Ui.WRAP))
        sections[i].build()
        scroll.scrollTo(0, 0)
        col.alpha = 0f
        col.animate().alpha(1f).setDuration(180).start()
    }

    fun onShown() {}

    fun showSection(i: Int) = pick(i.coerceIn(0, sections.size - 1))

    init {
        live.every(1000, sys) {
            val t = sys.perf.temperatureC
            text = ctx.getString(R.string.set_live, sys.renderer.fps.roundToInt(), if (t > 0) "${t.roundToInt()}°" else "—")
            setTextColor(if (sys.perf.hot) Ui.DANGER else Ui.TEXT2)
        }
    }

    // ------------------------------------------------------------------ building blocks
    /** A group of settings; the section's own name is already at the top, other groups get a smaller one. */
    private fun card(title: Int, block: LinearLayout.() -> Unit) {
        if (title != sections[current].title) {
            col.addView(ctx.label(ctx.getString(title), 19f, bold = true).apply { setPadding(dp(6), dp(14), dp(6), dp(2)) })
        }
        col.addView(ctx.vbox(12) { block() }, lp(Ui.MATCH, Ui.WRAP))
    }

    /** One setting's glass card: a little lighter than the window, a thin light edge (the approved look). */
    private fun View.settingCard() {
        background = round(Ui.CARD, ctx.dp(24).toFloat(), ctx.dp(1), Ui.CARD_EDGE)
        setPadding(ctx.dp(24), ctx.dp(14), ctx.dp(24), ctx.dp(14))
    }

    private fun LinearLayout.row(title: Int, sub: Int? = null, control: View) {
        addView(ctx.hbox(16) {
            settingCard()
            minimumHeight = dp(78)
            addView(ctx.vbox(2) {
                addView(ctx.label(ctx.getString(title), 18f, bold = true))
                if (sub != null) addView(ctx.label(ctx.getString(sub), 14f, Ui.TEXT2, lines = 2))
            }, lp(0, Ui.WRAP, 1f))
            addView(control)
        }, lp(Ui.MATCH, Ui.WRAP))
    }

    /** A slider with its value written next to it. */
    private fun LinearLayout.sliderRow(title: Int, sub: Int?, min: Float, max: Float, step: Float, value: Float,
                                       fmt: (Float) -> String, onChange: (Float) -> Unit): (Float) -> Unit {
        val steps = ((max - min) / step).roundToInt()
        val text = ctx.label(fmt(value), 17f, bold = true, gravity = Gravity.CENTER)
        val bar = ctx.slider(steps, ((value - min) / step).roundToInt().coerceIn(0, steps)) {
            val v = min + it * step
            text.text = fmt(v)
            onChange(v)
        }
        addView(ctx.vbox {
            settingCard()
            addView(ctx.hbox(12) {
                addView(ctx.vbox(2) {
                    addView(ctx.label(ctx.getString(title), 18f, bold = true))
                    if (sub != null) addView(ctx.label(ctx.getString(sub), 14f, Ui.TEXT2, lines = 2))
                }, lp(0, Ui.WRAP, 1f))
                addView(text, lp(dp(84), Ui.WRAP))
            }, lp(Ui.MATCH, Ui.WRAP))
            addView(bar, lp(Ui.MATCH, Ui.WRAP))
        }, lp(Ui.MATCH, Ui.WRAP))
        return { v -> bar.progress = ((v - min) / step).roundToInt().coerceIn(0, steps); text.text = fmt(v) }
    }

    private fun toggle(on: Boolean, onChange: (Boolean) -> Unit) = Toggle(ctx, on, onChange)

    private fun choices(labels: List<Int>, selected: Int, onPick: (Int) -> Unit) =
        Choices(ctx, labels.map { ctx.getString(it) }, selected, onPick)

    private fun apply() = sys.applySettingsToRenderer()

    // ------------------------------------------------------------------ performance
    private fun perfSection() = card(R.string.set_perf) {
        // The live line is kept between visits: take it off the last visit's card first.
        (live.parent as? android.view.ViewGroup)?.removeView(live)
        addView(live, lp(Ui.MATCH, Ui.WRAP) { marginStart = dp(6); marginEnd = dp(6) })
        addView(ctx.hbox(12) {
            addView(ctx.pill(ctx.getString(R.string.set_perf_auto_now), Glyph.Kind.STAR, primary = true) { applyPreset("auto") })
            addView(ctx.label(ctx.getString(R.string.set_perf_auto_note), 15f, Ui.TEXT2, lines = 2), lp(0, Ui.WRAP, 1f))
        }, lp(Ui.MATCH, ctx.dp(64)))
        val ids = listOf("auto", "battery", "balanced", "quality", "custom")
        presetChoices = choices(listOf(R.string.set_perf_p_auto, R.string.set_perf_p_battery, R.string.set_perf_p_balanced,
            R.string.set_perf_p_quality, R.string.set_perf_p_custom), ids.indexOf(s.perfPreset).coerceAtLeast(0)) {
            if (ids[it] != "custom") applyPreset(ids[it]) else s.perfPreset = "custom"
        }
        row(R.string.set_perf_preset, null, presetChoices!!)

        val scaleSet = sliderRow(R.string.set_render_scale, R.string.set_render_scale_sub, 0.5f, 1.5f, 0.05f, s.renderScale,
            { "${(it * 100).roundToInt()}%" }) { s.renderScale = it; custom(); apply() }
        manual.add { scaleSet(s.renderScale) }

        val hz = toggle(s.refresh120) { s.refresh120 = it; custom(); sys.applyRefreshRate() }
        row(R.string.set_refresh, R.string.set_refresh_sub, hz)
        manual.add { hz.set(s.refresh120, false) }

        val sharp = choices(listOf(R.string.set_sharp_1, R.string.set_sharp_2, R.string.set_sharp_3), s.textSharpness - 1) {
            s.textSharpness = it + 1; custom(); apply()
        }
        row(R.string.set_sharpness, R.string.set_sharpness_sub, sharp)
        manual.add { sharp.pick(s.textSharpness - 1, false) }

        val msaaIds = listOf(0, 2, 4)
        val msaa = choices(listOf(R.string.set_off, R.string.set_msaa_2, R.string.set_msaa_4), msaaIds.indexOf(s.msaa).coerceAtLeast(0)) {
            s.msaa = msaaIds[it]; custom(); apply()
        }
        row(R.string.set_msaa, R.string.set_msaa_sub, msaa)
        manual.add { msaa.pick(msaaIds.indexOf(s.msaa).coerceAtLeast(0), false) }

        val rates = listOf(15, 30)
        val hand = choices(listOf(R.string.set_hand_15, R.string.set_hand_30), rates.indexOf(s.handRate).coerceAtLeast(1)) {
            s.handRate = rates[it]; custom(); sys.applyHands(ask = false)
        }
        row(R.string.set_hand_rate, R.string.set_hand_rate_sub, hand)
        manual.add { hand.pick(rates.indexOf(s.handRate).coerceAtLeast(1), false) }

        row(R.string.set_throttle, R.string.set_throttle_sub, toggle(s.autoThrottle) { s.autoThrottle = it })
        row(R.string.set_show_fps, null, toggle(s.showFps) { s.showFps = it; sys.dock.refresh() })
    }

    private fun custom() {
        if (s.perfPreset != "custom") { s.perfPreset = "custom"; presetChoices?.pick(4, false) }
    }

    fun applyPreset(id: String) {
        val chosen = PerfPresets.applyTo(s, id, sys.activity, sys.renderer.gpuName)
        apply(); sys.applyRefreshRate()
        presetChoices?.pick(listOf("auto", "battery", "balanced", "quality", "custom").indexOf(id), false)
        manual.forEach { it() }
        if (id == "auto") sys.toasts.show(ctx.getString(R.string.set_perf_auto_done, ctx.getString(when (chosen) {
            "battery" -> R.string.set_perf_p_battery; "quality" -> R.string.set_perf_p_quality; else -> R.string.set_perf_p_balanced
        })))
    }

    // ------------------------------------------------------------------ viewer
    private fun viewerSection() = card(R.string.set_viewer) {
        val presets = ViewerProfile.PRESETS
        val names = listOf(R.string.set_viewer_vrbox, R.string.set_viewer_cardboard)
        var k1Set: (Float) -> Unit = {}
        var lensSet: (Float) -> Unit = {}
        row(R.string.set_viewer_type, null, choices(names, presets.indexOfFirst { it.id == s.viewer }.coerceAtLeast(0)) {
            s.viewer = presets[it].id; s.resetViewerCalibration(); apply()
            k1Set(sys.renderSettings.profile.k1); lensSet(sys.renderSettings.profile.screenToLensMm)
        })
        sliderRow(R.string.set_ipd, R.string.set_ipd_sub, 52f, 75f, 0.5f, s.ipd, { "%.1f mm".format(java.util.Locale.US, it) }) {
            s.ipd = it; apply()
        }
        val p = sys.renderSettings.profile
        k1Set = sliderRow(R.string.set_k1, R.string.set_k1_sub, 0f, 0.6f, 0.01f, p.k1, { "%.2f".format(java.util.Locale.US, it) }) {
            s.k1 = it; apply()
        }
        lensSet = sliderRow(R.string.set_lens, R.string.set_lens_sub, 30f, 50f, 0.5f, p.screenToLensMm,
            { "%.1f mm".format(java.util.Locale.US, it) }) { s.screenToLens = it; apply() }
        addView(ctx.pill(ctx.getString(R.string.set_viewer_reset), Glyph.Kind.RELOAD) {
            s.resetViewerCalibration(); apply()
            k1Set(sys.renderSettings.profile.k1); lensSet(sys.renderSettings.profile.screenToLensMm)
        })
    }

    // ------------------------------------------------------------------ windows
    private fun windowsSection() = card(R.string.set_windows) {
        val sizes = listOf(0f, 1f, 1.3f, 1.6f)
        row(R.string.set_ui_size, R.string.set_ui_size_sub, choices(listOf(R.string.set_ui_auto, R.string.set_ui_normal, R.string.set_ui_large, R.string.set_ui_larger),
            sizes.indexOf(s.uiScale).coerceAtLeast(0)) { sys.setUiScale(sizes[it]) })
        row(R.string.set_curved_default, R.string.set_curved_default_sub, toggle(s.curvedByDefault) { s.curvedByDefault = it })
        sliderRow(R.string.set_curvature, R.string.set_curvature_sub, 0.2f, 1f, 0.05f, s.curvature, { "${(it * 100).roundToInt()}%" }) { c ->
            s.curvature = c
            sys.gl { sys.renderer.desktop.panels.filter { it.target.curved }.forEach { it.target.curvature = c } }
        }
        row(R.string.set_spatial, R.string.set_spatial_sub, toggle(s.spatialAudio) { s.spatialAudio = it })
        addView(ctx.label(ctx.getString(R.string.set_windows_note), 15f, Ui.TEXT2, lines = 4), lp(Ui.MATCH, Ui.WRAP))
    }

    /** A setting whose choices need the whole width: the name on top, the choices under it. */
    private fun LinearLayout.wideRow(title: Int, sub: Int?, control: View) {
        addView(ctx.vbox(8) {
            setPadding(0, dp(6), 0, dp(10))
            addView(ctx.label(ctx.getString(title), 17f))
            if (sub != null) addView(ctx.label(ctx.getString(sub), 15f, Ui.TEXT2, lines = 2))
            addView(control, lp(Ui.WRAP, Ui.WRAP))
        }, lp(Ui.MATCH, Ui.WRAP))
    }

    // ------------------------------------------------------------------ cinema
    private fun cinemaSection() = card(R.string.set_cinema) {
        wideRow(R.string.set_cinema_fs, R.string.set_cinema_fs_sub,
            choices(listOf(R.string.set_cinema_ask, R.string.set_cinema_go, R.string.set_cinema_stay), s.cinemaOnFullscreen.coerceIn(0, 2)) {
                s.cinemaOnFullscreen = it
            })
        val places = com.staros.vr.web.CinemaPlaces.CHOICES
        wideRow(R.string.set_cinema_place, R.string.set_cinema_place_sub,
            Choices(ctx, places.map { ctx.getString(Environments.byId(it).nameRes) },
                places.indexOf(com.staros.vr.web.CinemaPlaces.placeOrHall(s.cinemaPlace)).coerceAtLeast(0)) { s.cinemaPlace = places[it] })
        addView(ctx.label(ctx.getString(R.string.set_cinema_note), 15f, Ui.TEXT2, lines = 4), lp(Ui.MATCH, Ui.WRAP))
    }

    // ------------------------------------------------------------------ comfort
    private fun comfortSection() = card(R.string.set_comfort) {
        val turns = listOf(0, 15, 30, 45)
        row(R.string.set_snap, R.string.set_snap_sub, choices(listOf(R.string.set_off, R.string.set_snap_15, R.string.set_snap_30, R.string.set_snap_45),
            turns.indexOf(s.snapTurn).coerceAtLeast(0)) { s.snapTurn = turns[it] })
        sliderRow(R.string.set_vignette, R.string.set_vignette_sub, 0f, 0.6f, 0.05f, s.vignette, { "${(it * 100).roundToInt()}%" }) { s.vignette = it; apply() }
        sliderRow(R.string.set_brightness, null, 0.5f, 1.3f, 0.05f, s.brightness, { "${(it * 100).roundToInt()}%" }) { s.brightness = it; apply() }
        sliderRow(R.string.set_night, R.string.set_night_sub, 0f, 1f, 0.05f, s.nightShift, { "${(it * 100).roundToInt()}%" }) { s.nightShift = it; apply() }
        row(R.string.set_env_light, R.string.set_env_light_sub, toggle(s.envLight) { s.envLight = it; apply() })
    }

    // ------------------------------------------------------------------ walking and the real room
    private fun roomSection() = card(R.string.set_room) {
        val walk = toggle(s.sixDof) { on -> sys.setSixDof(on) }
        row(R.string.set_6dof, R.string.set_6dof_sub, walk)
        row(R.string.set_head_predict, R.string.set_head_predict_sub, toggle(s.headPredict) { s.headPredict = it; sys.applyHeadPredict() })
        val status = ctx.label("", 15f, Ui.TEXT2, lines = 3)
        addView(status, lp(Ui.MATCH, Ui.WRAP))
        val install = ctx.pill(ctx.getString(R.string.set_ar_install), Glyph.Kind.PLUS) { sys.installAr() }
        addView(install)
        status.every(1500, sys) {
            val st = sys.arStatus
            text = ctx.getString(when {
                st == com.staros.vr.vr.ArTracker.Status.UNSUPPORTED -> R.string.set_ar_unsupported
                st == com.staros.vr.vr.ArTracker.Status.NOT_INSTALLED -> R.string.set_ar_missing
                sys.arFailed -> R.string.set_ar_failed
                s.sixDof && sys.renderer.positionTracked -> R.string.set_ar_on
                s.sixDof -> R.string.set_ar_starting
                else -> R.string.set_ar_ready
            })
            install.visibility = if (st == com.staros.vr.vr.ArTracker.Status.NOT_INSTALLED) View.VISIBLE else View.GONE
            val usable = st == com.staros.vr.vr.ArTracker.Status.READY
            walk.isEnabled = usable; walk.alpha = if (usable) 1f else 0.4f
            if (walk.on != s.sixDof) walk.set(s.sixDof, false)
        }
        row(R.string.set_follow, R.string.set_follow_sub, toggle(s.windowsFollow) { s.windowsFollow = it; sys.renderer.windowsFollow = it })
        val turns = listOf(0, 90, 180, 270)
        wideRow(R.string.set_cam_turn, R.string.set_cam_turn_sub,
            Choices(ctx, listOf(ctx.getString(R.string.set_cam_turn_auto), "90°", "180°", "270°"),
                turns.indexOf(s.cameraTurn).coerceAtLeast(0)) { s.cameraTurn = turns[it]; sys.renderer.cameraTurn = turns[it] })
        row(R.string.set_boundary, R.string.set_boundary_sub, toggle(s.boundaryOn) { s.boundaryOn = it; sys.renderer.boundaryOn = it })
        sliderRow(R.string.set_boundary_size, null, 1f, 3f, 0.25f, s.boundaryRadius,
            { ctx.getString(R.string.set_metres, "%.2f".format(java.util.Locale.US, it)) }) { s.boundaryRadius = it; sys.renderer.boundaryRadius = it }
    }

    // ------------------------------------------------------------------ input
    private fun inputSection() = card(R.string.set_input) {
        val handsToggle = toggle(s.hands) { s.hands = it; sys.applyHands() }
        row(R.string.set_hands, R.string.set_hands_sub, handsToggle)
        val handState = ctx.label("", 15f, Ui.TEXT2, lines = 2)
        addView(handState, lp(Ui.MATCH, Ui.WRAP))
        handState.every(1500, sys) {
            text = ctx.getString(when {
                !s.hands -> R.string.hands_state_off
                !sys.camera.hasPermission() -> R.string.hands_state_no_camera
                sys.hands.error != null -> R.string.hands_state_failed
                sys.renderer.input.handsActive -> R.string.hands_state_seen
                else -> R.string.hands_state_looking
            })
        }
        // What is happening right now, in numbers, so a problem can be named (no guessing).
        val handDiag = ctx.label("", 14f, Ui.TEXT2, lines = 8)
        addView(handDiag, lp(Ui.MATCH, Ui.WRAP))
        var lastIn = sys.hands.picturesIn; var lastFound = sys.hands.handsFound; var lastT = android.os.SystemClock.uptimeMillis()
        handDiag.every(1500, sys) {
            val now = android.os.SystemClock.uptimeMillis()
            val secs = ((now - lastT) / 1000f).coerceAtLeast(0.5f)
            val pics = ((sys.hands.picturesIn - lastIn) / secs).roundToInt()
            val found = ((sys.hands.handsFound - lastFound) / secs).roundToInt()
            lastIn = sys.hands.picturesIn; lastFound = sys.hands.handsFound; lastT = now
            val src = ctx.getString(if (sys.handSource() == 0) R.string.hands_src_none else sys.handSourceText())
            val facing = ctx.getString(when (sys.openCameraFacing()) { 1 -> R.string.cam_facing_back; 0 -> R.string.cam_facing_front; else -> R.string.cam_facing_unknown })
            val chip = ctx.getString(if (sys.hands.usingGpu) R.string.hands_gpu else R.string.hands_cpu)
            val light = sys.hands.brightness
            text = listOfNotNull(
                ctx.getString(R.string.hands_diag, src, facing, pics, found, chip, light.coerceAtLeast(0)),
                com.staros.vr.input.HandMath.liftFor(light).takeIf { it > 1.05f }?.let { ctx.getString(R.string.hands_lift, String.format(java.util.Locale.US, "%.1f", it)) },
                sys.hands.farHands.takeIf { it > 0 }?.let { ctx.getString(R.string.hands_far, it.toInt()) },
                ctx.getString(R.string.walk_diag, ctx.getString(sys.walkingState())),
                sys.ar.sharedProblem?.let { ctx.getString(R.string.walk_shared_problem, it) },
                ctx.getString(R.string.hands_blocked).takeIf { com.staros.vr.input.HandMath.cameraBlocked(light, sys.hands.spread) && pics > 0 },
                sys.hands.error?.take(120),
            ).joinToString("\n")
        }
        recordRow()
        row(R.string.set_hand_style, null, choices(listOf(R.string.set_hand_ghost, R.string.set_hand_solid, R.string.set_hand_robot, R.string.set_hand_shadow, R.string.set_hand_real),
            s.handStyle.coerceIn(0, 4)) { s.handStyle = it; sys.renderer.handStyle = it })
        row(R.string.set_dwell, R.string.set_dwell_sub, toggle(s.dwell) { s.dwell = it })
        row(R.string.set_sounds, null, toggle(s.uiSounds) { s.uiSounds = it; sys.sounds.enabled = it })
        row(R.string.set_rumble, R.string.set_rumble_sub, toggle(s.padRumble) { s.padRumble = it })
        val times = listOf(0.8f, 1.3f, 2.0f)
        row(R.string.set_dwell_time, null, choices(listOf(R.string.set_dwell_fast, R.string.set_dwell_normal, R.string.set_dwell_slow),
            times.indexOfFirst { kotlin.math.abs(it - s.dwellSeconds) < 0.05f }.let { if (it < 0) 1 else it }) { s.dwellSeconds = times[it] })
    }

    /** "Record my hand": 20 seconds of its movement, as numbers, into the phone's Downloads. */
    private fun LinearLayout.recordRow() {
        val state = ctx.label("", 16f, Ui.ACCENT, bold = true, lines = 3)
        fun say(text: String) { state.text = text; state.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE }
        row(R.string.set_hand_record, R.string.set_hand_record_sub, ctx.pill(ctx.getString(R.string.set_hand_record_go), Glyph.Kind.PLAY) {
            sys.recordHands { say(it) }
        })
        addView(state, lp(Ui.MATCH, Ui.WRAP))
        say("")
    }

    // ------------------------------------------------------------------ general
    // ------------------------------------------------------------------ hidden
    /** What you took off the screens (hold an icon 5 seconds), each with "رجّعه". */
    private fun hiddenSection() = card(R.string.hidden_title) {
        val keys = s.hiddenAll.keys()
        addView(ctx.label(ctx.getString(if (keys.isEmpty()) R.string.hidden_empty else R.string.hidden_hint), 15f, Ui.TEXT2, lines = 2),
            lp(Ui.MATCH, Ui.WRAP) { marginStart = dp(6); marginEnd = dp(6) })
        if (keys.size > 1) addView(ctx.hbox {
            addView(ctx.pill(ctx.getString(R.string.hidden_restore_all), Glyph.Kind.RELOAD) {
                s.hiddenAll = HiddenTiles(emptySet(), emptySet()); hiddenChanged()
            }.apply { layoutParams = lp(Ui.WRAP, dp(48)) })
        }, lp(Ui.MATCH, Ui.WRAP))
        for (k in keys) {
            val info = sys.home.tileInfo(k)
            val icon = ctx.roundIcon().also { h ->
                if (info?.own != null) h.setRoundIcon(info.own)
                else {
                    h.setRoundPlaceholder()
                    info?.domain?.let { d -> sys.icons.get(d) { b -> if (b != null) h.setRoundIcon(b) } }
                }
            }
            addView(ctx.hbox(16) {
                settingCard()
                addView(icon, lp(dp(56), dp(56)))
                addView(ctx.label(info?.name ?: k.substringAfter(':'), 18f, bold = true), lp(0, Ui.WRAP, 1f))
                addView(ctx.pill(ctx.getString(R.string.hidden_restore), Glyph.Kind.RELOAD) {
                    s.hiddenAll = s.hiddenAll.restore(k); hiddenChanged()
                }.apply { layoutParams = lp(Ui.WRAP, dp(48)) })
            }, lp(Ui.MATCH, Ui.WRAP))
        }
    }

    private fun hiddenChanged() {
        sys.home.afterHiddenChanged()
        pick(current)
    }

    private fun generalSection() = card(R.string.set_general) {
        row(R.string.set_language, null, Choices(ctx, listOf("العربية", "English"), if (s.language == "ar") 0 else 1) {
            val lang = if (it == 0) "ar" else "en"
            if (lang != s.language) sys.changeLanguage(lang)
        })
        row(R.string.set_passthrough, R.string.set_passthrough_sub,
            ctx.pill(ctx.getString(R.string.env_home), Glyph.Kind.ROOM) { sys.setEnvironment(Environments.HOME.id) })
        row(R.string.set_phone_apps, R.string.set_phone_apps_sub, toggle(s.phoneApps) { s.phoneApps = it; sys.home.afterHiddenChanged() })
        row(R.string.set_keep_history, null, toggle(s.keepHistory) { s.keepHistory = it; if (!it) s.history = "" })
        row(R.string.set_clear_history, null, ctx.pill(ctx.getString(R.string.set_clear)) {
            s.history = ""
            android.webkit.CookieManager.getInstance().removeAllCookies(null)
            android.webkit.WebStorage.getInstance().deleteAllData()
            sys.toasts.show(ctx.getString(R.string.set_cleared))
        })
        row(R.string.set_launcher, R.string.set_launcher_sub, ctx.pill(ctx.getString(R.string.set_open)) {
            try { sys.activity.startActivity(Intent(android.provider.Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            catch (_: Throwable) { sys.toasts.show(ctx.getString(R.string.set_launcher_missing)) }
        })
        row(R.string.set_forget_recent, R.string.set_forget_recent_sub, ctx.pill(ctx.getString(R.string.set_clear)) {
            s.recentApps = ""; s.recentEmoji = ""
            sys.toasts.show(ctx.getString(R.string.set_cleared))
        })
        row(R.string.set_tutorial, null, ctx.pill(ctx.getString(R.string.set_tutorial_play), Glyph.Kind.PLAY) { sys.startTutorial() })
        row(R.string.set_robot_blood, R.string.set_robot_blood_sub, toggle(s.robotBlood) { s.robotBlood = it; sys.tutorial?.setBlood(it); sys.robotGame?.setBlood(it) })
    }
}

/** Live text that keeps itself up to date while visible. */
internal fun TextView.every(ms: Long, sys: StarSystem, update: TextView.() -> Unit) {
    val r = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            update(); sys.main.postDelayed(this, ms)
        }
    }
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) { sys.main.removeCallbacks(r); sys.main.post(r) }
        override fun onViewDetachedFromWindow(v: View) { sys.main.removeCallbacks(r) }
    })
}
