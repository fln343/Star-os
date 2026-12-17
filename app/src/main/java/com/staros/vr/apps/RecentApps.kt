package com.staros.vr.apps

/**
 * What you opened last, for the home's "كمّل من حيث وقفت". Keys: "web:<catalog id>",
 * "site:<url>", "app:<package>", "chess", "robot", "steamvr", "roblox". Kept on the phone only, with the
 * time it was opened; nothing is sent anywhere.
 */
object RecentApps {
    data class Entry(val key: String, val at: Long)
    enum class Unit { NOW, MINUTES, HOURS, DAYS }
    data class Ago(val unit: Unit, val n: Int)

    /** The list after opening [key] at [now]: it goes first, once, and only the last [max] stay. */
    fun opened(list: List<Entry>, key: String, now: Long, max: Int = 8): List<Entry> =
        (listOf(Entry(key, now)) + list.filter { it.key != key }).take(max)

    fun encode(list: List<Entry>): String =
        list.joinToString("\n") { "${it.key.replace(Regex("[\t\n\r]+"), " ")}\t${it.at}" }

    fun decode(s: String): List<Entry> = s.lines().mapNotNull { line ->
        val p = line.split('\t')
        val at = p.getOrNull(1)?.toLongOrNull()
        if (p.size == 2 && p[0].isNotBlank() && at != null) Entry(p[0], at) else null
    }

    /** How long ago, the way a person says it: under a minute is "just now". */
    fun ago(now: Long, at: Long): Ago {
        val min = ((now - at).coerceAtLeast(0L) / 60_000L).toInt()
        return when {
            min < 1 -> Ago(Unit.NOW, 0)
            min < 60 -> Ago(Unit.MINUTES, min)
            min < 24 * 60 -> Ago(Unit.HOURS, min / 60)
            else -> Ago(Unit.DAYS, min / (24 * 60))
        }
    }
}
