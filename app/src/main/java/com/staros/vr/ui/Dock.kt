package com.staros.vr.ui

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.text.format.DateFormat
import android.view.InputDevice
import android.view.View
import android.widget.ImageView
import com.staros.vr.R
import com.staros.vr.StarSystem
import com.staros.vr.VrWindow
import com.staros.vr.env.Environments
import com.staros.vr.panel.Panel
import com.staros.vr.panel.PanelGeometry
import java.util.Calendar
import kotlin.math.roundToInt

/** The bar under the home window: quick buttons on one side, time and phone status on the other. */
class Dock(private val sys: StarSystem) {
    private val ctx = sys.ui
    val window: VrWindow
    private val time = ctx.label("", 20f, bold = true)
    private val battery = ctx.label("", 15f, Ui.TEXT2)
    private val fps = ctx.label("", 15f, Ui.ACCENT)
    private val wifi = ImageView(ctx).apply { setImageDrawable(Glyph(Glyph.Kind.WIFI)) }
    private val pad = ImageView(ctx).apply { setImageDrawable(Glyph(Glyph.Kind.GAMEPAD)) }
    private val room: View

    init {
        room = ctx.toggleIcon(Glyph.Kind.ROOM, ctx.getString(R.string.dock_room)) { toggleRoom() }
        val bar = ctx.hbox(6) {
            setPadding(dp(18), 0, dp(18), 0)
            background = round(Ui.BAR, dp(42).toFloat())
            addView(ctx.iconButton(Glyph.Kind.HOME, ctx.getString(R.string.dock_home), 64, 30) { sys.bringHome() })
            addView(room, lp(dp(64), dp(64)))
            addView(ctx.iconButton(Glyph.Kind.GLOBE, ctx.getString(R.string.web_browser), 64, 30) { sys.openBrowser() })
            addView(ctx.iconButton(Glyph.Kind.KEYBOARD, ctx.getString(R.string.dock_keyboard), 64, 30) { sys.toggleKeyboard() })
            addView(ctx.iconButton(Glyph.Kind.RECENTER, ctx.getString(R.string.dock_recenter), 64, 30) { sys.recenter() })
            addView(ctx.iconButton(Glyph.Kind.CAMERA, ctx.getString(R.string.dock_screenshot), 64, 30) { sys.screenshot() })
            addView(View(ctx), lp(0, 1, 1f))
            addView(fps)
            addView(pad, lp(dp(26), dp(26)))
            addView(wifi, lp(dp(24), dp(24)))
            addView(battery)
            addView(time)
        }
        window = sys.open(Panel.Kind.DOCK, bar, 820, 96,
            PanelGeometry(yaw = 0f, pitch = -0.5f, distance = 1.7f, width = 1.05f, aspect = 96f / 820f), visible = false)
        sys.gl { window.panel.cornerRadius = 0.06f }
        time.every(5000, sys) { refresh() }
        refresh()
    }

    private fun toggleRoom() {
        if (sys.currentEnvironment == Environments.HOME.id) sys.setEnvironment(sys.settings.environment.takeIf { it != Environments.HOME.id }
            ?: Environments.DEFAULT.id, save = false)
        else sys.setEnvironment(Environments.HOME.id, save = false)
    }

    fun refresh() {
        val c = Calendar.getInstance()
        time.text = DateFormat.format(if (DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm", c)
        val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val charging = (b?.getIntExtra(BatteryManager.EXTRA_STATUS, 0) ?: 0) == BatteryManager.BATTERY_STATUS_CHARGING
        battery.text = if (level >= 0) "${(level * 100f / scale).roundToInt()}%" + if (charging) " ⚡" else "" else ""
        battery.setTextColor(if (level in 0..15 && !charging) Ui.DANGER else Ui.TEXT2)
        wifi.alpha = if (onWifi()) 1f else 0.25f
        pad.visibility = if (gamepadConnected()) View.VISIBLE else View.GONE
        room.isSelected = sys.currentEnvironment == Environments.HOME.id
        fps.visibility = if (sys.settings.showFps) View.VISIBLE else View.GONE
        if (sys.settings.showFps) {
            val t = sys.perf.temperatureC
            fps.text = "${sys.renderer.fps.roundToInt()} FPS" + if (t > 0) " · ${t.roundToInt()}°" else ""
        }
    }

    private fun onWifi(): Boolean {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = try { cm.getNetworkCapabilities(cm.activeNetwork) } catch (_: Throwable) { null } ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun gamepadConnected() = InputDevice.getDeviceIds().any { id ->
        val d = InputDevice.getDevice(id) ?: return@any false
        val s = d.sources
        !d.isVirtual && ((s and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD || (s and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK)
    }
}
