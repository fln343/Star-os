package com.staros.vr.chess

import kotlin.random.Random

/** How the game stands after the last move. */
enum class Status { ONGOING, CHECKMATE, STALEMATE, INSUFFICIENT_MATERIAL, FIFTY_MOVES, REPETITION }

/** A move as it was played, for the move list. */
data class PlayedMove(val move: Int, val san: String, val capture: Boolean, val check: Boolean, val mate: Boolean)

/** Pieces: positive for white, negative for black (board values). */
object Piece {
    const val NONE = 0
    const val PAWN = 1
    const val KNIGHT = 2
    const val BISHOP = 3
    const val ROOK = 4
    const val QUEEN = 5
    const val KING = 6
    private const val LETTERS = " PNBRQK"
    fun letter(type: Int) = LETTERS[type]
    fun type(letter: Char): Int = LETTERS.indexOf(letter.uppercaseChar()).let { if (it <= 0) 0 else it }
}

/**
 * A move packed in an Int: from (bits 0-5), to (6-11), promotion piece (12-14) and flags.
 * Squares: a1 = 0, b1 = 1 … h8 = 63.
 */
object Move {
    const val CAPTURE = 1 shl 15
    const val EN_PASSANT = 1 shl 16
    const val CASTLE = 1 shl 17
    const val DOUBLE = 1 shl 18

    fun make(from: Int, to: Int, promo: Int = 0, flags: Int = 0) = from or (to shl 6) or (promo shl 12) or flags
    fun from(m: Int) = m and 63
    fun to(m: Int) = (m shr 6) and 63
    fun promo(m: Int) = (m shr 12) and 7
    fun isCapture(m: Int) = m and CAPTURE != 0
    fun uci(m: Int): String {
        val p = promo(m)
        return Position.squareName(from(m)) + Position.squareName(to(m)) + (if (p != 0) Piece.letter(p).lowercaseChar().toString() else "")
    }
}

/**
 * The full rules of chess: legal moves (castling, en passant, promotion), check, mate, stalemate,
 * the 50-move rule, threefold repetition and dead positions; FEN, UCI and SAN. Our own code.
 * Not thread-safe: one thread at a time (the engine works on its own copy).
 */
class Position private constructor() {
    val board = IntArray(64)
    var whiteToMove = true
        private set
    /** 1 = white king side, 2 = white queen side, 4 = black king side, 8 = black queen side. */
    var castling = 0
        private set
    /** The square a pawn may capture en passant onto, or -1. */
    var epSquare = -1
        private set
    var halfmove = 0
        private set
    var fullmove = 1
        private set
    var hash = 0L
        private set

    private var startFen = START_FEN
    private val moves = IntArray(MAX_PLIES)
    private val undoCaptured = IntArray(MAX_PLIES)
    private val undoCastling = IntArray(MAX_PLIES)
    private val undoEp = IntArray(MAX_PLIES)
    private val undoHalf = IntArray(MAX_PLIES)
    private val undoHash = LongArray(MAX_PLIES)
    /** Hash after each ply; [0] is the start. */
    private val hashes = LongArray(MAX_PLIES + 1)
    var ply = 0
        private set
    private val kings = intArrayOf(4, 60)

    /** The same game (moves included, so repetitions still count). */
    fun copy(): Position {
        val p = Position()
        p.setFen(startFen)
        for (i in 0 until ply) p.play(moves[i])
        return p
    }

    // ---------------------------------------------------------------- moves

    /** Every legal move for the side to move. */
    fun legalMoves(): IntArray {
        val buf = IntArray(256)
        val n = pseudoMoves(buf)
        val out = IntArray(n)
        var k = 0
        for (i in 0 until n) {
            val m = buf[i]
            play(m)
            if (!attacked(kings[if (whiteToMove) 1 else 0], whiteToMove)) out[k++] = m
            undo()
        }
        return out.copyOf(k)
    }

    /** Squares the piece on [from] may move to now. */
    fun targetsFrom(from: Int): Set<Int> = legalMoves().filter { Move.from(it) == from }.map { Move.to(it) }.toSet()

