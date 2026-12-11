package com.staros.vr.chess

/**
 * One move as the 3D board animates it: the piece's path, the rook's when castling, and what was
 * taken (en passant takes from another square). [byHand]: the person already put it there here.
 */
data class MoveInfo(
    val from: Int,
    val to: Int,
    val rookFrom: Int,
    val rookTo: Int,
    val capturedSquare: Int,
    /** The taken piece (signed, as on the board), or 0. */
    val captured: Int,
    val promo: Int,
    val byHand: Boolean,
) {
    companion object {
        /** Reads [move] in [before] (the position before it is played). */
        fun of(before: Position, move: Int, byHand: Boolean): MoveInfo {
            val from = Move.from(move); val to = Move.to(move)
            val white = before.board[from] > 0
            var rf = -1; var rt = -1
            if (move and Move.CASTLE != 0) {
                if (to > from) { rf = from + 3; rt = from + 1 } else { rf = from - 4; rt = from - 1 }
            }
            val capSq = if (move and Move.EN_PASSANT != 0) (if (white) to - 8 else to + 8) else to
            val cap = if (move and Move.CASTLE != 0) 0 else before.board[capSq]
            return MoveInfo(from, to, rf, rt, if (cap != 0) capSq else -1, cap, Move.promo(move), byHand)
        }
    }
}

/** What may be moved from this phone right now, worked out once (the 3D board asks often, on another thread). */
class SnapshotRules private constructor(
    private val pick: BooleanArray,
    private val targetsOf: Array<IntArray>,
    private val promos: Set<Int>,
) : BoardRules {
    override fun canPick(sq: Int) = sq in 0..63 && pick[sq]
    override fun targets(sq: Int): IntArray = if (sq in 0..63) targetsOf[sq] else IntArray(0)
    override fun needsPromotion(from: Int, to: Int) = promos.contains(from * 64 + to)

    companion object {
        /** Null when nobody may move from this phone (not their turn, or the game is over). */
        fun of(game: ChessGame): SnapshotRules? {
            if (!game.humanCanMove()) return null
            val legal = game.position.legalMoves()
            val lists = Array(64) { ArrayList<Int>() }
            val promos = HashSet<Int>()
            for (m in legal) {
                val f = Move.from(m); val t = Move.to(m)
                if (!lists[f].contains(t)) lists[f].add(t)
                if (Move.promo(m) != 0) promos.add(f * 64 + t)
            }
            // Any of your own pieces can be lifted (as on a real board); one with nowhere to go goes back.
            val board = game.position.board
            val white = game.position.whiteToMove
            return SnapshotRules(BooleanArray(64) { board[it] != 0 && (board[it] > 0) == white },
                Array(64) { lists[it].toIntArray() }, promos)
        }
    }
}

/** What the 3D board shows; made on the UI thread, read on the GL thread. Never changed after. */
class BoardSnapshot(
    /** Signed pieces, a1 = 0 (a copy). */
    val board: IntArray,
    val whiteNear: Boolean,
    val lastFrom: Int,
    val lastTo: Int,
    /** The king in check, or -1. */
    val checkSquare: Int,
    /** Goes up with every new position. */
    val seq: Int,
    /** How the previous position became this one (one move), or null (jump: no animation). */
    val move: MoveInfo?,
    /** What the person may do now, or null. */
    val rules: SnapshotRules?,
) {
    companion object {
        fun of(game: ChessGame, whiteNear: Boolean, seq: Int, move: MoveInfo?): BoardSnapshot {
            val p = game.position
            val last = p.lastMove()
            val check = if (p.inCheck()) p.kingSquare(p.whiteToMove) else -1
            return BoardSnapshot(p.board.copyOf(), whiteNear,
                if (last != 0) Move.from(last) else -1, if (last != 0) Move.to(last) else -1,
                check, seq, move, SnapshotRules.of(game))
        }
    }
}
