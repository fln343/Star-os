package com.staros.vr

import com.staros.vr.chess.ChessGame
import com.staros.vr.chess.ChessPolicy
import com.staros.vr.chess.Position
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChessPolicyTest {
    @Test fun onlineTimesAreAllRapidOrSlower() {
        for ((m, i) in ChessPolicy.ONLINE_TIMES) assertTrue("$m+$i", ChessPolicy.boardApiAllows(m, i))
        assertFalse(ChessPolicy.boardApiAllows(5, 0))
        assertFalse(ChessPolicy.boardApiAllows(3, 2))
        assertTrue(ChessPolicy.boardApiAllows(8, 0))
        assertTrue(ChessPolicy.boardApiAllows(5, 5))
    }

    @Test fun theComputerTakesADrawOnlyWhenNotAhead() {
        // Too early: never.
        assertFalse(ChessPolicy.computerTakesDraw(Position.start(), computerWhite = false))
        // An equal ending after many moves: yes. Shuffle kings to make a history.
        val g = ChessGame("4k3/4p3/8/8/8/8/4P3/4K3 w - - 0 1").apply { rulesEnd = false } // (the shuffle repeats)
        val shuffle = listOf("e1d1", "e8d8", "d1e1", "d8e8")
        repeat(6) { for (m in shuffle) assertTrue(m, g.tryMove(m)) }
        assertTrue(g.position.history().size >= 20)
        assertTrue(ChessPolicy.computerTakesDraw(g.position, computerWhite = false))
        assertTrue(ChessPolicy.computerTakesDraw(g.position, computerWhite = true))
        // The computer a queen up: no.
        val up = ChessGame("4k3/4p3/8/8/8/8/4P3/3QK3 w - - 0 1").apply { rulesEnd = false }
        repeat(6) { for (m in listOf("e1f1", "e8f8", "f1e1", "f8e8")) assertTrue(m, up.tryMove(m)) }
        assertFalse("white (the computer) is ahead", ChessPolicy.computerTakesDraw(up.position, computerWhite = true))
        assertTrue("black (the computer) is behind", ChessPolicy.computerTakesDraw(up.position, computerWhite = false))
    }

    @Test fun openingTheBoardStartsAGameUnlessOneIsUnderWay() {
        assertTrue(ChessPolicy.startsFresh(online = false, noMoves = true, over = false))
        assertTrue(ChessPolicy.startsFresh(online = false, noMoves = false, over = true))
        assertFalse(ChessPolicy.startsFresh(online = false, noMoves = false, over = false))
        assertFalse(ChessPolicy.startsFresh(online = true, noMoves = true, over = false))
    }

    @Test fun colours() {
        assertTrue(ChessPolicy.humanWhite(0, false))
        assertFalse(ChessPolicy.humanWhite(1, true))
        assertTrue(ChessPolicy.humanWhite(2, true)); assertFalse(ChessPolicy.humanWhite(2, false))
        assertEquals("white", ChessPolicy.lichessColor(0))
        assertEquals("black", ChessPolicy.lichessColor(1))
        assertEquals("random", ChessPolicy.lichessColor(2))
    }

    @Test fun moveListNumbers() {
        assertEquals(listOf<String>(), ChessPolicy.movePairs(emptyList()))
        assertEquals(listOf("1. e4 e5", "2. Nf3"), ChessPolicy.movePairs(listOf("e4", "e5", "Nf3")))
        // A game that starts with black to move on move 12.
        assertEquals(listOf("12… Kd7", "13. a4 a5"), ChessPolicy.movePairs(listOf("Kd7", "a4", "a5"), firstWhite = false, firstNumber = 12))
    }
}