    /** A pawn reaching the last rank: the person must choose a piece. */
    fun needsPromotion(from: Int, to: Int) = legalMoves().any { Move.from(it) == from && Move.to(it) == to && Move.promo(it) != 0 }

    /** The legal move for a UCI string (e2e4, e7e8q; e1h1 is read as castling), or null. */
    fun parseUci(s: String): Int? {
        val t = s.trim().lowercase()
        if (t.length < 4 || t.length > 5) return null
        val from = square(t.substring(0, 2)); val to = square(t.substring(2, 4))
        if (from < 0 || to < 0) return null
        val promo = if (t.length == 5) Piece.type(t[4]).takeIf { it in Piece.KNIGHT..Piece.QUEEN } ?: return null else 0
        val legal = legalMoves()
        legal.firstOrNull { Move.from(it) == from && Move.to(it) == to && Move.promo(it) == promo }?.let { return it }
        // King takes own rook = castling (how some servers write it).
        val piece = board[from]
        if (promo == 0 && kotlin.math.abs(piece) == Piece.KING && board[to] == (if (piece > 0) Piece.ROOK else -Piece.ROOK)) {
            val dest = if (to > from) from + 2 else from - 2
            return legal.firstOrNull { Move.from(it) == from && Move.to(it) == dest && it and Move.CASTLE != 0 }
        }
        return null
    }

    fun play(m: Int) {
        val from = Move.from(m); val to = Move.to(m)
        val piece = board[from]
        val white = piece > 0
        undoCastling[ply] = castling; undoEp[ply] = epSquare; undoHalf[ply] = halfmove; undoHash[ply] = hash
        moves[ply] = m
        var h = hash xor epKey()
        var captured = board[to]
        var capSq = to
        if (m and Move.EN_PASSANT != 0) {
            capSq = if (white) to - 8 else to + 8
            captured = board[capSq]
        }
        if (captured != 0) {
            h = h xor Z_PIECE[zIndex(captured, capSq)]
            board[capSq] = 0
        }
        undoCaptured[ply] = captured
        h = h xor Z_PIECE[zIndex(piece, from)]
        board[from] = 0
        val placed = if (Move.promo(m) != 0) (if (white) Move.promo(m) else -Move.promo(m)) else piece
        board[to] = placed
        h = h xor Z_PIECE[zIndex(placed, to)]
        if (m and Move.CASTLE != 0) {
            val (rf, rt) = if (to > from) Pair(from + 3, from + 1) else Pair(from - 4, from - 1)
            val rook = board[rf]
            board[rf] = 0; board[rt] = rook
            h = h xor Z_PIECE[zIndex(rook, rf)] xor Z_PIECE[zIndex(rook, rt)]
        }
        if (kotlin.math.abs(piece) == Piece.KING) kings[if (white) 0 else 1] = to
        h = h xor Z_CASTLING[castling]
        castling = castling and CASTLE_MASK[from] and CASTLE_MASK[to]
        h = h xor Z_CASTLING[castling]
        epSquare = if (m and Move.DOUBLE != 0) (from + to) / 2 else -1
        halfmove = if (kotlin.math.abs(piece) == Piece.PAWN || captured != 0) 0 else halfmove + 1
        if (!white) fullmove++
        whiteToMove = !whiteToMove
        h = h xor Z_SIDE
        hash = h xor epKey()
        ply++
        hashes[ply] = hash
    }

    fun undo() {
        if (ply == 0) return
        ply--
        val m = moves[ply]
        val from = Move.from(m); val to = Move.to(m)
        whiteToMove = !whiteToMove
        val white = whiteToMove
        if (!white) fullmove--
        val moved = board[to]
        board[from] = if (Move.promo(m) != 0) (if (white) Piece.PAWN else -Piece.PAWN) else moved
        board[to] = 0
        val captured = undoCaptured[ply]
        if (captured != 0) board[if (m and Move.EN_PASSANT != 0) (if (white) to - 8 else to + 8) else to] = captured
        if (m and Move.CASTLE != 0) {
            val (rf, rt) = if (to > from) Pair(from + 3, from + 1) else Pair(from - 4, from - 1)
            board[rf] = board[rt]; board[rt] = 0
        }
        if (kotlin.math.abs(board[from]) == Piece.KING) kings[if (white) 0 else 1] = from
        castling = undoCastling[ply]; epSquare = undoEp[ply]; halfmove = undoHalf[ply]; hash = undoHash[ply]
    }

