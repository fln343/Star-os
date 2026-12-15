package com.staros.vr.ui

import android.content.Context
import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/** Lays children out in equal columns, rows as needed (right-to-left in Arabic). */
class TileGrid(context: Context, private val columns: Int, private val gapDp: Int = 12, private val tileHeightDp: Int = 150) : ViewGroup(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val gap = dp(gapDp)
        val cw = (w - gap * (columns - 1)) / columns
        val ch = dp(tileHeightDp)
        for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY))
        val rows = (childCount + columns - 1) / columns
        setMeasuredDimension(w, if (rows == 0) 0 else rows * ch + (rows - 1) * gap)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val gap = dp(gapDp)
        val cw = (w - gap * (columns - 1)) / columns
        val ch = dp(tileHeightDp)
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        for (i in 0 until childCount) {
            val col = i % columns; val row = i / columns
            val x = if (rtl) w - (col + 1) * cw - col * gap else col * (cw + gap)
            val y = row * (ch + gap)
            getChildAt(i).layout(x, y, x + cw, y + ch)
        }
    }
}

/** A tile: the real icon (app or website) in a circle and its name under it. */
fun Context.tile(name: String, icon: Bitmap?, iconDp: Int = 76, onClick: () -> Unit): LinearLayout {
    val holder = roundIcon()
    if (icon != null) holder.setRoundIcon(icon) else holder.setRoundPlaceholder()
    return vbox(8) {
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(6), dp(10), dp(6), dp(6))
        background = pressable(20f, normal = android.graphics.Color.TRANSPARENT)
        isClickable = true; isFocusable = true
        contentDescription = name
        addView(holder, LinearLayout.LayoutParams(dp(iconDp), dp(iconDp)))
        addView(label(name, 16f, lines = 2, gravity = Gravity.CENTER), lp(Ui.MATCH, Ui.WRAP))
        setOnClickListener { onClick() }
        tag = holder
    }
}

fun LinearLayout.setTileIcon(b: Bitmap?) {
    val holder = tag as? FrameLayout ?: return
    if (b != null) holder.setRoundIcon(b)
}

/** A tile with one of Star OS's own glyphs (for "add", not for anyone's logo). */
fun LinearLayout.setTileGlyph(kind: Glyph.Kind) {
    val holder = tag as? FrameLayout ?: return
    val iv = holder.getChildAt(0) as? ImageView ?: return
    iv.setImageDrawable(Glyph(kind))
}

fun Context.sectionTitle(text: String) = label(text, 18f, Ui.TEXT2, bold = true).apply { setPadding(dp(4), dp(18), dp(4), dp(10)) }

fun Context.divider() = View(this).apply { setBackgroundColor(Ui.LINE); layoutParams = LinearLayout.LayoutParams(Ui.MATCH, dp(1)) }
