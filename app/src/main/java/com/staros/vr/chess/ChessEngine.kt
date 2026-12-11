package com.staros.vr.chess

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Star OS's own chess engine (offline play). Alpha-beta with iterative deepening, a hash table,
 * captures searched to a quiet position, and a simple evaluation (material, piece placement from
 * our own formulas, pawn structure). Levels 1-5 choose among the near-best moves at random, so
 * they make human-like mistakes; 6-8 play their best within the time.
 * Not Stockfish (whose GPL licence would cover the whole app). Call from a background thread.
 */
class ChessEngine {
    private class Level(val depth: Int, val noise: Int, val timeMs: Long)

    /** The best move for the side to move in [position] (not changed), or null when the game is over. */
    fun bestMove(position: Position, level: Int, random: Random = Random.Default, timeMs: Long? = null,
                 stop: () -> Boolean = { false }): Int? {
        val lv = LEVELS[level.coerceIn(1, 8) - 1]
        val p = position.copy()
        val legal = p.legalMoves()
        if (legal.isEmpty()) return null
        if (legal.size == 1) return legal[0]
        val time = timeMs ?: lv.timeMs
        val s = Search(p, System.nanoTime() + time * 1_000_000L, stop)
        return if (lv.noise > 0) s.pickNear(legal, lv.depth, lv.noise, random) else s.iterate(legal, lv.depth)
    }

    private class Search(val p: Position, val deadline: Long, val stop: () -> Boolean) {
        var nodes = 0L
        var aborted = false
        private val killers = Array(MAX_PLY) { IntArray(2) }
        private val history = Array(64) { IntArray(64) }
        private val ttKey = LongArray(TT_SIZE)
        private val ttMove = IntArray(TT_SIZE)
        private val ttScore = IntArray(TT_SIZE)
        private val ttDepth = ByteArray(TT_SIZE)
        private val ttFlag = ByteArray(TT_SIZE)

        /** Iterative deepening; the last depth that finished (or the first look) decides. */
        fun iterate(legal: IntArray, maxDepth: Int): Int {
            var best = order(legal, 0, 0)[0]
            for (depth in 1..maxDepth) {
                var alpha = -INF
                var depthBest = 0
                for (m in order(legal, best, 0)) {
                    p.play(m)
                    val score = -negamax(depth - 1, -INF, -alpha, 1)
                    p.undo()
                    if (aborted) break
                    if (score > alpha) { alpha = score; depthBest = m }
                }
                if (aborted) {
                    // A part of this depth already found something better: keep it.
                    if (depthBest != 0 && depth > 1) best = depthBest
                    break
                }
                best = depthBest
                if (abs(alpha) >= MATE - MAX_PLY) break  // a forced mate (for or against) is known
                if (timeUp()) break
            }
            return best
        }

        /** Weaker levels: every move gets its exact score; one near the best is chosen. */
        fun pickNear(legal: IntArray, depth: Int, noise: Int, random: Random): Int {
            val scores = IntArray(legal.size)
            var bestScore = -INF
            for ((i, m) in legal.withIndex()) {
                p.play(m)
                scores[i] = -negamax(depth - 1, -INF, INF, 1)
                p.undo()
                if (aborted) return legal[if (i == 0) 0 else scores.take(i).withIndex().maxBy { it.value }.index]
                bestScore = max(bestScore, scores[i])
            }
            // Never throw away a mate or walk into one by chance.
            val margin = if (abs(bestScore) >= MATE - MAX_PLY) 0 else noise
            val near = legal.indices.filter { scores[it] >= bestScore - margin }
            return legal[near[random.nextInt(near.size)]]
        }

        private fun timeUp(): Boolean {
            if (aborted) return true
            if (stop() || System.nanoTime() > deadline) aborted = true
            return aborted
        }