    /** The last move played, or 0. */
    fun lastMove() = if (ply > 0) moves[ply - 1] else 0

    /** Back to [fen] and plays the space-separated UCI [uciMoves]. False (and stops) at the first illegal one. */
    fun replay(fen: String, uciMoves: String): Boolean {
        if (!setFen(fen)) return false
        for (u in uciMoves.trim().split(' ')) {
            if (u.isEmpty()) continue
            val m = parseUci(u) ?: return false
            play(m)
        }
        return true
    }

    /** The moves played since the start, with their SAN (worked out again here: rarely called). */
    fun history(): List<PlayedMove> {
        val p = Position()
        p.setFen(startFen)
        val out = ArrayList<PlayedMove>(ply)
        for (i in 0 until ply) {
            val m = moves[i]
            out.add(p.played(m))
        }
        return out
    }

    /** Plays [m] here and describes it. */
    private fun played(m: Int): PlayedMove {
        val base = sanBase(m)
        val capture = m and Move.CAPTURE != 0
        play(m)
        val check = inCheck()
        val mate = check && legalMoves().isEmpty()
        return PlayedMove(m, base + if (mate) "#" else if (check) "+" else "", capture, check, mate)
    }

    private fun sanBase(m: Int): String {
        val from = Move.from(m); val to = Move.to(m)
        if (m and Move.CASTLE != 0) return if (to > from) "O-O" else "O-O-O"
        val type = kotlin.math.abs(board[from])
        val capture = m and Move.CAPTURE != 0
        val dest = squareName(to)
        if (type == Piece.PAWN) {
            val promo = Move.promo(m)
            return (if (capture) "${'a' + (from and 7)}x" else "") + dest + (if (promo != 0) "=" + Piece.letter(promo) else "")
        }
        val rivals = legalMoves().filter { Move.to(it) == to && Move.from(it) != from && kotlin.math.abs(board[Move.from(it)]) == type }
        val dis = when {
            rivals.isEmpty() -> ""
            rivals.none { (Move.from(it) and 7) == (from and 7) } -> "${'a' + (from and 7)}"
            rivals.none { (Move.from(it) shr 3) == (from shr 3) } -> "${1 + (from shr 3)}"
            else -> squareName(from)
        }
        return Piece.letter(type) + dis + (if (capture) "x" else "") + dest
    }

    // ---------------------------------------------------------------- state

    fun inCheck() = attacked(kings[if (whiteToMove) 0 else 1], !whiteToMove)

    fun kingSquare(white: Boolean) = kings[if (white) 0 else 1]

    fun status(): Status {
        if (legalMoves().isEmpty()) return if (inCheck()) Status.CHECKMATE else Status.STALEMATE
        if (deadPosition()) return Status.INSUFFICIENT_MATERIAL
        if (halfmove >= 100) return Status.FIFTY_MOVES
        if (repetitions() >= 3) return Status.REPETITION
        return Status.ONGOING
    }

    /** How many times the current position has stood on the board (same side to move). */
    fun repetitions(): Int {
        var n = 1
        var i = ply - 2
        val stop = ply - halfmove
        while (i >= 0 && i >= stop) {
            if (hashes[i] == hash) n++
            i -= 2
        }
        return n
    }

    /** Neither side can ever mate: kings alone, one minor piece, or only bishops on one colour. */
    fun deadPosition(): Boolean {
        var minors = 0; var knights = 0; var lightB = 0; var darkB = 0
        for (sq in 0 until 64) {
            when (kotlin.math.abs(board[sq])) {
                Piece.PAWN, Piece.ROOK, Piece.QUEEN -> return false
                Piece.KNIGHT -> { minors++; knights++ }
                Piece.BISHOP -> { minors++; if (((sq and 7) + (sq shr 3)) % 2 == 0) darkB++ else lightB++ }
            }
        }
        return minors <= 1 || (knights == 0 && (lightB == 0 || darkB == 0))
    }

