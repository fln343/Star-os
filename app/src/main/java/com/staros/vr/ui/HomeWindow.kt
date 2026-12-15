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
import com.staros.vr.env.PhotoPlace
import com.staros.vr.panel.Panel
import com.staros.vr.panel.PanelGeometry
import com.staros.vr.web.WebCatalog
import java.util.Calendar
import java.util.concurrent.Executors

/**
 * The main Star OS window, in the look the owner chose: a glass side menu, and on the home page
 * floating glass cards on the place (welcome, clock and place, your apps by section, quick
 * actions). Other pages sit on one glass card.
 */
class HomeWindow(private val sys: StarSystem) {
    private val ctx = sys.ui
    private val lang = sys.settings.language
    val window: VrWindow
    private val frame: WindowFrame
    private val pageHost = FrameLayout(ctx)
    private val menu = LinearLayout(ctx)
    private val pages = HashMap<Page, View>()
    var page = Page.HOME
        private set
    private val menuItems = HashMap<Page, View>()
    private var searchField: InputField? = null
    private var libraryFilter = 0
    private var libraryQuery = ""
    private var libraryGrid: TileGrid? = null
    private var libraryTabs: Choices? = null
    private val thumbs = Executors.newSingleThreadExecutor()
    private var starVr: StarVrPage? = null

    enum class Page { HOME, LIBRARY, STARVR, WEB, PLACES, SETTINGS, ABOUT }

