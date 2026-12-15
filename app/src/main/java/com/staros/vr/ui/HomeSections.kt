package com.staros.vr.ui

/**
 * What the home screen's "تطبيقاتك" card shows under each tab: Play (Xbox, the PC games, chess,
 * the phone's games), Watch (film and video sites), Social, and Programs (your apps).
 * Web tiles are WebCatalog ids; installed apps are package names, in the library's order.
 */
object HomeSections {
    enum class Tab { PLAY, WATCH, SOCIAL, PROGRAMS }

    /** An installed app as far as the sections care. */
    data class App(val packageName: String, val isGame: Boolean)

    val PLAY_WEB = listOf("xbox")
    // In the approved look's order (its first row of six), then the rest.
    val WATCH = listOf("youtube", "netflix", "shahid", "disney", "osn", "crunchyroll", "prime", "spotify")
    val SOCIAL = listOf("whatsapp", "snapchat", "tiktok", "instagram", "x", "discord", "telegram", "gmail")

    /** The phone's games, minus the ones the person hid. */
    fun games(apps: List<App>, hidden: Set<String>, max: Int): List<String> =
        apps.filter { it.isGame && it.packageName !in hidden }.map { it.packageName }.take(max)

    /** Pinned apps first (even a pinned game: the person chose it), then the other apps. */
    fun programs(apps: List<App>, pinned: Set<String>, hidden: Set<String>, max: Int): List<String> {
        val first = apps.filter { it.packageName in pinned }
        val rest = apps.filter { it.packageName !in pinned && !it.isGame && it.packageName !in hidden }
        return (first + rest).map { it.packageName }.take(max)
    }
}
