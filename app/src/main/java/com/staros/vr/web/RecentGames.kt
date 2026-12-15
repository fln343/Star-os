package com.staros.vr.web

/**
 * Games you played through Xbox Cloud Gaming, remembered so they sit with the other games (home
 * "العب" tab, Star VR) and open straight into the game next time. Only the game's name and its
 * xbox.com link are kept, on the phone; nothing is sent anywhere.
 */
object RecentGames {
    data class Game(val key: String, val title: String, val url: String)

    // xbox.com/[locale/]play/games|launch/<slug>/<12-character product id>
    private val XBOX = Regex("""^https://(?:www\.)?xbox\.com/(?:[a-zA-Z]{2}-[a-zA-Z]{2}/)?play/(?:games|launch)/([a-z0-9-]+)/([A-Z0-9]{12})(?:[/?#].*)?$""")
    private val PAGE_TITLE = Regex("""^Play (.+?) \|""")

    /** The game a page of Xbox Cloud Gaming is about, or null when it is not a game's page. */
    fun xboxGame(url: String, pageTitle: String): Game? {
        val m = XBOX.matchEntire(url) ?: return null
        val (slug, id) = m.destructured
        val fromPage = PAGE_TITLE.find(pageTitle.trim())?.groupValues?.get(1)?.trim()
        val title = fromPage?.takeIf { it.isNotEmpty() }
            ?: slug.split('-').filter { it.isNotEmpty() }.joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
        return Game("xbox:$id", title, "https://www.xbox.com/play/launch/$slug/$id")
    }

    /** The list after playing [g]: it goes first, once, and only the last [max] stay. */
    fun played(list: List<Game>, g: Game, max: Int = 8): List<Game> =
        (listOf(g) + list.filter { it.key != g.key }).take(max)

    fun encode(list: List<Game>): String =
        list.joinToString("\n") { g -> listOf(g.key, g.title, g.url).joinToString("\t") { it.replace(Regex("[\t\n\r]+"), " ") } }

    fun decode(s: String): List<Game> = s.lines().mapNotNull { line ->
        val p = line.split('\t')
        if (p.size == 3 && p[0].isNotBlank() && p[2].isNotBlank()) Game(p[0], p[1], p[2]) else null
    }
}
