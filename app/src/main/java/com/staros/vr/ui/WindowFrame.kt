package com.staros.vr.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.staros.vr.R
import com.staros.vr.panel.PanelHost
import com.staros.vr.panel.frost

/** What the buttons under a window ask for. */
interface WindowActions {
    fun smaller() {}
    fun bigger() {}
    fun closer() {}
    fun farther() {}
    fun toggleCurve() {}
    fun close() {}
    /** The screen's diagonal in inches, or 0 when it is not known. */
    fun inches(): Int = 0
    /** Turns focus mode (everything else goes dark) on or off; returns whether it is on now. */
    fun toggleFocus(): Boolean = false
    fun focusOn(): Boolean = false
    /** Hands are tracked: size and distance are done by hand, so their buttons are not shown. */
    fun handsOn(): Boolean = false
}

/**
 * A window's look: see-through glass with the page in it, and under it a white bar you grab to
 * move the window, a close circle on one side and a "more" circle on the other.
 *
 * Size and distance are done by hand: pinch the bar and pull or push (or throw), pinch the window
 * with both hands and spread them. The size in inches shows while you do it. "More" holds curved
 * or flat, focus mode and the size; bigger / smaller / closer / farther buttons are only there when
 * the hands are not tracked. No app name or logo on top: the page is the window.
 */
