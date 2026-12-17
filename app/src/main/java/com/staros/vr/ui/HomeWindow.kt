package com.staros.vr.ui

import com.staros.vr.data.HiddenTiles
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.text.format.DateFormat
import android.widget.TextView
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.staros.vr.BuildConfig
import com.staros.vr.R
import com.staros.vr.StarSystem
import com.staros.vr.VrWindow
import com.staros.vr.apps.AppEntry
import com.staros.vr.apps.RecentApps
import com.staros.vr.env.EnvKind
import com.staros.vr.env.Environments
import com.staros.vr.env.PhotoPlace
import com.staros.vr.panel.Panel
import com.staros.vr.panel.PanelGeometry
import com.staros.vr.panel.frost
import com.staros.vr.web.WebApp
import com.staros.vr.web.WebCatalog
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The main Star OS window, in the look the owner chose: one glass window, no side menu (the dock
 * under it changes the page). Home: a greeting with the clock and the phone's status, "pick up
 * where you left off", the device, the place, and suggested apps. Apps: watch, play, social, your
 * sites, then the phone's own apps, mirrored live. Places, Star VR, settings and about are pages
 * of the same window. Every app and site shows its real icon, in a circle.
 */
class HomeWindow(private val sys: StarSystem) {
    private val ctx = sys.ui
    private val lang = sys.settings.language
    /** The app's language (the date is written in it). */
    private val locale: Locale = ctx.resources.configuration.locales[0]
    val window: VrWindow
    private val frame: WindowFrame
    /** The whole window: the clock and the phone's status float above the glass, as in the approved look. */
    private val root = FrameLayout(ctx)
    private val pageHost = FrameLayout(ctx)
    /** Pages you came through, so «رجوع» takes you back one step at a time (the home is where it ends). */
    private val history = ArrayList<Page>()
    /** «رجوع», above the window: on every page but the home. */
    private val backPill: View = ctx.pill(ctx.getString(R.string.web_back), Glyph.Kind.BACK) { back() }.apply { visibility = View.GONE }

    private val pages = HashMap<Page, View>()
    var page = Page.HOME
        private set
    /** The section of the apps page the dock asked for (watch, play), or null. */
    var section: Section? = null
        private set
    /** The dock lights up where you are. */
    var onPageChanged: (() -> Unit)? = null
    private var searchField: InputField? = null
    private var libraryFilter = 0
    private var libraryQuery = ""
    private var libraryTabs: Choices? = null
    private var libraryScroll: ScrollView? = null
    private val sections = HashMap<Section, Sec>()
    private var libraryNone: View? = null
    private val thumbs = Executors.newSingleThreadExecutor()
    private var starVr: StarVrPage? = null
    private var overlay: View? = null
    private var glassAnim: android.animation.ValueAnimator? = null

    enum class Page { HOME, LIBRARY, STARVR, WEB, PLACES, SETTINGS, ABOUT }
    enum class Section { WATCH, PLAY, SOCIAL, SITES, PHONE }
    /** A section of the apps page; [allText] is its "الكل / أقل" link. */
    private class Sec(val box: View, val grid: TileGrid, val allText: TextView?) { var more = false }
    /** Sections opened with "الكل" (they show every app, not just the first row). */
    private val expanded = HashSet<Section>()

