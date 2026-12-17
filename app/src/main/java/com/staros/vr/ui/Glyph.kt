package com.staros.vr.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * Star OS's own line icons for buttons (home, settings, size, distance...). Drawn in a 24x24 box.
 * These are UI symbols only: app and website logos always come from the app or the site.
 */
class Glyph(private val kind: Kind, private var color: Int = 0xFFF2F5F8.toInt()) : Drawable() {
    enum class Kind {
        HOME, GRID, GLOBE, LANDSCAPE, GEAR, INFO, CLOSE, MINUS, PLUS, NEAR, FAR, CURVE, FLAT, BACK, FORWARD,
        RELOAD, SEARCH, KEYBOARD, CAMERA, RECENTER, WIFI, GAMEPAD, STAR, ROOM, DESKTOP, CINEMA, CHECK,
        PIN, HIDE, PLAY, HAND, BACKSPACE, ENTER, SHIFT, SPACE, LANG, CHEVRON, LOCK, VOLUME, BOOKMARK, TABS, PC, KNIGHT,
        MORE, FOCUS, SMILE, FILM, CLOUD, VR, NEW_SCREEN, SPARK, BATTERY,
        /** "Go on" chevron: points to where reading goes (left in Arabic, right in English). */
        NEXT, CHAT, PLACE,
        /** A rubbish bin: throw a screen away. */
        TRASH
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val r = RectF()

