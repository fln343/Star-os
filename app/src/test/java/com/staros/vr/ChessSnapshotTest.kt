package com.staros.vr

import com.staros.vr.chess.BoardSnapshot
import com.staros.vr.chess.ChessGame
import com.staros.vr.chess.GameRules
import com.staros.vr.chess.MoveInfo
import com.staros.vr.chess.Piece
import com.staros.vr.chess.Position
import com.staros.vr.chess.SnapshotRules
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the 3D board is told about each move, and the move rules it works from. */
class ChessSnapshotTest {
    private fun sq(name: String) = Position.square(name)

    private fun info(fen: String, uci: String, byHand: Boolean = false): MoveInfo {
        val p = Position.fromFen(fen)
        val m = p.parseUci(uci)
        assertNotNull("legal: $uci", m)
        return MoveInfo.of(p, m!!, byHand)
    }

    @Test fun castlingMovesTheRookToo() {
        val fen = "r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1"
        val short = info(fen, "e1g1")
        assertEquals(sq("h1"), short.rookFrom); assertEquals(sq("f1"), short.rookTo)
        assertEquals(0, short.captured); assertEquals(-1, short.capturedSquare)
        val long = info(fen, "e1c1")
        assertEquals(sq("a1"), long.rookFrom); assertEquals(sq("d1"), long.rookTo)
        val blackShort = info("r3k2r/8/8/8/8/8/8/R3K2R b KQkq - 0 1", "e8g8")
        assertEquals(sq("h8"), blackShort.rookFrom); assertEquals(sq("f8"), blackShort.rookTo)
        val blackLong = info("r3k2r/8/8/8/8/8/8/R3K2R b KQkq - 0 1", "e8c8")
        assertEquals(sq("a8"), blackLong.rookFrom); assertEquals(sq("d8"), blackLong.rookTo)
        // King takes own rook is how some boards say castling: the same move.
        assertEquals(short, info(fen, "e1h1"))
    }

    @Test fun enPassantTakesFromBesideTheTarget() {
        val white = info("4k3/8/8/3pP3/8/8/8/4K3 w - d6 0 1", "e5d6")
        assertEquals(sq("d6"), white.to)
        assertEquals(sq("d5"), white.capturedSquare)
        assertEquals(-Piece.PAWN, white.captured)
        val black = info("4k3/8/8/8/3Pp3/8/8/4K3 b - d3 0 1", "e4d3")
        assertEquals(sq("d4"), black.capturedSquare)
        assertEquals(Piece.PAWN, black.captured)
    }

    @Test fun captureAndPromotion() {
        val take = info("4k3/8/8/8/8/2n5/8/B3K3 w - - 0 1", "a1c3")
        assertEquals(sq("c3"), take.capturedSquare); assertEquals(-Piece.KNIGHT, take.captured)
        assertEquals(-1, take.rookFrom)
        val promo = info("1r2k3/P7/8/8/8/8/8/4K3 w - - 0 1", "a7b8n", byHand = true)
        assertEquals(Piece.KNIGHT, promo.promo)
        assertEquals(-Piece.ROOK, promo.captured)
        assertTrue(promo.byHand)
        val quiet = info(Position.START_FEN, "g1f3")
        assertEquals(0, quiet.promo); assertEquals(0, quiet.captured); assertEquals(-1, quiet.capturedSquare)
    }

    @Test fun snapshotRulesMatchTheGame() {
        val fens = listOf(
            Position.START_FEN,
            "r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1",
            "4k3/8/8/3pP3/8/8/8/4K3 w - d6 0 1",
            "1r2k3/P7/8/8/8/8/8/4K3 w - - 0 1",
            "4k3/8/8/8/8/8/4q3/4K3 w - - 0 1", // in check
            "r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq - 2 3",
        )
        for (fen in fens) {
            val game = ChessGame(fen)
            val snap = SnapshotRules.of(game)
            assertNotNull(fen, snap)
            val live = GameRules(game)
            for (from in 0 until 64) {
                assertEquals("$fen pick $from", live.canPick(from), snap!!.canPick(from))
                assertArrayEquals("$fen targets $from", live.targets(from).sorted().toIntArray(), snap.targets(from).sorted().toIntArray())
                for (to in 0 until 64) assertEquals("$fen promo $from-$to", live.needsPromotion(from, to) && live.targets(from).contains(to),
                    snap.needsPromotion(from, to))
            }
            assertFalse(snap!!.canPick(-1)); assertFalse(snap.canPick(64))
        }
    }

    @Test fun nothingToPickWhenItIsNotYourTurn() {
        val game = ChessGame(humanWhite = true, humanBlack = false)
        assertNotNull(SnapshotRules.of(game))
        assertTrue(game.tryMove("e2e4"))
        assertNull(SnapshotRules.of(game)) // the computer's turn
        assertTrue(game.applyOpponent("e7e5"))
        assertNotNull(SnapshotRules.of(game))
    }

    @Test fun theSnapshotShowsCheckAndTheLastMove() {
        val game = ChessGame()
        for (m in listOf("e2e4", "e7e5", "d1h5", "b8c6", "f1c4", "g8f6", "h5f7")) assertTrue(m, game.tryMove(m))
        val s = BoardSnapshot.of(game, whiteNear = true, seq = 7, move = null)
        assertEquals(sq("h5"), s.lastFrom); assertEquals(sq("f7"), s.lastTo)
        assertEquals(sq("e8"), s.checkSquare)
        assertNull("mate: nothing to move", s.rules)
        assertEquals(Piece.QUEEN, s.board[sq("f7")])
        // A copy: later moves do not change what the board was shown.
        val fresh = ChessGame()
        val before = BoardSnapshot.of(fresh, true, 0, null)
        assertEquals(-1, before.lastFrom); assertEquals(-1, before.checkSquare)
        fresh.tryMove("e2e4")
        assertEquals(Piece.PAWN, before.board[sq("e2")])
    }
}
