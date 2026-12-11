package com.staros.vr

import com.staros.vr.panel.WindowLayouts
import com.staros.vr.panel.WindowLayouts.Preset
import com.staros.vr.panel.WindowLayouts.Window
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan

class WindowLayoutsTest {
    private fun halfArc(width: Float, distance: Float) = atan(width / 2f / distance)

    @Test
    fun sideBySideIsCenteredAndDoesNotOverlap() {
        val wins = List(3) { Window(1.6f, 0.625f) }
        val s = WindowLayouts.place(Preset.SIDE, 0.3f, wins, focus = -1)
        assertEquals(3, s.size)
        // Middle window straight ahead, the others mirrored around it; first = leftmost (bigger yaw).
        assertEquals(0.3f, s[1].yaw, 1e-4f)
        assertEquals(s[0].yaw - 0.3f, 0.3f - s[2].yaw, 1e-4f)
        assertTrue(s[0].yaw > s[1].yaw && s[1].yaw > s[2].yaw)
        for (i in 0 until 2) {
            val gap = (s[i].yaw - s[i + 1].yaw) - halfArc(s[i].width, s[i].distance) - halfArc(s[i + 1].width, s[i + 1].distance)
            assertTrue("windows $i and ${i + 1} overlap", gap > 0f)
        }
    }

    @Test
    fun sideBySideShrinksWhenTooWide() {
        val wins = List(6) { Window(2.5f, 0.6f) }
        val s = WindowLayouts.place(Preset.SIDE, 0f, wins, focus = -1)
        val span = s.first().yaw + halfArc(s.first().width, s.first().distance) -
            (s.last().yaw - halfArc(s.last().width, s.last().distance))
        assertTrue("span $span", span <= WindowLayouts.MAX_SPAN + 1e-3f)
    }

    @Test
    fun cinemaPutsTheFocusedWindowBigInTheMiddle() {
        val wins = listOf(Window(1.2f, 0.6f), Window(1.6f, 0.6f), Window(1.0f, 0.6f))
        val s = WindowLayouts.place(Preset.CINEMA, -0.5f, wins, focus = 1)
        assertEquals(-0.5f, s[1].yaw, 1e-4f)
        assertTrue(s[1].width > wins[1].width)
        assertTrue(s[0].width < s[1].width && s[2].width < s[1].width)
        // The small ones sit beside the big one, not over it.
        for (i in listOf(0, 2)) {
            val apart = abs(s[i].yaw - s[1].yaw)
            assertTrue(apart > halfArc(s[1].width, s[1].distance) + halfArc(s[i].width, s[i].distance))
        }
    }

    @Test
    fun gridMakesTwoRows() {
        val wins = List(4) { Window(1.4f, 0.6f) }
        val s = WindowLayouts.place(Preset.GRID, 0f, wins, focus = -1)
        val pitches = s.map { it.pitch }.distinct()
        assertEquals(2, pitches.size)
        assertEquals(2, s.count { it.pitch > 0f })
        assertEquals(s[0].yaw, s[2].yaw, 1e-4f)
    }

    @Test
    fun nextPresetCycles() {
        assertEquals(Preset.CINEMA, WindowLayouts.next(Preset.SIDE))
        assertEquals(Preset.SIDE, WindowLayouts.next(Preset.GRID))
    }
}
