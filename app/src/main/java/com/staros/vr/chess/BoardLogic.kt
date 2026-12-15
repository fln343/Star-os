package com.staros.vr.chess

import com.staros.vr.vr.Vec3
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Where the 3D board stands in the world and how its squares map onto it. Pure maths (tested).
 * Board-local axes: x along the files, z along the ranks, y up from the board's top. One unit is one
 * square. Seen from the player (who looks towards -z), their own side is near (+z) and file a is on
 * their left when they play white; playing black turns the board round.
 */
class BoardLayout {
    /** The middle of the board's top, in the world (metres). */
    var center = Vec3(0f, -0.42f, -0.55f)
    /** Turn around the vertical axis (radians, 0: the near side faces +z). */
    var yaw = 0f
    /** Metres per square. */
    var square = 0.05f
    /** White's side nearest the player. */
    var whiteNear = true

    /** Squares (Position indexing, a1 = 0) to board-local x, z. */
    fun localX(sq: Int): Float { val f = sq % 8 - 3.5f; return if (whiteNear) f else -f }
    fun localZ(sq: Int): Float { val r = 3.5f - sq / 8; return if (whiteNear) r else -r }

    /** The square under board-local (x, z), or -1 off the squares. */
    fun squareAt(lx: Float, lz: Float): Int {
        val fx = if (whiteNear) lx else -lx
        val fz = if (whiteNear) lz else -lz
        val file = floor(fx + 4f).toInt()
        val rank = floor(4f - fz).toInt()
        if (file !in 0..7 || rank !in 0..7) return -1
        return rank * 8 + file
    }

    fun toWorld(lx: Float, ly: Float, lz: Float): Vec3 {
        val c = cos(yaw); val s = sin(yaw)
        val x = lx * square; val z = lz * square
        return Vec3(center.x + x * c + z * s, center.y + ly * square, center.z - x * s + z * c)
    }

    fun toLocal(w: Vec3): Vec3 {
        val c = cos(yaw); val s = sin(yaw)
        val dx = w.x - center.x; val dz = w.z - center.z
        return Vec3((dx * c - dz * s) / square, (w.y - center.y) / square, (dx * s + dz * c) / square)
    }

    /** Where a ray meets the board's plane, raised by [height] squares; board-local, or null if it never does. */
    fun rayHit(origin: Vec3, dir: Vec3, height: Float = 0f): Vec3? {
        val planeY = center.y + height * square
        if (kotlin.math.abs(dir.y) < 1e-5f) return null
        val t = (planeY - origin.y) / dir.y
        if (t <= 0f) return null
        return toLocal(Vec3(origin.x + dir.x * t, planeY, origin.z + dir.z * t))
    }

    /** How far along the ray it meets the board's plane (metres), or null. */
    fun rayDistance(origin: Vec3, dir: Vec3): Float? {
        if (kotlin.math.abs(dir.y) < 1e-5f) return null
        val t = (center.y - origin.y) / dir.y
        return if (t > 0f) t else null
    }

    /** Is board-local (x, z) on the board's top, frame included? */
    fun onBoard(lx: Float, lz: Float) = kotlin.math.abs(lx) <= HALF && kotlin.math.abs(lz) <= HALF

    /** Puts the board in front of someone at [head] looking along [forwardYaw] (0 = towards -z). */
    fun placeInFront(head: Vec3, forwardYaw: Float, distance: Float = 0.55f, below: Float = 0.42f) {
        center = Vec3(head.x - sin(forwardYaw) * distance, head.y - below, head.z - cos(forwardYaw) * distance)
        yaw = forwardYaw
    }

    companion object {
        /** Half the board's width with its frame, in squares. */
        const val HALF = 4.6f
        /** How small and how big the board may be (metres per square): a 16 cm board up to a 1 m one. */
        const val MIN_SQUARE = 0.02f
        const val MAX_SQUARE = 0.12f
        /** Past the frame, how far (squares) the table top reaches for taking hold of the board. */
        const val TABLE_REACH = 2f
    }
}

/** What the board needs to know about the game to let someone move. */
interface BoardRules {
    /** May the person pick up the piece on [sq] now? */
    fun canPick(sq: Int): Boolean
    /** Where the piece on [sq] may go. */
    fun targets(sq: Int): IntArray
    fun needsPromotion(from: Int, to: Int): Boolean
}

/** A [BoardRules] for one game seen from this phone. */
class GameRules(private val game: ChessGame) : BoardRules {
    override fun canPick(sq: Int): Boolean {
        if (!game.humanCanMove()) return false
        val p = game.position.board[sq]
        return p != 0 && (p > 0) == game.position.whiteToMove
    }
    override fun targets(sq: Int): IntArray = game.position.targetsFrom(sq).toIntArray()
    override fun needsPromotion(from: Int, to: Int) = game.needsPromotion(from, to)
}

/**
 * Picking pieces up and putting them down, by press and release on squares (hand pinch, gaze + A,
 * or a tap). Press a piece and let go on another square to move it; or press and let go on the
 * same square to select it, then press where it goes. Illegal drops go back. Pure (tested).
 */
class BoardInteraction(var rules: BoardRules) {
    sealed class Effect {
        /** A move to make (UCI, with the promotion letter when chosen). */
        data class Move(val uci: String) : Effect()
        /** The piece went back where it was (not a legal square). */
        object Illegal : Effect()
        /** Picked up / selected. */
        data class Picked(val square: Int) : Effect()
        object Cleared : Effect()
        /** A pawn reached the last rank: ask which piece. */
        data class AskPromotion(val from: Int, val to: Int) : Effect()
    }

    /** The selected square, or -1. */
    var selected = -1
        private set
    /** The selected piece is held (follows the pointer) until release. */
    var holding = false
        private set
    /** Waiting for the promotion choice: from and to. */
    var promotion: Pair<Int, Int>? = null
        private set
    var targets = IntArray(0)
        private set

    fun press(sq: Int): Effect? {
        if (promotion != null) return null
        if (sq >= 0 && rules.canPick(sq) && sq != selected) {
            select(sq); holding = true
            return Effect.Picked(sq)
        }
        if (sq >= 0 && sq == selected) { holding = true; return null }
        if (selected >= 0) {
            val from = selected
            if (sq >= 0 && targets.contains(sq)) return finish(from, sq)
            clear()
            return if (sq >= 0) Effect.Illegal else Effect.Cleared
        }
        return null
    }

    fun release(sq: Int): Effect? {
        if (!holding) return null
        holding = false
        val from = selected
        if (sq == from) return null // a click: stays selected
        if (sq >= 0 && targets.contains(sq)) return finish(from, sq)
        clear()
        return Effect.Illegal
    }

    /** The promotion choice (Piece type), or null to cancel. */
    fun choosePromotion(type: Int?): Effect? {
        val (from, to) = promotion ?: return null
        promotion = null
        clear()
        if (type == null || type !in intArrayOf(Piece.QUEEN, Piece.ROOK, Piece.BISHOP, Piece.KNIGHT)) return Effect.Cleared
        return Effect.Move(Position.squareName(from) + Position.squareName(to) + Piece.letter(type).lowercaseChar())
    }

    /** Forget the selection (the position changed under it). */
    fun clear() { selected = -1; holding = false; targets = IntArray(0); promotion = null }

    private fun select(sq: Int) { selected = sq; targets = rules.targets(sq) }

    private fun finish(from: Int, to: Int): Effect {
        if (rules.needsPromotion(from, to)) {
            holding = false
            promotion = from to to
            return Effect.AskPromotion(from, to)
        }
        clear()
        return Effect.Move(Position.squareName(from) + Position.squareName(to))
    }
}
