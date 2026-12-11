package com.staros.vr

import com.staros.vr.chess.LichessApi
import com.staros.vr.chess.LichessGameEvent
import com.staros.vr.chess.LichessJson
import com.staros.vr.chess.LichessMatch
import com.staros.vr.chess.LichessMoves
import com.staros.vr.chess.MoveInfo
import com.staros.vr.chess.Piece
import com.staros.vr.chess.Position
import com.staros.vr.chess.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Whole Lichess games from this phone's side, on lines shaped like the Board API's game stream
 * (lichess.org itself cannot be reached from the build machine). The "server" here is a list of
 * moves the test controls; the match is the real code.
 */
class LichessMatchTest {
    private class FakeServer : LichessMoves {
        val sent = ArrayList<String>()
        var refuse = false
        var resigned = 0; var aborted = 0; var claimed = 0
        val draws = ArrayList<Boolean>()
        override fun move(gameId: String, uci: String) {
            if (refuse) throw LichessApi.HttpError(400, """{"error":"Not your turn, or game already over"}""")
            sent.add(uci)
        }
        override fun resign(gameId: String) { resigned++ }
        override fun abort(gameId: String) { aborted++ }
        override fun draw(gameId: String, yes: Boolean) { draws.add(yes) }
        override fun claimVictory(gameId: String) { claimed++ }
    }

    private var clock = 0L
    private val server = FakeServer()
    private val changes = ArrayList<Pair<MoveInfo?, Boolean>>()

    private fun match(me: String = "me"): LichessMatch =
        LichessMatch("g1", me, server, { it() }, { it() }, { clock }).also { m -> m.onChange = { mv, j -> changes.add(mv to j) } }

    private fun full(moves: String = "", white: String = "\"id\":\"me\",\"name\":\"Me\",\"rating\":1500",
                     black: String = "\"id\":\"opp\",\"name\":\"Opp\",\"rating\":1600", fen: String = "startpos", status: String = "started") =
        LichessJson.gameEvent("""{"type":"gameFull","id":"g1","rated":false,"variant":{"key":"standard"},"clock":{"initial":600000,"increment":5000},"speed":"rapid","white":{$white},"black":{$black},"initialFen":"$fen","state":{"type":"gameState","moves":"$moves","wtime":600000,"btime":600000,"winc":5000,"binc":5000,"status":"$status"}}""")!!

    private fun state(moves: String, status: String = "started", w: Long = 590000, b: Long = 595000,
                      wdraw: Boolean = false, bdraw: Boolean = false, winner: String? = null) =
        LichessJson.gameEvent("""{"type":"gameState","moves":"$moves","wtime":$w,"btime":$b,"winc":5000,"binc":5000,"status":"$status"${if (winner != null) ",\"winner\":\"$winner\"" else ""}${if (wdraw) ",\"wdraw\":true" else ""}${if (bdraw) ",\"bdraw\":true" else ""}}""")!!

    /** Plays [ours] from this phone and [theirs] arriving from the server, alternately, as a real game goes. */
    private fun play(m: LichessMatch, ours: List<String>, theirs: List<String>) {
        val all = ArrayList<String>()
        for (i in ours.indices) {
            assertNotNull("our ${ours[i]}", m.play(ours[i]))
            all.add(server.sent.last())
            m.on(state(all.joinToString(" "))) // the server echoes our move
            if (i < theirs.size) { all.add(theirs[i]); m.on(state(all.joinToString(" "))) }
        }
    }

    @Test fun aWholeGameWithEnPassantAndCastlingEndsOnTheServersWord() {
        val m = match()
        m.on(full())
        assertTrue(m.iAmWhite)
        assertEquals("Opp", m.opponent!!.name)
        // e4 … then en passant (exd6), castling short on both sides, and a capture.
        play(m, listOf("e2e4", "e4e5", "e5d6", "g1f3", "f1c4", "e1g1", "d1e2", "c4e6"),
                listOf("a7a6", "d7d5", "c7d6", "b8c6", "g8f6", "e7e6", "f8e7"))
        val g = m.game!!
        assertEquals(Piece.KING, g.position.board[Position.square("g1")])
        assertEquals(Piece.ROOK, g.position.board[Position.square("f1")])
        assertEquals("exd6", g.moveList()[4])
        assertEquals(Piece.BISHOP, g.position.board[Position.square("e6")])
        // The server decides the end (rules off here).
        m.on(state(g.uciMoves().joinToString(" "), status = "resign", winner = "white"))
        assertEquals(true, g.result!!.winnerWhite)
        assertEquals(Reason.RESIGN, g.result!!.reason)
        assertNull("no moves after the end", m.play("a2a3"))
    }

    @Test fun mateFromTheServer() {
        val m = match()
        m.on(full())
        play(m, listOf("f2f3", "g2g4"), listOf("e7e5"))
        // Their mate arrives; the board animates it, the game ends.
        changes.clear()
        m.on(state("f2f3 e7e5 g2g4 d8h4", status = "mate", winner = "black"))
        val g = m.game!!
        assertEquals(false, g.result!!.winnerWhite)
        assertEquals(Reason.CHECKMATE, g.result!!.reason)
        assertEquals(Position.square("h4"), changes.last().first!!.to)
        assertTrue(g.position.inCheck())
        assertNull(g.clock!!.running)
    }

    @Test fun theirMovesAnimateOursAreAlreadyThere() {
        val m = match()
        m.on(full())
        changes.clear()
        val ours = m.play("e2e4")!!
        assertTrue(ours.byHand)
        assertEquals(listOf("e2e4"), server.sent)
        // The server echoes it: nothing new to show.
        m.on(state("e2e4"))
        assertNull(changes.last().first); assertFalse(changes.last().second)
        m.on(state("e2e4 c7c5"))
        val theirs = changes.last().first!!
        assertFalse(theirs.byHand)
        assertEquals(Position.square("c7"), theirs.from)
        assertTrue(m.game!!.position.whiteToMove)
        assertTrue(m.game!!.humanCanMove())
    }

