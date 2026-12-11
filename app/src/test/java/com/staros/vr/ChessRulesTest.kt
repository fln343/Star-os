package com.staros.vr

import com.staros.vr.chess.Move
import com.staros.vr.chess.Position
import com.staros.vr.chess.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChessRulesTest {
    private fun perft(p: Position, depth: Int): Long {
        if (depth == 0) return 1
        val moves = p.legalMoves()
        if (depth == 1) return moves.size.toLong()
        var n = 0L
        for (m in moves) { p.play(m); n += perft(p, depth - 1); p.undo() }
        return n
    }

    private fun play(p: Position, vararg uci: String) {
        for (u in uci) {
            val m = p.parseUci(u)
            assertNotNull("illegal $u in ${p.fen()}", m)
            p.play(m!!)
        }
    }

    // Known counts (chessprogramming.org, "Perft Results").
    @Test fun perftStart() {
        val p = Position.start()
        assertEquals(listOf(20L, 400L, 8902L, 197281L), (1..4).map { perft(p, it) })
        assertEquals(Position.START_FEN, p.fen())  // make/undo left nothing behind
    }

    @Test fun perftKiwipete() {
        val p = Position.fromFen("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1")
        assertEquals(listOf(48L, 2039L, 97862L), (1..3).map { perft(p, it) })
    }

    @Test fun perftPosition3EnPassantAndPins() {
        val p = Position.fromFen("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1")
        assertEquals(listOf(14L, 191L, 2812L, 43238L), (1..4).map { perft(p, it) })
    }

    @Test fun perftPosition4PromotionsAndCastling() {
        val p = Position.fromFen("r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1")
        assertEquals(listOf(6L, 264L, 9467L), (1..3).map { perft(p, it) })
    }

    @Test fun perftPosition5() {
        val p = Position.fromFen("rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8")
        assertEquals(listOf(44L, 1486L, 62379L), (1..3).map { perft(p, it) })
    }

    @Test fun fenRoundTrips() {
        for (f in listOf(
            Position.START_FEN,
            "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1",
            "rnbqkbnr/ppp1p1pp/8/3pPp2/8/8/PPPP1PPP/RNBQKBNR w KQkq f6 0 3",
            "8/8/8/8/8/8/6k1/4K2R b K - 12 40",
        )) assertEquals(f, Position.fromFen(f).fen())
    }

    @Test fun badFenIsRefused() {
        assertNull(Position.parseFen("not a fen"))
        assertNull(Position.parseFen("8/8/8/8/8/8/8/8 w - - 0 1"))  // no kings
    }

    @Test fun castlingBothSidesAndRightsLost() {
        val p = Position.fromFen("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1")
        play(p, "e1g1")
        assertEquals("r3k2r/8/8/8/8/8/8/R4RK1 b kq - 1 1", p.fen())
        play(p, "e8c8")
        assertEquals("2kr3r/8/8/8/8/8/8/R4RK1 w - - 2 2", p.fen())
        assertEquals("O-O-O", p.history().last().san)
        // A king that moved may not castle.
        val q = Position.fromFen("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1")
        play(q, "e1f1", "e8f8", "f1e1", "f8e8")
        assertNull(q.parseUci("e1g1"))
        // No castling out of, through or into check.
        assertNull(Position.fromFen("4kr2/8/8/8/8/8/8/4K2R w K - 0 1").parseUci("e1g1"))  // through f1
        assertNull(Position.fromFen("4k1r1/8/8/8/8/8/8/4K2R w K - 0 1").parseUci("e1g1"))  // into g1
        assertNull(Position.fromFen("4r1k1/8/8/8/8/8/8/4K2R w K - 0 1").parseUci("e1g1"))  // in check
        assertNotNull(Position.fromFen("1r2k3/8/8/8/8/8/8/R3K3 w Q - 0 1").parseUci("e1c1"))  // b1 attacked is fine
    }

    @Test fun capturingARookTakesAwayItsCastling() {
        val p = Position.fromFen("r3k2r/8/8/8/8/8/6B1/R3K2R w KQkq - 0 1")
        play(p, "g2a8")
        assertEquals("B3k2r/8/8/8/8/8/8/R3K2R b KQk - 0 1", p.fen())
    }

    @Test fun enPassant() {
        val p = Position.start()
        play(p, "e2e4", "a7a6", "e4e5", "d7d5")
        assertEquals("rnbqkbnr/1pp1pppp/p7/3pP3/8/8/PPPP1PPP/RNBQKBNR w KQkq d6 0 3", p.fen())
        play(p, "e5d6")
        assertEquals("rnbqkbnr/1pp1pppp/p2P4/8/8/8/PPPP1PPP/RNBQKBNR b KQkq - 0 3", p.fen())
        assertEquals("exd6", p.history().last().san)
        assertTrue(p.history().last().capture)
        p.undo()
        assertEquals("rnbqkbnr/1pp1pppp/p7/3pP3/8/8/PPPP1PPP/RNBQKBNR w KQkq d6 0 3", p.fen())
        // Only right after the double step.
        play(p, "a2a3", "a6a5")
        assertNull(p.parseUci("e5d6"))
    }

    @Test fun promotionAllFourAndDefaultsToNothing() {
        val p = Position.fromFen("8/P6k/8/8/8/8/8/K7 w - - 0 1")
        assertNull(p.parseUci("a7a8"))  // a promotion needs the piece
        for ((u, fen) in listOf("a7a8q" to "Q7", "a7a8r" to "R7", "a7a8b" to "B7", "a7a8n" to "N7")) {
            play(p, u)
            assertTrue(p.fen().startsWith("$fen/"))
            p.undo()
        }
        play(p, "a7a8q")
        assertEquals("a8=Q", p.history().last().san)
        assertEquals(4, Position.fromFen("8/P6k/8/8/8/8/8/K7 w - - 0 1").legalMoves().count { Move.from(it) == 48 })
        assertTrue(Position.fromFen("8/P6k/8/8/8/8/8/K7 w - - 0 1").needsPromotion(48, 56))
        assertFalse(Position.fromFen("8/P6k/8/8/8/8/8/K7 w - - 0 1").needsPromotion(0, 1))
    }

    @Test fun foolsMateIsCheckmate() {
        val p = Position.start()
        play(p, "f2f3", "e7e5", "g2g4", "d8h4")
        assertEquals(Status.CHECKMATE, p.status())
        assertEquals("Qh4#", p.history().last().san)
        assertTrue(p.inCheck())
        assertTrue(p.legalMoves().isEmpty())
    }

    @Test fun stalemate() {
        val p = Position.fromFen("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1")
        assertEquals(Status.STALEMATE, p.status())
        assertFalse(p.inCheck())
    }

    @Test fun drawsByRule() {
        assertEquals(Status.INSUFFICIENT_MATERIAL, Position.fromFen("8/8/4k3/8/8/3K4/8/8 w - - 0 1").status())
        assertEquals(Status.INSUFFICIENT_MATERIAL, Position.fromFen("8/8/4k3/8/8/3KN3/8/8 w - - 0 1").status())
        assertEquals(Status.INSUFFICIENT_MATERIAL, Position.fromFen("8/8/4kb2/8/8/3KB3/8/8 w - - 0 1").status())  // same colour bishops
        assertEquals(Status.ONGOING, Position.fromFen("8/8/4k1b1/8/8/3KB3/8/8 w - - 0 1").status())  // opposite colours
        assertEquals(Status.ONGOING, Position.fromFen("8/8/4k3/8/8/3KP3/8/8 w - - 0 1").status())
        assertEquals(Status.FIFTY_MOVES, Position.fromFen("8/8/4k3/8/8/3KR3/8/8 w - - 100 80").status())
        val p = Position.start()
        play(p, "g1f3", "g8f6", "f3g1", "f6g8", "g1f3", "g8f6", "f3g1")
        assertEquals(Status.ONGOING, p.status())
        play(p, "f6g8")  // the start position for the third time
        assertEquals(Status.REPETITION, p.status())
    }

    @Test fun sanDisambiguationAndChecks() {
        val p = Position.fromFen("4k3/8/8/8/8/8/4K3/R6R w - - 0 1")
        play(p, "a1d1")
        assertEquals("Rad1", p.history().last().san)
        val q = Position.fromFen("4k3/8/8/8/R7/8/8/R3K3 w - - 0 1")
        play(q, "a4a2")
        assertEquals("R4a2", q.history().last().san)
        val r = Position.fromFen("4k3/8/8/8/8/8/8/R3K3 w - - 0 1")
        play(r, "a1a8")
        assertEquals("Ra8+", r.history().last().san)
        val s = Position.start()
        play(s, "g1f3", "d7d5")
        assertEquals("Nf3", s.history()[0].san)
        assertEquals("d5", s.history()[1].san)
    }

    @Test fun uciForms() {
        val p = Position.start()
        val m = p.parseUci("e2e4")!!
        assertEquals("e2e4", Move.uci(m))
        assertEquals(12, Move.from(m)); assertEquals(28, Move.to(m))
        assertNull(p.parseUci("e2e5"))
        assertNull(p.parseUci("zz"))
        assertEquals("e1g1", Move.uci(Position.fromFen("4k3/8/8/8/8/8/8/4K2R w K - 0 1").parseUci("e1g1")!!))
        assertEquals("e4", Position.squareName(28))
        assertEquals(28, Position.square("e4"))
    }

    @Test fun movesFromASquare() {
        val p = Position.start()
        assertEquals(setOf(16, 24), p.targetsFrom(8))  // a2: a3, a4
        assertEquals(setOf(16, 18), p.targetsFrom(1))  // b1 knight: a3, c3
        assertTrue(p.targetsFrom(52).isEmpty())  // black pawn, white to move
    }

    @Test fun replayFromMoveList() {
        val p = Position.start()
        assertTrue(p.replay(Position.START_FEN, "e2e4 e7e5 g1f3 b8c6 f1b5"))
        assertEquals(5, p.history().size)
        assertEquals("Bb5", p.history().last().san)
        assertFalse(p.replay(Position.START_FEN, "e2e4 e2e4"))
        assertTrue(p.replay(Position.START_FEN, ""))
        assertEquals(Position.START_FEN, p.fen())
    }
}
