package com.staros.vr.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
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

    /** A filling icon is drawn this much bigger than the circle, so a rounded square's corners fall outside it. */
    const val FILL_ZOOM = 1.12f
    /** A logo on a clear background keeps this share of the circle free on each side. */
    const val LOGO_PAD = 0.2f
    /** The placeholder glyph keeps this share free on each side. */
    const val GLYPH_PAD = 0.26f

    /**
     * Where a [bw] x [bh] picture is drawn so it covers a circle of [size] at ([cx], [cy]), centred and
     * [zoom] times bigger than just covering it: scale, then left and top.
     */
    fun cover(bw: Int, bh: Int, size: Float, cx: Float, cy: Float, zoom: Float): FloatArray {
        val s = size * zoom / minOf(bw, bh).coerceAtLeast(1)
        return floatArrayOf(s, cx - bw * s / 2f, cy - bh * s / 2f)
    }
}

/**
 * An icon cut to a circle as it is drawn. View outlines only clip when the view is drawn through the
 * hardware renderer, and windows here draw into their own surface, so the cut is done in the paint.
 */
class CircleIcon(bitmap: Bitmap, private val zoom: Float = IconShape.FILL_ZOOM) : Drawable() {
    private val bw = bitmap.width
    private val bh = bitmap.height
    private val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { shader = this@CircleIcon.shader }
    private val m = Matrix()

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val size = minOf(b.width(), b.height()).toFloat()
        val (s, x, y) = IconShape.cover(bw, bh, size, b.exactCenterX(), b.exactCenterY(), zoom)
        m.setScale(s, s); m.postTranslate(x, y)
        shader.setLocalMatrix(m)
        canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), size / 2f, paint)
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun getIntrinsicWidth() = bw
    override fun getIntrinsicHeight() = bh
}

/**
 * The picture inside a round holder. Its padding is a share of its own size, set whenever the size is known,
 * so a late size never undoes a newer icon (a posted padding used to land after a cached icon and shrink it).
 */
class RoundIconImage(context: android.content.Context) : ImageView(context) {
    var padShare = 0f
        set(v) { field = v; applyPad() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyPad()
    }

    private fun applyPad() {
        val p = (minOf(width, height) * padShare).toInt()
        if (p != paddingLeft || p != paddingTop || p != paddingRight || p != paddingBottom) setPadding(p, p, p, p)
    }
}

/** A round holder for a real icon (see [IconShape]). */
fun android.content.Context.roundIcon(): FrameLayout = FrameLayout(this).apply {
    outlineProvider = IconShape.OVAL
    clipToOutline = true
    background = round(0x1FFFFFFF, 9999f)
    addView(RoundIconImage(this@roundIcon), FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
    // A thin light ring, like the approved look's icons.
    foreground = android.graphics.drawable.GradientDrawable().apply {
        shape = android.graphics.drawable.GradientDrawable.OVAL
        setStroke(dp(1.5f), 0x80FFFFFF.toInt())
    }
}

/** Sets the share of the holder's picture kept free on each side (see [RoundIconImage]). */
fun ImageView.setPadShare(share: Float) {
    if (this is RoundIconImage) padShare = share
    else { val p = (minOf(width, height) * share).toInt(); setPadding(p, p, p, p) }
}

/** Puts [b] in a holder made by [roundIcon]: round, filling the circle, or a clear logo on a white circle. */
fun FrameLayout.setRoundIcon(b: Bitmap) {
    val iv = getChildAt(0) as? ImageView ?: return
    // A shader cannot read a picture kept only on the graphics card.
    val pic = if (b.config == Bitmap.Config.HARDWARE) (b.copy(Bitmap.Config.ARGB_8888, false) ?: b) else b
    iv.scaleX = 1f; iv.scaleY = 1f
    if (IconShape.fillsCircle(pic) && pic.config != Bitmap.Config.HARDWARE) {
        background = round(0x1FFFFFFF, 9999f)
        iv.scaleType = ImageView.ScaleType.FIT_XY
        iv.setPadShare(0f)
        iv.setImageDrawable(CircleIcon(pic))
    } else {
        background = round(0xF7FFFFFF.toInt(), 9999f)
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        iv.setPadShare(IconShape.LOGO_PAD)
        iv.setImageDrawable(BitmapDrawable(resources, pic))
    }
}

/** A faint glyph in the circle until the real icon arrives (the same for every site). */
fun FrameLayout.setRoundPlaceholder(kind: Glyph.Kind = Glyph.Kind.GLOBE) {
    val iv = getChildAt(0) as? ImageView ?: return
    background = round(0x1FFFFFFF, 9999f)
    iv.scaleX = 1f; iv.scaleY = 1f
    iv.scaleType = ImageView.ScaleType.FIT_CENTER
    iv.setPadShare(IconShape.GLYPH_PAD)
    iv.setImageDrawable(Glyph(kind, 0x8CFFFFFF.toInt()))
}
