package com.staros.vr.ui

/** Long texts (licence notices) shown a page at a time: one huge text view is too slow on a panel. */
object TextPages {
    const val PAGE = 16_000

    /** Pages of at most [max] characters, cut at line ends (the line break between pages is dropped). */
    fun split(text: String, max: Int = PAGE): List<String> {
        if (text.length <= max) return listOf(text)
        val out = ArrayList<String>()
        var start = 0
        while (start < text.length) {
            if (text.length - start <= max) { out.add(text.substring(start)); break }
            val limit = start + max
            val nl = text.lastIndexOf('\n', limit)
            if (nl > start) { out.add(text.substring(start, nl)); start = nl + 1 }
            else { out.add(text.substring(start, limit)); start = limit }
        }
        return out
    }
}
