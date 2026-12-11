package com.staros.vr

import com.staros.vr.ui.TextPages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextPagesTest {
    @Test fun shortTextIsOnePage() {
        assertEquals(listOf("hello"), TextPages.split("hello", 100))
        assertEquals(listOf(""), TextPages.split("", 100))
    }

    @Test fun splitsAtLineEndsAndKeepsEverything() {
        val lines = (1..200).map { "line $it" }
        val text = lines.joinToString("\n")
        val pages = TextPages.split(text, 100)
        assertTrue(pages.size > 1)
        pages.forEach { assertTrue(it.length <= 100) }
        // No text lost or doubled, and no page starts or ends mid-line.
        assertEquals(text, pages.joinToString("\n"))
        pages.forEach { p -> p.split("\n").forEach { assertTrue(it in lines) } }
    }

    @Test fun cutsAVeryLongLine() {
        val text = "x".repeat(250)
        val pages = TextPages.split(text, 100)
        assertEquals(listOf(100, 100, 50), pages.map { it.length })
        assertEquals(text, pages.joinToString(""))
    }
}
