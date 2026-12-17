package com.staros.vr.web

import com.staros.vr.panel.frost
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.staros.vr.R
import com.staros.vr.StarSystem
import com.staros.vr.VrWindow
import com.staros.vr.panel.Panel
import com.staros.vr.panel.PanelGeometry
import com.staros.vr.ui.Glyph
import com.staros.vr.ui.InputField
import com.staros.vr.ui.TextTarget
import com.staros.vr.ui.Ui
import com.staros.vr.ui.WindowFrame
import com.staros.vr.ui.dp
import com.staros.vr.ui.glass
import com.staros.vr.ui.hbox
import com.staros.vr.ui.iconButton
import com.staros.vr.ui.label
import com.staros.vr.ui.lp
import com.staros.vr.ui.pill
import com.staros.vr.ui.pressable
import com.staros.vr.ui.round
import com.staros.vr.ui.toggleIcon
import com.staros.vr.ui.vbox
import java.net.URLEncoder

/**
 * A website in its own VR window. Web apps (WhatsApp, YouTube...) show just the site; the browser
 * adds back/forward, an address box, bookmarks and tabs. Pages are laid out at a desktop-like
 * width (in CSS pixels) whatever the phone's density, then scaled into the window.
 */
class WebWindow(
    private val sys: StarSystem,
    startUrl: String,
    title: String,
    desktop: Boolean,
    private val game: Boolean,
    private val browser: Boolean = false,
    private val app: WebApp? = null,
) : TabEvents, TextTarget {
    companion object {
        /** Watching (cinema mode): the screen goes this many times further, out of reach ... */
        const val CINEMA_BACK = 1.8f
        /** ... and this many times bigger to the eye. */
        const val CINEMA_GROW = 1.55f
    }

    private val ctx = sys.ui
    private val act = sys.activity
    val window: VrWindow
    private val frame: WindowFrame
    private val stage = FrameLayout(ctx)
    private val scaled = FrameLayout(act)
    private val noticeBox = FrameLayout(ctx)
    private val toolbar: LinearLayout?
    private val address: InputField?
    private val tabs = ArrayList<WebTab>()
    /** A site opened as an app keeps its own name in the bar, whatever page it is on. */
    private val appTitle: String? = if (browser) null else title
    private var current: WebTab? = null
    private var fullscreenView: View? = null
    private var fullscreenDone: (() -> Unit)? = null
    var gameMode = false
        private set
    private var cinema = false
    private var desktopMode = desktop
    private val desktopBtn: FrameLayout
    private val cinemaBtn: FrameLayout

    val hasEditableFocus get() = current?.hasEditableFocus == true
    override val hint: String get() = current?.title ?: ""

    // Declared before init: Kotlin initialises properties in source order, and init already uses these.
    private var startPage: View? = null
    private val hideKb = Runnable { if (sys.keyboard.target === this) sys.keyboard.hide() }
    private val autoHide = Runnable { hideNotice() }
    /** «رجوع» on the page itself (top corner): there whenever the page can go back, even while a film plays. */
    private val floatBack: View = ctx.iconButton(Glyph.Kind.BACK, ctx.getString(R.string.web_back), sizeDp = 60, iconDp = 30) { back() }.apply {
        background = ctx.pressable(30f, normal = 0xC81A2233.toInt())
        visibility = View.GONE
    }
    private val checkBack = Runnable { updateBack() }

    init {
        desktopBtn = ctx.toggleIcon(Glyph.Kind.DESKTOP, ctx.getString(R.string.web_desktop)) { v -> setDesktop(v.isSelected) }
        desktopBtn.isSelected = desktop
        cinemaBtn = ctx.toggleIcon(Glyph.Kind.CINEMA, ctx.getString(R.string.web_cinema)) { v -> setCinema(v.isSelected) }
        val extras = ArrayList<View>()
        if (!browser) {
            extras.add(ctx.iconButton(Glyph.Kind.BACK, ctx.getString(R.string.web_back)) { back() })
            extras.add(ctx.iconButton(Glyph.Kind.RELOAD, ctx.getString(R.string.web_reload)) { current?.web?.reload() })
        }
        if (game) extras.add(ctx.iconButton(Glyph.Kind.PLAY, ctx.getString(R.string.web_play)) { setGameMode(true) })
        extras.add(desktopBtn); extras.add(cinemaBtn)
        frame = WindowFrame(ctx, title, extra = extras)
        if (WebChrome.showsAddress(browser)) {
            address = InputField(ctx, sys, ctx.getString(R.string.web_address_hint), onSubmit = { go(it) })
            toolbar = ctx.hbox(4) {
                setPadding(dp(10), dp(6), dp(10), dp(6))
                addView(ctx.iconButton(Glyph.Kind.BACK, ctx.getString(R.string.web_back)) { back() })
                addView(ctx.iconButton(Glyph.Kind.FORWARD, ctx.getString(R.string.web_forward)) { current?.web?.let { if (it.canGoForward()) it.goForward() } })
                addView(ctx.iconButton(Glyph.Kind.RELOAD, ctx.getString(R.string.web_reload)) { current?.web?.reload() })
                addView(address, lp(0, dp(46), 1f))
                addView(ctx.iconButton(Glyph.Kind.BOOKMARK, ctx.getString(R.string.web_bookmark)) { toggleBookmark() })
                addView(ctx.iconButton(Glyph.Kind.TABS, ctx.getString(R.string.web_tabs)) { showTabs() })
            }
        } else { address = null; toolbar = null }
        val body = ctx.vbox {
            if (toolbar != null) addView(toolbar, lp(Ui.MATCH, ctx.dp(58)))
            addView(stage, lp(Ui.MATCH, 0, 1f))
        }
        frame.content.addView(body)
        stage.layoutDirection = View.LAYOUT_DIRECTION_LTR
        stage.addView(scaled, FrameLayout.LayoutParams(1, 1, Gravity.TOP or Gravity.LEFT))
        stage.addView(noticeBox, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.TOP))
        // (The stage is laid out left to right, so its start is its left corner.)
        if (!browser) stage.addView(floatBack, FrameLayout.LayoutParams(ctx.dp(60), ctx.dp(60), Gravity.TOP or Gravity.START).apply {
            marginStart = ctx.dp(14); topMargin = ctx.dp(14)
        })
        stage.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob -> if (r - l != or_ - ol || b - t != ob - ot) fit() }
        val geo = sys.inFront(StarSystem.WINDOW_WIDTH, 620f / 960f)
        window = sys.open(Panel.Kind.WINDOW, frame, 960, 620, geo)
        window.frame = frame
        frame.curved = geo.curved
        frame.actions = window.actions { close() }
        sys.gl { sys.renderer.input.setFocused(window.panel); window.panel.nearHoverOnly = true }
        if (browser && startUrl.isEmpty()) newTab(null) else newTab(startUrl)
        if (game) setGameMode(true)
        app?.note(sys.settings.language)?.let { showNotice(it, seconds = 14f) }
    }

    // ---------------------------------------------------------------- layout
    /** Size of the page in CSS pixels: the width a desktop or tablet page expects. */
    private fun cssWidth() = if (desktopMode || cinema) 1280f else 1024f

    private fun fit() {
        val w = stage.width; val h = stage.height
        if (w <= 0 || h <= 0) return
        val density = sys.deviceDensity
        val webW = (cssWidth() * density).toInt()
        val s = w.toFloat() / webW
        val webH = (h / s).toInt()
        scaled.layoutParams = FrameLayout.LayoutParams(webW, webH, Gravity.TOP or Gravity.LEFT)
        scaled.pivotX = 0f; scaled.pivotY = 0f
        scaled.scaleX = s; scaled.scaleY = s
    }

    // ---------------------------------------------------------------- tabs
    private fun newTab(url: String?) {
        val t = WebTab(act, this, desktopMode).also { it.gamepadShim = game; it.spatialAudio = sys.settings.spatialAudio }
        tabs.add(t)
        select(t)
        if (url != null) t.load(url) else showStartPage()
    }


    private fun showStartPage() {
        val page = ctx.vbox(14) {
            setPadding(dp(60), dp(40), dp(60), dp(20))
            background = round(Ui.BG, 0f)
            addView(ctx.label(ctx.getString(R.string.web_start_title), 26f, bold = true))
            val bm = sys.settings.bookmarks.lines().filter { it.contains('\t') }
            if (bm.isNotEmpty()) {
                addView(ctx.label(ctx.getString(R.string.web_bookmarks), 16f, Ui.TEXT2))
                addView(ctx.hbox(10) { bm.take(8).forEach { line -> val (n, u) = line.split('\t', limit = 2); addView(ctx.pill(n.take(18)) { go(u) }) } })
            }
            val hist = sys.settings.history.lines().filter { it.contains('\t') }.take(8)
            if (hist.isNotEmpty()) {
                addView(ctx.label(ctx.getString(R.string.web_history), 16f, Ui.TEXT2))
                hist.forEach { line -> val (n, u) = line.split('\t', limit = 2)
                    addView(ctx.label(n.ifBlank { u }, 17f).apply { isClickable = true; background = ctx.pressableRow(); setPadding(dp(12), dp(8), dp(12), dp(8)); setOnClickListener { go(u) } }) }
            }
        }
        startPage?.let { stage.removeView(it) }
        startPage = page
        stage.addView(page, 1, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        address?.activate()
    }

    private fun hideStartPage() { startPage?.let { stage.removeView(it) }; startPage = null }

    private fun select(t: WebTab) {
        current = t
        scaled.removeAllViews()
        scaled.addView(t.web, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        fullscreenView?.let { scaled.addView(it, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH)) }
        frame.setTitle(frameTitle(t.title))
        address?.set(t.url)
        updateBack()
    }

    /** The page's own «رجوع» shows when there is somewhere to go back to (and not over a full-screen film). */
    private fun updateBack() {
        if (browser) return
        val can = fullscreenView == null && current?.web?.canGoBack() == true
        floatBack.visibility = if (can) View.VISIBLE else View.GONE
    }

    private fun frameTitle(pageTitle: String) = WebChrome.title(appTitle, pageTitle, ctx.getString(R.string.web_browser))

    private fun showTabs() {
        val list = ctx.vbox(8) {
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = round(0xF2161A22.toInt(), dp(18).toFloat())
            tabs.forEach { t ->
                addView(ctx.hbox(6) {
                    addView(ctx.label(t.title.ifBlank { t.url.ifBlank { ctx.getString(R.string.web_new_tab) } }, 17f).apply {
                        isClickable = true; background = ctx.pressableRow(); setPadding(dp(12), dp(10), dp(12), dp(10))
                        setOnClickListener { hideNotice(); hideStartPage(); select(t) }
                    }, lp(0, Ui.WRAP, 1f))
                    addView(ctx.iconButton(Glyph.Kind.CLOSE, ctx.getString(R.string.win_close)) { hideNotice(); closeTab(t) })
                })
            }
            addView(ctx.pill(ctx.getString(R.string.web_new_tab), Glyph.Kind.PLUS) { hideNotice(); newTab(null) })
        }
        showOverlay(list)
    }

    private fun closeTab(t: WebTab) {
        tabs.remove(t); t.destroy()
        if (tabs.isEmpty()) { close(); return }
        if (current === t) select(tabs.last())
    }

    // ---------------------------------------------------------------- browsing
    fun go(input: String) {
        val text = input.trim()
        if (text.isEmpty()) return
        val url = when {
            text.startsWith("http://") || text.startsWith("https://") -> text
            !text.contains(' ') && text.contains('.') -> "https://$text"
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(text, "UTF-8")
        }
        hideStartPage()
        val t = current ?: return newTab(url)
        t.load(url)
    }

    fun back() {
        if (fullscreenView != null) { fullscreenDone?.invoke(); return }
        if (cinema) { setCinema(false); return }
        val w = current?.web ?: return
        if (w.canGoBack()) w.goBack()
        sys.main.removeCallbacks(checkBack); sys.main.postDelayed(checkBack, 600)
    }

    private fun toggleBookmark() {
        val t = current ?: return
        val lines = sys.settings.bookmarks.lines().filter { it.contains('\t') }.toMutableList()
        val existing = lines.indexOfFirst { it.endsWith("\t" + t.url) }
        if (existing >= 0) { lines.removeAt(existing); sys.toasts.show(ctx.getString(R.string.web_bookmark_removed)) }
        else { lines.add(0, t.title.replace('\t', ' ').ifBlank { t.url } + "\t" + t.url); sys.toasts.show(ctx.getString(R.string.web_bookmark_added)) }
        sys.settings.bookmarks = lines.take(50).joinToString("\n")
    }

    private fun setDesktop(on: Boolean) {
        desktopMode = on
        tabs.forEach { it.setDesktop(on) }
        fit()
    }

    /**
     * Cinema mode: the screen grows and moves back, the bar hides until you look at it, and you
     * pick where to watch (a cinema hall, what is in front of you, space...). Off again: your own
     * place comes back.
     */
    private fun setCinema(on: Boolean, ask: Boolean = true) {
        if (cinema == on) return
        cinema = on
        cinemaBtn.isSelected = on
        fit()
        frame.autoHideBar = on
        sys.gl {
            val t = window.panel.target
            // Watching: it goes back out of reach and grows bigger to the eye; it comes back when the film ends.
            if (on) { t.width *= CINEMA_GROW * CINEMA_BACK; t.distance *= CINEMA_BACK }
            else { t.width /= CINEMA_GROW * CINEMA_BACK; t.distance = (t.distance / CINEMA_BACK).coerceAtLeast(PanelGeometry.MIN_DISTANCE) }
        }
        if (on) { sys.startWatching(this); if (!gameMode && ask) showPlaces() }
        else { hideNotice(); sys.stopWatching(this) }
    }

    /** "وين تبي تتفرج؟": the places to watch in, plus "stay here". */
    private fun showPlaces() {
        val box = ctx.vbox(14) {
            setPadding(dp(26), dp(22), dp(26), dp(22))
            background = ctx.glass(24f, Ui.SHEET, Ui.SHEET_TOP)
            frost(dp(24).toFloat())
            addView(ctx.label(ctx.getString(R.string.web_where_watch), 22f, bold = true))
            addView(ctx.hbox(10) {
                for (id in CinemaPlaces.CHOICES) {
                    val def = com.staros.vr.env.Environments.byId(id)
                    addView(ctx.pill(ctx.getString(def.nameRes), if (id == com.staros.vr.env.Environments.HOME.id) Glyph.Kind.ROOM else null,
                        primary = id == sys.currentEnvironment) { hideNotice(); sys.watchIn(id) })
                }
                addView(ctx.pill(ctx.getString(R.string.web_stay_here)) { hideNotice() })
            })
        }
        showOverlay(box)
        sys.main.removeCallbacks(autoHide)
        sys.main.postDelayed(autoHide, 20_000)
    }

    private fun setGameMode(on: Boolean) {
        gameMode = on
        if (on) {
            if (!cinema) setCinema(true)
            showNotice(ctx.getString(R.string.web_game_on), seconds = 5f)
            current?.web?.requestFocus()
        } else showNotice(ctx.getString(R.string.web_game_off), seconds = 4f)
    }

    /** Tap on the phone screen while playing: give the gamepad back to Star OS. */
    fun pauseGame() { if (gameMode) setGameMode(false) }

    // ---------------------------------------------------------------- gamepad for cloud games
    private fun fromGamepad(source: Int) = (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
        (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK || (source and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD

    fun forwardGameKey(e: KeyEvent): Boolean {
        if (!gameMode || !fromGamepad(e.source)) return false
        current?.web?.dispatchKeyEvent(e)
        return true
    }

    fun forwardGameMotion(e: MotionEvent): Boolean {
        if (!gameMode || !fromGamepad(e.source)) return false
        current?.web?.dispatchGenericMotionEvent(e)
        return true
    }

    // ---------------------------------------------------------------- keyboard
    override fun insert(text: String) { current?.insertText(text) }
    override fun backspace() { current?.key(KeyEvent.KEYCODE_DEL) }
    override fun enter() { current?.key(KeyEvent.KEYCODE_ENTER) }

    fun focusTextAndType() {
        current?.focusFirstField()
        sys.showKeyboard(this, window.panel)
    }

    // ---------------------------------------------------------------- tab events
    override fun onTitle(tab: WebTab, title: String) {
        if (tab === current) frame.setTitle(frameTitle(title))
        noteGame(tab)
        if (browser && sys.settings.keepHistory && title.isNotBlank()) remember(tab.url, title)
    }

    private fun remember(url: String, title: String) {
        if (url.isBlank()) return
        val lines = sys.settings.history.lines().filter { it.contains('\t') && !it.endsWith("\t$url") }
        sys.settings.history = (listOf(title.replace('\t', ' ') + "\t" + url) + lines).take(60).joinToString("\n")
    }

    override fun onUrl(tab: WebTab, url: String) {
        if (tab === current && sys.keyboard.target !== address) address?.set(url)
        // The page's history updates a moment after its address does.
        updateBack(); sys.main.removeCallbacks(checkBack); sys.main.postDelayed(checkBack, 600)
        noteGame(tab)
    }

    /** Xbox Cloud Gaming: a game's page means you are playing it; remember it with the other games. */
    private fun noteGame(tab: WebTab) {
        if (app?.id != "xbox") return
        RecentGames.xboxGame(tab.url, tab.title)?.let { sys.notePlayed(it) }
    }


    override fun onEditableFocus(tab: WebTab, focused: Boolean, hint: String) {
        if (tab !== current) return
        sys.main.removeCallbacks(hideKb)
        if (focused) sys.showKeyboard(this, window.panel)
        else sys.main.postDelayed(hideKb, 350)
    }

    override fun onNotice(tab: WebTab, kind: Notice, detail: String) {
        val msg = when (kind) {
            Notice.PERMISSION -> ctx.getString(R.string.web_notice_permission)
            Notice.DOWNLOAD -> ctx.getString(R.string.web_notice_download)
            Notice.FILE -> ctx.getString(R.string.web_notice_file)
            Notice.LOCATION -> ctx.getString(R.string.web_notice_location)
            Notice.GOOGLE_SIGNIN -> ctx.getString(R.string.web_notice_google)
            Notice.ERROR -> ctx.getString(R.string.web_notice_error)
            Notice.OFFLINE -> ctx.getString(R.string.web_notice_offline)
            Notice.POPUP -> ctx.getString(R.string.web_notice_popup)
        }
        val offerApp = kind == Notice.GOOGLE_SIGNIN || kind == Notice.ERROR
        val action = when {
            kind == Notice.OFFLINE -> ctx.getString(R.string.web_retry) to { current?.web?.reload(); Unit }
            else -> (if (offerApp) officialAppAction() else null)
                ?: if (kind == Notice.ERROR) ctx.getString(R.string.web_reload) to { current?.web?.reload(); Unit } else null
        }
        // A failed page leaves only the WebView's small error text behind: keep the reason up longer.
        showNotice(msg, action, seconds = when (kind) { Notice.ERROR -> 25f; Notice.OFFLINE -> 40f; else -> 7f })
    }

    /** The internet is back: pages that failed for want of it open again. */
    fun onNetworkBack() {
        for (t in tabs) if (t.failedOffline) t.web.reload()
    }

    private fun officialAppAction(): Pair<String, () -> Unit>? {
        val pkg = app?.appPackage ?: return null
        if (!sys.apps.isInstalled(pkg)) return null
        return ctx.getString(R.string.web_open_app) to { openOfficialApp(pkg) }
    }

    private fun openOfficialApp(pkg: String) {
        val i = act.packageManager.getLaunchIntentForPackage(pkg)
        val ok = i != null && try { act.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (_: Throwable) { false }
        if (!ok) sys.toasts.show(ctx.getString(R.string.lib_open_failed))
    }

    /** Gets first look at links that would leave the browser (a sign-in returning to Star OS). */
    var interceptExternal: ((Uri) -> Boolean)? = null

    override fun onExternal(tab: WebTab, uri: Uri) {
        if (interceptExternal?.invoke(uri) == true) return
        val intent = try { if (uri.scheme == "intent") Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, uri) }
            catch (_: Throwable) { null } ?: return
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null; intent.selector = null
        // A page may not hand our URI grants to another app.
        intent.flags = 0
        val fallback = intent.getStringExtra("browser_fallback_url")
        val canOpen = intent.resolveActivity(act.packageManager) != null
        if (canOpen) {
            showNotice(ctx.getString(R.string.web_notice_external), ctx.getString(R.string.web_open_outside) to {
                try { act.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {}
            })
        } else if (fallback != null && (fallback.startsWith("https://") || fallback.startsWith("http://"))) {
            tab.load(fallback)
        }
    }

    override fun onFullscreen(tab: WebTab, view: View?, done: (() -> Unit)?) {
        fullscreenView?.let { scaled.removeView(it) }
        fullscreenView = view; fullscreenDone = done
        updateBack()
        if (view != null) {
            scaled.addView(view, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            // Settings say: ask where to watch, go straight to the cinema place, or stay as you are.
            if (!cinema) when (CinemaPlaces.onFullscreen(sys.settings.cinemaOnFullscreen)) {
                CinemaPlaces.OnFullscreen.ASK -> setCinema(true)
                CinemaPlaces.OnFullscreen.GO -> { setCinema(true, ask = false); sys.watchIn(CinemaPlaces.placeOrHall(sys.settings.cinemaPlace)) }
                CinemaPlaces.OnFullscreen.STAY -> {}
            }
            frame.showBar(false)
        } else {
            frame.showBar(true)
            if (cinema && !gameMode) setCinema(false)
        }
    }

    override fun onJsDialog(tab: WebTab, kind: String, message: String, default: String?, answer: (Boolean, String?) -> Unit) {
        var field: InputField? = null
        val box = ctx.vbox(14) {
            setPadding(dp(24), dp(20), dp(24), dp(20))
            background = round(0xF7161A22.toInt(), dp(18).toFloat())
            addView(ctx.label(message.take(500), 18f, lines = 8))
            if (kind == "prompt") {
                field = InputField(ctx, sys, "", onSubmit = {}).also { f -> f.set(default ?: ""); addView(f, lp(Ui.MATCH, dp(50))) }
            }
            addView(ctx.hbox(10) {
                gravity = Gravity.END
                if (kind != "alert") addView(ctx.pill(ctx.getString(R.string.cancel)) { hideNotice(); answer(false, null) })
                addView(ctx.pill(ctx.getString(R.string.ok), primary = true) { hideNotice(); answer(true, field?.value) })
            })
        }
        showOverlay(box)
        field?.activate()
    }

    override fun onCrashed(tab: WebTab) {
        val url = tab.url
        val i = tabs.indexOf(tab)
        tab.destroy()
        val fresh = WebTab(act, this, desktopMode).also { it.gamepadShim = game; it.spatialAudio = sys.settings.spatialAudio }
        if (i >= 0) tabs[i] = fresh else tabs.add(fresh)
        select(fresh)
        if (url.isNotBlank()) fresh.load(url)
        showNotice(ctx.getString(R.string.web_notice_crash))
    }

    // ---------------------------------------------------------------- notices

    fun showNotice(message: String, action: Pair<String, () -> Unit>? = null, seconds: Float = 7f) {
        val box = ctx.hbox(12) {
            setPadding(dp(18), dp(12), dp(12), dp(12))
            background = round(0xF2202734.toInt(), dp(16).toFloat())
            addView(ctx.glyphViewSmall(Glyph.Kind.INFO))
            addView(ctx.label(message, 16f, lines = 4), lp(0, Ui.WRAP, 1f))
            if (action != null) addView(ctx.pill(action.first, primary = true) { hideNotice(); action.second() })
            addView(ctx.iconButton(Glyph.Kind.CLOSE, ctx.getString(R.string.win_close)) { hideNotice() })
        }
        showOverlay(box, top = true)
        sys.main.removeCallbacks(autoHide)
        sys.main.postDelayed(autoHide, (seconds * 1000).toLong())
    }

    private fun showOverlay(v: View, top: Boolean = false) {
        noticeBox.removeAllViews()
        val lpn = FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, if (top) Gravity.TOP else Gravity.CENTER)
        lpn.setMargins(ctx.dp(24), ctx.dp(16), ctx.dp(24), ctx.dp(16))
        noticeBox.addView(v, lpn)
        noticeBox.layoutParams = FrameLayout.LayoutParams(Ui.MATCH, if (top) Ui.WRAP else Ui.MATCH)
        noticeBox.visibility = View.VISIBLE
    }

    private fun hideNotice() { noticeBox.removeAllViews(); noticeBox.visibility = View.GONE }

    // ---------------------------------------------------------------- lifecycle
    fun onPause() { tabs.forEach { it.web.onPause() } }

    /** Where this window is, left (-1) to right (1) of where you look: its video's sound follows. */
    fun setPan(v: Float) { tabs.forEach { it.setPan(v) } }
    fun onResume() { tabs.forEach { it.web.onResume() } }

    fun close() {
        sys.main.removeCallbacks(checkBack)
        if (sys.keyboard.target === this) sys.keyboard.hide()
        if (cinema) sys.stopWatching(this)
        destroy()
        window.close()
        sys.onWebClosed(this)
    }

    fun destroy() {
        tabs.forEach { it.destroy() }
        tabs.clear()
    }
}

private fun android.content.Context.glyphViewSmall(k: Glyph.Kind) =
    android.widget.ImageView(this).apply { setImageDrawable(Glyph(k, Ui.ACCENT)); layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)) }

fun android.content.Context.pressableRow() = pressable(12f, normal = android.graphics.Color.TRANSPARENT)