    fun tint(c: Int): Glyph { color = c; invalidateSelf(); return this }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()) / 24f
        canvas.save()
        canvas.translate(b.left + (b.width() - 24f * s) / 2f, b.top + (b.height() - 24f * s) / 2f)
        canvas.scale(s, s)
        if (isAutoMirrored && layoutDirection == android.util.LayoutDirection.RTL) canvas.scale(-1f, 1f, 12f, 12f)
        paint.color = color
        paint.strokeWidth = 1.9f
        paint.style = Paint.Style.STROKE
        path.reset()
        val p = path
        when (kind) {
            Kind.HOME -> { p.moveTo(4f, 11f); p.lineTo(12f, 4f); p.lineTo(20f, 11f); p.moveTo(6f, 9.5f); p.lineTo(6f, 20f); p.lineTo(18f, 20f); p.lineTo(18f, 9.5f); p.moveTo(10f, 20f); p.lineTo(10f, 14f); p.lineTo(14f, 14f); p.lineTo(14f, 20f) }
            Kind.GRID -> { for (x in listOf(4f, 13.5f)) for (y in listOf(4f, 13.5f)) { r.set(x, y, x + 6.5f, y + 6.5f); p.addRoundRect(r, 1.8f, 1.8f, Path.Direction.CW) } }
            Kind.GLOBE -> { p.addCircle(12f, 12f, 8.5f, Path.Direction.CW); r.set(8f, 3.5f, 16f, 20.5f); p.addOval(r, Path.Direction.CW); p.moveTo(3.5f, 12f); p.lineTo(20.5f, 12f); p.moveTo(5f, 7.5f); p.lineTo(19f, 7.5f); p.moveTo(5f, 16.5f); p.lineTo(19f, 16.5f) }
            Kind.LANDSCAPE -> { r.set(3.5f, 5f, 20.5f, 19f); p.addRoundRect(r, 2f, 2f, Path.Direction.CW); p.moveTo(4f, 17f); p.lineTo(9.5f, 11f); p.lineTo(13f, 14.5f); p.lineTo(15.5f, 12f); p.lineTo(20f, 16.5f); p.addCircle(15.5f, 8.8f, 1.4f, Path.Direction.CW) }
            Kind.GEAR -> { p.addCircle(12f, 12f, 3f, Path.Direction.CW); for (i in 0 until 8) { val a = i * Math.PI / 4; val c = Math.cos(a).toFloat(); val sn = Math.sin(a).toFloat(); p.moveTo(12f + c * 6f, 12f + sn * 6f); p.lineTo(12f + c * 8.6f, 12f + sn * 8.6f) }; p.addCircle(12f, 12f, 6f, Path.Direction.CW) }
            Kind.INFO -> { p.addCircle(12f, 12f, 8.5f, Path.Direction.CW); p.moveTo(12f, 11f); p.lineTo(12f, 16.5f); p.moveTo(12f, 7.6f); p.lineTo(12f, 7.7f) }
            Kind.CLOSE -> { p.moveTo(6.5f, 6.5f); p.lineTo(17.5f, 17.5f); p.moveTo(17.5f, 6.5f); p.lineTo(6.5f, 17.5f) }
            Kind.MINUS -> { r.set(4f, 6f, 20f, 18f); p.addRoundRect(r, 2f, 2f, Path.Direction.CW); p.moveTo(9f, 12f); p.lineTo(15f, 12f) }
            Kind.PLUS -> { r.set(4f, 6f, 20f, 18f); p.addRoundRect(r, 2f, 2f, Path.Direction.CW); p.moveTo(9f, 12f); p.lineTo(15f, 12f); p.moveTo(12f, 9f); p.lineTo(12f, 15f) }
            Kind.NEAR -> { r.set(7f, 9f, 17f, 17f); p.addRoundRect(r, 1.5f, 1.5f, Path.Direction.CW); p.moveTo(12f, 3f); p.lineTo(12f, 7f); p.moveTo(10f, 5.2f); p.lineTo(12f, 7f); p.lineTo(14f, 5.2f); p.moveTo(4f, 20.5f); p.lineTo(20f, 20.5f) }
            Kind.FAR -> { r.set(9f, 4f, 15f, 8.5f); p.addRoundRect(r, 1f, 1f, Path.Direction.CW); p.moveTo(12f, 17f); p.lineTo(12f, 11f); p.moveTo(10f, 12.8f); p.lineTo(12f, 11f); p.lineTo(14f, 12.8f); p.moveTo(4f, 20.5f); p.lineTo(20f, 20.5f) }
            Kind.CURVE -> { p.moveTo(4f, 6f); p.quadTo(12f, 10f, 20f, 6f); p.moveTo(4f, 18f); p.quadTo(12f, 14f, 20f, 18f); p.moveTo(4f, 6f); p.lineTo(4f, 18f); p.moveTo(20f, 6f); p.lineTo(20f, 18f) }
            Kind.FLAT -> { r.set(4f, 6f, 20f, 18f); p.addRect(r, Path.Direction.CW) }
            Kind.BACK -> { p.moveTo(14.5f, 5.5f); p.lineTo(8f, 12f); p.lineTo(14.5f, 18.5f) }
            Kind.FORWARD -> { p.moveTo(9.5f, 5.5f); p.lineTo(16f, 12f); p.lineTo(9.5f, 18.5f) }
            Kind.CHEVRON -> { p.moveTo(7f, 10f); p.lineTo(12f, 15f); p.lineTo(17f, 10f) }
            Kind.RELOAD -> { r.set(5f, 5f, 19f, 19f); p.addArc(r, -60f, 300f); p.moveTo(19f, 4.5f); p.lineTo(19f, 9f); p.lineTo(14.5f, 9f) }
            Kind.SEARCH -> { p.addCircle(10.5f, 10.5f, 6f, Path.Direction.CW); p.moveTo(15f, 15f); p.lineTo(20f, 20f) }
            Kind.KEYBOARD -> { r.set(3f, 6.5f, 21f, 17.5f); p.addRoundRect(r, 2f, 2f, Path.Direction.CW); for (x in listOf(7f, 10.3f, 13.6f, 17f)) { p.moveTo(x, 10f); p.lineTo(x + 0.1f, 10f) }; p.moveTo(8f, 14f); p.lineTo(16f, 14f) }
            Kind.CAMERA -> { r.set(3.5f, 7f, 20.5f, 19f); p.addRoundRect(r, 2f, 2f, Path.Direction.CW); p.addCircle(12f, 13f, 3.4f, Path.Direction.CW); p.moveTo(8.5f, 7f); p.lineTo(10f, 4.5f); p.lineTo(14f, 4.5f); p.lineTo(15.5f, 7f) }
            Kind.RECENTER -> { p.addCircle(12f, 12f, 3f, Path.Direction.CW); for (a in listOf(floatArrayOf(12f, 2.5f, 12f, 6f), floatArrayOf(12f, 18f, 12f, 21.5f), floatArrayOf(2.5f, 12f, 6f, 12f), floatArrayOf(18f, 12f, 21.5f, 12f))) { p.moveTo(a[0], a[1]); p.lineTo(a[2], a[3]) }; p.addCircle(12f, 12f, 7.5f, Path.Direction.CW) }
            Kind.WIFI -> { r.set(2.5f, 5f, 21.5f, 24f); p.addArc(r, 220f, 100f); r.set(6f, 8.5f, 18f, 20.5f); p.addArc(r, 220f, 100f); r.set(9.5f, 12f, 14.5f, 17f); p.addArc(r, 220f, 100f); p.moveTo(12f, 19f); p.lineTo(12f, 19.1f) }
            Kind.GAMEPAD -> { p.moveTo(7f, 7.5f); p.lineTo(17f, 7.5f); p.quadTo(21.5f, 7.5f, 21.5f, 15f); p.quadTo(21.5f, 18.5f, 18.5f, 18f); p.lineTo(15.5f, 15f); p.lineTo(8.5f, 15f); p.lineTo(5.5f, 18f); p.quadTo(2.5f, 18.5f, 2.5f, 15f); p.quadTo(2.5f, 7.5f, 7f, 7.5f); p.moveTo(8f, 9.8f); p.lineTo(8f, 12.8f); p.moveTo(6.5f, 11.3f); p.lineTo(9.5f, 11.3f); p.moveTo(16f, 10.3f); p.lineTo(16f, 10.4f); p.moveTo(17.5f, 12.3f); p.lineTo(17.5f, 12.4f) }
            Kind.STAR -> { star(p, 12f, 12.5f, 9f, 3.8f) }
            Kind.ROOM -> { p.moveTo(3f, 19f); p.lineTo(3f, 7f); p.lineTo(12f, 3.5f); p.lineTo(21f, 7f); p.lineTo(21f, 19f); p.close(); r.set(8f, 9f, 16f, 15f); p.addRoundRect(r, 1f, 1f, Path.Direction.CW); p.addCircle(12f, 12f, 1.6f, Path.Direction.CW) }
            Kind.DESKTOP -> { r.set(3f, 4.5f, 21f, 16f); p.addRoundRect(r, 1.5f, 1.5f, Path.Direction.CW); p.moveTo(9f, 20f); p.lineTo(15f, 20f); p.moveTo(12f, 16f); p.lineTo(12f, 20f) }
            Kind.CINEMA -> { r.set(2.5f, 6f, 21.5f, 18f); p.addRoundRect(r, 2f, 2f, Path.Direction.CW); p.moveTo(10f, 9f); p.lineTo(15f, 12f); p.lineTo(10f, 15f); p.close() }
            Kind.CHECK -> { p.moveTo(5f, 12.5f); p.lineTo(10f, 17.5f); p.lineTo(19.5f, 7f) }
            Kind.PIN -> { p.moveTo(12f, 21f); p.lineTo(12f, 15f); p.moveTo(7f, 15f); p.lineTo(17f, 15f); p.moveTo(9f, 15f); p.lineTo(9.5f, 5f); p.lineTo(14.5f, 5f); p.lineTo(15f, 15f); p.moveTo(8f, 5f); p.lineTo(16f, 5f) }
            Kind.HIDE -> { p.moveTo(2.5f, 12f); p.quadTo(12f, 3f, 21.5f, 12f); p.quadTo(12f, 21f, 2.5f, 12f); p.addCircle(12f, 12f, 3f, Path.Direction.CW); p.moveTo(4f, 20f); p.lineTo(20f, 4f) }
            Kind.PLAY -> { p.moveTo(8f, 5f); p.lineTo(19f, 12f); p.lineTo(8f, 19f); p.close() }
            Kind.HAND -> { p.moveTo(8f, 13f); p.lineTo(8f, 6f); p.moveTo(11f, 12f); p.lineTo(11f, 4.5f); p.moveTo(14f, 12f); p.lineTo(14f, 5.5f); p.moveTo(17f, 13f); p.lineTo(17f, 8f); p.moveTo(17f, 13f); p.quadTo(17f, 21f, 12f, 21f); p.quadTo(8f, 21f, 5.5f, 15.5f); p.lineTo(4.5f, 12.5f); p.moveTo(8f, 13f); p.lineTo(8f, 15f) }
            Kind.BACKSPACE -> { p.moveTo(8f, 5.5f); p.lineTo(20.5f, 5.5f); p.lineTo(20.5f, 18.5f); p.lineTo(8f, 18.5f); p.lineTo(2.5f, 12f); p.close(); p.moveTo(11f, 9f); p.lineTo(17f, 15f); p.moveTo(17f, 9f); p.lineTo(11f, 15f) }
            Kind.ENTER -> { p.moveTo(19f, 5f); p.lineTo(19f, 13f); p.lineTo(5f, 13f); p.moveTo(9f, 9f); p.lineTo(5f, 13f); p.lineTo(9f, 17f) }
            Kind.SHIFT -> { p.moveTo(12f, 3.5f); p.lineTo(20f, 12f); p.lineTo(15.5f, 12f); p.lineTo(15.5f, 20f); p.lineTo(8.5f, 20f); p.lineTo(8.5f, 12f); p.lineTo(4f, 12f); p.close() }
            Kind.SPACE -> { p.moveTo(4f, 11f); p.lineTo(4f, 16f); p.lineTo(20f, 16f); p.lineTo(20f, 11f) }
            Kind.LANG -> { p.addCircle(12f, 12f, 8.5f, Path.Direction.CW); p.moveTo(3.5f, 12f); p.lineTo(20.5f, 12f); r.set(8f, 3.5f, 16f, 20.5f); p.addOval(r, Path.Direction.CW) }
            Kind.LOCK -> { r.set(5f, 10.5f, 19f, 20.5f); p.addRoundRect(r, 2f, 2f, Path.Direction.CW); r.set(8f, 4f, 16f, 14f); p.addArc(r, 180f, 180f); p.moveTo(8f, 9f); p.lineTo(8f, 10.5f); p.moveTo(16f, 9f); p.lineTo(16f, 10.5f) }
            Kind.VOLUME -> { p.moveTo(4f, 9.5f); p.lineTo(8f, 9.5f); p.lineTo(13f, 5f); p.lineTo(13f, 19f); p.lineTo(8f, 14.5f); p.lineTo(4f, 14.5f); p.close(); r.set(11f, 8f, 18f, 16f); p.addArc(r, -55f, 110f); r.set(11f, 4.5f, 21.5f, 19.5f); p.addArc(r, -55f, 110f) }
            Kind.BOOKMARK -> { p.moveTo(6.5f, 3.5f); p.lineTo(17.5f, 3.5f); p.lineTo(17.5f, 20.5f); p.lineTo(12f, 16f); p.lineTo(6.5f, 20.5f); p.close() }
            Kind.TABS -> { r.set(3.5f, 7.5f, 16.5f, 20.5f); p.addRoundRect(r, 2f, 2f, Path.Direction.CW); p.moveTo(7.5f, 7.5f); p.lineTo(7.5f, 3.5f); p.lineTo(20.5f, 3.5f); p.lineTo(20.5f, 16.5f); p.lineTo(16.5f, 16.5f) }
            // A chess knight (our own drawing): base, chest, muzzle, ear, mane.
            Kind.KNIGHT -> {
                p.moveTo(6.5f, 20.5f); p.lineTo(18f, 20.5f)
                p.moveTo(8.5f, 20.5f); p.quadTo(8.6f, 16.8f, 11.6f, 13.6f); p.lineTo(8.6f, 13.9f); p.lineTo(5.6f, 12.9f)
                p.quadTo(4.6f, 11.6f, 5.4f, 10.6f); p.lineTo(8f, 7.3f); p.lineTo(10.2f, 5.6f); p.lineTo(11f, 3.4f); p.lineTo(12.6f, 5f)
                p.quadTo(16.2f, 6f, 17.4f, 10.6f); p.quadTo(18.2f, 15.5f, 16.8f, 20.5f)
                p.moveTo(9.4f, 8.7f); p.lineTo(9.5f, 8.7f)
            }
            Kind.MORE -> { for (x in listOf(6f, 12f, 18f)) p.addCircle(x, 12f, 1.1f, Path.Direction.CW) }
            // A screen with the corners around it dark: only the screen is lit.
            Kind.FOCUS -> {
                p.moveTo(3f, 8f); p.lineTo(3f, 4.5f); p.lineTo(6.5f, 4.5f); p.moveTo(17.5f, 4.5f); p.lineTo(21f, 4.5f); p.lineTo(21f, 8f)
                p.moveTo(21f, 16f); p.lineTo(21f, 19.5f); p.lineTo(17.5f, 19.5f); p.moveTo(6.5f, 19.5f); p.lineTo(3f, 19.5f); p.lineTo(3f, 16f)
                r.set(7f, 8.5f, 17f, 15.5f); p.addRoundRect(r, 1.5f, 1.5f, Path.Direction.CW)
            }
            Kind.SMILE -> { p.addCircle(12f, 12f, 8.5f, Path.Direction.CW); p.moveTo(9f, 9.8f); p.lineTo(9f, 10.2f); p.moveTo(15f, 9.8f); p.lineTo(15f, 10.2f); r.set(7.8f, 9.5f, 16.2f, 16.5f); p.addArc(r, 25f, 130f) }
            Kind.FILM -> {
                r.set(3.5f, 4.5f, 20.5f, 19.5f); p.addRoundRect(r, 2f, 2f, Path.Direction.CW)
                p.moveTo(7.5f, 4.5f); p.lineTo(7.5f, 19.5f); p.moveTo(16.5f, 4.5f); p.lineTo(16.5f, 19.5f)
                for (y in listOf(8.5f, 12f, 15.5f)) { p.moveTo(3.5f, y); p.lineTo(7.5f, y); p.moveTo(16.5f, y); p.lineTo(20.5f, y) }
            }
            Kind.CLOUD -> { p.moveTo(7f, 18f); p.quadTo(2.5f, 18f, 2.8f, 14f); p.quadTo(3.3f, 10.6f, 7f, 10.8f); p.quadTo(8f, 5.5f, 13f, 5.6f); p.quadTo(17.6f, 6f, 18f, 10.6f); p.quadTo(21.6f, 11.2f, 21.3f, 14.6f); p.quadTo(21f, 18f, 17f, 18f); p.close(); p.moveTo(10.5f, 12.5f); p.lineTo(10.5f, 15.5f); p.moveTo(9f, 14f); p.lineTo(12f, 14f) }
            Kind.VR -> { p.moveTo(5f, 7.5f); p.lineTo(19f, 7.5f); p.quadTo(21.5f, 7.5f, 21.5f, 10f); p.lineTo(21.5f, 15f); p.quadTo(21.5f, 17.5f, 19f, 17.5f); p.lineTo(15.5f, 17.5f); p.lineTo(13.5f, 14.5f); p.lineTo(10.5f, 14.5f); p.lineTo(8.5f, 17.5f); p.lineTo(5f, 17.5f); p.quadTo(2.5f, 17.5f, 2.5f, 15f); p.lineTo(2.5f, 10f); p.quadTo(2.5f, 7.5f, 5f, 7.5f); p.close() }
            Kind.NEW_SCREEN -> { r.set(2.5f, 6.5f, 16.5f, 17.5f); p.addRoundRect(r, 1.8f, 1.8f, Path.Direction.CW); p.moveTo(6.5f, 21f); p.lineTo(12.5f, 21f); p.moveTo(19.5f, 2.5f); p.lineTo(19.5f, 8.5f); p.moveTo(16.5f, 5.5f); p.lineTo(22.5f, 5.5f) }
            Kind.SPARK -> { p.moveTo(12f, 3f); p.quadTo(13f, 11f, 21f, 12f); p.quadTo(13f, 13f, 12f, 21f); p.quadTo(11f, 13f, 3f, 12f); p.quadTo(11f, 11f, 12f, 3f); p.close() }
            Kind.NEXT -> { p.moveTo(9f, 6f); p.lineTo(15f, 12f); p.lineTo(9f, 18f) }
            Kind.CHAT -> { p.moveTo(4f, 5f); p.lineTo(20f, 5f); p.lineTo(20f, 16f); p.lineTo(9f, 16f); p.lineTo(4f, 20f); p.close() }
            Kind.PLACE -> { p.moveTo(3f, 20f); p.lineTo(9f, 8f); p.lineTo(13f, 15f); p.lineTo(16f, 11f); p.lineTo(21f, 20f); p.close() }
            Kind.TRASH -> {
                p.moveTo(4f, 6.5f); p.lineTo(20f, 6.5f); p.moveTo(9.5f, 6.5f); p.lineTo(10f, 4f); p.lineTo(14f, 4f); p.lineTo(14.5f, 6.5f)
                p.moveTo(6f, 6.5f); p.lineTo(7.2f, 20f); p.lineTo(16.8f, 20f); p.lineTo(18f, 6.5f)
                p.moveTo(10f, 10f); p.lineTo(10.3f, 17f); p.moveTo(14f, 10f); p.lineTo(13.7f, 17f)
            }
            Kind.BATTERY -> { r.set(2.5f, 7f, 19f, 17f); p.addRoundRect(r, 2f, 2f, Path.Direction.CW); p.moveTo(21.5f, 10.5f); p.lineTo(21.5f, 13.5f); p.moveTo(6f, 10.5f); p.lineTo(6f, 13.5f); p.moveTo(9.5f, 10.5f); p.lineTo(9.5f, 13.5f) }
            Kind.PC -> { r.set(3f, 4f, 21f, 15f); p.addRoundRect(r, 1.5f, 1.5f, Path.Direction.CW); p.moveTo(8f, 20f); p.lineTo(16f, 20f); p.moveTo(12f, 15f); p.lineTo(12f, 20f); p.moveTo(8.5f, 9.5f); p.lineTo(10.5f, 11.5f); p.lineTo(15.5f, 7.5f) }
        }
        // The sparkle is a solid star, like the approved look's.
        if (kind == Kind.SPARK) paint.style = Paint.Style.FILL
        canvas.drawPath(p, paint)
        canvas.restore()
    }

    override fun isAutoMirrored() = kind == Kind.NEXT

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun getIntrinsicWidth() = 48
    override fun getIntrinsicHeight() = 48

    companion object {
        /** Five-point star path (used for the Star OS mark too). */
        fun star(p: Path, cx: Float, cy: Float, outer: Float, inner: Float) {
            for (i in 0 until 10) {
                val a = Math.PI / 2 + i * Math.PI / 5
                val rad = if (i % 2 == 0) outer else inner
                val x = cx + (Math.cos(a) * rad).toFloat()
                val y = cy - (Math.sin(a) * rad).toFloat()
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            p.close()
        }
    }
}
