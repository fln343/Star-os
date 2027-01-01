package com.staros.vr.ui

import com.staros.vr.R
import com.staros.vr.StarSystem
import com.staros.vr.VrWindow
import com.staros.vr.chess.ChessClock
import com.staros.vr.chess.ChessController
import com.staros.vr.panel.Panel

/**
 * 3D chess: the board in front of you with nothing over it, and a small board on your left, out of the way: whose
 * turn, a new game, the options ([ChessWindow]), and leave. When the game ends it comes in front to say who won.
 */
class ChessBar(private val sys: StarSystem, private val chess: ChessController) {
    private val ctx = sys.ui
    val window: VrWindow
    private val status = ctx.label("", 27f, Ui.ACCENT, bold = true, lines = 2)
    private val against = ctx.label("", 18f, Ui.TEXT2, lines = 2)
    private var options: ChessWindow? = null
    private var ended = false
    private var lichessGame: String? = null

    init {
        val frame = WindowFrame(ctx, ctx.getString(R.string.chess_title))
        val col = ctx.vbox(10) {
            setPadding(dp(28), dp(16), dp(28), dp(18))
            addView(status, lp(Ui.MATCH, Ui.WRAP))
            addView(against, lp(Ui.MATCH, 0, 1f))
            addView(ctx.hbox(10) {
                addView(ctx.pill(ctx.getString(R.string.chess_bar_new), Glyph.Kind.RELOAD, primary = true) { chess.playComputer() }, lp(0, dp(58), 1f))
                addView(ctx.pill(ctx.getString(R.string.chess_bar_options), Glyph.Kind.MORE) { openOptions() }, lp(0, dp(58), 1f))
                addView(ctx.pill(ctx.getString(R.string.robot_leave), Glyph.Kind.CLOSE) { window.close() }, lp(0, dp(58), 1f))
            }, lp(Ui.MATCH, dp(58)))
        }
        frame.content.addView(col)
        val geo = place(front = false)
        window = sys.open(Panel.Kind.WINDOW, frame, WIDTH, HEIGHT, geo)
        window.frame = frame
        // It stays there: a screen that comes to where you look would come and stand over the board.
        window.panel.userPlaced = true
        frame.curved = geo.curved
        frame.actions = window.actions { window.close() }
        window.onClosed = {
            options?.window?.close()
            chess.onChange = null; chess.onClock = null
            chess.close()
            sys.onChessClosed(this)
        }
        chess.onChange = { refresh() }
        chess.onClock = { clocks(); options?.clocks() }
        chess.open()
        refresh()
    }

    private fun place(front: Boolean) = sys.inFront(0.42f, HEIGHT / WIDTH.toFloat(), if (front) 0.8f else 0.6f, pitchOffset = if (front) 0.3f else 0f)
        .apply { if (!front) { yaw += SIDE_YAW; pitch -= 0.08f } }

    private fun moveTo(front: Boolean) {
        val g = place(front).also { it.width *= sys.uiScale }
        window.gl { p -> p.target.copyFrom(g); p.visible = true }
    }

    fun bringToFront() {
        moveTo(front = ended)
        chess.recenter()
    }

    private fun openOptions() {
        val o = options
        if (o != null) { o.bringToFront(); return }
        options = ChessWindow(sys, chess, if (chess.mode == ChessController.Mode.LICHESS) 0 else 1) { options = null }
    }

    private fun refresh() {
        status.text = ChessWindow.statusText(ctx, chess)
        clocks()
        // A game found on Lichess: the options step aside for it.
        val id = chess.match?.gameId
        if (id != lichessGame) { lichessGame = id; if (id != null) options?.window?.close() }
        val over = chess.game.result != null
        if (over != ended) { ended = over; moveTo(front = over) }
        options?.refresh()
    }

    private fun clocks() {
        val m = chess.match
        val who = when {
            m?.opponentOffersDraw == true -> ctx.getString(R.string.chess_their_draw)
            chess.waitingOnline != null -> ctx.getString(R.string.chess_resume)
            chess.mode == ChessController.Mode.COMPUTER -> ctx.getString(R.string.chess_computer_name, chess.level)
            chess.mode == ChessController.Mode.LOCAL -> ctx.getString(R.string.chess_mode_local)
            else -> ctx.getString(R.string.chess_tab_online)
        }
        val c: ChessClock? = chess.game.clock
        val text = if (c == null) who else
            who + "\n" + ctx.getString(R.string.chess_bar_clocks, ChessClock.text(c.remaining(chess.whiteNear)), ChessClock.text(c.remaining(!chess.whiteNear)))
        if (against.text.toString() != text) against.text = text
    }

    private companion object {
        const val WIDTH = 620
        const val HEIGHT = 290
        /** It stands this far to your left (radians): in sight when you turn to it, never over the board. */
        const val SIDE_YAW = 1.25f
    }
}
