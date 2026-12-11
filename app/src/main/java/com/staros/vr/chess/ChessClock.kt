package com.staros.vr.chess

import android.os.SystemClock
import java.util.Locale

/**
 * Two chess clocks with an increment. The first move starts them; each move adds the increment to
 * the side that moved and starts the other. Lichess games set them from the server instead.
 * [now] is in milliseconds (replaceable for tests).
 */
class ChessClock(val initialMs: Long, val incrementMs: Long, private val now: () -> Long = { SystemClock.elapsedRealtime() }) {
    private var whiteMs = initialMs
    private var blackMs = initialMs
    /** Which clock runs (null: none). */
    var running: Boolean? = null
        private set
    var started = false
        private set
    private var since = 0L

    fun start(whiteRunning: Boolean = true) {
        settle()
        started = true
        running = whiteRunning
        since = now()
    }

    /** The running side has moved: its increment, then the other side's clock runs. */
    fun moved() {
        val side = running ?: return
        settle()
        if (side) whiteMs += incrementMs else blackMs += incrementMs
        running = !side
    }

    /** The server's word: both times now, and whose clock runs. */
    fun set(whiteMs: Long, blackMs: Long, whiteRunning: Boolean?) {
        this.whiteMs = whiteMs.coerceAtLeast(0); this.blackMs = blackMs.coerceAtLeast(0)
        started = true
        running = whiteRunning
        since = now()
    }

    fun stop() {
        settle()
        running = null
    }

    fun remaining(white: Boolean): Long {
        val base = if (white) whiteMs else blackMs
        val run = running
        val used = if (run != null && run == white) now() - since else 0L
        return (base - used).coerceAtLeast(0)
    }

    /** The side whose time is up (true = white), or null. */
    fun flagged(): Boolean? {
        val side = running ?: return null
        return if (remaining(side) <= 0L) side else null
    }

    private fun settle() {
        val side = running ?: return
        val t = now()
        val used = t - since
        if (side) whiteMs = (whiteMs - used).coerceAtLeast(0) else blackMs = (blackMs - used).coerceAtLeast(0)
        since = t
    }

    companion object {
        /** 4:05, 1:00:00, or 0:09.5 in the last ten seconds. */
        fun text(ms: Long): String {
            val t = ms.coerceAtLeast(0)
            if (t < 10_000) return String.format(Locale.US, "0:%02d.%d", t / 1000, (t % 1000) / 100)
            val s = t / 1000
            val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
            return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(Locale.US, "%d:%02d", m, sec)
        }
    }
}