    /** Is [sq] attacked by white ([byWhite]) or black? */
    fun attacked(sq: Int, byWhite: Boolean): Boolean {
        val s = if (byWhite) 1 else -1
        val f = sq and 7; val r = sq shr 3
        // Pawns.
        val pr = if (byWhite) r - 1 else r + 1
        if (pr in 0..7) {
            if (f > 0 && board[pr * 8 + f - 1] == s * Piece.PAWN) return true
            if (f < 7 && board[pr * 8 + f + 1] == s * Piece.PAWN) return true
        }
        for (t in KNIGHT_TARGETS[sq]) if (board[t] == s * Piece.KNIGHT) return true
        for (t in KING_TARGETS[sq]) if (board[t] == s * Piece.KING) return true
        for (d in 0 until 8) {
            val diag = d >= 4
            for (t in RAYS[sq][d]) {
                val p = board[t]
                if (p == 0) continue
                if (p * s > 0) {
                    val type = p * s
                    if (type == Piece.QUEEN || (diag && type == Piece.BISHOP) || (!diag && type == Piece.ROOK)) return true
                }
                break
            }
        }
        return false
    }

    /** Moves that follow the pieces' rules but may leave the king in check. */
    private fun pseudoMoves(out: IntArray): Int {
        var n = 0
        val s = if (whiteToMove) 1 else -1
        for (from in 0 until 64) {
            val p = board[from] * s
            if (p <= 0) continue
            when (p) {
                Piece.PAWN -> {
                    val f = from and 7; val r = from shr 3
                    val dir = 8 * s
                    val last = if (whiteToMove) 7 else 0
                    val start = if (whiteToMove) 1 else 6
                    val one = from + dir
                    if (board[one] == 0) {
                        n = addPawn(out, n, from, one, (one shr 3) == last, 0)
                        val two = one + dir
                        if (r == start && board[two] == 0) out[n++] = Move.make(from, two, 0, Move.DOUBLE)
                    }
                    for (df in intArrayOf(-1, 1)) {
                        if (f + df !in 0..7) continue
                        val to = one + df
                        if (board[to] * s < 0) n = addPawn(out, n, from, to, (to shr 3) == last, Move.CAPTURE)
                        else if (to == epSquare) out[n++] = Move.make(from, to, 0, Move.CAPTURE or Move.EN_PASSANT)
                    }
                }
                Piece.KNIGHT -> for (t in KNIGHT_TARGETS[from]) { val q = board[t] * s; if (q <= 0) out[n++] = Move.make(from, t, 0, if (q < 0) Move.CAPTURE else 0) }
                Piece.KING -> {
                    for (t in KING_TARGETS[from]) { val q = board[t] * s; if (q <= 0) out[n++] = Move.make(from, t, 0, if (q < 0) Move.CAPTURE else 0) }
                    n = castles(out, n)
                }
                else -> {
                    val d0 = if (p == Piece.BISHOP) 4 else 0
                    val d1 = if (p == Piece.ROOK) 4 else 8
                    for (d in d0 until d1) for (t in RAYS[from][d]) {
                        val q = board[t] * s
                        if (q > 0) break
                        out[n++] = Move.make(from, t, 0, if (q < 0) Move.CAPTURE else 0)
                        if (q < 0) break
                    }
                }
            }
        }
        return n
    }

    private fun addPawn(out: IntArray, n0: Int, from: Int, to: Int, promote: Boolean, flags: Int): Int {
        var n = n0
        if (promote) for (pc in intArrayOf(Piece.QUEEN, Piece.ROOK, Piece.BISHOP, Piece.KNIGHT)) out[n++] = Move.make(from, to, pc, flags)
        else out[n++] = Move.make(from, to, 0, flags)
        return n
    }

