package com.staros.vr

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Saves what the left eye sees to the phone's pictures (no permission needed). */
object Screenshots {
    private val worker = Executors.newSingleThreadExecutor()

    fun take(sys: StarSystem) {
        sys.gl {
            val shot = try { sys.renderer.readEye(0) } catch (_: Throwable) { null }
            if (shot == null) { sys.ui { sys.toasts.show(sys.ui.getString(R.string.shot_failed)) }; return@gl }
            worker.execute { save(sys, shot.first, shot.second, shot.third) }
        }
    }

    private fun save(sys: StarSystem, buf: java.nio.ByteBuffer, w: Int, h: Int) {
        val ok = try {
            val raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            raw.copyPixelsFromBuffer(buf)
            val flipped = Bitmap.createBitmap(raw, 0, 0, w, h, Matrix().apply { preScale(1f, -1f) }, false)
            raw.recycle()
            val name = "StarOS_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".jpg"
            val where = write(sys, flipped, name)
            flipped.recycle()
            where
        } catch (_: Throwable) { null }
        sys.ui {
            sys.toasts.show(if (ok != null) sys.ui.getString(R.string.shot_saved, ok) else sys.ui.getString(R.string.shot_failed))
        }
    }

    /** Returns a short description of where the picture went, or null. */
    private fun write(sys: StarSystem, b: Bitmap, name: String): String? {
        val ctx = sys.activity
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/StarOS")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = ctx.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) } ?: return null
            values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return "Pictures/StarOS"
        }
        // Android 8–9: the app's own pictures folder (writing to the shared one would need a permission).
        val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: return null
        dir.mkdirs()
        FileOutputStream(File(dir, name)).use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        return "Android/data/${ctx.packageName}/files/Pictures"
    }
}