        private fun negamax(depth0: Int, alpha0: Int, beta: Int, ply: Int): Int {
            if ((++nodes and 1023L) == 0L && timeUp()) return 0
            if (aborted) return 0
            if (p.halfmove >= 100 || p.repetitions() >= 2 || p.deadPosition()) return 0
            val check = p.inCheck()
            var depth = depth0
            if (check && ply < MAX_PLY - 8) depth++  // look one move further when in check
            if (depth <= 0) return quiesce(alpha0, beta, ply, 0)
            var alpha = alpha0
            val idx = (p.hash and TT_MASK).toInt()
            var hashMove = 0
            if (ttKey[idx] == p.hash) {
                hashMove = ttMove[idx]
                if (ttDepth[idx] >= depth) {
                    val sc = fromTt(ttScore[idx], ply)
                    when (ttFlag[idx].toInt()) {
                        EXACT -> return sc
                        LOWER -> if (sc >= beta) return sc
                        UPPER -> if (sc <= alpha) return sc
                    }
                }
            }
            val moves = p.legalMoves()
            if (moves.isEmpty()) return if (check) -MATE + ply else 0
            var best = -INF
            var bestMove = 0
            for (m in order(moves, hashMove, ply)) {
                p.play(m)
                val score = -negamax(depth - 1, -beta, -alpha, ply + 1)
                p.undo()
                if (aborted) return 0
                if (score > best) { best = score; bestMove = m }
                if (score > alpha) alpha = score
                if (alpha >= beta) {
                    if (!Move.isCapture(m) && Move.promo(m) == 0 && ply < MAX_PLY) {
                        val k = killers[ply]
                        if (k[0] != m) { k[1] = k[0]; k[0] = m }
                        history[Move.from(m)][Move.to(m)] += depth * depth
                    }
                    break
                }
            }
            ttKey[idx] = p.hash; ttMove[idx] = bestMove; ttScore[idx] = toTt(best, ply)
            ttDepth[idx] = min(depth, 127).toByte()
            ttFlag[idx] = (if (best <= alpha0) UPPER else if (best >= beta) LOWER else EXACT).toByte()
            return best
        }

        /** Captures (and every move when in check) until the position is quiet. */
        private fun quiesce(alpha0: Int, beta: Int, ply: Int, qDepth: Int): Int {
            if ((++nodes and 1023L) == 0L && timeUp()) return 0
            if (aborted) return 0
            val check = p.inCheck()
            var alpha = alpha0
            if (!check) {
                val stand = evaluate(p)
                if (stand >= beta) return stand
                if (stand > alpha) alpha = stand
                if (qDepth >= 8) return alpha
            }
            val moves = p.legalMoves()
            if (moves.isEmpty()) return if (check) -MATE + ply else 0
            if (qDepth >= 12) return evaluate(p)
            var best = if (check) -INF else alpha
            for (m in order(moves, 0, ply)) {
                if (!check && !Move.isCapture(m) && Move.promo(m) == 0) continue
                p.play(m)
                val score = -quiesce(-beta, -alpha, ply + 1, qDepth + 1)
                p.undo()
                if (aborted) return 0
                if (score > best) best = score
                if (score > alpha) alpha = score
                if (alpha >= beta) break
            }
            return best
        }

        private fun order(moves: IntArray, hashMove: Int, ply: Int): IntArray {
            val keyed = LongArray(moves.size)
            val k = if (ply < MAX_PLY) killers[ply] else IntArray(2)
            for ((i, m) in moves.withIndex()) {
                val s = when {
                    m == hashMove -> 1_000_000
                    Move.isCapture(m) -> {
                        val victim = if (m and Move.EN_PASSANT != 0) Piece.PAWN else abs(p.board[Move.to(m)])
                        100_000 + VALUE[victim] * 10 - VALUE[abs(p.board[Move.from(m)])]
                    }
                    Move.promo(m) != 0 -> 90_000 + VALUE[Move.promo(m)]
                    m == k[0] -> 80_000
                    m == k[1] -> 79_000
                    else -> min(history[Move.from(m)][Move.to(m)], 70_000)
                }
                // Higher score first; the index keeps the order stable.
                keyed[i] = ((2_000_000L - s) shl 20) or i.toLong()
            }
            keyed.sort()
            return IntArray(moves.size) { moves[(keyed[it] and 0xFFFFF).toInt()] }
        }

        private fun toTt(score: Int, ply: Int) = when {
            score >= MATE - MAX_PLY -> score + ply
            score <= -MATE + MAX_PLY -> score - ply
            else -> score
        }

        private fun fromTt(score: Int, ply: Int) = when {
            score >= MATE - MAX_PLY -> score - ply
            score <= -MATE + MAX_PLY -> score + ply
            else -> score
        }
    }