    @Test fun aRefusedMoveGoesBack() {
        val m = match()
        m.on(full())
        server.refuse = true
        assertNotNull(m.play("e2e4"))
        // Refused: back to the server's moves, a jump, and why.
        assertEquals(0, m.game!!.uciMoves().size)
        assertTrue(changes.last().second)
        assertEquals(LichessMatch.Problem.MOVE_REFUSED, m.problem)
        assertTrue(m.game!!.humanCanMove())
    }

    @Test fun anUpdateBeforeTheServerHasOurMoveKeepsIt() {
        val m = match()
        m.on(full("e2e4 e7e5"))
        assertNotNull(m.play("g1f3"))
        // A draw offer (or clock) update that does not have our move yet.
        m.on(state("e2e4 e7e5", bdraw = true))
        assertEquals(listOf("e2e4", "e7e5", "g1f3"), m.game!!.uciMoves())
        assertTrue(m.opponentOffersDraw)
        m.on(state("e2e4 e7e5 g1f3"))
        assertEquals(3, m.game!!.uciMoves().size)
        // Only one move at a time: the next waits for the opponent.
        assertNull(m.play("f1c4"))
    }

    @Test fun clocksFollowTheServerAndStartAfterBothFirstMoves() {
        val m = match()
        m.on(full())
        val c = m.game!!.clock!!
        assertNull(c.running)
        m.play("e2e4"); m.on(state("e2e4", w = 600000, b = 600000))
        assertNull("not before black's first move", c.running)
        m.on(state("e2e4 e7e5", w = 600000, b = 600000))
        assertEquals(true, c.running)
        clock += 3000
        assertEquals(597000, c.remaining(true))
        assertEquals(600000, c.remaining(false))
        m.on(state("e2e4 e7e5 d2d4", w = 601000, b = 600000))
        assertEquals(false, c.running)
        assertEquals(601000, c.remaining(true))
    }

    @Test fun playingBlackAgainstTheLichessComputer() {
        val m = match()
        m.on(full("e2e4", white = "\"aiLevel\":3", black = "\"id\":\"me\",\"name\":\"Me\""))
        assertFalse(m.iAmWhite)
        assertEquals(3, m.opponent!!.aiLevel)
        assertTrue(m.game!!.humanCanMove())
        assertNotNull(m.play("c7c5"))
        assertNull("not white's pieces", m.play("d2d4"))
    }

    @Test fun promotionGoesWithItsLetter() {
        val m = match()
        m.on(full(fen = "8/P7/8/8/8/8/k7/4K3 w - - 0 1"))
        val mv = m.play("a7a8n")!!
        assertEquals(Piece.KNIGHT, mv.promo)
        assertEquals("a7a8n", server.sent.last())
        assertEquals(Piece.KNIGHT, m.game!!.position.board[Position.square("a8")])
    }

    @Test fun resignAbortDrawAndClaim() {
        val m = match()
        m.on(full())
        assertTrue(m.canAbort)
        m.resignOrAbort()
        assertEquals(1, server.aborted)
        val n = match()
        n.on(full("e2e4 e7e5"))
        assertFalse(n.canAbort)
        n.resignOrAbort()
        assertEquals(1, server.resigned)
        n.offerDraw()
        assertTrue(n.iOfferDraw)
        n.on(state("e2e4 e7e5", bdraw = true))
        n.answerDraw(true)
        assertEquals(listOf(true, true), server.draws)
        // The opponent leaves: a win can be claimed after the wait.
        n.on(LichessJson.gameEvent("""{"type":"opponentGone","gone":true,"claimWinInSeconds":10}""")!!)
        assertFalse(n.canClaim)
        assertEquals(10, n.claimInSeconds)
        n.claimVictory()
        assertEquals(0, server.claimed)
        clock += 10_000
        assertTrue(n.canClaim)
        n.claimVictory()
        assertEquals(1, server.claimed)
        n.on(LichessJson.gameEvent("""{"type":"opponentGone","gone":false}""")!!)
        assertFalse(n.canClaim)
        // The server's draw ends it.
        n.on(state("e2e4 e7e5", status = "draw"))
        assertNull(n.game!!.result!!.winnerWhite)
        assertTrue(n.over)
    }

    @Test fun aTakebackJumps() {
        val m = match()
        m.on(full("e2e4 e7e5 g1f3"))
        changes.clear()
        m.on(state("e2e4 e7e5"))
        assertTrue(changes.last().second)
        assertEquals(2, m.game!!.uciMoves().size)
    }

    @Test fun timeRunsOutOnTheServer() {
        val m = match()
        m.on(full("e2e4 e7e5"))
        m.on(state("e2e4 e7e5", status = "outoftime", winner = "black", w = 0))
        assertEquals(Reason.TIMEOUT, m.game!!.result!!.reason)
        assertEquals(false, m.game!!.result!!.winnerWhite)
    }

    @Test fun aNetworkErrorIsNotARefusal() {
        val m = LichessMatch("g1", "me", object : LichessMoves {
            override fun move(gameId: String, uci: String) { throw IOException("no network") }
            override fun resign(gameId: String) {}
            override fun abort(gameId: String) {}
            override fun draw(gameId: String, yes: Boolean) {}
            override fun claimVictory(gameId: String) {}
        }, { it() }, { it() }, { clock })
        m.on(full())
        m.play("d2d4")
        assertEquals(LichessMatch.Problem.NETWORK, m.problem)
        assertEquals(0, m.game!!.uciMoves().size)
    }
}
