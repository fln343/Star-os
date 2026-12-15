package com.staros.vr.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.staros.vr.R
import com.staros.vr.panel.PanelHost

/** What the buttons on a window's bar ask for. */
interface WindowActions {
    fun smaller() {}
    fun bigger() {}
    fun closer() {}
    fun farther() {}
    fun toggleCurve() {}
    fun close() {}
}

/**
 * A window's look: a bar on top (icon + title you can grab to move it, then curve / size /
 * distance / close buttons) and the content under it. Every window gets these buttons so the
 * person can resize and place it even without a gamepad.
 */
@SuppressLint("ViewConstructor")
class WindowFrame(
    context: Context,
    title: String,
    initialActions: WindowActions = object : WindowActions {},
    closable: Boolean = true,
    extra: List<View> = emptyList(),
) : LinearLayout(context) {
    var actions: WindowActions = initialActions
    val bar: LinearLayout
    val titleArea: LinearLayout
    private val titleView: TextView
    private val icon: ImageView
    val content = FrameLayout(context)
    private val curveBtn: FrameLayout
    private val barLine = View(context).apply { setBackgroundColor(Ui.LINE) }
    var curved = false
        set(v) { field = v; (curveBtn.getChildAt(0) as ImageView).setImageDrawable(Glyph(if (v) Glyph.Kind.FLAT else Glyph.Kind.CURVE)) }

    init {
        orientation = VERTICAL
        background = context.glass(28f, Ui.BG, Ui.BAR)
        clipToOutline = true
        val s = context.getString(R.string.win_curve)
        bar = context.hbox(2) {
            setPadding(dp(16), 0, dp(12), 0)
        }
        icon = ImageView(context).apply { visibility = GONE }
        titleView = context.label(title, 17f, bold = true)
        titleArea = context.hbox(10) {
            addView(icon, LinearLayout.LayoutParams(dp(28), dp(28)))
            addView(titleView, lp(0, Ui.WRAP, 1f))
            // Grip dots show this part can be grabbed.
            addView(View(context).apply { background = round(0x55FFFFFF, dp(3).toFloat()) }, lp(dp(46), dp(6)))
        }
        bar.addView(titleArea, lp(0, Ui.MATCH, 1f))
        for (v in extra) bar.addView(v)
        if (extra.isNotEmpty()) bar.addView(View(context).apply { setBackgroundColor(Ui.LINE) }, lp(dp(1), dp(28)))
        curveBtn = context.iconButton(Glyph.Kind.CURVE, s) { actions.toggleCurve() }
        bar.addView(curveBtn)
        bar.addView(context.iconButton(Glyph.Kind.MINUS, context.getString(R.string.win_smaller)) { actions.smaller() })
        bar.addView(context.iconButton(Glyph.Kind.PLUS, context.getString(R.string.win_bigger)) { actions.bigger() })
        bar.addView(context.iconButton(Glyph.Kind.NEAR, context.getString(R.string.win_closer)) { actions.closer() })
        bar.addView(context.iconButton(Glyph.Kind.FAR, context.getString(R.string.win_farther)) { actions.farther() })
        if (closable) bar.addView(context.iconButton(Glyph.Kind.CLOSE, context.getString(R.string.win_close)) { actions.close() })
        addView(bar, lp(Ui.MATCH, dp(64)))
        addView(barLine, lp(Ui.MATCH, dp(1)))
        addView(content, lp(Ui.MATCH, 0, 1f))
    }

    /**
     * The home look: no window behind the content, the bar becomes a floating glass pill and the
     * page puts its own glass cards on the place.
     */
    fun floating() {
        background = null
        clipToOutline = false
        barLine.visibility = GONE
        bar.background = context.glass(26f)
        (bar.layoutParams as LayoutParams).bottomMargin = dp(16)
        bar.requestLayout()
    }

    /**
     * Cinema mode: the bar (and the glass around the page) fades away so only the picture is left;
     * look at or point near the top of the window and it comes back.
     */
    var autoHideBar = false
        set(v) {
            field = v
            removeCallbacks(fadeBar)
            if (v) postDelayed(fadeBar, 2500) else showBarNow()
        }
    private val fadeBar = Runnable {
        if (!autoHideBar) return@Runnable
        bar.animate().alpha(0f).setDuration(350).start()
        background?.alpha = 0
        barLine.alpha = 0f
    }

    private fun showBarNow() {
        bar.animate().cancel()
        bar.alpha = 1f
        background?.alpha = 255
        barLine.alpha = 1f
    }

    override fun dispatchHoverEvent(event: android.view.MotionEvent): Boolean {
        if (autoHideBar) {
            val nearTop = event.y <= bar.bottom + dp(70)
            if (nearTop && event.actionMasked != android.view.MotionEvent.ACTION_HOVER_EXIT) {
                removeCallbacks(fadeBar)
                if (bar.alpha < 1f) showBarNow()
            } else {
                removeCallbacks(fadeBar)
                postDelayed(fadeBar, 1800)
            }
        }
        return super.dispatchHoverEvent(event)
    }

    fun setTitle(t: String) { titleView.text = t }

    fun setIcon(b: Bitmap?) {
        if (b == null) { icon.visibility = GONE; return }
        icon.setImageDrawable(BitmapDrawable(resources, b)); icon.visibility = VISIBLE
    }

    fun showBar(show: Boolean) {
        bar.visibility = if (show) VISIBLE else GONE
        if (background != null) barLine.visibility = bar.visibility
        reportGrab()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        reportGrab()
    }

    private fun reportGrab() {
        val host = parent as? PanelHost ?: return
        if (bar.visibility == VISIBLE) host.setGrabViews(titleArea) else host.grabZones = emptyList()
    }
}

/** A bar button that toggles a look (desktop site, cinema) and shows when it is on. */
fun Context.toggleIcon(kind: Glyph.Kind, desc: String, onClick: (View) -> Unit): FrameLayout =
    iconButton(kind, desc) {}.apply {
        setOnClickListener { isSelected = !isSelected; onClick(this) }
        background = pressable(22f, normal = android.graphics.Color.TRANSPARENT, selected = Ui.ACCENT_BG)
        foregroundGravity = Gravity.CENTER
    }
