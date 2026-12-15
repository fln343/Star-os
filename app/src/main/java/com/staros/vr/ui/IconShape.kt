package com.staros.vr.ui

import android.graphics.Bitmap
import android.graphics.Outline
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * Real icons in round tiles. An icon that brings its own background (a square or rounded square,
 * like most app icons) fills the circle; a logo on a clear background sits on a white circle,
 * smaller, so it never touches the edge. The icon itself is never redrawn.
 */
object IconShape {
    /** True when the icon is opaque well inside its corners (its own background). */
    fun fillsCircle(w: Int, h: Int, alphaAt: (Int, Int) -> Int): Boolean {
        if (w < 8 || h < 8) return false
        val pts = listOf(0.2f to 0.2f, 0.8f to 0.2f, 0.2f to 0.8f, 0.8f to 0.8f)
        return pts.all { (fx, fy) -> alphaAt((w * fx).toInt(), (h * fy).toInt()) > 200 }
    }

    fun fillsCircle(b: Bitmap): Boolean = try {
        if (b.config == Bitmap.Config.HARDWARE) true
        else fillsCircle(b.width, b.height) { x, y -> b.getPixel(x, y) ushr 24 }
    } catch (_: Throwable) { true }

    val OVAL = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) = outline.setOval(0, 0, view.width, view.height)
    }
}

/** A round holder for a real icon (see [IconShape]). */
fun android.content.Context.roundIcon(): FrameLayout = FrameLayout(this).apply {
    outlineProvider = IconShape.OVAL
    clipToOutline = true
    background = round(0x1FFFFFFF, 9999f)
    addView(ImageView(this@roundIcon), FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
    // A thin light ring, like the approved look's icons.
    foreground = android.graphics.drawable.GradientDrawable().apply {
        shape = android.graphics.drawable.GradientDrawable.OVAL
        setStroke(dp(1.5f), 0x80FFFFFF.toInt())
    }
}

/** Puts [b] in a holder made by [roundIcon]. */
fun FrameLayout.setRoundIcon(b: Bitmap) {
    val iv = getChildAt(0) as? ImageView ?: return
    iv.setImageDrawable(BitmapDrawable(resources, b))
    if (IconShape.fillsCircle(b)) {
        background = round(0x1FFFFFFF, 9999f)
        iv.setPadding(0, 0, 0, 0)
        iv.scaleType = ImageView.ScaleType.CENTER_CROP
        // A little bigger than the circle, so a rounded square's corners are cut off.
        iv.scaleX = 1.12f; iv.scaleY = 1.12f
    } else {
        background = round(0xF7FFFFFF.toInt(), 9999f)
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        iv.scaleX = 1f; iv.scaleY = 1f
        post { val p = (width * 0.2f).toInt(); iv.setPadding(p, p, p, p) }
    }
}

/** A faint glyph in the circle until the real icon arrives (the same for every site). */
fun FrameLayout.setRoundPlaceholder(kind: Glyph.Kind = Glyph.Kind.GLOBE) {
    val iv = getChildAt(0) as? ImageView ?: return
    background = round(0x1FFFFFFF, 9999f)
    iv.scaleX = 1f; iv.scaleY = 1f
    iv.scaleType = ImageView.ScaleType.FIT_CENTER
    iv.setImageDrawable(Glyph(kind, 0x8CFFFFFF.toInt()))
    post { val p = (width * 0.26f).toInt(); iv.setPadding(p, p, p, p) }
}
