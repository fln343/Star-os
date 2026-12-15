package com.staros.vr

import com.staros.vr.ui.EmojiSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmojiSetTest {
    @Test fun everyCategoryHasEmojiWithNoRepeatsAndNoSpaces() {
        for (c in EmojiSet.Cat.values()) {
            if (c == EmojiSet.Cat.RECENT) continue
            val list = EmojiSet.of(c)
            assertTrue("$c is empty", list.size >= 20)
            assertEquals("$c repeats", list.size, list.toSet().size)
            assertTrue("$c has blanks", list.none { it.isBlank() || it.contains(' ') })
        }
    }

    @Test fun usedEmojiGoFirstOnceAndTheListStaysShort() {
        var r = emptyList<String>()
        for (e in listOf("😀", "❤️", "😀", "🇸🇦")) r = EmojiSet.used(r, e, max = 3)
        assertEquals(listOf("🇸🇦", "😀", "❤️"), r)
        r = EmojiSet.used(r, "👍", max = 3)
        assertEquals(listOf("👍", "🇸🇦", "😀"), r)
        assertEquals(r, EmojiSet.decode(EmojiSet.encode(r)))
        assertEquals(emptyList<String>(), EmojiSet.decode(""))
    }

    @Test fun pagesCoverEveryEmojiExactlyOnce() {
        val list = EmojiSet.of(EmojiSet.Cat.SMILEYS)
        val per = 30
        val n = EmojiSet.pages(list.size, per)
        val seen = (0 until n).flatMap { EmojiSet.page(list, it, per) }
        assertEquals(list, seen)
        assertEquals(1, EmojiSet.pages(0, per))
        assertEquals(emptyList<String>(), EmojiSet.page(list, n + 3, per))
    }
}