    // Declared before init: Kotlin initialises properties in source order, and init already uses these.
    private val clock = ctx.label("", 54f, bold = true, gravity = Gravity.CENTER).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR; textDirection = View.TEXT_DIRECTION_LTR
        includeFontPadding = false
        strongShadow()
    }
    private val date = ctx.label("", 15f, bold = true, gravity = Gravity.CENTER).apply { alpha = 0.95f; strongShadow() }
    private val greeting = ctx.label("", 26f, bold = true)
    private val statusWifi = ctx.glyphView(Glyph.Kind.WIFI, 24)
    private val statusPad = ctx.glyphView(Glyph.Kind.GAMEPAD, 24)
    private val statusFps = ctx.label("", 17f, bold = true)
    private val statusBattery = ctx.label("", 20f, bold = true)
    private val continueBox = ctx.vbox(12)
    private val ring = BatteryRing(ctx)
    private val ringPercent = ctx.label("", 24f, bold = true, gravity = Gravity.CENTER).apply { includeFontPadding = false }
    private val ringSub = ctx.label("", 12f, bold = true, gravity = Gravity.CENTER).apply { alpha = 0.9f; includeFontPadding = false }
    private val padRow = ctx.label("", 13.5f, bold = true)
    private val handsRow = ctx.label("", 13.5f, bold = true)
    /** "All the apps on your phone…": only while they are shown. */
    private var libNote: android.widget.TextView? = null
    private val netRow = ctx.label("", 13.5f, bold = true)
    private val placeImg = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val placeName = ctx.label("", 15f, bold = true)
    private val suggestGrid by lazy { TileGrid(ctx, 8, 0, 104, 110) }
    /** Hold an icon 5 seconds: they all jiggle with a minus, and pressing one asks before taking it off. */
    private val edit = EditMode(ctx) { on -> editChanged(on) }
    /** Where the clock is while editing: what to do, and "تم". */
    private val editBar = ctx.hbox(16) {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(26), 0, dp(10), 0)
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x47FFFFFF, 0x24FFFFFF)).apply {
            cornerRadius = dp(32).toFloat(); setStroke(dp(1), Ui.GLASS_EDGE)
        }
        frost(dp(32).toFloat())
        visibility = View.GONE
        addView(ctx.label(ctx.getString(R.string.edit_hint), 17f, bold = true))
        addView(ctx.pill(ctx.getString(R.string.edit_done), Glyph.Kind.CHECK, primary = true) { edit.stop() }.apply {
            layoutParams = LinearLayout.LayoutParams(Ui.WRAP, dp(48))
        })
    }
    private lateinit var clockBox: View
    /** The websites page's sections, filled by [fillWeb]. */
    private var webCol: LinearLayout? = null

    init {
        frame = WindowFrame(ctx, ctx.getString(R.string.app_name), closable = false)
        frame.content.addView(pageHost, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        clockBox = ctx.vbox(4) {
            gravity = Gravity.CENTER_HORIZONTAL
            // WRAP, not the column's default MATCH: a wider time ("9:59" to "10:00") must widen the column.
            addView(clock, lp(Ui.WRAP, Ui.WRAP))
            addView(date, lp(Ui.WRAP, Ui.WRAP))
        }
        root.addView(clockBox, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = ctx.dp(14) })
        root.addView(editBar, FrameLayout.LayoutParams(Ui.WRAP, ctx.dp(64), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = ctx.dp(24) })
        root.addView(statusPill(), FrameLayout.LayoutParams(Ui.WRAP, ctx.dp(56), Gravity.TOP or Gravity.RIGHT).apply { topMargin = ctx.dp(20) })
        root.addView(backPill, leftTop(ctx.dp(56), ctx.dp(20), ctx.dp(24)))
        root.addView(frame, FrameLayout.LayoutParams(ctx.dp(WIN_W), ctx.dp(HOME_H + WindowFrame.BAR_DP),
            Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = ctx.dp(WIN_TOP) })
        window = sys.open(Panel.Kind.HOME, root, PANEL_W, PANEL_H,
            PanelGeometry(yaw = 0f, pitch = -0.02f, distance = DISTANCE, width = WIDTH_M * PANEL_W / WIN_W, aspect = PANEL_H.toFloat() / PANEL_W,
                curved = sys.settings.curvedByDefault, curvature = sys.settings.curvature), visible = false)
        window.frame = frame
        frame.curved = sys.settings.curvedByDefault
        frame.actions = window.actions(onClose = {})
        clock.every(15_000, sys) { tickClock(); refreshStatus() }
        show(Page.HOME)
        sys.apps.listen { refreshApps() }
        sys.apps.start()
    }

    /** Above the window on the left in every language (the phone's status is on the right). */
    @android.annotation.SuppressLint("RtlHardcoded")
    private fun leftTop(height: Int, top: Int, left: Int) =
        FrameLayout.LayoutParams(Ui.WRAP, height, Gravity.TOP or Gravity.LEFT).apply { topMargin = top; leftMargin = left }

    /** The glass pill with the network and the battery (top right, above the window). */
    private fun statusPill() = ctx.hbox(18) {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        setPadding(dp(24), 0, dp(24), 0)
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x42FFFFFF, 0x1FFFFFFF)).apply {
            cornerRadius = dp(28).toFloat(); setStroke(dp(1), Ui.GLASS_EDGE)
        }
        frost(dp(28).toFloat())
        addView(statusFps)
        addView(statusPad)
        addView(statusWifi)
        addView(ctx.hbox(8) {
            addView(ctx.glyphView(Glyph.Kind.BATTERY, 26))
            addView(statusBattery)
        })
    }

    private fun TextView.strongShadow() = setShadowLayer(ctx.dp(6).toFloat(), 0f, ctx.dp(1).toFloat(), 0xC0000000.toInt())

    /** The Star VR intro has faded: play the page's own entrance now that it can be seen. */
    fun starVrRevealed() {
        if (page == Page.STARVR) starVr?.onShown()
    }

    fun show(p: Page) = show(p, remember = true)

    private fun show(p: Page, remember: Boolean) {
        if (p == Page.HOME) history.clear()
        else if (remember && p != page) { history.add(page); while (history.size > MAX_HISTORY) history.removeAt(0) }
        backPill.visibility = if (p == Page.HOME) View.GONE else View.VISIBLE
        val enteringVr = p == Page.STARVR && page != Page.STARVR
        // Another page: editing ends, and a question or sheet left open goes with it.
        if (p != page) { edit.stop(); closeOverlay() }
        page = p
        if (p != Page.LIBRARY) section = null
        val v = pages.getOrPut(p) { build(p) }
        if (pageHost.getChildAt(0) !== v) {
            pageHost.removeAllViews()
            pageHost.addView(v, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            // A short fade and rise, so changing pages feels like one smooth move.
            v.alpha = 0f; v.translationY = ctx.dp(14).toFloat()
            v.animate().alpha(1f).translationY(0f).setDuration(220).start()
        }
        glassHeight(if (p == Page.HOME) HOME_H else PAGE_H)
        if (p == Page.HOME) refreshHome()
        if (p == Page.STARVR) starVr?.onShown()
        if (enteringVr) sys.playStarVrIntro()
        if (p == Page.SETTINGS) (v.tag as? SettingsPage)?.onShown()
        onPageChanged?.invoke()
    }

    /** The home is shorter than the other pages (as in the approved look): the glass grows or shrinks smoothly. */
    private fun glassHeight(dpH: Int) {
        val lp = frame.layoutParams ?: return
        val to = ctx.dp(dpH + WindowFrame.BAR_DP)
        if (lp.height == to) return
        glassAnim?.cancel()
        if (!frame.isAttachedToWindow) { lp.height = to; frame.layoutParams = lp; return }
        glassAnim = android.animation.ValueAnimator.ofInt(lp.height, to).apply {
            duration = 260
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { a -> lp.height = a.animatedValue as Int; frame.layoutParams = lp }
            start()
        }
    }

    /** The apps page, scrolled to one of its sections (the dock's "شاهد" and "العب"). */
    fun showSection(s: Section) {
        show(Page.LIBRARY)
        section = s
        onPageChanged?.invoke()
        val box = sections[s]?.box ?: return
        libraryScroll?.post { libraryScroll?.smoothScrollTo(0, (box.top - ctx.dp(8)).coerceAtLeast(0)) }
    }

    /** One step back: the page you were on before this one (the home in the end). */
    fun back() {
        if (page == Page.HOME) return
        val prev = if (history.isEmpty()) Page.HOME else history.removeAt(history.size - 1)
        show(if (prev == page) Page.HOME else prev, remember = false)
    }

    fun focusSearch() { show(Page.LIBRARY); searchField?.activate() }

    /** The phone's games (Star VR's "VR games" card): the apps page on its phone section, games only. */
    fun showGames() {
        show(Page.LIBRARY)
        if (!sys.settings.phoneApps) { showSection(Section.PLAY); return }
        libraryTabs?.pick(1, notify = true)
        showSection(Section.PHONE)
    }

    /** A game was played or the list cleared: the play section and Star VR show it. */
    fun onGamesChanged() {
        if (pages.containsKey(Page.LIBRARY)) fillLibrary()
        starVr?.refreshGames()
    }

    /** Something was opened: "كمّل من حيث وقفت" follows. */
    fun onRecentChanged() { if (page == Page.HOME) fillContinue() }

    /** The place changed (the home's place card). */
    fun onPlaceChanged() { if (page == Page.HOME) updatePlace() }

    /** "صورتك" was set or changed: the places page shows its card. */
    fun onPlacesChanged() {
        pages.remove(Page.PLACES)
        if (page == Page.PLACES) show(Page.PLACES)
    }

    /** A site was added to or removed from "مواقعك". */
    fun onSitesChanged() {
        pages.remove(Page.WEB)
        if (page == Page.WEB) show(Page.WEB)
        if (pages.containsKey(Page.LIBRARY)) fillLibrary()
    }

    private fun build(p: Page): View = when (p) {
        Page.HOME -> buildHome()
        Page.LIBRARY -> buildLibrary()
        Page.STARVR -> StarVrPage(sys) { showGames() }.also { starVr = it }.view
        Page.WEB -> titled(R.string.menu_web, buildWeb(),
            glassPill(ctx.getString(R.string.web_browser), Glyph.Kind.GLOBE) { sys.openBrowser() }.apply { layoutParams = lp(Ui.WRAP, ctx.dp(44)) })
        Page.PLACES -> titled(R.string.menu_places, buildPlaces())
        Page.SETTINGS -> SettingsPage(sys).let { s -> s.view.also { it.tag = s } }
        Page.ABOUT -> titled(R.string.menu_about, buildAbout())
    }

    private fun pagePadding(v: View): ScrollView = ctx.scroll(v).also { v.setPadding(ctx.dp(28), ctx.dp(4), ctx.dp(28), ctx.dp(24)) }

    /** A page's name on top (on the reading side), the page under it. */
    private fun titled(title: Int, body: View, end: View? = null): View = ctx.vbox {
        addView(ctx.hbox(12) {
            setPadding(dp(28), dp(22), dp(28), dp(8))
            addView(ctx.label(ctx.getString(title), 26f, bold = true), lp(0, Ui.WRAP, 1f))
            if (end != null) addView(end)
        }, lp(Ui.MATCH, Ui.WRAP))
        addView(body, lp(Ui.MATCH, 0, 1f))
    }

    // ---------------------------------------------------------------- home page

    /** A card on the glass: a little lighter, a thin light edge (the approved look). */
    private fun plat(padTop: Int = 18, padBottom: Int = 18, block: LinearLayout.() -> Unit): LinearLayout = ctx.vbox(12) {
        background = round(Ui.CARD, ctx.dp(28).toFloat(), ctx.dp(1), Ui.CARD_EDGE)
        setPadding(dp(22), dp(padTop), dp(22), dp(padBottom))
        block()
    }

    /** A card's title: a small line icon and bold words, and an optional link at the far end. */
    private fun head(g: Glyph.Kind, text: Int, end: View? = null) = ctx.hbox(9) {
        addView(ctx.glyphView(g, 20))
        addView(ctx.label(ctx.getString(text), 18f, bold = true), lp(0, Ui.WRAP, 1f))
        if (end != null) addView(end)
    }

    /** "كل التطبيقات ‹": bold words and a chevron that points the way you read. */
    private fun link(text: String, sp: Float = 14f, onClick: () -> Unit) = ctx.hbox(4) {
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = ctx.pressable(14f, normal = android.graphics.Color.TRANSPARENT)
        isClickable = true; isFocusable = true
        contentDescription = text
        alpha = 0.92f
        addView(ctx.label(text, sp, bold = true))
        addView(ctx.glyphView(Glyph.Kind.NEXT, sp.toInt()))
        setOnClickListener { onClick() }
    }

    private fun buildHome(): View {
        val cont = plat {
            addView(head(Glyph.Kind.PLAY, R.string.home_continue))
            addView(continueBox, lp(Ui.MATCH, 0, 1f))
        }
        fun statusLine(g: Glyph.Kind, text: View) = ctx.hbox(7) {
            addView(ctx.glyphView(g, 17))
            addView(text)
        }
        val device = plat {
            addView(head(Glyph.Kind.BATTERY, R.string.home_device))
            addView(ctx.hbox(14) {
                gravity = Gravity.CENTER_VERTICAL
                addView(FrameLayout(ctx).apply {
                    addView(ring, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
                    addView(ctx.vbox(2) {
                        gravity = Gravity.CENTER
                        addView(ringPercent.apply { layoutDirection = View.LAYOUT_DIRECTION_LTR; textDirection = View.TEXT_DIRECTION_LTR },
                            lp(Ui.WRAP, Ui.WRAP))
                        addView(ringSub, lp(Ui.WRAP, Ui.WRAP))
                    }, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
                }, lp(dp(98), dp(98)))
                addView(ctx.vbox(9) {
                    addView(statusLine(Glyph.Kind.GAMEPAD, padRow))
                    addView(statusLine(Glyph.Kind.HAND, handsRow))
                    addView(statusLine(Glyph.Kind.WIFI, netRow))
                }, lp(0, Ui.WRAP, 1f))
            }, lp(Ui.MATCH, 0, 1f))
        }
        val place = plat {
            addView(head(Glyph.Kind.PLACE, R.string.home_place_title))
            addView(FrameLayout(ctx).apply {
                background = round(0x22FFFFFF, ctx.dp(18).toFloat())
                foreground = round(android.graphics.Color.TRANSPARENT, ctx.dp(18).toFloat(), ctx.dp(1), 0x66FFFFFF)
                clipToOutline = true
                addView(placeImg, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            }, lp(Ui.MATCH, dp(84)))
            addView(ctx.hbox(10) {
                addView(placeName, lp(0, Ui.WRAP, 1f))
                addView(LinearLayout(ctx).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(14), 0, dp(14), 0)
                    background = ctx.pressable(15f, normal = 0x33FFFFFF)
                    isClickable = true; isFocusable = true
                    contentDescription = ctx.getString(R.string.home_change)
                    addView(ctx.label(ctx.getString(R.string.home_change), 13.5f, bold = true))
                    setOnClickListener { show(Page.PLACES) }
                }, lp(Ui.WRAP, dp(30)))
            }, lp(Ui.MATCH, Ui.WRAP))
        }
        val suggested = plat(padTop = 16) {
            addView(ctx.hbox(9) {
                addView(ctx.glyphView(Glyph.Kind.SPARK, 20))
                addView(ctx.label(ctx.getString(R.string.home_suggested), 18f, bold = true), lp(0, Ui.WRAP, 1f))
                addView(link(ctx.getString(R.string.home_all_apps)) { show(Page.LIBRARY) })
            })
            addView(suggestGrid, lp(Ui.MATCH, Ui.WRAP))
        }
        val col = ctx.vbox(18) {
            setPadding(dp(28), dp(22), dp(28), dp(22))
            addView(ctx.hbox(10) {
                addView(greeting)
                addView(ctx.glyphView(Glyph.Kind.SPARK, 22))
            })
            addView(ctx.hbox(20) {
                addView(cont, lp(0, Ui.MATCH, 510f))
                addView(device, lp(0, Ui.MATCH, 267f))
                addView(place, lp(0, Ui.MATCH, 267f))
            }, lp(Ui.MATCH, dp(196)))
            addView(suggested, lp(Ui.MATCH, Ui.WRAP))
        }
        return ctx.scroll(col)
    }

    /** One thing you can open from the home or the apps page: its name, its real icon, and how to open it. */
    private class Item(val key: String, val name: String, val iconDomain: String?, val own: Bitmap?, val open: () -> Unit)

    private fun webItem(a: WebApp) = Item("web:${a.id}", if (a.id.startsWith("site:")) a.nameEn else a.name(lang), a.iconDomain, null) { sys.openWebApp(a) }

    /** What a recent or suggested key stands for, or null when it is gone (an app uninstalled). */
    private fun item(key: String): Item? = when {
        key.startsWith("web:") -> {
            val id = key.removePrefix("web:")
            (WebCatalog.byId(id) ?: sys.mySites.firstOrNull { it.id == id })?.let { webItem(it) }
        }
        key.startsWith("app:") -> sys.apps.apps.takeIf { sys.settings.phoneApps }?.firstOrNull { it.packageName == key.removePrefix("app:") }?.let { a ->
            Item(key, a.label, null, a.icon) { launch(a) }
        }
        key == "chess" -> Item(key, ctx.getString(R.string.chess_tile), null, ChessWindow.icon(ctx, ctx.dp(96))) { sys.openChess() }
        key == "robot" -> Item(key, ctx.getString(R.string.robot_tile), null, RobotGame.icon(ctx, ctx.dp(96))) { sys.openRobot() }
        key == "steamvr" -> Item(key, ctx.getString(R.string.steamvr_tile), "store.steampowered.com", null) { sys.openSteamVr(roblox = false) }
        key == "roblox" -> Item(key, ctx.getString(R.string.roblox_tile), "roblox.com", null) { sys.openSteamVr(roblox = true) }
        key == "starvr" -> Item(key, ctx.getString(R.string.menu_starvr), null, starBitmap()) { show(Page.STARVR) }
        key.startsWith("xbox:") -> sys.recentGames.firstOrNull { "xbox:${it.key}" == key }?.let { g ->
            Item(key, g.title, "xbox.com", null) { sys.openRecentGame(g) }
        }
        else -> null
    }

    /** A tile's name and icon, for Settings' hidden list. */
    class TileInfo(val name: String, val own: Bitmap?, val domain: String?)
    fun tileInfo(key: String): TileInfo? = item(key)?.let { TileInfo(it.name, it.own, it.iconDomain) }

    private fun launch(a: AppEntry) {
        if (sys.apps.launch(a)) sys.noteOpened("app:${a.packageName}")
        else sys.toasts.show(ctx.getString(R.string.lib_open_failed))
    }

    /** A round tile for [it]: its own icon, or the site's real icon once downloaded. */
    private fun tileFor(it: Item, iconDp: Int): LinearLayout {
        val t = ctx.tile(it.name, it.own, iconDp) { it.open() }
        if (it.own == null && it.iconDomain != null) sys.icons.get(it.iconDomain) { b -> t.setTileIcon(b) }
        edit.attach(t, iconDp, HiddenTiles.canHide(it.key), onOpen = it.open, onRemove = { askRemove(it) })
        return t
    }

    // ---------------------------------------------------------------- taking icons off
    private fun editChanged(on: Boolean) {
        if (!on) closeOverlay() // "تم" also closes a "تشيل X؟" left open
        val show = if (on) editBar else clockBox
        val hide = if (on) clockBox else editBar
        hide.animate().alpha(0f).setDuration(160).withEndAction { hide.visibility = View.GONE }.start()
        show.alpha = 0f; show.visibility = View.VISIBLE
        show.animate().alpha(1f).setDuration(200).start()
    }

    /** "تشيل X؟": takes it off Star OS's screens (never uninstalls); Settings brings it back. */
    private fun askRemove(it: Item) {
        val isApp = it.key.startsWith(HiddenTiles.APP)
        val icon = iconFor(it)
        val box = ctx.vbox(14) {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(34), dp(28), dp(34), dp(26))
            background = ctx.glass(28f, Ui.SHEET, Ui.SHEET_TOP)
            frost(dp(28).toFloat())
            addView(icon, lp(dp(84), dp(84)))
            addView(ctx.label(ctx.getString(R.string.edit_remove_q, it.name), 24f, bold = true, lines = 2, gravity = Gravity.CENTER),
                lp(dp(460), Ui.WRAP) { topMargin = dp(4) })
            addView(ctx.label(ctx.getString(if (isApp) R.string.edit_remove_app_note else R.string.edit_remove_note), 15f, Ui.TEXT2,
                lines = 3, gravity = Gravity.CENTER), lp(dp(460), Ui.WRAP))
            addView(ctx.hbox(12) {
                gravity = Gravity.CENTER
                addView(ctx.pill(ctx.getString(R.string.edit_remove_yes), Glyph.Kind.HIDE, primary = true) {
                    sys.settings.hiddenAll = sys.settings.hiddenAll.hide(it.key)
                    closeOverlay()
                    afterHiddenChanged()
                })
                addView(ctx.pill(ctx.getString(R.string.edit_remove_no)) { closeOverlay() })
            }, lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(8) })
        }
        showOverlay(box)
    }

    /** Starts or ends taking icons off (as a 5-second hold does). */
    fun editMode(on: Boolean) = if (on) edit.start() else edit.stop()

    /** Opens Settings at one of its sections. */
    fun settingsSection(i: Int) {
        show(Page.SETTINGS)
        (pages[Page.SETTINGS]?.tag as? SettingsPage)?.showSection(i)
    }

    /** Something was taken off or brought back: every page that shows icons is filled again. */
    fun afterHiddenChanged() {
        fillLibrary()
        fillWeb()
        if (page == Page.HOME) refreshHome()
    }

    /** A small round icon for [it] (the continue card). */
    private fun iconFor(it: Item): FrameLayout = ctx.roundIcon().also { h ->
        if (it.own != null) h.setRoundIcon(it.own)
        else {
            h.setRoundPlaceholder()
            if (it.iconDomain != null) sys.icons.get(it.iconDomain) { b -> if (b != null) h.setRoundIcon(b) }
        }
    }

    private fun agoText(at: Long): String {
        val a = RecentApps.ago(System.currentTimeMillis(), at)
        val r = ctx.resources
        return when (a.unit) {
            RecentApps.Unit.NOW -> ctx.getString(R.string.ago_now)
            RecentApps.Unit.MINUTES -> r.getQuantityString(R.plurals.ago_minutes, a.n, a.n)
            RecentApps.Unit.HOURS -> r.getQuantityString(R.plurals.ago_hours, a.n, a.n)
            RecentApps.Unit.DAYS -> r.getQuantityString(R.plurals.ago_days, a.n, a.n)
        }
    }

    /** "كمّل من حيث وقفت": the last thing opened, big, and the three before it as chips. */
    private fun fillContinue() {
        continueBox.removeAllViews()
        val gone = sys.settings.hiddenAll
        val recent = sys.recentApps.filter { !gone.isHidden(it.key) }.mapNotNull { e -> item(e.key)?.let { it to e.at } }
        val first = recent.firstOrNull()
        if (first == null) {
            continueBox.addView(ctx.label(ctx.getString(R.string.home_continue_empty), 15f, Ui.TEXT2, lines = 3), lp(Ui.MATCH, Ui.WRAP))
            return
        }
        val (last, at) = first
        continueBox.addView(ctx.hbox(16) {
            addView(iconFor(last), lp(dp(76), dp(76)))
            addView(ctx.vbox(4) {
                addView(ctx.label(last.name, 21f, bold = true))
                addView(ctx.label(ctx.getString(R.string.home_opened, agoText(at)), 14f).apply { alpha = 0.9f })
            }, lp(0, Ui.WRAP, 1f))
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(22), 0, dp(22), 0)
                background = lightPill()
                isClickable = true; isFocusable = true
                contentDescription = ctx.getString(R.string.home_continue_go)
                addView(ctx.label(ctx.getString(R.string.home_continue_go), 16f, Ui.INK, bold = true))
                addView(ctx.glyphView(Glyph.Kind.NEXT, 16, Ui.INK), lp(dp(16), dp(16)) { marginStart = dp(8) })
                setOnClickListener { last.open() }
            }, lp(Ui.WRAP, dp(46)))
        }, lp(Ui.MATCH, Ui.WRAP))
        val before = recent.drop(1).take(3)
        if (before.isEmpty()) return
        continueBox.addView(ctx.hbox(8) {
            addView(ctx.label(ctx.getString(R.string.home_before), 13.5f, bold = true))
            for ((b, _) in before) addView(ctx.hbox(6) {
                setPaddingRelative(dp(4), 0, dp(11), 0)
                background = ctx.pressable(15f, normal = 0x24FFFFFF)
                isClickable = true; isFocusable = true
                contentDescription = b.name
                addView(iconFor(b).apply { foreground = null }, lp(dp(22), dp(22)))
                addView(ctx.label(b.name, 13.5f, bold = true))
                setOnClickListener { b.open() }
            }, lp(Ui.WRAP, dp(30)))
        }, lp(Ui.MATCH, Ui.WRAP))
    }

    /** White pill with dark text (the main action on a card). */
    private fun lightPill() = android.graphics.drawable.StateListDrawable().apply {
        val r = ctx.dp(23).toFloat()
        addState(intArrayOf(android.R.attr.state_pressed), round(0xFFD5D9E8.toInt(), r))
        addState(intArrayOf(android.R.attr.state_hovered), round(0xFFFFFFFF.toInt(), r, ctx.dp(3), 0x668FB4FF))
        addState(intArrayOf(android.R.attr.state_focused), round(0xFFFFFFFF.toInt(), r, ctx.dp(2), Ui.ACCENT))
        addState(intArrayOf(), round(0xFFFFFFFF.toInt(), r))
    }

    /** Eight to try: your pinned apps first, then Star OS's favourites. */
    private fun fillSuggested() {
        val grid = suggestGrid
        grid.removeAllViews()
        val keys = sys.settings.pinned.map { "app:$it" }.take(2) +
            listOf("web:youtube", "web:xbox", "web:netflix", "roblox", "chess", "web:whatsapp", "web:shahid", "web:tiktok", "steamvr", "web:gmail")
        val gone = sys.settings.hiddenAll
        for (k in keys.distinct()) {
            if (grid.childCount >= 8) break
            if (gone.isHidden(k)) continue
            item(k)?.let { grid.addView(tileFor(it, 72)) }
        }
    }

    private fun tickClock() {
        val c = Calendar.getInstance()
        val t = if (DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm"
        // The time in Latin digits, the day and month in the app's language (as in the approved look).
        clock.text = SimpleDateFormat(t, Locale.US).format(c.time)
        date.text = SimpleDateFormat("EEEE d MMMM", locale).format(c.time)
        val h = c.get(Calendar.HOUR_OF_DAY)
        greeting.text = ctx.getString(R.string.home_hi, ctx.getString(if (h in 5..11) R.string.home_morning else R.string.home_evening))
    }

    /** "85%": Latin digits, as in the approved look. */
    private fun percent(p: Int) = String.format(Locale.US, "%d%%", p)

    /** Battery, network, controller and hands, on the status pill and the device card. */
    fun refreshStatus() {
        val b = PhoneStatus.battery(ctx)
        val low = b != null && b.percent <= 15 && !b.charging
        statusBattery.text = b?.let { percent(it.percent) } ?: ""
        statusBattery.setTextColor(if (low) Ui.DANGER else Ui.TEXT)
        ring.percent = b?.percent ?: 0
        ring.low = low
        ringPercent.text = b?.let { percent(it.percent) } ?: "–"
        ringSub.text = ctx.getString(if (b?.charging == true) R.string.home_charging else R.string.home_battery)
        val net = PhoneStatus.net(ctx)
        statusWifi.alpha = if (net == PhoneStatus.Net.NONE) 0.3f else 1f
        netRow.text = ctx.getString(when (net) {
            PhoneStatus.Net.WIFI -> R.string.home_net_wifi
            PhoneStatus.Net.OTHER -> R.string.home_net_on
            PhoneStatus.Net.NONE -> R.string.home_net_off
        })
        val pad = PhoneStatus.gamepad()
        statusPad.visibility = if (pad) View.VISIBLE else View.GONE
        padRow.text = ctx.getString(if (pad) R.string.home_pad_on else R.string.home_pad_off)
        handsRow.text = ctx.getString(if (sys.handsWantCamera) R.string.home_hands_on else R.string.home_hands_off)
        statusFps.visibility = if (sys.settings.showFps) View.VISIBLE else View.GONE
        if (sys.settings.showFps) {
            val t = sys.perf.temperatureC
            val f = sys.renderer.fps.toInt()
            statusFps.text = if (t > 0) ctx.getString(R.string.status_fps_temp, f, t.toInt()) else ctx.getString(R.string.status_fps, f)
        }
    }

    private fun updatePlace() {
        val def = Environments.byId(sys.currentEnvironment)
        placeName.text = ctx.getString(def.nameRes)
        placeImg.setImageDrawable(null)
        placeImg.setBackgroundColor(def.tint)
        when (def.kind) {
            EnvKind.PHOTO -> loadThumb(def.source) { b -> if (sys.currentEnvironment == def.id) placeImg.setImageBitmap(b) }
            EnvKind.CAMERA -> placeImg.setImageDrawable(Glyph(Glyph.Kind.ROOM))
            else -> {}
        }
        placeImg.scaleType = if (def.kind == EnvKind.CAMERA) ImageView.ScaleType.CENTER_INSIDE else ImageView.ScaleType.CENTER_CROP
    }

    private fun refreshHome() {
        tickClock()
        refreshStatus()
        updatePlace()
        fillContinue()
        fillSuggested()
    }

    // ---------------------------------------------------------------- apps page
    private fun buildLibrary(): View {
        val search = InputField(ctx, sys, ctx.getString(R.string.apps_search), onSubmit = {}, onChange = { libraryQuery = it; fillLibrary() }).compact()
        searchField = search
        val tabs = Choices(ctx, listOf(ctx.getString(R.string.lib_all), ctx.getString(R.string.lib_games),
            ctx.getString(R.string.lib_apps), ctx.getString(R.string.lib_hidden)), libraryFilter) { libraryFilter = it; fillLibrary() }
        libraryTabs = tabs
        val none = ctx.label(ctx.getString(R.string.apps_none), 17f, Ui.TEXT2, lines = 2).apply { setPadding(dp(4), dp(20), dp(4), dp(8)) }
        libraryNone = none
        /** "الكل": opens the rest of a section in place (then "أقل" closes it), or the page with more. */
        fun all(s: Section, go: () -> Unit) = link(ctx.getString(R.string.home_all), 13.5f) {
            val sec = sections[s]
            if (sec != null && (sec.more || s in expanded)) {
                if (!expanded.remove(s)) expanded += s
                fillLibrary()
            } else go()
        }
        val col = ctx.vbox(12) {
            addSection(Section.WATCH, Glyph.Kind.FILM, R.string.tab_watch, all(Section.WATCH) { show(Page.WEB) })
            addSection(Section.PLAY, Glyph.Kind.GAMEPAD, R.string.tab_play, all(Section.PLAY) { show(Page.STARVR) })
            addSection(Section.SOCIAL, Glyph.Kind.CHAT, R.string.tab_social, all(Section.SOCIAL) { show(Page.WEB) })
            addSection(Section.SITES, Glyph.Kind.GLOBE, R.string.apps_sites, all(Section.SITES) { show(Page.WEB) })
            addSection(Section.PHONE, Glyph.Kind.GRID, R.string.apps_phone, tabs)
            addView(ctx.label(ctx.getString(R.string.lib_note), 14f, Ui.TEXT2, lines = 2).apply { setPadding(dp(6), dp(4), dp(6), 0) }.also { libNote = it })
            addView(none)
        }
        val sc = pagePadding(col)
        libraryScroll = sc
        fillLibrary()
        return titled(R.string.apps_title, sc, search.apply { layoutParams = lp(ctx.dp(300), ctx.dp(44)) })
    }

    /** A section's title row: a line icon, its name, a soft line fading out, and [end] (the approved look). */
    private fun sectionHead(g: Glyph.Kind, title: String, end: View?) = ctx.hbox(10) {
        val rtl = ctx.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        setPadding(dp(4), dp(6), dp(4), dp(2))
        addView(ctx.glyphView(g, 20))
        addView(ctx.label(title, 19f, bold = true))
        addView(View(ctx).apply {
            background = GradientDrawable(if (rtl) GradientDrawable.Orientation.RIGHT_LEFT else GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0x4DFFFFFF, 0x00FFFFFF))
        }, lp(0, dp(1), 1f) { marginStart = dp(12); if (end != null) marginEnd = dp(12) })
        if (end != null) addView(end)
    }

    /** A section of the apps page: its title row and one row of round icons ("الكل" opens the rest). */
    private fun LinearLayout.addSection(s: Section, g: Glyph.Kind, title: Int, end: View) {
        val grid = TileGrid(ctx, 6, 4, 96, 110)
        val box = ctx.vbox(6) {
            addView(sectionHead(g, ctx.getString(title), end), lp(Ui.MATCH, Ui.WRAP))
            addView(grid, lp(Ui.MATCH, Ui.WRAP) { marginStart = dp(6); marginEnd = dp(6) })
        }
        // The link's words are its first child (see link()); the phone section has its filter instead.
        val allText = if (s == Section.PHONE) null else (end as? LinearLayout)?.getChildAt(0) as? TextView
        sections[s] = Sec(box, grid, allText)
        addView(box, lp(Ui.MATCH, Ui.WRAP))
    }

    private fun refreshApps() {
        fillLibrary()
        if (page == Page.HOME) refreshHome()
    }

    /** Fills every section, keeping only what matches the search. */
    private fun fillLibrary() {
        if (sections.isEmpty()) return
        val gone = sys.settings.hiddenAll
        val q = libraryQuery.trim().lowercase()
        fun matches(name: String, also: String = "") = q.isEmpty() || name.lowercase().contains(q) || also.lowercase().contains(q)
        fun fill(s: Section, items: List<Item>) {
            val sec = sections[s] ?: return
            sec.grid.removeAllViews()
            val found = items.filter { !gone.isHidden(it.key) && matches(it.name, it.key) }
            // One row, as in the approved look; "الكل" opens the rest. A search shows everything it finds.
            val open = q.isNotEmpty() || s in expanded
            for (it in if (open) found else found.take(ROW)) sec.grid.addView(tileFor(it, 66))
            sec.more = found.size > ROW
            sec.allText?.text = ctx.getString(if (q.isEmpty() && s in expanded && sec.more) R.string.home_less else R.string.home_all)
        }
        fun web(ids: List<String>) = ids.mapNotNull { WebCatalog.byId(it) }.map { webItem(it) }
        fill(Section.WATCH, web(HomeSections.WATCH))
        val play = ArrayList<Item>()
        // The approved order: Xbox, SteamVR, Roblox, 3D chess, Star VR, Chess.com.
        play += web(HomeSections.PLAY_WEB)
        listOf("steamvr", "roblox", "chess", "robot").mapNotNullTo(play) { item(it) }
        play += Item("starvr", ctx.getString(R.string.menu_starvr), null, starBitmap()) { show(Page.STARVR) }
        play += web(listOf("chess"))
        // Xbox games you played go straight into the game (Xbox's real icon, the game's name).
        for (g in sys.recentGames.take(4)) play += Item("xbox:${g.key}", g.title, "xbox.com", null) { sys.openRecentGame(g) }
        fill(Section.PLAY, play)
        fill(Section.SOCIAL, web(HomeSections.SOCIAL))
        val sites = ArrayList<Item>()
        sites += Item("browser", ctx.getString(R.string.web_browser), null, glyphBitmap(Glyph.Kind.GLOBE)) { sys.openBrowser() }
        for (a in sys.mySites) sites += webItem(a)
        fill(Section.SITES, sites)
        // The phone's apps, as installed right now (uninstalling one removes it here too).
        if (!sys.settings.phoneApps) sections[Section.PHONE]?.grid?.removeAllViews()
        libNote?.visibility = if (sys.settings.phoneApps) View.VISIBLE else View.GONE
        val phone = sections[Section.PHONE]?.takeIf { sys.settings.phoneApps }
        if (phone != null) {
            val hidden = sys.settings.hidden
            val list = sys.apps.apps.filter { a ->
                val isHidden = a.packageName in hidden
                val pass = when (libraryFilter) { 1 -> a.isGame && !isHidden; 2 -> !a.isGame && !isHidden; 3 -> isHidden; else -> !isHidden }
                pass && matches(a.label, a.packageName)
            }
            phone.grid.removeAllViews()
            for (a in list) phone.grid.addView(ctx.tile(a.label, a.icon, 66) { appSheet(a) }.also { t ->
                val it = Item(HiddenTiles.APP + a.packageName, a.label, null, a.icon) { launch(a) }
                edit.attach(t, 66, a.packageName !in hidden, onOpen = { appSheet(a) }, onRemove = { askRemove(it) })
            })
            if (list.isEmpty() && q.isEmpty()) phone.grid.addView(ctx.label(ctx.getString(R.string.lib_empty), 16f, Ui.TEXT2, lines = 2))
        }
        var any = false
        for ((s, sec) in sections) {
            val show = sec.grid.childCount > 0 || (s == Section.PHONE && q.isEmpty() && sys.settings.phoneApps)
            sec.box.visibility = if (show) View.VISIBLE else View.GONE
            if (sec.grid.childCount > 0) any = true
        }
        libraryNone?.visibility = if (q.isNotEmpty() && !any) View.VISIBLE else View.GONE
    }

    /** Star OS's own star, for its own Star VR tile (ours to draw). */
    private fun starBitmap(): Bitmap = glyphBitmap(Glyph.Kind.STAR, 0xFF4B4FD8.toInt())

    private fun glyphBitmap(kind: Glyph.Kind, bg: Int = 0xFF5A6CC8.toInt()): Bitmap {
        val s = ctx.dp(96)
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        c.drawColor(bg)
        Glyph(kind).apply { setBounds((s * 0.24f).toInt(), (s * 0.24f).toInt(), (s * 0.76f).toInt(), (s * 0.76f).toInt()) }.draw(c)
        return b
    }

    /** What you can do with an app: open (outside VR), pin, hide, app info. */
    private fun appSheet(a: AppEntry) {
        val pinned = a.packageName in sys.settings.pinned
        val hidden = a.packageName in sys.settings.hidden
        val box = ctx.vbox(12) {
            setPadding(dp(28), dp(24), dp(28), dp(24))
            background = ctx.glass(26f, Ui.SHEET, Ui.SHEET_TOP)
            frost(dp(26).toFloat())
            addView(ctx.hbox(16) {
                addView(ImageView(ctx).apply { setImageDrawable(BitmapDrawable(resources, a.icon)) }, lp(dp(64), dp(64)))
                addView(ctx.label(a.label, 22f, bold = true), lp(0, Ui.WRAP, 1f))
            })
            addView(ctx.label(ctx.getString(R.string.lib_open_note), 16f, Ui.TEXT2, lines = 3))
            addView(ctx.hbox(10) {
                addView(ctx.pill(ctx.getString(R.string.lib_open), Glyph.Kind.PLAY, primary = true) { closeOverlay(); launch(a) })
                addView(ctx.pill(ctx.getString(if (pinned) R.string.lib_unpin else R.string.lib_pin), Glyph.Kind.PIN) {
                    sys.settings.pinned = if (pinned) sys.settings.pinned - a.packageName else sys.settings.pinned + a.packageName
                    closeOverlay(); refreshApps()
                })
                addView(ctx.pill(ctx.getString(if (hidden) R.string.lib_unhide else R.string.lib_hide), Glyph.Kind.HIDE) {
                    sys.settings.hidden = if (hidden) sys.settings.hidden - a.packageName else sys.settings.hidden + a.packageName
                    closeOverlay(); refreshApps()
                })
                addView(ctx.pill(ctx.getString(R.string.lib_info), Glyph.Kind.INFO) { closeOverlay(); if (!sys.apps.openInfo(a)) sys.toasts.show(ctx.getString(R.string.lib_open_failed)) })
                addView(ctx.pill(ctx.getString(R.string.cancel)) { closeOverlay() })
            })
        }
        showOverlay(box)
    }


    fun showOverlay(content: View) {
        closeOverlay()
        val o = FrameLayout(ctx).apply {
            setBackgroundColor(0x99000000.toInt())
            isClickable = true
            setOnClickListener { closeOverlay() }
            addView(content.apply { isClickable = true }, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        }
        overlay = o
        frame.content.addView(o, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
    }

    fun closeOverlay() { overlay?.let { frame.content.removeView(it) }; overlay = null }

    // ---------------------------------------------------------------- websites
    /** Every site, by kind, in the apps page's look: a section line and one round real icon per site. */
    private fun buildWeb(): View {
        val col = ctx.vbox(12)
        webCol = col
        fillWeb()
        return pagePadding(col)
    }

    private fun fillWeb() {
        val col = webCol ?: return
        val gone = sys.settings.hiddenAll
        col.removeAllViews()
        for (cat in WebCatalog.categories) {
            val apps = cat.apps.filter { !gone.isHidden("web:${it.id}") }
            if (apps.isEmpty()) continue
            val grid = TileGrid(ctx, 6, 4, 96, 110)
            for (a in apps) grid.addView(tileFor(webItem(a), 66))
            col.addView(sectionHead(webGlyph(cat.id), cat.name(lang), null), lp(Ui.MATCH, Ui.WRAP))
            col.addView(grid, lp(Ui.MATCH, Ui.WRAP) { marginStart = ctx.dp(6); marginEnd = ctx.dp(6) })
        }
    }

    private fun webGlyph(category: String) = when (category) {
        "social" -> Glyph.Kind.CHAT
        "video", "movies" -> Glyph.Kind.FILM
        "music" -> Glyph.Kind.VOLUME
        "games" -> Glyph.Kind.GAMEPAD
        "tools" -> Glyph.Kind.GRID
        else -> Glyph.Kind.GLOBE
    }

    /** A light glass pill with a small icon and bold words (the page title's action). */
    private fun glassPill(text: String, g: Glyph.Kind, onClick: () -> Unit) = ctx.hbox(8) {
        setPadding(dp(18), 0, dp(18), 0)
        background = android.graphics.drawable.LayerDrawable(arrayOf(ctx.pressable(22f, normal = 0x24FFFFFF),
            round(android.graphics.Color.TRANSPARENT, dp(22).toFloat(), dp(1), 0x33FFFFFF)))
        isClickable = true; isFocusable = true
        contentDescription = text
        addView(ctx.glyphView(g, 18))
        addView(ctx.label(text, 14f, bold = true))
        setOnClickListener { onClick() }
    }

    // ---------------------------------------------------------------- places
    private fun buildPlaces(): View {
        val grid = TileGrid(ctx, 3, 14, 210)
        val cards = HashMap<String, View>()
        val havePhoto = PhotoPlace.exists(ctx)
        for (def in Environments.PICKER) {
            if (def == Environments.MY_PHOTO && !havePhoto) continue
            val img = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(def.tint) }
            val card = FrameLayout(ctx).apply {
                background = ctx.pressable(20f)
                foreground = ctx.pressable(20f, normal = android.graphics.Color.TRANSPARENT, hover = 0x22FFFFFF, pressed = 0x44FFFFFF)
                clipToOutline = true
                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                isClickable = true; isFocusable = true
                addView(img, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
                addView(ctx.label(ctx.getString(def.nameRes), 19f, bold = true).apply {
                    setPadding(dp(16), dp(10), dp(16), dp(12))
                    background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                        intArrayOf(0xCC000000.toInt(), 0x00000000))
                }, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM))
                if (def.kind == EnvKind.CAMERA) addView(ctx.glyphView(Glyph.Kind.ROOM, 64), FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER))
                setOnClickListener {
                    sys.setEnvironment(def.id)
                    cards.forEach { (k, v) -> v.isSelected = k == def.id }
                }
            }
            card.isSelected = sys.settings.environment == def.id
            cards[def.id] = card
            grid.addView(card)
            if (def.kind == EnvKind.PHOTO) loadThumb(def.source) { b -> img.setImageBitmap(b) }
        }
        val vol = ctx.slider(100, (sys.settings.ambienceVolume * 100).toInt()) {
            sys.settings.ambienceVolume = it / 100f; sys.renderer.ambience.volume = it / 100f
        }
        val col = ctx.vbox {
            addView(ctx.label(ctx.getString(R.string.places_note), 16f, Ui.TEXT2, lines = 3))
            addView(View(ctx), lp(1, ctx.dp(14)))
            addView(ctx.hbox(12) {
                addView(ctx.pill(ctx.getString(if (havePhoto) R.string.places_photo_change else R.string.places_photo),
                    Glyph.Kind.LANDSCAPE, primary = !havePhoto) { sys.pickPhoto() })
                addView(ctx.label(ctx.getString(R.string.places_photo_note), 15f, Ui.TEXT2, lines = 2), lp(0, Ui.WRAP, 1f))
            }, lp(Ui.MATCH, Ui.WRAP))
            addView(View(ctx), lp(1, ctx.dp(14)))
            addView(grid, lp(Ui.MATCH, Ui.WRAP))
            addView(ctx.sectionTitle(ctx.getString(R.string.places_sound)))
            addView(vol, lp(Ui.MATCH, Ui.WRAP))
            addView(ctx.label(ctx.getString(R.string.places_credit), 15f, Ui.TEXT2, lines = 3).apply { setPadding(0, dp(16), 0, 0) })
        }
        return pagePadding(col)
    }

    private fun loadThumb(name: String, cb: (Bitmap) -> Unit) {
        thumbs.execute {
            val b = try {
                val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
                if (name.startsWith("file:")) java.io.File(ctx.filesDir, name.removePrefix("file:")).inputStream().use { BitmapFactory.decodeStream(it, null, opts) }
                else ctx.assets.open("rooms/$name.jpg").use { BitmapFactory.decodeStream(it, null, opts) }
            } catch (_: Throwable) { null } ?: return@execute
            // The front quarter of the panorama makes a nice card.
            val w = b.width / 3; val x = b.width / 2 - w / 2
            val crop = Bitmap.createBitmap(b, x, b.height / 4, w, b.height / 2)
            sys.main.post { cb(crop) }
        }
    }

    // ---------------------------------------------------------------- about
    private fun buildAbout(): View {
        val licenses = try { ctx.assets.list("licenses")?.filter { it.endsWith(".txt") }?.sorted() ?: emptyList() } catch (_: Throwable) { emptyList() }
        val col = ctx.vbox(10) {
            addView(ctx.hbox(16) {
                addView(ImageView(ctx).apply { setImageDrawable(Glyph(Glyph.Kind.STAR)) }, lp(dp(56), dp(56)))
                addView(ctx.vbox {
                    addView(ctx.label("Star OS", 28f, bold = true))
                    addView(ctx.label(ctx.getString(R.string.about_version, BuildConfig.VERSION_NAME), 16f, Ui.TEXT2))
                })
            })
            addView(ctx.sectionTitle(ctx.getString(R.string.about_privacy_title)))
            addView(ctx.label(ctx.getString(R.string.about_privacy), 16f, lines = 12))
            addView(ctx.sectionTitle(ctx.getString(R.string.about_licenses)))
            // Each notice opens on a tap, a page at a time (some are long: MediaPipe's is ~0.5 MB).
            for (f in licenses) {
                val body = ctx.label("", 15f, Ui.TEXT2, lines = 0).apply {
                    layoutDirection = View.LAYOUT_DIRECTION_LTR; textDirection = View.TEXT_DIRECTION_LTR
                }
                var pages = emptyList<String>()
                var at = 0
                val where = ctx.label("", 15f, Ui.TEXT2)
                lateinit var nav: View
                fun show() {
                    body.text = pages.getOrElse(at) { "" }
                    where.text = ctx.getString(R.string.about_page, at + 1, pages.size)
                    nav.visibility = if (pages.size > 1) View.VISIBLE else View.GONE
                }
                nav = ctx.hbox(10) {
                    addView(ctx.pill(ctx.getString(R.string.about_prev), Glyph.Kind.BACK) { if (at > 0) { at--; show() } })
                    addView(where)
                    addView(ctx.pill(ctx.getString(R.string.about_next), Glyph.Kind.FORWARD) { if (at < pages.size - 1) { at++; show() } })
                }
                val box = ctx.vbox(8) { addView(body); addView(nav) }.apply { visibility = View.GONE }
                val head = ctx.pill(f.removeSuffix(".txt"), Glyph.Kind.CHEVRON) {
                    if (box.visibility == View.VISIBLE) { box.visibility = View.GONE; pages = emptyList(); body.text = ""; return@pill }
                    val text = try { ctx.assets.open("licenses/$f").bufferedReader().use { it.readText() }.trim() } catch (_: Throwable) { "" }
                    pages = TextPages.split(text); at = 0
                    show()
                    box.visibility = View.VISIBLE
                }
                addView(head)
                addView(box)
            }
        }
        return pagePadding(col)
    }

    companion object {
        private const val MAX_HISTORY = 12
        /** Within reach: you touch it with your fingertip, as a real screen (it looks as big as before, nearer). */
        const val DISTANCE = 0.55f
        /** Width in metres of the glass part at [DISTANCE]. */
        const val WIDTH_M = 0.52f
        /** The approved look, in dp: the glass window, the home's height, the other pages' height. */
        private const val WIN_W = 1140
        private const val HOME_H = 494
        private const val PAGE_H = 580
        /** Room above the window for the clock and the phone's status. */
        private const val WIN_TOP = 112
        /** The whole window: the glass, the clock above it, the status pill out to the right. */
        private const val PANEL_W = WIN_W + 2 * 114
        private const val PANEL_H = WIN_TOP + PAGE_H + WindowFrame.BAR_DP + 8
        /** Apps in one row of a section. */
        private const val ROW = 6
    }
}
