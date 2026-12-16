package com.staros.vr.apps

import org.json.JSONObject
import java.net.URI

/**
 * Where a website's own icon is: the addresses to ask, and the icons a page or its web manifest
 * declares. Plain string work, so it is tested without a phone or the internet.
 */
object IconSources {
    /** An icon this big or bigger is sharp on a tile; smaller ones are asked for again next day. */
    const val GOOD = 120
    private const val DAY = 24L * 3600 * 1000

    data class Found(val url: String, val size: Int)
    class Page(val icons: List<Found>, val manifest: String?)

    /** Tried first, in order. */
    fun direct(domain: String) = listOf(
        "https://$domain/apple-touch-icon.png",
        // domain_url with https: the plain domain= form looks the site up over http, and a site
        // that only answers over https (web.whatsapp.com) then gets a 16-pixel placeholder.
        "https://www.google.com/s2/favicons?domain_url=https://$domain&sz=256",
    )

    /** The site's front page, read for the icons its head declares when the above were small. */
    fun home(domain: String) = "https://$domain/"

    /** Tried last. */
    fun last(domain: String) = "https://$domain/favicon.ico"

    /** A kept icon is used for 30 days, a small one only for a day (a bigger one may turn up). */
    fun keep(width: Int, ageMs: Long) = ageMs < 30 * DAY && (width >= GOOD || ageMs < DAY)

    private val linkTag = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)

    private fun attr(tag: String, name: String): String? =
        Regex("\\s$name\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE)
            .find(tag)?.let { m -> m.groups[1]?.value ?: m.groups[2]?.value ?: m.groups[3]?.value }

    /** "192x192 512x512" is 512; "any" or nothing is null. */
    private fun sizeOf(sizes: String?): Int? =
        sizes?.split(Regex("\\s+"))?.mapNotNull { s ->
            s.lowercase().split('x').takeIf { it.size == 2 }?.get(0)?.toIntOrNull()
        }?.maxOrNull()

    private fun isSvg(url: String, type: String?) =
        type?.contains("svg", ignoreCase = true) == true || url.substringBefore('?').endsWith(".svg", ignoreCase = true)

    /** Only https: the phone makes no plain-text calls. */
    private fun resolve(base: String, href: String): String? = try {
        val u = URI(base).resolve(href.trim())
        when (u.scheme?.lowercase()) {
            "https" -> u.toString()
            "http" -> URI("https", u.rawSchemeSpecificPart, u.rawFragment).toString()
            else -> null
        }
    } catch (_: Exception) {
        null
    }

    /** The icons a page's head declares, biggest first, and its web manifest if it names one. */
    fun fromHtml(html: String, base: String): Page {
        val icons = ArrayList<Found>()
        var manifest: String? = null
        for (m in linkTag.findAll(html)) {
            val tag = m.value
            val rel = attr(tag, "rel")?.lowercase()?.split(Regex("\\s+")) ?: continue
            val href = attr(tag, "href")?.replace("&amp;", "&") ?: continue
            if (href.isBlank() || href.startsWith("data:", ignoreCase = true)) continue
            val url = resolve(base, href) ?: continue
            when {
                "manifest" in rel -> if (manifest == null) manifest = url
                "apple-touch-icon" in rel || "apple-touch-icon-precomposed" in rel ->
                    icons += Found(url, sizeOf(attr(tag, "sizes")) ?: 180) // Apple's default size
                "icon" in rel && !isSvg(url, attr(tag, "type")) ->
                    icons += Found(url, sizeOf(attr(tag, "sizes")) ?: 0)
            }
        }
        return Page(icons.distinctBy { it.url }.sortedByDescending { it.size }, manifest)
    }

    /** The icons a web manifest lists: plain ones biggest first, then maskable-only ones. */
    fun fromManifest(json: String, base: String): List<Found> = try {
        val arr = JSONObject(json).optJSONArray("icons")
        val plain = ArrayList<Found>()
        val maskable = ArrayList<Found>()
        if (arr != null) for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val src = o.optString("src").takeIf { it.isNotBlank() } ?: continue
            val url = resolve(base, src) ?: continue
            if (isSvg(url, o.optString("type"))) continue
            val size = sizeOf(o.optString("sizes")) ?: 0
            val purpose = o.optString("purpose").lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
            if (purpose.isEmpty() || "any" in purpose) plain += Found(url, size) else maskable += Found(url, size)
        }
        plain.sortedByDescending { it.size } + maskable.sortedByDescending { it.size }
    } catch (_: Exception) {
        emptyList()
    }
}