    private fun castles(out: IntArray, n0: Int): Int {
        var n = n0
        val white = whiteToMove
        val k = if (white) 4 else 60
        if (kings[if (white) 0 else 1] != k) return n
        val enemy = !white
        val kSide = if (white) 1 else 4
        val qSide = if (white) 2 else 8
        if (castling and (kSide or qSide) == 0 || attacked(k, enemy)) return n
        val rook = if (white) Piece.ROOK else -Piece.ROOK
        if (castling and kSide != 0 && board[k + 3] == rook && board[k + 1] == 0 && board[k + 2] == 0 &&
            !attacked(k + 1, enemy) && !attacked(k + 2, enemy)) out[n++] = Move.make(k, k + 2, 0, Move.CASTLE)
        if (castling and qSide != 0 && board[k - 4] == rook && board[k - 1] == 0 && board[k - 2] == 0 && board[k - 3] == 0 &&
            !attacked(k - 1, enemy) && !attacked(k - 2, enemy)) out[n++] = Move.make(k, k - 2, 0, Move.CASTLE)
        return n
    }

    /** The en passant square counts in the hash only when a pawn could really take there. */
    private fun epKey(): Long {
        val ep = epSquare
        if (ep < 0) return 0L
        val pawn = if (whiteToMove) Piece.PAWN else -Piece.PAWN
        val behind = if (whiteToMove) ep - 8 else ep + 8
        val f = behind and 7
        val can = (f > 0 && board[behind - 1] == pawn) || (f < 7 && board[behind + 1] == pawn)
        return if (can) Z_EP[ep and 7] else 0L
    }

    // ---------------------------------------------------------------- FEN

    fun fen(): String {
        val sb = StringBuilder()
        for (r in 7 downTo 0) {
            var empty = 0
            for (f in 0..7) {
                val p = board[r * 8 + f]
                if (p == 0) { empty++; continue }
                if (empty > 0) { sb.append(empty); empty = 0 }
                val c = Piece.letter(kotlin.math.abs(p))
                sb.append(if (p > 0) c else c.lowercaseChar())
            }
            if (empty > 0) sb.append(empty)
            if (r > 0) sb.append('/')
        }
        sb.append(if (whiteToMove) " w " else " b ")
        val c = StringBuilder()
        if (castling and 1 != 0) c.append('K'); if (castling and 2 != 0) c.append('Q')
        if (castling and 4 != 0) c.append('k'); if (castling and 8 != 0) c.append('q')
        sb.append(if (c.isEmpty()) "-" else c)
        sb.append(' ').append(if (epSquare >= 0) squareName(epSquare) else "-")
        sb.append(' ').append(halfmove).append(' ').append(fullmove)
        return sb.toString()
    }

    private fun setFen(fen: String): Boolean {
        val parts = fen.trim().split(Regex("\\s+"))
        if (parts.size < 4) return false
        val b = IntArray(64)
        val rows = parts[0].split('/')
        if (rows.size != 8) return false
        for ((i, row) in rows.withIndex()) {
            val r = 7 - i
            var f = 0
            for (ch in row) {
                if (ch.isDigit()) { f += ch - '0'; continue }
                val t = Piece.type(ch)
                if (t == 0 || f > 7) return false
                b[r * 8 + f] = if (ch.isUpperCase()) t else -t
                f++
            }
            if (f != 8) return false
        }
        val wk = b.indexOf(Piece.KING); val bk = b.indexOf(-Piece.KING)
        if (wk < 0 || bk < 0 || b.count { it == Piece.KING } != 1 || b.count { it == -Piece.KING } != 1) return false
        val side = when (parts[1]) { "w" -> true; "b" -> false; else -> return false }
        var cr = 0
        if (parts[2] != "-") for (ch in parts[2]) cr = cr or when (ch) { 'K' -> 1; 'Q' -> 2; 'k' -> 4; 'q' -> 8; else -> return false }
        val ep = if (parts[3] == "-") -1 else square(parts[3]).also { if (it < 0) return false }
        b.copyInto(board)
        whiteToMove = side
        // Keep only rights the pieces still allow.
        if (b[4] != Piece.KING) cr = cr and 3.inv()
        if (b[7] != Piece.ROOK) cr = cr and 1.inv()
        if (b[0] != Piece.ROOK) cr = cr and 2.inv()
        if (b[60] != -Piece.KING) cr = cr and 12.inv()
        if (b[63] != -Piece.ROOK) cr = cr and 4.inv()
        if (b[56] != -Piece.ROOK) cr = cr and 8.inv()
        castling = cr
        epSquare = ep
        halfmove = parts.getOrNull(4)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        fullmove = parts.getOrNull(5)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        kings[0] = wk; kings[1] = bk
        ply = 0
        startFen = fen.trim()
        var h = 0L
        for (sq in 0 until 64) if (board[sq] != 0) h = h xor Z_PIECE[zIndex(board[sq], sq)]
        if (!whiteToMove) h = h xor Z_SIDE
        h = h xor Z_CASTLING[castling]
        hash = h xor epKey()
        hashes[0] = hash
        return true
    }

