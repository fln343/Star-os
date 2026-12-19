package com.staros.vr.vr

import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.util.Size
import kotlin.math.abs

/** A candidate is usable only when both the camera id and its outputs have been checked. */
internal data class RearCamera(
    val id: String,
    val orientation: Int,
    val realtime: Boolean,
    val preview: Size,
    val yuv: Size?,
    val fps: Pair<Int, Int>?,
    val autofocus: Boolean,
    val characteristics: CameraCharacteristics,
    val economicalFps: Pair<Int,Int>? = null,
) {
    fun fov(size: Size): Pair<Float, Float> {
        val physical = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val focal = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        val aspect = size.width.toFloat() / size.height
        return if (physical != null && physical.width > 0 && physical.height > 0 && focal != null && focal > 0)
            CameraFeed.fovFor(physical.width, physical.height, focal, aspect)
        else CameraFeed.fovFor(4f, 3f, 3.2f, aspect)
    }

    companion object {
        fun imageSize(sizes: List<Pair<Int, Int>>): Pair<Int, Int>? =
            sizes.filter { it.first > 0 && it.second > 0 }.minByOrNull {
                abs(it.first - 640) + abs(it.second - 480) + abs(it.first - it.second * 4 / 3) / 2
            }

        fun inspect(manager: CameraManager, id: String, images: Boolean): RearCamera? {
            val ch = manager.getCameraCharacteristics(id)
            if (ch.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) return null
            val orientation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: return null
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return null
            val previews = map.getOutputSizes(SurfaceTexture::class.java) ?: return null
            if (previews.isEmpty()) return null
            val (w, h) = CameraFeed.choosePreview(previews.map { it.width to it.height })
            val preview = Size(w, h)
            val yuv = if (images) imageSize(map.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
                .map { it.width to it.height })?.let { Size(it.first, it.second) } else null
            val duration = runCatching {
                val previewNs = map.getOutputMinFrameDuration(SurfaceTexture::class.java, preview)
                val yuvNs = if (yuv == null) 0L else map.getOutputMinFrameDuration(ImageFormat.YUV_420_888, yuv)
                maxOf(previewNs, yuvNs)
            }.getOrDefault(0L)
            val maxFps = if (duration > 0L) kotlin.math.round(1e9 / duration).toInt() else 60
            val ranges = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
                .map { it.lower to it.upper }.filter { it.second <= maxFps }
            val af = ch.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                ?.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO) == true
            val realtime = ch.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
                CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
            return RearCamera(id, orientation, realtime, preview, yuv, CameraFeed.pickFps(ranges), af, ch,
                CameraFeed.pickFps(ranges.filter { it.second <= 30 }))
        }

        fun candidates(manager: CameraManager, images: Boolean): List<RearCamera> =
            manager.cameraIdList.mapNotNull { runCatching { inspect(manager, it, images) }.getOrNull() }
                .filter { !images || it.yuv != null }
                .sortedWith(compareByDescending<RearCamera> { (it.fps?.second ?: 0) >= 30 }
                    .thenByDescending { it.autofocus }.thenByDescending { it.realtime })
    }
}

/** One Camera2 open, including the interval before onOpened and the interval after close(). */
internal class CameraGate {
    private var current: Any? = null
    @Synchronized fun busy() = current != null
    @Synchronized fun acquire(): Any {
        check(current == null)
        return Any().also { current = it }
    }
    @Synchronized fun release(ticket: Any): Boolean {
        if (current !== ticket) return false
        current = null
        return true
    }
}
