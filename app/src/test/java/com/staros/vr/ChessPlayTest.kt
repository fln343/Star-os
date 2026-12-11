package com.staros.vr

import com.staros.vr.chess.ChessClock
import com.staros.vr.chess.ChessEngine
import com.staros.vr.chess.ChessGame
import com.staros.vr.chess.Move
import com.staros.vr.chess.Position
import com.staros.vr.chess.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ChessPlayTest {
    private val engine = ChessEngine()

    // ---------------------------------------------------------------- engine
    @Test fun findsMateInOne() {
        for (level in listOf(3, 6, 8)) {
            val m = engine.bestMove(Position.fromFen("6k1/5ppp/8/8/8/8/8/R5K1 w - - 0 1"), level, Random(1))
            assertEquals("level $level", "a1a8", Move.uci(m!!))
        }
    }

    @Test fun findsAMateInTwo() {
        // White: Kc6, Rh1; black: Ka8. Every defence must allow a mate next move.
        val p = Position.fromFen("k7/8/2K5/8/8/8/8/7R w - - 0 1")
        val m = engine.bestMove(p, 8, Random(1))!!
        p.play(m)
        for (reply in p.legalMoves()) {
            p.play(reply)
            val mates = p.legalMoves().any { p.play(it); val mate = p.legalMoves().isEmpty() && p.inCheck(); p.undo(); mate }
            assertTrue("no mate after ${Move.uci(m)} ${Move.uci(reply)}", mates)
            p.undo()
        }
    }

    @Test fun takesAFreeQueen() {
        for (level in listOf(4, 8)) {
            val m = engine.bestMove(Position.fromFen("4k3/8/8/3q4/8/8/8/3RK3 w - - 0 1"), level, Random(2))
            assertEquals("level $level", "d1d5", Move.uci(m!!))
        }
    }

    @Test fun noMoveWhenTheGameIsOver() {
        assertNull(engine.bestMove(Position.fromFen("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1"), 8, Random(3)))
    }

    @Test fun keepsToItsTime() {
        val t0 = System.nanoTime()
        val m = engine.bestMove(Position.start(), 8, Random(4), timeMs = 300)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertNotNull(m)
        assertTrue("took $ms ms", ms < 1500)
    }

    @Test fun canBeStopped() {
        val m = engine.bestMove(Position.start(), 8, Random(5), stop = { true })
        assertNotNull(m)  // still a legal move, from the first look
        assertTrue(Position.start().legalMoves().contains(m!!))
    }

    @Test fun everyLevelPlaysLegalGames() {
        for (level in 1..8) {
            val p = Position.start()
            repeat(16) {
                if (p.legalMoves().isEmpty()) return@repeat
                val m = engine.bestMove(p, level, Random(level * 31 + it), timeMs = 150)!!
                assertTrue(p.legalMoves().contains(m))
                p.play(m)
            }
        }
    }

    @Test fun lowLevelsVary() {
        val seen = HashSet<Int>()
        for (seed in 0 until 12) seen.add(engine.bestMove(Position.start(), 1, Random(seed))!!)
        assertTrue("level 1 always played the same move", seen.size > 1)
    }

    // ---------------------------------------------------------------- clock
    @Test fun clockRunsAddsIncrementAndFlags() {
        var now = 0L
        val c = ChessClock(60_000, 2_000) { now }
        assertEquals(60_000, c.remaining(true))
        c.start()
        now = 10_000
        assertEquals(50_000, c.remaining(true))
        assertEquals(60_000, c.remaining(false))
        c.moved()  // white moved
        assertEquals(52_000, c.remaining(true))
        now = 20_000
        assertEquals(50_000, c.remaining(false))
        assertNull(c.flagged())
        now = 200_000
        assertEquals(false, c.flagged())  // black ran out
        assertEquals(0, c.remaining(false))
    }

    @Test fun clockSetFromServerAndStops() {
        var now = 0L
        val c = ChessClock(600_000, 0) { now }
        c.set(whiteMs = 300_000, blackMs = 250_000, whiteRunning = false)
        now = 5_000
        assertEquals(300_000, c.remaining(true))
        assertEquals(245_000, c.remaining(false))
        c.stop()
        now = 60_000
        assertEquals(245_000, c.remaining(false))
        assertEquals("4:05", ChessClock.text(245_000))
        assertEquals("0:09.5", ChessClock.text(9_540))
        assertEquals("1:00:00", ChessClock.text(3_600_000))
    }

    // ---------------------------------------------------------------- game
    @Test fun localGameToMate() {
        val g = ChessGame()
        assertTrue(g.humanCanMove())
        assertFalse(g.tryMove("e2e5"))
        for (u in listOf("f2f3", "e7e5", "g2g4", "d8h4")) assertTrue(g.tryMove(u))
        assertEquals(false, g.result!!.winnerWhite)
        assertEquals(Reason.CHECKMATE, g.result!!.reason)
        assertFalse(g.humanCanMove())
        assertFalse(g.tryMove("a2a3"))
        assertEquals(listOf("f3", "e5", "g4", "Qh4#"), g.moveList())
    }

    @Test fun onlyTheHumanSideMoves() {
        val g = ChessGame(humanWhite = true, humanBlack = false)
        assertTrue(g.tryMove("e2e4"))
        assertFalse(g.humanCanMove())
        assertFalse(g.tryMove("e7e5"))  // the computer's side
        assertTrue(g.applyOpponent("e7e5"))
        assertTrue(g.humanCanMove())
    }

    @Test fun timeRunsOut() {
        var now = 0L
        val g = ChessGame(clock = ChessClock(1_000, 0) { now })
        assertTrue(g.tryMove("e2e4"))  // the first move starts the clocks: black's runs
        now = 5_000
        g.tick()
        assertEquals(true, g.result!!.winnerWhite)
        assertEquals(Reason.TIMEOUT, g.result!!.reason)
    }

    @Test fun flagAgainstALoneKingIsADraw() {
        var now = 0L
        // White (with a queen) runs out, but black has only a king and can never mate: a draw.
        val d = ChessGame("4k3/8/8/8/8/8/8/4K2Q w - - 0 1", clock = ChessClock(1_000, 0) { now })
        d.clock!!.start(whiteRunning = true)
        now = 5_000
        d.tick()
        assertNull(d.result!!.winnerWhite)
        assertEquals(Reason.TIMEOUT, d.result!!.reason)
        // Black (the lone king) runs out: white could still mate, so white wins.
        now = 0L
        val w = ChessGame("4k3/8/8/8/8/8/8/4K2Q b - - 0 1", clock = ChessClock(1_000, 0) { now })
        w.clock!!.start(whiteRunning = false)
        now = 5_000
        w.tick()
        assertEquals(true, w.result!!.winnerWhite)
    }

    @Test fun resignDrawAndRepetition() {
        val g = ChessGame()
        g.resign(white = true)
        assertEquals(false, g.result!!.winnerWhite)
        assertEquals(Reason.RESIGN, g.result!!.reason)
        val d = ChessGame()
        d.agreeDraw()
        assertNull(d.result!!.winnerWhite)
        assertEquals(Reason.DRAW_AGREED, d.result!!.reason)
        val r = ChessGame()
        for (u in listOf("g1f3", "g8f6", "f3g1", "f6g8", "g1f3", "g8f6", "f3g1", "f6g8")) assertTrue(r.tryMove(u))
        assertEquals(Reason.REPETITION, r.result!!.reason)
    }

    @Test fun syncWithServerMoves() {
        val g = ChessGame(humanWhite = false, humanBlack = true)
        assertEquals(2, g.sync(Position.START_FEN, "e2e4 e7e5"))
        assertEquals("e7e5", Move.uci(g.position.lastMove()))
        assertEquals(0, g.sync(Position.START_FEN, "e2e4 e7e5"))
        assertEquals(1, g.sync(Position.START_FEN, "e2e4 e7e5 g1f3"))
        assertTrue(g.humanCanMove())
        // A different story from the server (takeback): replayed from the start.
        assertEquals(-1, g.sync(Position.START_FEN, "d2d4"))
        assertEquals("d2d4", Move.uci(g.position.lastMove()))
        assertEquals(-2, g.sync(Position.START_FEN, "d2d4 zzzz"))
    }

    @Test fun promotionThroughTheGame() {
        val g = ChessGame("8/P6k/8/8/8/8/8/K7 w - - 0 1")
        assertTrue(g.needsPromotion(48, 56))
        assertFalse(g.tryMove("a7a8"))
        assertTrue(g.tryMove("a7a8n"))
        assertEquals("a8=N", g.moveList().last())
    }
}
