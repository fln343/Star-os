package com.staros.vr.data

/**
 * What you took off Star OS's screens (hold an icon 5 seconds, then the minus). A phone app is
 * kept by its package name, in the same list the apps page's "مخفية" filter uses; a site or one of
 * Star OS's own tiles by its key ("web:netflix", "chess"). Nothing is uninstalled or deleted:
 * Settings lists them all to bring back.
 */
data class HiddenTiles(val apps: Set<String>, val tiles: Set<String>) {
    fun isHidden(key: String): Boolean =
        if (key.startsWith(APP)) key.removePrefix(APP) in apps else key in tiles

    fun hide(key: String): HiddenTiles = when {
        !canHide(key) -> this
        key.startsWith(APP) -> copy(apps = apps + key.removePrefix(APP))
        else -> copy(tiles = tiles + key)
    }

    fun restore(key: String): HiddenTiles =
        if (key.startsWith(APP)) copy(apps = apps - key.removePrefix(APP)) else copy(tiles = tiles - key)

    /** Every hidden thing as a key, phone apps first, each list in a steady order. */
    fun keys(): List<String> = apps.sorted().map { APP + it } + tiles.sorted()

    companion object {
        const val APP = "app:"
        /** The browser tile stays: it is the way to every other site. */
        fun canHide(key: String) = key != "browser"
    }
}
