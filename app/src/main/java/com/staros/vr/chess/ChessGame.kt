package com.staros.vr.chess

/** Why a game ended. */
enum class Reason { CHECKMATE, STALEMATE, INSUFFICIENT_MATERIAL, FIFTY_MOVES, REPETITION, RESIGN, TIMEOUT, DRAW_AGREED, ABORTED, OTHER }

/** [winnerWhite]: true white won, false black won, null a draw (or no winner). */
data class GameResult(val winnerWhite: Boolean?, val reason: Reason)

/**
 * One game: the position, who may move from this phone, the clocks and the result.
 * Used the same way for two players on one phone, against the computer, and on Lichess (where the
 * server's moves arrive through [sync] and the server decides the result: [rulesEnd] off).
 * One thread (the UI thread).
 */
class ChessGame(
    startFen: String = Position.START_FEN,
    var humanWhite: Boolean = true,
    var humanBlack: Boolean = true,
    val clock: ChessClock? = null,
) {
    var position: Position = Position.fromFen(startFen)
        private set
    /** Where the game began (FEN). */
    var startFen = startFen
        private set
    private val played = ArrayList<String>()
    var result: GameResult? = null
        private set
    /** End the game by the rules here (mate, draws, flag); off when a server decides. */
    var rulesEnd = true

    fun humanCanMove() = result == null && (if (position.whiteToMove) humanWhite else humanBlack)

    fun needsPromotion(from: Int, to: Int) = position.needsPromotion(from, to)

    /** The person's move from this phone (UCI). False if not theirs to make or not legal. */
    fun tryMove(uci: String): Boolean {
        if (!humanCanMove()) return false
        val m = position.parseUci(uci) ?: return false
        apply(m)
        return true
    }

    fun tryMove(from: Int, to: Int, promo: Int = 0): Boolean {
        val u = Position.squareName(from) + Position.squareName(to) + (if (promo != 0) Piece.letter(promo).lowercaseChar().toString() else "")
        return tryMove(u)
    }

    /** The computer's (or the other side's) move. */
    fun applyOpponent(uci: String): Boolean {
        if (result != null || humanCanMove()) return false
        val m = position.parseUci(uci) ?: return false
        apply(m)
        return true
    }

    private fun apply(m: Int) {
        position.play(m)
        played.add(Move.uci(m))
        clock?.let { if (!it.started) it.start(whiteRunning = position.whiteToMove) else it.moved() }
        if (rulesEnd) checkRules()
    }

    /**
     * Brings the game to the server's moves. Returns how many moves were new (0: nothing new),
     * -1 when the story differs (a takeback): replayed from the start, -2 when it cannot be read
     * (the game is left as it was).
     */
    fun sync(fen: String, uciMoves: String): Int {
        val list = uciMoves.trim().split(' ').filter { it.isNotEmpty() }
        if (fen == startFen && list.size >= played.size && list.subList(0, played.size) == played) {
            var n = 0
            for (u in list.drop(played.size)) {
                val m = position.parseUci(u)
                if (m == null) {
                    repeat(n) { position.undo(); played.removeAt(played.size - 1) }
                    return -2
                }
                position.play(m); played.add(Move.uci(m)); n++
            }
            if (n > 0 && rulesEnd) checkRules()
            return n
        }
        val p = Position.parseFen(fen) ?: return -2
        val fresh = ArrayList<String>()
        for (u in list) {
            val m = p.parseUci(u) ?: return -2
            p.play(m); fresh.add(Move.uci(m))
        }
        position = p; startFen = fen
        played.clear(); played.addAll(fresh)
        if (rulesEnd) checkRules()
        return -1
    }

    /** Clocks: ends the game when a flag falls (call often). */
    fun tick() {
        if (result != null || !rulesEnd) return
        val c = clock ?: return
        val out = c.flagged() ?: return
        // Out of time loses, unless the other side could never mate.
        end(GameResult(if (canMate(!out)) !out else null, Reason.TIMEOUT))
    }

    fun resign(white: Boolean) { if (result == null) end(GameResult(!white, Reason.RESIGN)) }

    fun agreeDraw() { if (result == null) end(GameResult(null, Reason.DRAW_AGREED)) }

    /** The game is over (here or by the server's word). */
    fun end(r: GameResult) {
        if (result != null) return
        result = r
        clock?.stop()
    }

    /** SAN of every move, in order. */
    fun moveList(): List<String> = position.history().map { it.san }

    fun uciMoves(): List<String> = played

    private fun checkRules() {
        val r = when (position.status()) {
            Status.ONGOING -> return
            Status.CHECKMATE -> GameResult(!position.whiteToMove, Reason.CHECKMATE)
            Status.STALEMATE -> GameResult(null, Reason.STALEMATE)
            Status.INSUFFICIENT_MATERIAL -> GameResult(null, Reason.INSUFFICIENT_MATERIAL)
            Status.FIFTY_MOVES -> GameResult(null, Reason.FIFTY_MOVES)
            Status.REPETITION -> GameResult(null, Reason.REPETITION)
        }
        end(r)
    }

    /** Has [white] anything to mate with (more than a king and one minor piece)? */
    private fun canMate(white: Boolean): Boolean {
        var minors = 0
        for (p in position.board) {
            if (p == 0 || (p > 0) != white) continue
            when (kotlin.math.abs(p)) {
                Piece.PAWN, Piece.ROOK, Piece.QUEEN -> return true
                Piece.KNIGHT, Piece.BISHOP -> minors++
            }
        }
        return minors >= 2
    }
}
