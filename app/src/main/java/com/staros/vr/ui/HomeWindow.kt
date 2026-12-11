package com.staros.vr.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.text.format.DateFormat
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
import com.staros.vr.env.EnvKind
import com.staros.vr.env.Environments
import com.staros.vr.panel.Panel
import com.staros.vr.panel.PanelGeometry
import com.staros.vr.web.WebCatalog
import java.util.Calendar
import java.util.concurrent.Executors

/** The main Star OS window: a side menu and the page it opens. */
class HomeWindow(private val sys: StarSystem) {
    private val ctx = sys.ui
    private val lang = sys.settings.language
    val window: VrWindow
    private val frame: WindowFrame
    private val pageHost = FrameLayout(ctx)
    private val menu = LinearLayout(ctx)
    private val pages = HashMap<Page, View>()
    private var page = Page.HOME
    private val menuItems = HashMap<Page, View>()
    private var searchField: InputField? = null
    private var libraryFilter = 0
    private var libraryQuery = ""
    private var libraryGrid: TileGrid? = null
    private val thumbs = Executors.newSingleThreadExecutor()

    enum class Page { HOME, LIBRARY, WEB, PLACES, SETTINGS, ABOUT }

    // Declared before init: Kotlin initialises properties in source order, and init already uses these.
    private val pinnedGrid by lazy { TileGrid(ctx, 6, 10, 132) }
    private val pinnedTitle by lazy { ctx.sectionTitle(ctx.getString(R.string.home_pinned)) }
    private val clock = ctx.label("", 54f, bold = false)
    private val greeting = ctx.label("", 20f, Ui.TEXT2)
    private var overlay: View? = null

    init {
        frame = WindowFrame(ctx, ctx.getString(R.string.app_name), closable = false)
        menu.orientation = LinearLayout.VERTICAL
        menu.setPadding(ctx.dp(12), ctx.dp(16), ctx.dp(12), ctx.dp(16))
        addMenu(Page.HOME, Glyph.Kind.HOME, R.string.menu_home)
        addMenu(Page.LIBRARY, Glyph.Kind.GRID, R.string.menu_library)
        addMenu(Page.WEB, Glyph.Kind.GLOBE, R.string.menu_web)
        addMenu(Page.PLACES, Glyph.Kind.LANDSCAPE, R.string.menu_places)
        addMenu(Page.SETTINGS, Glyph.Kind.GEAR, R.string.menu_settings)
        addMenu(Page.ABOUT, Glyph.Kind.INFO, R.string.menu_about)
        val body = ctx.hbox {
            addView(menu, lp(ctx.dp(230), Ui.MATCH))
            addView(View(ctx).apply { setBackgroundColor(Ui.LINE) }, lp(ctx.dp(1), Ui.MATCH))
            addView(pageHost, lp(0, Ui.MATCH, 1f))
        }
        body.gravity = Gravity.TOP
        frame.content.addView(body)
        window = sys.open(Panel.Kind.HOME, frame, 1040, 660,
            PanelGeometry(yaw = 0f, pitch = -0.02f, distance = 2.05f, width = 1.75f, aspect = 660f / 1040f,
                curved = sys.settings.curvedByDefault, curvature = sys.settings.curvature), visible = false)
        window.frame = frame
        frame.curved = sys.settings.curvedByDefault
        frame.actions = window.actions(onClose = {})
        show(Page.HOME)
        sys.apps.listen { refreshApps() }
        sys.apps.start()
    }

    private fun addMenu(p: Page, g: Glyph.Kind, label: Int) {
        val item = ctx.hbox(14) {
            setPadding(dp(16), 0, dp(16), 0)
            background = ctx.pressable(16f, normal = android.graphics.Color.TRANSPARENT)
            isClickable = true; isFocusable = true
            addView(ctx.glyphView(g, 26))
            addView(ctx.label(ctx.getString(label), 18f), lp(0, Ui.WRAP, 1f))
            setOnClickListener { show(p) }
        }
        menuItems[p] = item
        menu.addView(item, lp(Ui.MATCH, ctx.dp(58)) { bottomMargin = ctx.dp(6) })
    }