@SuppressLint("ViewConstructor")
class WindowFrame(
    context: Context,
    title: String,
    initialActions: WindowActions = object : WindowActions {},
    closable: Boolean = true,
    extra: List<View> = emptyList(),
    /** Windows you watch or work in can go into focus mode; the keyboard cannot. */
    focusable: Boolean = true,
) : LinearLayout(context) {
    var actions: WindowActions = initialActions
    /** The glass the page sits on. */
    val glassBox = FrameLayout(context)
    val content = FrameLayout(context)
    /** The strip under the window: close, the grab bar, more. */
    val bar: LinearLayout
    /** The part of the strip you grab (the white bar and the space around it). */
    val titleArea: FrameLayout
    private val grip = View(context)
    private val menu: LinearLayout
    private val menuScroll: HorizontalScrollView
    private val curveItem: LinearLayout
    private val focusItem: LinearLayout?
    private val sizeLabel: TextView
    private val moreBtn: FrameLayout
    private val closeBtn: FrameLayout?
    /** Buttons for people without tracked hands (gaze or tap only). */
    private val noHandItems = ArrayList<View>()
    /** The size in inches, big in the middle, while the hands resize the window. */
    private val sizeHint: TextView
    private val hideHint = Runnable { sizeHint.animate().alpha(0f).setDuration(400).start() }
    var curved = false
        set(v) {
            field = v
            setItem(curveItem, if (v) Glyph.Kind.FLAT else Glyph.Kind.CURVE,
                context.getString(if (v) R.string.win_make_flat else R.string.win_make_curved))
        }

    init {
        orientation = VERTICAL
        contentDescription = title
        glassBox.background = context.glass(GLASS_RADIUS, Ui.BG, Ui.BAR).apply { setStroke(dp(1), Ui.WIN_EDGE) }
        glassBox.clipToOutline = true
        glassBox.frost(dp(GLASS_RADIUS).toFloat())
        glassBox.addView(content, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        // The choices that "more" opens, floating over the bottom of the window.
        menu = context.hbox(4) {
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = context.glass(34f, Ui.MENU, Ui.MENU_TOP)
        }
        for (v in extra) menu.addView(wrapExtra(v))
        if (extra.isNotEmpty()) menu.addView(View(context).apply { setBackgroundColor(Ui.LINE) }, lp(dp(1), dp(54)))
        curveItem = menuItem(Glyph.Kind.CURVE, context.getString(R.string.win_make_curved)) { actions.toggleCurve() }
        menu.addView(curveItem)
        noHandItems += menuItem(Glyph.Kind.MINUS, context.getString(R.string.win_smaller)) { actions.smaller(); updateSizeSoon() }
        noHandItems += menuItem(Glyph.Kind.PLUS, context.getString(R.string.win_bigger)) { actions.bigger(); updateSizeSoon() }
        noHandItems += menuItem(Glyph.Kind.NEAR, context.getString(R.string.win_closer)) { actions.closer() }
        noHandItems += menuItem(Glyph.Kind.FAR, context.getString(R.string.win_farther)) { actions.farther() }
        noHandItems.forEach { menu.addView(it) }
        focusItem = if (focusable) menuItem(Glyph.Kind.FOCUS, context.getString(R.string.win_focus)) {
            showFocus(actions.toggleFocus())
        }.also { menu.addView(it) } else null
        sizeLabel = context.label("", 15f, Ui.TEXT, bold = true, gravity = Gravity.CENTER).apply { setPadding(dp(10), 0, dp(6), 0) }
        menu.addView(sizeLabel, lp(Ui.WRAP, dp(74)))
        menuScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(menu, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP))
            visibility = GONE
        }
        glassBox.addView(menuScroll, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(16); leftMargin = dp(12); rightMargin = dp(12)
        })

        sizeHint = context.label("", 34f, Ui.TEXT, bold = true, gravity = Gravity.CENTER).apply {
            setPadding(dp(30), dp(12), dp(30), dp(12))
            background = context.glass(30f, Ui.MENU, Ui.MENU_TOP)
            alpha = 0f
        }
        glassBox.addView(sizeHint, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))

        // The strip under the window: only the white bar, like the approved look. Close and
        // "more" come in beside it when you point near the bottom of the window.
        grip.background = round(0xE0FFFFFF.toInt(), dp(6).toFloat())
        titleArea = FrameLayout(context).apply {
            contentDescription = context.getString(R.string.win_grab)
            addView(grip, FrameLayout.LayoutParams(dp(150), dp(11), Gravity.CENTER))
        }
        moreBtn = circle(Glyph.Kind.MORE, context.getString(R.string.win_more)) { toggleMenu() }
        closeBtn = if (closable) circle(Glyph.Kind.CLOSE, context.getString(R.string.win_close)) { actions.close() } else null
        bar = context.hbox(14) {
            gravity = Gravity.CENTER
            closeBtn?.let { addView(it) }
            addView(titleArea, lp(dp(250), Ui.MATCH))
            addView(moreBtn)
        }
        for (c in circles()) { c.alpha = 0f; c.visibility = INVISIBLE }
        addView(glassBox, lp(Ui.MATCH, 0, 1f))
        addView(bar, lp(Ui.MATCH, dp(BAR_DP)))
    }

    private fun circles() = listOfNotNull(closeBtn, moreBtn)

    /** Close and "more" beside the bar: shown while you point near the bottom of the window. */
    private fun showCircles(show: Boolean) {
        for (c in circles()) {
            c.animate().cancel()
            if (show) {
                c.visibility = VISIBLE
                c.animate().alpha(1f).setDuration(160).start()
            } else c.animate().alpha(0f).setDuration(220).withEndAction { c.visibility = INVISIBLE }.start()
        }
    }

    private val hideCircles = Runnable { if (!menuOpen) showCircles(false) }

    private fun circle(kind: Glyph.Kind, desc: String, onClick: () -> Unit): FrameLayout =
        context.iconButton(kind, desc, 44, 22, onClick).apply {
            background = context.pressable(25f, normal = Ui.MENU, hover = Ui.MENU_HOVER, pressed = Ui.CARD_PRESS)
        }

    /** An icon with its name under it. */
    private fun menuItem(kind: Glyph.Kind, text: String, onClick: () -> Unit): LinearLayout = context.vbox(4) {
        gravity = Gravity.CENTER
        isClickable = true; isFocusable = true
        contentDescription = text
        background = context.pressable(20f, normal = Color.TRANSPARENT)
        setPadding(dp(6), dp(4), dp(6), dp(4))
        minimumWidth = dp(70)
        addView(context.glyphView(kind, 26).apply { tag = ICON })
        addView(context.label(text, 13f, Ui.TEXT, gravity = Gravity.CENTER).apply { tag = TEXT })
        setOnClickListener { onClick() }
        layoutParams = lp(Ui.WRAP, dp(74))
    }

    private fun setItem(item: LinearLayout, kind: Glyph.Kind, text: String) {
        (item.findViewWithTag<View>(ICON) as? android.widget.ImageView)?.setImageDrawable(Glyph(kind))
        (item.findViewWithTag<View>(TEXT) as? TextView)?.text = text
        item.contentDescription = text
    }

    /** A page's own button (back, reload, cinema...) with its name under it, like the others. */
    private fun wrapExtra(v: View): LinearLayout = context.vbox(2) {
        gravity = Gravity.CENTER
        setPadding(dp(4), 0, dp(4), 0)
        minimumWidth = dp(70)
        addView(v, lp(dp(48), dp(48)))
        addView(context.label(v.contentDescription ?: "", 13f, Ui.TEXT, gravity = Gravity.CENTER))
        layoutParams = lp(Ui.WRAP, dp(74))
    }

    private fun showFocus(on: Boolean) {
        val item = focusItem ?: return
        item.isSelected = on
        setItem(item, Glyph.Kind.FOCUS, context.getString(if (on) R.string.win_focus_off else R.string.win_focus))
    }

    val menuOpen get() = menuScroll.visibility == VISIBLE

    fun toggleMenu() = showMenu(!menuOpen)

    fun showMenu(show: Boolean) {
        moreBtn.isSelected = show
        if (show) {
            updateSize()
            showFocus(actions.focusOn())
            val hands = actions.handsOn()
            noHandItems.forEach { it.visibility = if (hands) GONE else VISIBLE }
            menuScroll.animate().cancel()
            menuScroll.alpha = 0f; menuScroll.translationY = dp(14).toFloat()
            menuScroll.visibility = VISIBLE
            menuScroll.animate().alpha(1f).translationY(0f).setDuration(180).start()
        } else if (menuOpen) {
            menuScroll.animate().alpha(0f).translationY(dp(14).toFloat()).setDuration(150)
                .withEndAction { menuScroll.visibility = GONE }.start()
            removeCallbacks(hideCircles); postDelayed(hideCircles, 1500)
        }
    }

    private fun updateSizeSoon() = postDelayed({ updateSize() }, 60)

    fun updateSize() {
        val n = actions.inches()
        sizeLabel.text = if (n > 0) context.getString(R.string.win_inches, n) else ""
        sizeLabel.visibility = if (n > 0) VISIBLE else GONE
    }

    /** Shows the size in inches in the middle of the window for a moment (while resizing by hand). */
    fun showSizeHint(inches: Int) {
        if (inches <= 0) return
        sizeHint.text = context.getString(R.string.win_inches, inches)
        sizeHint.animate().cancel()
        sizeHint.alpha = 1f
        removeCallbacks(hideHint)
        postDelayed(hideHint, 900)
        if (menuOpen) updateSize()
    }

    /** The page's height over its width (for the size in inches). */
    val contentAspect: Float get() = if (glassBox.width > 0) glassBox.height.toFloat() / glassBox.width else 0.56f

    /** How much of the whole window's width is the glass (the home has the clock and status beside it). */
    val widthShare: Float get() {
        val host = generateSequence(parent) { it.parent }.firstOrNull { it is PanelHost } as? PanelHost
        return if (host != null && host.width > 0 && glassBox.width > 0) glassBox.width.toFloat() / host.width else 1f
    }

    /**
     * Cinema mode: the strip under the window (and the glass around the page) fades away so only
     * the picture is left; look at or point near the bottom of the window and it comes back.
     */
    var autoHideBar = false
        set(v) {
            field = v
            removeCallbacks(fadeBar)
            if (v) postDelayed(fadeBar, 2500) else showBarNow()
        }
    private val fadeBar = Runnable {
        if (!autoHideBar) return@Runnable
        showMenu(false)
        bar.animate().alpha(0f).setDuration(350).start()
        glassBox.background?.alpha = 0
    }

    private fun showBarNow() {
        bar.animate().cancel()
        bar.alpha = 1f
        glassBox.background?.alpha = 255
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        val near = event.y >= glassBox.bottom - dp(80) && event.actionMasked != MotionEvent.ACTION_HOVER_EXIT
        removeCallbacks(hideCircles)
        if (near) { if (circles().any { it.visibility != VISIBLE }) showCircles(true) }
        else postDelayed(hideCircles, 1500)
        if (autoHideBar) {
            val nearBottom = event.y >= bar.top - dp(90)
            removeCallbacks(fadeBar)
            if (nearBottom && event.actionMasked != MotionEvent.ACTION_HOVER_EXIT) {
                if (bar.alpha < 1f) showBarNow()
            } else postDelayed(fadeBar, 1800)
        }
        return super.dispatchHoverEvent(event)
    }

    /** The window's name: not drawn, read out for accessibility. */
    fun setTitle(t: String) { contentDescription = t }

    fun showBar(show: Boolean) {
        bar.visibility = if (show) VISIBLE else INVISIBLE
        if (!show) showMenu(false)
        reportGrab()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        reportGrab()
    }

    private fun reportGrab() {
        // The home's frame sits inside a bigger page (its clock floats above it): find the window itself.
        val host = generateSequence(parent) { it.parent }.firstOrNull { it is PanelHost } as? PanelHost ?: return
        if (bar.visibility == VISIBLE) host.setGrabViews(titleArea) else host.grabZones = emptyList()
    }

    companion object {
        /** Height of the strip under the window. */
        const val BAR_DP = 50
        /** Corner radius of a window's glass (the approved look). */
        const val GLASS_RADIUS = 44f
        private const val ICON = "icon"
        private const val TEXT = "text"
    }
}

/** A button that toggles a look (desktop site, cinema) and shows when it is on. */
fun Context.toggleIcon(kind: Glyph.Kind, desc: String, onClick: (View) -> Unit): FrameLayout =
    iconButton(kind, desc) {}.apply {
        setOnClickListener { isSelected = !isSelected; onClick(this) }
        background = pressable(22f, normal = Color.TRANSPARENT, selected = Ui.ACCENT_BG)
        foregroundGravity = Gravity.CENTER
    }