    companion object {
        const val MATE = 100_000
        private const val INF = 1_000_000
        private const val MAX_PLY = 96
        private const val TT_SIZE = 1 shl 16
        private const val TT_MASK = (TT_SIZE - 1).toLong()
        private const val EXACT = 0
        private const val LOWER = 1
        private const val UPPER = 2

        private val LEVELS = arrayOf(
            Level(1, 300, 200), Level(1, 120, 300), Level(2, 60, 400), Level(3, 30, 600),
            Level(4, 12, 900), Level(5, 0, 1200), Level(7, 0, 2000), Level(64, 0, 3000),
        )

        private val VALUE = intArrayOf(0, 100, 320, 330, 500, 900, 0)
        /** Placement tables [type][square] from white's side, middle game and end game. */
        private val MG = Array(7) { IntArray(64) }
        private val EG = Array(7) { IntArray(64) }

        init {
            for (sq in 0 until 64) {
                val f = sq and 7; val r = sq shr 3
                val centre = 3.5f - max(abs(f - 3.5f), abs(r - 3.5f))  // 0.5 at the edge .. 3.5 in the middle
                // Pawns: forward is good, the middle files more so early on.
                var pm = (r - 1) * 5
                if (f in 2..5 && r in 2..4) pm += if (f in 3..4) 20 else 8
                if (r == 5) pm += 15
                if (r == 6) pm += 35
                MG[Piece.PAWN][sq] = if (r in 1..6) pm else 0
                EG[Piece.PAWN][sq] = if (r in 1..6) (r - 1) * 12 + (if (r == 6) 30 else 0) else 0
                MG[Piece.KNIGHT][sq] = (centre * 10 - 18).toInt(); EG[Piece.KNIGHT][sq] = MG[Piece.KNIGHT][sq]
                MG[Piece.BISHOP][sq] = (centre * 5 - 5).toInt(); EG[Piece.BISHOP][sq] = MG[Piece.BISHOP][sq]
                MG[Piece.ROOK][sq] = (if (r == 6) 15 else 0) + (if (r == 0 && f in 3..4) 5 else 0)
                EG[Piece.ROOK][sq] = (centre * 2).toInt()
                MG[Piece.QUEEN][sq] = (centre * 3 - 5).toInt(); EG[Piece.QUEEN][sq] = (centre * 6).toInt()
                // The king hides early (castled corners) and comes to the middle late.
                MG[Piece.KING][sq] = if (r == 0) (if (f <= 2 || f >= 6) 20 else 0) else -12 * r - 5
                EG[Piece.KING][sq] = (centre * 10 - 15).toInt()
            }
        }

        /** The position's score in centipawns for the side to move. */
        fun evaluate(p: Position): Int {
            var mg = 0; var eg = 0; var phase = 0
            var wBishops = 0; var bBishops = 0
            val wPawnFiles = IntArray(8); val bPawnFiles = IntArray(8)
            for (sq in 0 until 64) {
                val pc = p.board[sq]
                if (pc == 0) continue
                val t = abs(pc)
                val white = pc > 0
                val idx = if (white) sq else sq xor 56  // mirror the rank for black
                val v = VALUE[t]
                val sgn = if (white) 1 else -1
                mg += sgn * (v + MG[t][idx]); eg += sgn * (v + EG[t][idx])
                when (t) {
                    Piece.KNIGHT, Piece.BISHOP -> phase += 1
                    Piece.ROOK -> phase += 2
                    Piece.QUEEN -> phase += 4
                }
                if (t == Piece.BISHOP) { if (white) wBishops++ else bBishops++ }
                if (t == Piece.PAWN) { if (white) wPawnFiles[sq and 7]++ else bPawnFiles[sq and 7]++ }
            }
            var extra = 0
            if (wBishops >= 2) extra += 30
            if (bBishops >= 2) extra -= 30
            // Pawn structure: doubled and lonely pawns are weak, passed pawns strong (more so late).
            for (f in 0..7) {
                if (wPawnFiles[f] > 1) extra -= 12 * (wPawnFiles[f] - 1)
                if (bPawnFiles[f] > 1) extra += 12 * (bPawnFiles[f] - 1)
                val wn = (if (f > 0) wPawnFiles[f - 1] else 0) + (if (f < 7) wPawnFiles[f + 1] else 0)
                val bn = (if (f > 0) bPawnFiles[f - 1] else 0) + (if (f < 7) bPawnFiles[f + 1] else 0)
                if (wPawnFiles[f] > 0 && wn == 0) extra -= 10
                if (bPawnFiles[f] > 0 && bn == 0) extra += 10
            }
            var passed = 0
            for (sq in 0 until 64) {
                val pc = p.board[sq]
                if (abs(pc) != Piece.PAWN) continue
                val f = sq and 7; val r = sq shr 3
                if (pc > 0 && isPassed(p, f, r, true)) passed += 10 + r * r * 3
                if (pc < 0 && isPassed(p, f, r, false)) passed -= 10 + (7 - r) * (7 - r) * 3
            }
            val ph = min(phase, 24)
            val score = (mg * ph + (eg + passed) * (24 - ph)) / 24 + passed / 3 + extra
            return if (p.whiteToMove) score else -score
        }

        private fun isPassed(p: Position, f: Int, r: Int, white: Boolean): Boolean {
            val enemy = if (white) -Piece.PAWN else Piece.PAWN
            for (ff in max(0, f - 1)..min(7, f + 1)) {
                if (white) { for (rr in r + 1..7) if (p.board[rr * 8 + ff] == enemy) return false }
                else { for (rr in 0 until r) if (p.board[rr * 8 + ff] == enemy) return false }
            }
            return true
        }
    }
}
