package com.staros.vr.stream

import android.content.Context
import android.content.ContextWrapper

/**
 * The Android context ALVR's native code uses (Wi-Fi state, its config folder, audio output).
 * ALVR asks Android for the microphone on its own; Star OS never streams the microphone, so that
 * request does nothing here and no permission question appears.
 */
class AlvrContext(base: Context) : ContextWrapper(base.applicationContext) {
    /** Called by ALVR through JNI (name and signature must stay). */
    @Suppress("UNUSED_PARAMETER", "unused")
    fun requestPermissions(permissions: Array<String>, requestCode: Int) = Unit
}
