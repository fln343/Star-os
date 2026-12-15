package com.staros.vr.env

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import java.io.File
import kotlin.math.roundToInt

/**
 * "صورتك": a photo from the phone made into a place. A 360 photo (2:1) is the place itself; any other
 * photo stands straight ahead at eye level, on a soft, dark wash of its own colours all around.
 * The result is saved in the app's own files only; nothing leaves the phone.
 */
object PhotoPlace {
    const val FILE = "myphoto.jpg"
    const val OUT_W = 4096
    const val OUT_H = 2048
    private const val WIDE_DEG = 100f
    private const val TALL_DEG = 75f

    fun isPanorama(w: Int, h: Int): Boolean = h > 0 && (w.toFloat() / h) in 1.9f..2.1f

    /** Where a normal photo goes on the 360 picture: [left, top, right, bottom], centred straight ahead. */
    fun frontRect(outW: Int, outH: Int, photoW: Int, photoH: Int): IntArray {
        val perDegX = outW / 360f
        val perDegY = outH / 180f
        var wDeg = WIDE_DEG
        var hDeg = wDeg * photoH / photoW.coerceAtLeast(1)
        if (hDeg > TALL_DEG) { wDeg *= TALL_DEG / hDeg; hDeg = TALL_DEG }
        val w = (wDeg * perDegX).roundToInt()
        val h = (hDeg * perDegY).roundToInt()
        val l = (outW - w) / 2
        val t = (outH - h) / 2
        return intArrayOf(l, t, outW - l, outH - t)
    }

    fun file(context: Context) = File(context.filesDir, FILE)
    fun exists(context: Context) = file(context).let { it.isFile && it.length() > 0 }

    /** Reads the picked photo, makes the place and saves it. Slow: call off the main thread. */
    fun make(context: Context, uri: Uri): Boolean {
        val src = decode(context, uri) ?: return false
        val out = if (isPanorama(src.width, src.height)) src else compose(src).also { src.recycle() }
        val tmp = File(context.filesDir, "$FILE.tmp")
        val ok = tmp.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        out.recycle()
        return ok && tmp.renameTo(file(context))
    }

    // The platform ExifInterface is safe from Android 7.1 on, and this app starts at Android 8;
    // the androidx copy lint suggests would be the app's first androidx library.
    @SuppressLint("ExifInterface")
    private fun decode(context: Context, uri: Uri): Bitmap? {
        val cr = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > OUT_W || bounds.outHeight / sample > OUT_W) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        // Phone photos are often stored sideways with a note saying which way is up.
        val turn = try {
            cr.openInputStream(uri)?.use {
                when (android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                    android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        } catch (_: Throwable) { 0f }
        if (turn == 0f) return bmp
        val turned = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(turn) }, true)
        if (turned !== bmp) bmp.recycle()
        return turned
    }

    private fun compose(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(OUT_W, OUT_H, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        // All around: the photo's own colours, blurred (a tiny copy stretched) and dimmed.
        val tiny = Bitmap.createScaledBitmap(src, 16, (16f * src.height / src.width).roundToInt().coerceAtLeast(1), true)
        c.drawBitmap(tiny, null, Rect(0, 0, OUT_W, OUT_H), smooth)
        tiny.recycle()
        c.drawColor(0xA6000000.toInt())
        val r = frontRect(OUT_W, OUT_H, src.width, src.height)
        c.drawBitmap(src, null, Rect(r[0], r[1], r[2], r[3]), smooth)
        return out
    }
}
