package com.staros.vr.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Real website icons for web-app tiles: downloaded from the site itself (apple-touch-icon), or
 * from Google's public favicon service, once, then kept on the phone. Never drawn by us.
 * These downloads are the only network calls Star OS makes on its own.
 */
class IconCache(context: Context) {
    private val dir = File(context.filesDir, "site_icons").apply { mkdirs() }
    private val mem = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val waiting = HashMap<String, MutableList<(Bitmap?) -> Unit>>()
    /** Tiles still waiting for an icon that could not be fetched (no internet): asked again later. */
    private val missed = HashMap<String, MutableList<(Bitmap?) -> Unit>>()

    fun get(domain: String, cb: (Bitmap?) -> Unit) {
        mem.get(domain)?.let { cb(it); return }
        synchronized(waiting) {
            val list = waiting[domain]
            if (list != null) { list.add(cb); return }
            waiting[domain] = mutableListOf(cb)
        }
        pool.execute {
            val bmp = try { load(domain) } catch (_: Throwable) { null }
            if (bmp != null) mem.put(domain, bmp)
            val cbs = synchronized(waiting) {
                val l = waiting.remove(domain) ?: emptyList()
                if (bmp == null) missed.getOrPut(domain) { mutableListOf() }.addAll(l)
                l
            }
            main.post { cbs.forEach { it(bmp) } }
        }
    }

    /** The internet came back: try the icons that failed, once more. */
    fun retryMissed() {
        val again = synchronized(waiting) { HashMap(missed).also { missed.clear() } }
        for ((domain, cbs) in again) for (cb in cbs) get(domain, cb)
    }

    private fun load(domain: String): Bitmap? {
        val safe = domain.replace(Regex("[^a-zA-Z0-9.-]"), "_")
        val f = File(dir, "$safe.png")
        val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < 30L * 24 * 3600 * 1000
        if (fresh) BitmapFactory.decodeFile(f.absolutePath)?.let { return it }
        val candidates = listOf(
            "https://$domain/apple-touch-icon.png",
            "https://www.google.com/s2/favicons?domain=$domain&sz=256",
            "https://$domain/favicon.ico",
        )
        var best: Bitmap? = null
        for (u in candidates) {
            val b = fetch(u) ?: continue
            if (best == null || b.width > best.width) best = b
            if (b.width >= 120) break
        }
        if (best != null) {
            try { FileOutputStream(f).use { best.compress(Bitmap.CompressFormat.PNG, 100, it) } } catch (_: Throwable) {}
        } else if (f.exists()) {
            return BitmapFactory.decodeFile(f.absolutePath) // stale but better than nothing
        }
        return best
    }

    private fun fetch(url: String): Bitmap? {
        var c: HttpURLConnection? = null
        return try {
            c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 7000; c.readTimeout = 7000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) StarOS")
            if (c.responseCode !in 200..299) return null
            val bytes = c.inputStream.use { s ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = s.read(buf); if (n < 0) break
                    total += n; if (total > 1_500_000) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
            val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            if (b.width < 16) null else b
        } catch (_: Throwable) {
            null
        } finally {
            c?.disconnect()
        }
    }
}