    companion object {
        const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
        /** Longest game we keep (plies); far past any real game. */
        const val MAX_PLIES = 2048

        fun start() = fromFen(START_FEN)
        fun fromFen(fen: String): Position = parseFen(fen) ?: throw IllegalArgumentException("bad FEN: $fen")
        fun parseFen(fen: String): Position? = Position().takeIf { it.setFen(fen) }

        fun squareName(sq: Int) = "${'a' + (sq and 7)}${1 + (sq shr 3)}"
        fun square(name: String): Int {
            if (name.length != 2) return -1
            val f = name[0] - 'a'; val r = name[1] - '1'
            return if (f in 0..7 && r in 0..7) r * 8 + f else -1
        }

        private fun zIndex(piece: Int, sq: Int) = ((if (piece > 0) piece - 1 else 5 - piece) * 64) + sq

        private val Z_PIECE: LongArray
        private val Z_CASTLING: LongArray
        private val Z_EP: LongArray
        private val Z_SIDE: Long
        private val KNIGHT_TARGETS: Array<IntArray>
        private val KING_TARGETS: Array<IntArray>
        /** Per square, 8 rays: 0-3 straight, 4-7 diagonal, nearest square first. */
        private val RAYS: Array<Array<IntArray>>
        private val CASTLE_MASK = IntArray(64) { 15 }

        init {
            val rnd = Random(0x5EEDC4E55L)
            Z_PIECE = LongArray(12 * 64) { rnd.nextLong() }
            Z_CASTLING = LongArray(16) { rnd.nextLong() }
            Z_EP = LongArray(8) { rnd.nextLong() }
            Z_SIDE = rnd.nextLong()
            fun targets(offsets: List<Pair<Int, Int>>) = Array(64) { sq ->
                val f = sq and 7; val r = sq shr 3
                offsets.mapNotNull { (df, dr) -> if (f + df in 0..7 && r + dr in 0..7) (r + dr) * 8 + f + df else null }.toIntArray()
            }
            KNIGHT_TARGETS = targets(listOf(1 to 2, 2 to 1, 2 to -1, 1 to -2, -1 to -2, -2 to -1, -2 to 1, -1 to 2))
            KING_TARGETS = targets(listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, 1 to -1, -1 to 1, -1 to -1))
            val dirs = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, 1 to -1, -1 to 1, -1 to -1)
            RAYS = Array(64) { sq ->
                Array(8) { d ->
                    val (df, dr) = dirs[d]
                    val out = ArrayList<Int>()
                    var f = (sq and 7) + df; var r = (sq shr 3) + dr
                    while (f in 0..7 && r in 0..7) { out.add(r * 8 + f); f += df; r += dr }
                    out.toIntArray()
                }
            }
            CASTLE_MASK[4] = 15 and 3.inv(); CASTLE_MASK[7] = 15 and 1.inv(); CASTLE_MASK[0] = 15 and 2.inv()
            CASTLE_MASK[60] = 15 and 12.inv(); CASTLE_MASK[63] = 15 and 4.inv(); CASTLE_MASK[56] = 15 and 8.inv()
        }
    }
}