    fun show(p: Page) {
        page = p
        menuItems.forEach { (k, v) -> v.isSelected = k == p }
        val v = pages.getOrPut(p) { build(p) }
        pageHost.removeAllViews()
        pageHost.addView(v, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        if (p == Page.HOME) refreshHome()
        if (p == Page.SETTINGS) (v.tag as? SettingsPage)?.onShown()
    }

    fun back() { if (page != Page.HOME) show(Page.HOME) }

    fun focusSearch() { show(Page.LIBRARY); searchField?.activate() }

    private fun build(p: Page): View = when (p) {
        Page.HOME -> buildHome()
        Page.LIBRARY -> buildLibrary()
        Page.WEB -> buildWeb()
        Page.PLACES -> buildPlaces()
        Page.SETTINGS -> SettingsPage(sys).let { s -> s.view.also { it.tag = s } }
        Page.ABOUT -> buildAbout()
    }

    private fun pagePadding(v: View): ScrollView = ctx.scroll(v).also { v.setPadding(ctx.dp(28), ctx.dp(20), ctx.dp(28), ctx.dp(28)) }

    // ---------------------------------------------------------------- home page

    private fun buildHome(): View {
        val quick = WebCatalog.all.filter { it.id in listOf("youtube", "whatsapp", "netflix", "shahid", "spotify", "google") }
        val webGrid = TileGrid(ctx, 6, 10, 132)
        for (a in quick) {
            val t = ctx.tile(a.name(lang), null, 64) { sys.openWebApp(a) }
            webGrid.addView(t)
            sys.icons.get(a.iconDomain) { b -> t.setTileIcon(b) }
        }
        // VR games: SteamVR and Roblox VR from the PC, Xbox in a cinema window (their real icons), and 3D chess.
        val gameGrid = TileGrid(ctx, 6, 10, 132)
        val steam = ctx.tile(ctx.getString(R.string.steamvr_tile), null, 64) { sys.openSteamVr(roblox = false) }
        val roblox = ctx.tile(ctx.getString(R.string.roblox_tile), null, 64) { sys.openSteamVr(roblox = true) }
        gameGrid.addView(steam); gameGrid.addView(roblox)
        sys.icons.get("store.steampowered.com") { b -> steam.setTileIcon(b) }
        sys.icons.get("roblox.com") { b -> roblox.setTileIcon(b) }
        WebCatalog.all.firstOrNull { it.id == "xbox" }?.let { a ->
            val t = ctx.tile(a.name(lang), null, 64) { sys.openWebApp(a) }
            gameGrid.addView(t)
            sys.icons.get(a.iconDomain) { b -> t.setTileIcon(b) }
        }
        // 3D chess is Star OS's own: its icon is ours (a knight).
        gameGrid.addView(ctx.tile(ctx.getString(R.string.chess_tile), ChessWindow.icon(ctx, ctx.dp(64)), 64) { sys.openChess() })
        val actions = ctx.hbox(10) {
            addView(ctx.pill(ctx.getString(R.string.env_home), Glyph.Kind.ROOM) { sys.setEnvironment(Environments.HOME.id) })
            addView(ctx.pill(ctx.getString(R.string.web_browser), Glyph.Kind.GLOBE) { sys.openBrowser() })
            addView(ctx.pill(ctx.getString(R.string.dock_recenter), Glyph.Kind.RECENTER) { sys.recenter() })
            addView(ctx.pill(ctx.getString(R.string.dock_screenshot), Glyph.Kind.CAMERA) { sys.screenshot() })
        }
        val col = ctx.vbox {
            addView(clock)
            addView(greeting)
            addView(ctx.sectionTitle(ctx.getString(R.string.home_quick)))
            addView(actions)
            addView(ctx.sectionTitle(ctx.getString(R.string.home_sites)))
            addView(webGrid, lp(Ui.MATCH, Ui.WRAP))
            addView(ctx.sectionTitle(ctx.getString(R.string.home_games)))
            addView(gameGrid, lp(Ui.MATCH, Ui.WRAP))
            addView(pinnedTitle)
            addView(pinnedGrid, lp(Ui.MATCH, Ui.WRAP))
        }
        clock.every(15_000, sys) { tickClock() }
        return pagePadding(col)
    }

    private fun tickClock() {
        val c = Calendar.getInstance()
        clock.text = DateFormat.format(if (DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm", c)
        val h = c.get(Calendar.HOUR_OF_DAY)
        greeting.text = ctx.getString(if (h in 5..11) R.string.home_morning else R.string.home_evening) + "  ·  " +
            DateFormat.format("EEEE d MMMM", c)
    }

    private fun refreshHome() {
        tickClock()
        val pinned = sys.settings.pinned
        val list = sys.apps.apps.filter { it.packageName in pinned }
        pinnedGrid.removeAllViews()
        pinnedTitle.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        for (a in list) pinnedGrid.addView(ctx.tile(a.label, a.icon, 64) { appSheet(a) })
    }

    // ---------------------------------------------------------------- library
    private fun buildLibrary(): View {
        val grid = TileGrid(ctx, 6, 10, 140)
        libraryGrid = grid
        val tabs = Choices(ctx, listOf(ctx.getString(R.string.lib_all), ctx.getString(R.string.lib_games),
            ctx.getString(R.string.lib_apps), ctx.getString(R.string.lib_hidden)), 0) { libraryFilter = it; fillLibrary() }
        val search = InputField(ctx, sys, ctx.getString(R.string.lib_search), onSubmit = {}, onChange = { libraryQuery = it; fillLibrary() })
        searchField = search
        val col = ctx.vbox(14) {
            addView(ctx.hbox(14) {
                addView(tabs)
                addView(search, lp(0, dp(48), 1f))
            })
            addView(ctx.label(ctx.getString(R.string.lib_note), 16f, Ui.TEXT2, lines = 2))
            addView(grid, lp(Ui.MATCH, Ui.WRAP))
        }
        fillLibrary()
        return pagePadding(col)
    }

    private fun refreshApps() {
        fillLibrary()
        if (page == Page.HOME) refreshHome()
    }

    private fun fillLibrary() {
        val grid = libraryGrid ?: return
        val hidden = sys.settings.hidden
        val q = libraryQuery.trim().lowercase()
        val list = sys.apps.apps.filter { a ->
            val isHidden = a.packageName in hidden
            val pass = when (libraryFilter) { 1 -> a.isGame && !isHidden; 2 -> !a.isGame && !isHidden; 3 -> isHidden; else -> !isHidden }
            pass && (q.isEmpty() || a.label.lowercase().contains(q) || a.packageName.contains(q))
        }
        grid.removeAllViews()
        for (a in list) grid.addView(ctx.tile(a.label, a.icon) { appSheet(a) })
        if (list.isEmpty()) grid.addView(ctx.label(ctx.getString(R.string.lib_empty), 16f, Ui.TEXT2, lines = 2))
    }

    /** What you can do with an app: open (outside VR), pin, hide, app info. */
    private fun appSheet(a: AppEntry) {
        val pinned = a.packageName in sys.settings.pinned
        val hidden = a.packageName in sys.settings.hidden
        val box = ctx.vbox(12) {
            setPadding(dp(28), dp(24), dp(28), dp(24))
            background = round(0xF7161A22.toInt(), dp(22).toFloat())
            addView(ctx.hbox(16) {
                addView(ImageView(ctx).apply { setImageDrawable(BitmapDrawable(resources, a.icon)) }, lp(dp(64), dp(64)))
                addView(ctx.label(a.label, 22f, bold = true), lp(0, Ui.WRAP, 1f))
            })
            addView(ctx.label(ctx.getString(R.string.lib_open_note), 16f, Ui.TEXT2, lines = 3))
            addView(ctx.hbox(10) {
                addView(ctx.pill(ctx.getString(R.string.lib_open), Glyph.Kind.PLAY, primary = true) { closeOverlay(); if (!sys.apps.launch(a)) sys.toasts.show(ctx.getString(R.string.lib_open_failed)) })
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
    private fun buildWeb(): View {
        val col = ctx.vbox {
            addView(ctx.hbox(12) {
                addView(ctx.pill(ctx.getString(R.string.web_browser), Glyph.Kind.GLOBE, primary = true) { sys.openBrowser() })
                addView(ctx.label(ctx.getString(R.string.web_note), 16f, Ui.TEXT2, lines = 2), lp(0, Ui.WRAP, 1f))
            })
            for (cat in WebCatalog.categories) {
                addView(ctx.sectionTitle(cat.name(lang)))
                val grid = TileGrid(ctx, 6, 10, 132)
                for (a in cat.apps) {
                    val t = ctx.tile(a.name(lang), null, 64) { sys.openWebApp(a) }
                    grid.addView(t)
                    sys.icons.get(a.iconDomain) { b -> t.setTileIcon(b) }
                }
                addView(grid, lp(Ui.MATCH, Ui.WRAP))
            }
        }
        return pagePadding(col)
    }

    // ---------------------------------------------------------------- places
    private fun buildPlaces(): View {
        val grid = TileGrid(ctx, 3, 14, 210)
        val cards = HashMap<String, View>()
        for (def in Environments.PICKER) {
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
            addView(ctx.label(ctx.getString(R.string.places_title), 24f, bold = true))
            addView(ctx.label(ctx.getString(R.string.places_note), 16f, Ui.TEXT2, lines = 3))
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
                ctx.assets.open("rooms/$name.jpg").use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 8 }) }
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
}
