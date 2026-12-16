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
 * Real website icons for web-app tiles: downloaded from the site itself (apple-touch-icon, or the
 * icons its page and web manifest declare), or from Google's public favicon service, once, then
 * kept on the phone. Never drawn by us.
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
        val kept = if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
        if (kept != null && IconSources.keep(kept.width, System.currentTimeMillis() - f.lastModified())) return kept

        var best: Bitmap? = null
        fun good() = (best?.width ?: 0) >= IconSources.GOOD
        fun tryIcon(u: String) {
            val b = fetch(u) ?: return
            val cur = best
            if (cur == null || b.width > cur.width) best = b
        }
        for (u in IconSources.direct(domain)) { tryIcon(u); if (good()) break }
        if (!good()) {
            // The icons the site's own page and web manifest declare (often bigger than the above).
            fetchText(IconSources.home(domain), 512 * 1024)?.let { (html, at) ->
                val page = IconSources.fromHtml(html, at)
                val listed = page.icons + (page.manifest?.let { m ->
                    fetchText(m, 256 * 1024)?.let { (json, mAt) -> IconSources.fromManifest(json, mAt) }
                } ?: emptyList())
                for (icon in listed.take(5)) {
                    if (icon.size in 1..(best?.width ?: 0)) continue // declared no bigger than what we have
                    tryIcon(icon.url)
                    if (good()) break
                }
            }
        }
        if (!good()) tryIcon(IconSources.last(domain))

        val got = best
        if (got == null || (kept != null && kept.width >= got.width)) {
            // Nothing new (no internet, or no bigger icon): keep the old one, asked again later.
            if (kept != null) f.setLastModified(System.currentTimeMillis())
            return kept ?: got
        }
        try { FileOutputStream(f).use { got.compress(Bitmap.CompressFormat.PNG, 100, it) } } catch (_: Throwable) {}
        return got
    }

    /** A page or manifest as text, and the address it really came from (after redirects). */
    private fun fetchText(url: String, max: Int): Pair<String, String>? {
        var c: HttpURLConnection? = null
        return try {
            c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 7000; c.readTimeout = 7000
            c.instanceFollowRedirects = true
            c.useCaches = false
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) StarOS")
            if (c.responseCode !in 200..299) return null
            val bytes = c.inputStream.use { s ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (out.size() < max) {
                    val n = s.read(buf); if (n < 0) break
                    out.write(buf, 0, n)
                    // The icons are in the head: stop there.
                    if (out.size() > 4096 && String(buf, 0, n, Charsets.ISO_8859_1).contains("</head>", ignoreCase = true)) break
                }
                out.toByteArray()
            }
            String(bytes, Charsets.UTF_8) to c.url.toString()
        } catch (_: Throwable) {
            null
        } finally {
            c?.disconnect()
        }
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