    // Declared before init: Kotlin initialises properties in source order, and init already uses these.
    private val clock = ctx.label("", 56f).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR; textDirection = View.TEXT_DIRECTION_LTR }
    private val greeting = ctx.label("", 16f, Ui.TEXT2)
    private val placeName = ctx.label("", 16f)
    private val appsGrid by lazy { TileGrid(ctx, 6, 8, 116) }
    private var appsTab = HomeSections.Tab.WATCH
    private var overlay: View? = null

    init {
        frame = WindowFrame(ctx, ctx.getString(R.string.app_name), closable = false)
        frame.setIcon(starIcon())
        frame.floating()
        menu.orientation = LinearLayout.VERTICAL
        menu.setPadding(ctx.dp(10), ctx.dp(12), ctx.dp(10), ctx.dp(12))
        menu.background = ctx.glass(30f)
        addMenu(Page.HOME, Glyph.Kind.HOME, R.string.menu_home)
        addMenu(Page.LIBRARY, Glyph.Kind.GRID, R.string.menu_library)
        addMenu(Page.STARVR, Glyph.Kind.GAMEPAD, R.string.menu_starvr)
        addMenu(Page.WEB, Glyph.Kind.GLOBE, R.string.menu_web)
        addMenu(Page.PLACES, Glyph.Kind.LANDSCAPE, R.string.menu_places)
        addMenu(Page.SETTINGS, Glyph.Kind.GEAR, R.string.menu_settings)
        addMenu(Page.ABOUT, Glyph.Kind.INFO, R.string.menu_about)
        val body = ctx.hbox(16) {
            gravity = Gravity.TOP
            addView(menu, lp(ctx.dp(108), Ui.WRAP))
            addView(pageHost, lp(0, Ui.MATCH, 1f))
        }
        frame.content.addView(body)
        appsTab = HomeSections.Tab.values().getOrElse(sys.settings.homeTab) { HomeSections.Tab.WATCH }
        window = sys.open(Panel.Kind.HOME, frame, 1180, 720,
            PanelGeometry(yaw = 0f, pitch = -0.02f, distance = 2.05f, width = 1.98f, aspect = 720f / 1180f,
                curved = sys.settings.curvedByDefault, curvature = sys.settings.curvature), visible = false)
        window.frame = frame
        frame.curved = sys.settings.curvedByDefault
        frame.actions = window.actions(onClose = {})
        show(Page.HOME)
        sys.apps.listen { refreshApps() }
        sys.apps.start()
    }

    private fun starIcon(): Bitmap {
        val s = ctx.dp(28)
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        Glyph(Glyph.Kind.STAR).apply { setBounds(0, 0, s, s) }.draw(android.graphics.Canvas(b))
        return b
    }

    private fun addMenu(p: Page, g: Glyph.Kind, label: Int) {
        val item = ctx.vbox(4) {
            gravity = Gravity.CENTER
            background = ctx.pressable(22f, normal = android.graphics.Color.TRANSPARENT)
            isClickable = true; isFocusable = true
            contentDescription = ctx.getString(label)
            addView(ctx.glyphView(g, 26))
            addView(ctx.label(ctx.getString(label), 14f, lines = 1, gravity = Gravity.CENTER), lp(Ui.MATCH, Ui.WRAP))
            setOnClickListener { show(p) }
        }
        menuItems[p] = item
        menu.addView(item, lp(Ui.MATCH, ctx.dp(74)) { if (menu.childCount > 0) topMargin = ctx.dp(6) })
    }

    fun show(p: Page) {
        page = p
        menuItems.forEach { (k, v) -> v.isSelected = k == p }
        val v = pages.getOrPut(p) { build(p) }
        pageHost.removeAllViews()
        // The home page's cards float on the place; every other page sits on one glass card.
        pageHost.background = if (p == Page.HOME || p == Page.STARVR) null else ctx.glass(28f, Ui.BG, Ui.BAR)
        pageHost.addView(v, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        if (p == Page.HOME) refreshHome()
        if (p == Page.STARVR) starVr?.onShown()
        if (p == Page.SETTINGS) (v.tag as? SettingsPage)?.onShown()
    }

    fun back() { if (page != Page.HOME) show(Page.HOME) }

    fun focusSearch() { show(Page.LIBRARY); searchField?.activate() }

    /** The library with only the phone's games (Star VR's "VR games" card). */
    fun showGames() {
        show(Page.LIBRARY)
        libraryTabs?.pick(1, notify = true)
    }

    /** A game was played or the list cleared: the Play tab and Star VR show it. */
    fun onGamesChanged() {
        if (page == Page.HOME && appsTab == HomeSections.Tab.PLAY) fillApps()
        starVr?.refreshGames()
    }

    /** The place changed (home card shows its name). */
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
        if (page == Page.HOME && appsTab == HomeSections.Tab.WATCH) fillApps()
    }

    private fun build(p: Page): View = when (p) {
        Page.HOME -> buildHome()
        Page.LIBRARY -> buildLibrary()
        Page.STARVR -> StarVrPage(sys) { showGames() }.also { starVr = it }.view
        Page.WEB -> buildWeb()
        Page.PLACES -> buildPlaces()
        Page.SETTINGS -> SettingsPage(sys).let { s -> s.view.also { it.tag = s } }
        Page.ABOUT -> buildAbout()
    }

    private fun pagePadding(v: View): ScrollView = ctx.scroll(v).also { v.setPadding(ctx.dp(28), ctx.dp(20), ctx.dp(28), ctx.dp(28)) }

    // ---------------------------------------------------------------- home page

    private fun card(block: LinearLayout.() -> Unit): LinearLayout = ctx.vbox {
        background = ctx.glass(30f)
        setPadding(dp(24), dp(20), dp(24), dp(20))
        block()
    }

    private fun buildHome(): View {
        // Welcome: "أهلاً فيك في Star OS ✦", the planet rising behind, and a button into Star VR.
        val hero = FrameLayout(ctx).apply {
            background = ctx.glass(30f)
            clipToOutline = true
            addView(SpaceArt(ctx), FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            addView(ctx.vbox(4) {
                gravity = Gravity.START
                setPadding(dp(32), dp(26), dp(32), dp(24))
                addView(ctx.label(ctx.getString(R.string.home_hello), 20f, 0xFFDBE2F7.toInt()))
                addView(ctx.hbox(12) {
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    addView(ctx.label("Star OS", 46f, bold = true))
                    addView(ImageView(ctx).apply { setImageDrawable(Glyph(Glyph.Kind.STAR)) }, lp(dp(32), dp(32)))
                })
                addView(ctx.label(ctx.getString(R.string.home_tagline), 16f, 0xFFC3CAE3.toInt()))
                addView(View(ctx), lp(1, 0, 1f))
                addView(ctx.pill(ctx.getString(R.string.home_go), Glyph.Kind.CHEVRON, primary = true) { show(Page.STARVR) }.apply {
                    layoutParams = lp(Ui.WRAP, dp(48))
                })
            }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        }
        // Clock, date, and the place you are in (tap to change it).
        val place = ctx.hbox(10) {
            setPadding(dp(16), 0, dp(16), 0)
            background = ctx.pressable(16f)
            isClickable = true; isFocusable = true
            addView(ctx.glyphView(Glyph.Kind.LANDSCAPE, 20))
            addView(placeName, lp(0, Ui.WRAP, 1f))
            addView(ctx.label(ctx.getString(R.string.home_change), 14f, Ui.TEXT2))
            setOnClickListener { show(Page.PLACES) }
        }
        val clockCard = card {
            addView(clock, lp(Ui.MATCH, Ui.WRAP))
            addView(greeting, lp(Ui.MATCH, Ui.WRAP))
            addView(View(ctx), lp(1, 0, 1f))
            addView(place, lp(Ui.MATCH, dp(48)))
        }
        // Your apps, by section.
        val tabs = Choices(ctx, listOf(ctx.getString(R.string.tab_play), ctx.getString(R.string.tab_watch),
            ctx.getString(R.string.tab_social), ctx.getString(R.string.tab_programs)), appsTab.ordinal) {
            appsTab = HomeSections.Tab.values()[it]
            sys.settings.homeTab = it
            fillApps()
        }
        val all = ctx.label(ctx.getString(R.string.home_all), 15f, Ui.ACCENT).apply {
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = ctx.pressable(14f, normal = android.graphics.Color.TRANSPARENT)
            isClickable = true; isFocusable = true
            setOnClickListener { show(allPageFor(appsTab)) }
        }
        val appsCard = card {
            addView(ctx.hbox(14) {
                addView(ctx.label(ctx.getString(R.string.home_apps), 19f, bold = true))
                addView(tabs)
                addView(View(ctx), lp(0, 1, 1f))
                addView(all)
            }, lp(Ui.MATCH, dp(48)))
            addView(appsGrid, lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(14) })
        }
        // Quick actions.
        fun quick(text: Int, g: Glyph.Kind, onClick: () -> Unit) = ctx.hbox(10) {
            setPadding(dp(14), 0, dp(14), 0)
            background = ctx.pressable(16f)
            isClickable = true; isFocusable = true
            contentDescription = ctx.getString(text)
            addView(ctx.glyphView(g, 22))
            addView(ctx.label(ctx.getString(text), 15f), lp(0, Ui.WRAP, 1f))
            setOnClickListener { onClick() }
        }
        val quickGrid = TileGrid(ctx, 2, 10, 58).apply {
            addView(quick(R.string.quick_new_screen, Glyph.Kind.DESKTOP) { sys.newScreen() })
            addView(quick(R.string.quick_front, Glyph.Kind.ROOM) { sys.togglePassthrough() })
            addView(quick(R.string.quick_cinema, Glyph.Kind.CINEMA) { sys.setEnvironment(Environments.CINEMA.id) })
            addView(quick(R.string.quick_center, Glyph.Kind.RECENTER) { sys.recenter() })
        }
        val quickCard = card {
            addView(ctx.label(ctx.getString(R.string.home_quick), 18f, bold = true))
            addView(quickGrid, lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(14) })
        }
        val col = ctx.vbox(16) {
            addView(ctx.hbox(16) {
                gravity = Gravity.TOP
                addView(hero, lp(0, Ui.MATCH, 1.6f))
                addView(clockCard, lp(0, Ui.MATCH, 1f))
            }, lp(Ui.MATCH, ctx.dp(236)))
            addView(ctx.hbox(16) {
                gravity = Gravity.TOP
                addView(appsCard, lp(0, Ui.WRAP, 1.6f))
                addView(quickCard, lp(0, Ui.WRAP, 1f))
            }, lp(Ui.MATCH, Ui.WRAP))
        }
        clock.every(15_000, sys) { tickClock() }
        fillApps()
        return ctx.scroll(col)
    }

    private fun allPageFor(t: HomeSections.Tab) = when (t) {
        HomeSections.Tab.PLAY -> Page.STARVR
        HomeSections.Tab.WATCH, HomeSections.Tab.SOCIAL -> Page.WEB
        HomeSections.Tab.PROGRAMS -> Page.LIBRARY
    }

    /** Twelve tiles at most: two rows. */
    private fun fillApps() {
        val grid = appsGrid
        grid.removeAllViews()
        val max = 12
        fun web(id: String) {
            val a = WebCatalog.byId(id) ?: return
            val t = ctx.tile(a.name(lang), null, 60) { sys.openWebApp(a) }
            grid.addView(t)
            sys.icons.get(a.iconDomain) { b -> t.setTileIcon(b) }
        }
        fun installed(pkgs: List<String>) {
            val byPkg = sys.apps.apps.associateBy { it.packageName }
            for (p in pkgs) byPkg[p]?.let { a -> grid.addView(ctx.tile(a.label, a.icon, 60) { appSheet(a) }) }
        }
        val apps = sys.apps.apps.map { HomeSections.App(it.packageName, it.isGame) }
        when (appsTab) {
            HomeSections.Tab.PLAY -> {
                HomeSections.PLAY_WEB.forEach { web(it) }
                // Xbox games you played, straight into the game (Xbox's real icon, the game's name).
                for (g in sys.recentGames.take(4)) {
                    val t = ctx.tile(g.title, null, 60) { sys.openRecentGame(g) }
                    grid.addView(t)
                    sys.icons.get("xbox.com") { b -> t.setTileIcon(b) }
                }
                val steam = ctx.tile(ctx.getString(R.string.steamvr_tile), null, 60) { sys.openSteamVr(roblox = false) }
                val roblox = ctx.tile(ctx.getString(R.string.roblox_tile), null, 60) { sys.openSteamVr(roblox = true) }
                grid.addView(steam); grid.addView(roblox)
                sys.icons.get("store.steampowered.com") { b -> steam.setTileIcon(b) }
                sys.icons.get("roblox.com") { b -> roblox.setTileIcon(b) }
                // 3D chess is Star OS's own: its icon is ours (a knight).
                grid.addView(ctx.tile(ctx.getString(R.string.chess_tile), ChessWindow.icon(ctx, ctx.dp(60)), 60) { sys.openChess() })
                installed(HomeSections.games(apps, sys.settings.hidden, max - grid.childCount))
            }
            HomeSections.Tab.WATCH -> {
                HomeSections.WATCH.forEach { web(it) }
                for (a in sys.mySites.take(max - 1 - grid.childCount)) {
                    val t = ctx.tile(a.nameEn, null, 60) { sys.openWebApp(a) }
                    grid.addView(t)
                    sys.icons.get(a.iconDomain) { b -> t.setTileIcon(b) }
                }
                addMore(Page.WEB)
            }
            HomeSections.Tab.SOCIAL -> { HomeSections.SOCIAL.forEach { web(it) }; addMore(Page.WEB) }
            HomeSections.Tab.PROGRAMS -> {
                installed(HomeSections.programs(apps, sys.settings.pinned, sys.settings.hidden, max - 1))
                if (grid.childCount == 0) grid.addView(ctx.label(ctx.getString(R.string.home_programs_empty), 15f, Ui.TEXT2, lines = 3))
                addMore(Page.LIBRARY)
            }
        }
    }

    /** The last tile: "+ أضف", to the page with everything. */
    private fun addMore(to: Page) {
        val t = ctx.tile(ctx.getString(R.string.home_add), null, 60) { show(to) }
        (t.tag as? ImageView)?.setImageDrawable(Glyph(Glyph.Kind.PLUS))
        appsGrid.addView(t)
    }

    private fun tickClock() {
        val c = Calendar.getInstance()
        clock.text = DateFormat.format(if (DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm", c)
        val h = c.get(Calendar.HOUR_OF_DAY)
        greeting.text = DateFormat.format("EEEE d MMMM", c).toString() + "  ·  " +
            ctx.getString(if (h in 5..11) R.string.home_morning else R.string.home_evening)
    }

    private fun updatePlace() {
        placeName.text = ctx.getString(R.string.home_place, ctx.getString(Environments.byId(sys.currentEnvironment).nameRes))
    }

    private fun refreshHome() {
        tickClock()
        updatePlace()
        fillApps()
    }

    // ---------------------------------------------------------------- library
    private fun buildLibrary(): View {
        val grid = TileGrid(ctx, 6, 10, 140)
        libraryGrid = grid
        val tabs = Choices(ctx, listOf(ctx.getString(R.string.lib_all), ctx.getString(R.string.lib_games),
            ctx.getString(R.string.lib_apps), ctx.getString(R.string.lib_hidden)), libraryFilter) { libraryFilter = it; fillLibrary() }
        libraryTabs = tabs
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
            background = ctx.glass(26f, 0xF5141A36.toInt(), 0xF51E2550.toInt())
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
            // "مواقعك": any site added from the browser's ➕, opening like an app with no address bar.
            val mine = sys.mySites
            addView(ctx.sectionTitle(ctx.getString(R.string.web_my_sites)))
            if (mine.isEmpty()) {
                addView(ctx.label(ctx.getString(R.string.web_my_sites_empty), 16f, Ui.TEXT2, lines = 3), lp(Ui.MATCH, Ui.WRAP))
            } else {
                val grid = TileGrid(ctx, 6, 10, 132)
                for (a in mine) {
                    val t = ctx.tile(a.nameEn, null, 64) { sys.openWebApp(a) }
                    grid.addView(t)
                    sys.icons.get(a.iconDomain) { b -> t.setTileIcon(b) }
                }
                addView(grid, lp(Ui.MATCH, Ui.WRAP))
                addView(ctx.pill(ctx.getString(R.string.web_my_sites_edit), Glyph.Kind.MINUS) { mySitesSheet() })
            }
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

    /** Remove sites from "مواقعك": one row each, with its real icon and a ✕. */
    private fun mySitesSheet() {
        val mine = sys.mySites
        if (mine.isEmpty()) { closeOverlay(); return }
        val box = ctx.vbox(8) {
            setPadding(dp(24), dp(20), dp(24), dp(20))
            background = ctx.glass(26f, 0xF5141A36.toInt(), 0xF51E2550.toInt())
            addView(ctx.label(ctx.getString(R.string.web_my_sites_edit), 20f, bold = true))
            for (a in mine) {
                val iv = ImageView(ctx).apply { setImageDrawable(Glyph(Glyph.Kind.GLOBE, 0x59FFFFFF)) }
                sys.icons.get(a.iconDomain) { b -> if (b != null) iv.setImageDrawable(BitmapDrawable(ctx.resources, b)) }
                addView(ctx.hbox(12) {
                    addView(iv, lp(dp(36), dp(36)))
                    addView(ctx.label(a.nameEn, 18f), lp(0, Ui.WRAP, 1f))
                    addView(ctx.iconButton(Glyph.Kind.CLOSE, ctx.getString(R.string.web_my_sites_remove, a.nameEn)) {
                        sys.removeMySite(a); mySitesSheet()
                    })
                }, lp(Ui.MATCH, dp(56)))
            }
            addView(ctx.pill(ctx.getString(R.string.cancel)) { closeOverlay() })
        }
        showOverlay(box)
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
            addView(ctx.label(ctx.getString(R.string.places_title), 24f, bold = true))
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
}
