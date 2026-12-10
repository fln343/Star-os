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
    var curved = false
        set(v) { field = v; (curveBtn.getChildAt(0) as ImageView).setImageDrawable(Glyph(if (v) Glyph.Kind.FLAT else Glyph.Kind.CURVE)) }

    init {
        orientation = VERTICAL
        background = round(Ui.BG, dp(22).toFloat())
        clipToOutline = true
        val s = context.getString(R.string.win_curve)
        bar = context.hbox(2) {
            setPadding(dp(14), 0, dp(10), 0)
            background = round(Ui.BAR, dp(22).toFloat())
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
        addView(content, lp(Ui.MATCH, 0, 1f))
    }

    fun setTitle(t: String) { titleView.text = t }

    fun setIcon(b: Bitmap?) {
        if (b == null) { icon.visibility = GONE; return }
        icon.setImageDrawable(BitmapDrawable(resources, b)); icon.visibility = VISIBLE
    }

    fun showBar(show: Boolean) { bar.visibility = if (show) VISIBLE else GONE; reportGrab() }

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
        background = pressable(22f, normal = android.graphics.Color.TRANSPARENT)
        foregroundGravity = Gravity.CENTER
    }
