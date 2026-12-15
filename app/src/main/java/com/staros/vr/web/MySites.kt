package com.staros.vr.web

import java.net.URI
import java.util.Locale

/**
 * "مواقعك": any website the person adds from the browser, kept as an app. It opens in its own window
 * with no address bar, like the sites in [WebCatalog]; its tile uses the site's real icon.
 * Saved as lines of "name<TAB>url" (only these two, nothing else about the visit).
 */
object MySites {
    private const val MAX = 24
    private val counter = Regex("^\\(\\d+\\+?\\)\\s*")
    private val separators = Regex("\\s+[-|–—·:]\\s+")

    /** The site [url] belongs to as an app, opening at its front page; null for anything but a website. */
    fun fromPage(url: String, pageTitle: String): WebApp? {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "https" && scheme != "http") return null
        val host = uri.host?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return null
        val name = nameFor(host, pageTitle)
        return site(name, "$scheme://$host/")
    }

    private fun site(name: String, url: String): WebApp? {
        val host = runCatching { URI(url).host }.getOrNull()?.lowercase(Locale.ROOT) ?: return null
        return WebApp("site:$host", name, name, url, host)
    }

    /** The site's own name: the part of the title that carries its brand, else the brand from the address. */
    private fun nameFor(host: String, pageTitle: String): String {
        val labels = host.split('.').filter { it.isNotBlank() }
        val brand = labels.firstOrNull { it !in setOf("www", "m", "web", "app", "en", "ar") && it != labels.last() } ?: labels.first()
        val title = pageTitle.replace(counter, "").replace('\t', ' ').replace('\n', ' ').trim()
        val part = title.split(separators).map { it.trim() }
            .firstOrNull { it.replace(" ", "").contains(brand, ignoreCase = true) && it.length <= 30 }
        val name = part ?: brand.replaceFirstChar { it.titlecase(Locale.ROOT) }
        return name.take(24)
    }

    /** [a] goes first; an older tile for the same site goes. */
    fun add(list: List<WebApp>, a: WebApp): List<WebApp> = (listOf(a) + list.filter { it.iconDomain != a.iconDomain }).take(MAX)

    fun remove(list: List<WebApp>, url: String): List<WebApp> = list.filter { it.url != url }

    fun encode(list: List<WebApp>): String = list.joinToString("\n") { clean(it.nameEn) + "\t" + it.url }

    fun decode(text: String): List<WebApp> = text.lines().mapNotNull { line ->
        val tab = line.indexOf('\t')
        if (tab <= 0) null else site(line.substring(0, tab), line.substring(tab + 1).trim())
    }.distinctBy { it.iconDomain }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').trim()
}
