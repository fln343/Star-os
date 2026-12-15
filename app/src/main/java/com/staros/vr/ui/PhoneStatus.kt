package com.staros.vr.ui

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.view.InputDevice
import android.view.View
import kotlin.math.roundToInt

/** The phone's battery, network and controller, read on the spot (nothing is kept or sent). */
object PhoneStatus {
    data class Battery(val percent: Int, val charging: Boolean)
    enum class Net { WIFI, OTHER, NONE }

    fun battery(ctx: Context): Battery? {
        val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return null
        val status = b.getIntExtra(BatteryManager.EXTRA_STATUS, 0)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return Battery((level * 100f / scale).roundToInt(), charging)
    }

    fun net(ctx: Context): Net {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = try { cm.getNetworkCapabilities(cm.activeNetwork) } catch (_: Throwable) { null } ?: return Net.NONE
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return Net.NONE
        return if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) Net.WIFI else Net.OTHER
    }

    fun gamepad(): Boolean = InputDevice.getDeviceIds().any { id ->
        val d = InputDevice.getDevice(id) ?: return@any false
        val s = d.sources
        !d.isVirtual && ((s and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD || (s and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK)
    }
}

/** A ring that fills with the battery level (the home's device card). */
class BatteryRing(context: Context) : View(context) {
    var percent = 0
        set(v) { field = v.coerceIn(0, 100); invalidate() }
    var low = false
        set(v) { field = v; invalidate() }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x33FFFFFF; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val r = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = dp(9).toFloat()
        track.strokeWidth = w; fill.strokeWidth = w
        fill.color = if (low) Ui.DANGER else Ui.TEXT
        val s = minOf(width, height).toFloat()
        // The stroke sits half inside the circle, with a little room (the approved look: r 42 in a 98 box).
        val inset = w / 2 + dp(2.5f)
        r.set((width - s) / 2 + inset, (height - s) / 2 + inset, (width + s) / 2 - inset, (height + s) / 2 - inset)
        canvas.drawArc(r, 0f, 360f, false, track)
        if (percent > 0) canvas.drawArc(r, -90f, 360f * percent / 100f, false, fill)
    }
}
