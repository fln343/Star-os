package com.staros.vr.panel

import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.tan

/**
 * Ready-made arrangements for the open windows (Phase 6 "layout presets"). Pure math: windows go
 * in, places come out. Yaw grows to the left, so the first window is the leftmost.
 */
object WindowLayouts {
    enum class Preset { SIDE, CINEMA, GRID }

    /** A window as it is now: width in metres and height / width. */
    class Window(val width: Float, val aspect: Float)

    class Slot(val yaw: Float, val pitch: Float, val distance: Float, val width: Float)

    /** The widest arrangement, so nothing ends up behind your shoulder. */
    const val MAX_SPAN = 2.4f
    private const val GAP = 0.05f
    private const val SIDE_DIST = 0.6f
    private const val CINEMA_DIST = 2.4f
    private const val SMALL_DIST = 2.2f
    private const val SMALL_WIDTH = 0.85f
    private const val GRID_DIST = 0.65f
    private const val GRID_WIDTH = 0.37f

    fun next(p: Preset) = Preset.entries[(p.ordinal + 1) % Preset.entries.size]

    /** Places for [windows] (ordered left to right). [focus]: the main window for CINEMA (-1 = the first). */
    fun place(preset: Preset, headYaw: Float, windows: List<Window>, focus: Int): List<Slot> {
        if (windows.isEmpty()) return emptyList()
        return when (preset) {
            Preset.SIDE -> row(headYaw, 0f, SIDE_DIST, windows.map { it.width })
            Preset.CINEMA -> cinema(headYaw, windows, if (focus in windows.indices) focus else 0)
            Preset.GRID -> grid(headYaw, windows)
        }
    }

    private fun arc(width: Float, distance: Float) = 2f * atan(width / 2f / distance)

    /** One row centred on [centerYaw], shrunk if it would be wider than [MAX_SPAN]. */
    private fun row(centerYaw: Float, pitch: Float, distance: Float, widths: List<Float>): List<Slot> {
        var w = widths
        val total = { ws: List<Float> -> ws.sumOf { arc(it, distance).toDouble() }.toFloat() + GAP * (ws.size - 1) }
        val t = total(w)
        if (t > MAX_SPAN) {
            // Each window's angle scales with the room left once the gaps are taken out.
            val k = (MAX_SPAN - GAP * (w.size - 1)) / (t - GAP * (w.size - 1))
            w = w.map { 2f * distance * tan(arc(it, distance) * k / 2f) }
        }
        val span = total(w)
        val out = ArrayList<Slot>(w.size)
        var left = centerYaw + span / 2f
        for (width in w) {
            val a = arc(width, distance)
            out.add(Slot(left - a / 2f, pitch, distance, width))
            left -= a + GAP
        }
        return out
    }

    private fun cinema(headYaw: Float, windows: List<Window>, main: Int): List<Slot> {
        val bigW = (windows[main].width * 1.35f).coerceIn(2.2f, 3.2f)
        val big = Slot(headYaw, 0f, CINEMA_DIST, bigW)
        val bigHalf = arc(bigW, CINEMA_DIST) / 2f
        val smallA = arc(SMALL_WIDTH, SMALL_DIST)
        val out = arrayOfNulls<Slot>(windows.size)
        out[main] = big
        // The others alternate: left of the big one, right of it, then further out.
        var l = 0; var r = 0
        for (i in windows.indices) {
            if (i == main) continue
            val onLeft = i < main
            val n = if (onLeft) l++ else r++
            val off = bigHalf + GAP + smallA / 2f + n * (smallA + GAP)
            out[i] = Slot(headYaw + if (onLeft) off else -off, 0f, SMALL_DIST, SMALL_WIDTH)
        }
        return out.map { it!! }
    }

    private fun grid(headYaw: Float, windows: List<Window>): List<Slot> {
        val cols = if (windows.size <= 2) windows.size else ceil(windows.size / 2f).toInt()
        val rows = ceil(windows.size / cols.toFloat()).toInt()
        val tallest = windows.maxOf { it.aspect } * GRID_WIDTH
        val rowStep = arc(tallest, GRID_DIST) + GAP
        val colsSlots = row(headYaw, 0f, GRID_DIST, List(cols) { GRID_WIDTH })
        return windows.indices.map { i ->
            val c = colsSlots[i % cols]
            val rowIndex = i / cols
            val pitch = (rows - 1) * rowStep / 2f - rowIndex * rowStep
            Slot(c.yaw, pitch, GRID_DIST, c.width)
        }
    }
}
