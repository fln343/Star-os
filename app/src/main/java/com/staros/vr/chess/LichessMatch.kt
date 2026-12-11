package com.staros.vr.chess

import java.io.IOException

/** The calls one game on Lichess makes (the Board API; a stand-in in tests). Made off the UI thread. */
interface LichessMoves {
    fun move(gameId: String, uci: String)
    fun resign(gameId: String)
    fun abort(gameId: String)
    fun draw(gameId: String, yes: Boolean)
    fun claimVictory(gameId: String)
}

/**
 * One game on Lichess, as this phone sees it. The server's game stream drives it ([on]); the
 * person's moves show at once and go to the server ([play]); if the server says no, the board goes
 * back to the server's moves. Lichess decides the result and the clocks. UI thread only, except
 * that the calls run through [background].
 */
class LichessMatch(
    val gameId: String,
    /** Our Lichess id (lower case). */
    private val me: String,
    private val api: LichessMoves,
    /** Runs a call off the UI thread. */
    private val background: (() -> Unit) -> Unit,
    /** Back on the UI thread. */
    private val ui: (() -> Unit) -> Unit,
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    /** What changed: a new position (with the move to animate, or a jump), or only the status. */
    var onChange: ((move: MoveInfo?, jumped: Boolean) -> Unit)? = null

    var game: ChessGame? = null
        private set
    var info: LichessGameFull? = null
        private set
    /** Our colour (from the game's players; the event's colour before the game arrives). */
    var iAmWhite = true
        private set
    var opponentOffersDraw = false
        private set
    var iOfferDraw = false
        private set
    /** The opponent left the game. */
    var opponentGone = false
        private set
    private var claimAt: Long? = null
    /** The last thing that went wrong (a refused move, a lost connection), or null. */
    var problem: Problem? = null
        private set
    enum class Problem { MOVE_REFUSED, NETWORK, NOT_READABLE }

    /** The server's moves, as last heard. */
    private var serverMoves = ""
    /** Our move, sent and not yet in the server's moves. */
    private var pending: String? = null

    val opponent: LichessPlayer? get() = info?.let { if (iAmWhite) it.black else it.white }
    val myself: LichessPlayer? get() = info?.let { if (iAmWhite) it.white else it.black }
    val over get() = game?.result != null
    /** Can we claim the win now (the opponent left long enough ago)? */
    val canClaim get() = opponentGone && claimAt?.let { now() >= it } == true
    /** Seconds until a win can be claimed, when the opponent has left. */
    val claimInSeconds: Int? get() = if (!opponentGone) null else claimAt?.let { (((it - now()) + 999) / 1000).toInt().coerceAtLeast(0) }
    /** Before both sides have moved a game is aborted, not resigned. */
    val canAbort get() = (game?.uciMoves()?.size ?: 0) < 2 && !over

    fun on(e: LichessGameEvent) {
        when (e) {
            is LichessGameEvent.Full -> start(e.game)
            is LichessGameEvent.State -> apply(e.state)
            is LichessGameEvent.OpponentGone -> {
                opponentGone = e.gone
                claimAt = if (e.gone) e.claimWinInSeconds?.let { now() + it * 1000L } else null
                onChange?.invoke(null, false)
            }
        }
    }

    private fun start(full: LichessGameFull) {
        info = full
        iAmWhite = full.white.id?.lowercase() == me || (full.black.id?.lowercase() != me && full.white.id == null)
        val clock = full.clockInitial?.let { ChessClock(it, full.clockIncrement ?: 0L, now) }
        game = ChessGame(full.initialFen, humanWhite = iAmWhite, humanBlack = !iAmWhite, clock = clock).also { it.rulesEnd = false }
        serverMoves = ""
        pending = null
        apply(full.state, first = true)
    }

    private fun apply(s: LichessState, first: Boolean = false) {
        val g = game ?: return
        val full = info ?: return
        serverMoves = s.moves
        val list = s.moves.split(' ').filter { it.isNotEmpty() }
        val played = g.uciMoves()
        var move: MoveInfo? = null
        var jumped = first
        val pend = pending
        if (pend != null && played.isNotEmpty() && played.last() == pend && list == played.subList(0, played.size - 1)) {
            // The server has not taken our move yet (a clock or draw update): keep showing it.
        } else {
            if (pend != null) pending = null
            val before = g.position.copy()
            when (val n = g.sync(full.initialFen, s.moves)) {
                1 -> move = MoveInfo.of(before, g.position.lastMove(), byHand = false)
                0 -> {}
                -2 -> problem = Problem.NOT_READABLE
                else -> { if (n != 0) jumped = true }
            }
        }
        g.clock?.set(s.wtime, s.btime, if (s.ongoing && g.uciMoves().size >= 2 && g.result == null) g.position.whiteToMove else null)
        opponentOffersDraw = if (iAmWhite) s.blackOffersDraw else s.whiteOffersDraw
        iOfferDraw = if (iAmWhite) s.whiteOffersDraw else s.blackOffersDraw
        if (!s.ongoing) {
            pending = null
            s.result(g.position)?.let { g.end(it) }
            g.clock?.stop()
        }
        onChange?.invoke(move, jumped)
    }

    /**
     * The person's move (UCI): shown at once and sent. Returns how the board shows it, or null when
     * it is not theirs to make now (not their turn, the game is over, or a move is still on its way).
     */
    fun play(uci: String): MoveInfo? {
        val g = game ?: return null
        if (pending != null || !g.humanCanMove()) return null
        val before = g.position.copy()
        val m = before.parseUci(uci) ?: return null
        if (!g.tryMove(uci)) return null
        val sent = Move.uci(m)
        pending = sent
        problem = null
        // A move answers an offered draw with no; ours stands until the opponent answers.
        opponentOffersDraw = false
        g.clock?.let { c -> c.set(c.remaining(true), c.remaining(false), if (g.uciMoves().size >= 2) g.position.whiteToMove else null) }
        background {
            try { api.move(gameId, sent) }
            catch (e: IOException) { ui { refused(sent, e) } }
        }
        return MoveInfo.of(before, m, byHand = true)
    }

    /** The server would not take our move: back to its moves. */
    private fun refused(uci: String, e: IOException) {
        if (pending != uci) return
        pending = null
        problem = if (e is LichessApi.HttpError) Problem.MOVE_REFUSED else Problem.NETWORK
        val g = game ?: return
        val full = info ?: return
        g.sync(full.initialFen, serverMoves)
        onChange?.invoke(null, true)
    }

    /** Resign, or abort before both sides have moved. */
    fun resignOrAbort() {
        if (over) return
        val abort = canAbort
        call { if (abort) api.abort(gameId) else api.resign(gameId) }
    }

    fun offerDraw() {
        if (over) return
        iOfferDraw = true
        call { api.draw(gameId, true) }
        onChange?.invoke(null, false)
    }

    fun answerDraw(yes: Boolean) {
        if (over || !opponentOffersDraw) return
        opponentOffersDraw = false
        call { api.draw(gameId, yes) }
        onChange?.invoke(null, false)
    }

    fun claimVictory() {
        if (over || !canClaim) return
        call { api.claimVictory(gameId) }
    }

    /** The game stream broke (the service reconnects it). */
    fun connectionLost() {
        problem = Problem.NETWORK
        onChange?.invoke(null, false)
    }

    private fun call(block: () -> Unit) {
        background {
            try { block() }
            catch (e: IOException) {
                ui {
                    problem = if (e is LichessApi.HttpError) Problem.MOVE_REFUSED else Problem.NETWORK
                    onChange?.invoke(null, false)
                }
            }
        }
    }
}
