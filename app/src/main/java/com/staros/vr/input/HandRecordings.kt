package com.staros.vr.input

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Keeps a hand recording where the person can find it: the phone's Downloads. */
object HandRecordings {
    /** Writes [text] and returns the file's name, or null when it could not be written. */
    fun save(ctx: Context, text: String): String? {
        val name = "StarOS-hand-" + SimpleDateFormat("MMdd-HHmmss", Locale.US).format(Date()) + ".txt"
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val at = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, at) ?: return null
                val stream = ctx.contentResolver.openOutputStream(uri)
                if (stream == null) { ctx.contentResolver.delete(uri, null, null); return null }
                stream.use { it.write(text.toByteArray()) }
                name
            } else {
                // Before Android 10 the shared Downloads needs a permission we do not ask for: our own folder there.
                val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return null
                File(dir, name).writeText(text)
                "Android/data/${ctx.packageName}/files/Download/$name"
            }
        } catch (e: Exception) {
            Log.w("StarHands", "recording: ${e.javaClass.simpleName}")
            null
        }
    }
}
