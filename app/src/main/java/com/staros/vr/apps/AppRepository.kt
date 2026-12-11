package com.staros.vr.apps

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import java.util.concurrent.Executors

/** One app on the phone, with its real icon. */
data class AppEntry(
    val packageName: String,
    val component: ComponentName,
    val label: String,
    val isGame: Boolean,
    val icon: Bitmap,
    val installed: Long,
)

/**
 * Mirrors the phone's apps live: install an app and it shows up, uninstall it and it disappears
 * (LauncherApps callbacks, re-queried on every change and when Star OS comes back).
 */
class AppRepository(private val context: Context) {
    private val launcher = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile var apps: List<AppEntry> = emptyList()
        private set
    private val listeners = ArrayList<(List<AppEntry>) -> Unit>()
    private val iconCache = HashMap<String, Pair<Long, Bitmap>>()
    private var registered = false

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String?, user: UserHandle?) = reload()
        override fun onPackageAdded(packageName: String?, user: UserHandle?) = reload()
        override fun onPackageChanged(packageName: String?, user: UserHandle?) = reload()
        override fun onPackagesAvailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) = reload()
        override fun onPackagesUnavailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) = reload()
    }

    fun listen(l: (List<AppEntry>) -> Unit) { listeners.add(l); l(apps) }

    fun start() {
        if (!registered) { launcher.registerCallback(callback, main); registered = true }
        reload()
    }

    fun stop() {
        if (registered) { launcher.unregisterCallback(callback); registered = false }
    }

    private val reloadTask = Runnable { worker.execute { query() } }

    /** Debounced: many changes in a row cause one query. */
    fun reload() {
        main.removeCallbacks(reloadTask)
        main.postDelayed(reloadTask, 250)
    }

    private fun query() {
        val list = try { launcher.getActivityList(null, Process.myUserHandle()) } catch (_: Throwable) { emptyList() }
        val out = ArrayList<AppEntry>()
        val seen = HashSet<String>()
        for (a in list) {
            val ai = a.applicationInfo
            if (ai.packageName == context.packageName) continue
            val key = a.componentName.flattenToString()
            if (!seen.add(key)) continue
            val stamp = a.firstInstallTime xor (ai.sourceDir?.hashCode()?.toLong() ?: 0L)
            val icon = iconCache[key]?.takeIf { it.first == stamp }?.second ?: run {
                val b = toBitmap(try { a.getBadgedIcon(0) } catch (_: Throwable) { a.getIcon(0) }, 192)
                iconCache[key] = stamp to b
                b
            }
            @Suppress("DEPRECATION")
            val game = (android.os.Build.VERSION.SDK_INT >= 26 && ai.category == ApplicationInfo.CATEGORY_GAME) ||
                (ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0
            out.add(AppEntry(ai.packageName, a.componentName, a.label?.toString() ?: ai.packageName, game, icon, a.firstInstallTime))
        }
        out.sortBy { it.label.lowercase() }
        val keys = out.map { it.component.flattenToString() }.toSet()
        iconCache.keys.retainAll(keys)
        main.post {
            apps = out
            listeners.forEach { it(out) }
        }
    }

    /** False when it can't be opened (removed a moment ago, or turned off); the list is read again. */
    fun launch(app: AppEntry): Boolean = tryStart { launcher.startMainActivity(app.component, Process.myUserHandle(), null, null) }

    fun openInfo(app: AppEntry): Boolean = tryStart { launcher.startAppDetailsActivity(app.component, Process.myUserHandle(), null, null) }

    private fun tryStart(start: () -> Unit): Boolean = try {
        start(); true
    } catch (t: Throwable) {
        android.util.Log.w("StarApps", "could not open: ${t.javaClass.simpleName}")
        reload()
        false
    }

    fun isInstalled(pkg: String) = apps.any { it.packageName == pkg }

    companion object {
        fun toBitmap(d: Drawable, size: Int): Bitmap {
            val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            d.setBounds(0, 0, size, size)
            d.draw(c)
            return b
        }
    }
}
