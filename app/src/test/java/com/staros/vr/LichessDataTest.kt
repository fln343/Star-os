package com.staros.vr

import com.staros.vr.chess.GameResult
import com.staros.vr.chess.LichessAuth
import com.staros.vr.chess.LichessEvent
import com.staros.vr.chess.LichessGameEvent
import com.staros.vr.chess.LichessJson
import com.staros.vr.chess.Position
import com.staros.vr.chess.Reason
import com.staros.vr.chess.result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lines shaped like the Lichess Board API's, read into our objects; and the sign-in pieces. */
class LichessDataTest {

    @Test fun keepAlivesAndJunkAreSkipped() {
        assertNull(LichessJson.event(""))
        assertNull(LichessJson.event("\n"))
        assertNull(LichessJson.event("not json"))
        assertNull(LichessJson.gameEvent("{\"type\":\"chatLine\",\"username\":\"x\",\"text\":\"hi\",\"room\":\"player\"}"))
        assertNull(LichessJson.event("{\"type\":\"somethingNew\"}"))
    }

    @Test fun gameStartAndFinish() {
        val e = LichessJson.event("""{"type":"gameStart","game":{"gameId":"rCRw1AuO","fullId":"rCRw1AuOvonq","color":"black","fen":"r1bqkbnr/pppp2pp/2n1pp2/8/8/3PP3/PPPB1PPP/RN1QKBNR w KQkq - 2 4","hasMoved":true,"isMyTurn":false,"lastMove":"b8c6","opponent":{"id":"philippe","rating":1790,"username":"Philippe"},"perf":"correspondence","rated":false,"secondsLeft":1209600,"source":"friend","speed":"correspondence","variant":{"key":"standard","name":"Standard"},"compat":{"bot":false,"board":true}}}""")
        assertEquals(LichessEvent.GameStart("rCRw1AuO", "black", "Philippe", true), e)
        val ai = LichessJson.event("""{"type":"gameStart","game":{"gameId":"abc12345","color":"white","opponent":{"id":null,"username":"A.I. level 3","ai":3},"compat":{"bot":true,"board":false}}}""")
        assertEquals(LichessEvent.GameStart("abc12345", "white", "A.I. level 3", false), ai)
        assertEquals(LichessEvent.GameFinish("rCRw1AuO"), LichessJson.event("""{"type":"gameFinish","game":{"gameId":"rCRw1AuO","status":{"id":31,"name":"resign"}}}"""))
    }

    @Test fun incomingChallengeAndItsEnd() {
        val e = LichessJson.event("""{"type":"challenge","challenge":{"id":"7pGLxJ4F","url":"https://lichess.org/7pGLxJ4F","status":"created","challenger":{"id":"lovlas","name":"Lovlas","rating":1506,"title":null,"provisional":true,"online":true},"destUser":{"id":"thibot","name":"thibot","rating":1500,"title":"BOT"},"variant":{"key":"standard","name":"Standard","short":"Std"},"rated":true,"speed":"rapid","timeControl":{"type":"clock","limit":600,"increment":5,"show":"10+5"},"color":"random","finalColor":"black","perf":{"icon":"#","name":"Rapid"},"direction":"in"},"compat":{"bot":true,"board":true}}""")
        val c = (e as LichessEvent.Challenge).challenge
        assertEquals("7pGLxJ4F", c.id)
        assertEquals("Lovlas", c.challenger!!.name)
        assertEquals(1506, c.challenger!!.rating)
        assertEquals("thibot", c.destUser!!.id)
        assertEquals(600, c.limitSec); assertEquals(5, c.incrementSec)
        assertTrue(c.rated); assertEquals("in", c.direction); assertEquals("random", c.color)
        val un = LichessJson.event("""{"type":"challenge","challenge":{"id":"q","timeControl":{"type":"unlimited"},"challenger":{"id":"a","name":"A"}}}""")
        assertNull((un as LichessEvent.Challenge).challenge.limitSec)
        assertEquals(LichessEvent.ChallengeGone("7pGLxJ4F", true), LichessJson.event("""{"type":"challengeDeclined","challenge":{"id":"7pGLxJ4F"}}"""))
        assertEquals(LichessEvent.ChallengeGone("7pGLxJ4F", false), LichessJson.event("""{"type":"challengeCanceled","challenge":{"id":"7pGLxJ4F"}}"""))
    }

    @Test fun gameFullAgainstTheComputer() {
        val e = LichessJson.gameEvent("""{"type":"gameFull","id":"5IrD6Gzz","rated":false,"variant":{"key":"standard","name":"Standard","short":"Std"},"clock":{"initial":600000,"increment":5000},"speed":"rapid","perf":{"name":"Rapid"},"createdAt":1523825103562,"white":{"id":"lovlas","name":"lovlas","provisional":false,"rating":1500,"title":"IM"},"black":{"aiLevel":3},"initialFen":"startpos","state":{"type":"gameState","moves":"e2e4 c7c5 f2f4","wtime":600000,"btime":598000,"winc":5000,"binc":5000,"status":"started"}}""")
        val g = (e as LichessGameEvent.Full).game
        assertEquals("5IrD6Gzz", g.id)
        assertEquals(Position.START_FEN, g.initialFen)
        assertEquals("lovlas", g.white.id); assertEquals(1500, g.white.rating)
        assertEquals(3, g.black.aiLevel); assertNull(g.black.id)
        assertEquals(600000L, g.clockInitial); assertEquals(5000L, g.clockIncrement)
        assertEquals("e2e4 c7c5 f2f4", g.state.moves); assertEquals(3, g.state.moveCount)
        assertEquals(598000L, g.state.btime)
        assertTrue(g.state.ongoing)
        assertNull(g.state.result(Position.start()))
    }

    @Test fun gameFullWithoutClockFromAPosition() {
        val fen = "4k3/8/8/8/8/8/4P3/4K3 w - - 0 1"
        val g = (LichessJson.gameEvent("""{"type":"gameFull","id":"x","white":{"id":"a","name":"A"},"black":{"id":"b","name":"B"},"initialFen":"$fen","state":{"moves":"","status":"created"}}""") as LichessGameEvent.Full).game
        assertEquals(fen, g.initialFen)
        assertNull(g.clockInitial)
        assertEquals(0, g.state.moveCount)
        assertTrue(g.state.ongoing)
    }

    @Test fun gameStateEndsAndOffers() {
        val mate = (LichessJson.gameEvent("""{"type":"gameState","moves":"f2f3 e7e5 g2g4 d8h4","wtime":1000,"btime":2000,"winc":0,"binc":0,"status":"mate","winner":"black"}""") as LichessGameEvent.State).state
        assertFalse(mate.ongoing)
        val p = Position.start(); p.replay(Position.START_FEN, mate.moves)
        assertEquals(GameResult(false, Reason.CHECKMATE), mate.result(p))
        val offer = (LichessJson.gameEvent("""{"type":"gameState","moves":"e2e4","wtime":1,"btime":1,"winc":0,"binc":0,"status":"started","bdraw":true}""") as LichessGameEvent.State).state
        assertTrue(offer.blackOffersDraw); assertFalse(offer.whiteOffersDraw)
        fun end(status: String, winner: String?) = LichessJson.state(org.json.JSONObject().put("status", status).apply { if (winner != null) put("winner", winner) }).result(Position.start())
        assertEquals(GameResult(true, Reason.RESIGN), end("resign", "white"))
        assertEquals(GameResult(false, Reason.TIMEOUT), end("outoftime", "black"))
        assertEquals(GameResult(null, Reason.ABORTED), end("aborted", null))
        assertEquals(GameResult(null, Reason.DRAW_AGREED), end("draw", null))
        assertEquals(GameResult(true, Reason.OTHER), end("timeout", "white"))
        assertEquals(GameResult(null, Reason.STALEMATE), end("stalemate", null))
    }

    @Test fun aDrawByRepetitionIsNamed() {
        val p = Position.start()
        assertTrue(p.replay(Position.START_FEN, "g1f3 g8f6 f3g1 f6g8 g1f3 g8f6 f3g1 f6g8"))
        val s = LichessJson.state(org.json.JSONObject().put("status", "draw"))
        assertEquals(GameResult(null, Reason.REPETITION), s.result(p))
    }

    @Test fun opponentGone() {
        assertEquals(LichessGameEvent.OpponentGone(true, 25), LichessJson.gameEvent("""{"type":"opponentGone","gone":true,"claimWinInSeconds":25}"""))
        assertEquals(LichessGameEvent.OpponentGone(false, null), LichessJson.gameEvent("""{"type":"opponentGone","gone":false}"""))
    }

    @Test fun answersToOurRequests() {
        assertEquals("Ub3pNoYc", LichessJson.createdChallenge("""{"id":"Ub3pNoYc","url":"https://lichess.org/Ub3pNoYc","status":"created","challenger":{"id":"me","name":"Me"},"destUser":{"id":"friend","name":"Friend"},"timeControl":{"type":"clock","limit":900,"increment":10}}""")!!.id)
        val wrapped = LichessJson.createdChallenge("""{"challenge":{"id":"W1","url":"https://lichess.org/W1"},"socketVersion":0}""")!!
        assertEquals("W1", wrapped.id); assertEquals("https://lichess.org/W1", wrapped.url)
        assertEquals("aiGame01", LichessJson.createdGameId("""{"id":"aiGame01","variant":{"key":"standard"},"speed":"rapid","perf":"rapid","rated":false,"fen":"rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1","turns":0,"source":"ai","status":{"id":20,"name":"started"},"createdAt":1,"player":"white"}"""))
        assertEquals("georges" to "Georges", LichessJson.account("""{"id":"georges","username":"Georges","perfs":{}}"""))
        assertEquals("tok_123", LichessJson.accessToken("""{"token_type":"Bearer","access_token":"tok_123","expires_in":31536000}"""))
        assertEquals("No such user", LichessJson.error("""{"error":"No such user"}"""))
        assertEquals("too many games", LichessJson.error("""{"error":{"global":["too many games"]}}"""))
        assertNull(LichessJson.accessToken("<html>"))
    }

    @Test fun pkceMatchesTheStandard() {
        // RFC 7636, Appendix B.
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", LichessAuth.challengeOf("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        val v = LichessAuth.randomToken(48)
        assertEquals(64, v.length)
        assertTrue(v.all { it.isLetterOrDigit() || it == '-' || it == '_' })
    }

    @Test fun signInAddressAndAnswer() {
        val auth = LichessAuth()
        val url = auth.start()
        assertTrue(url.startsWith("https://lichess.org/oauth?response_type=code"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("scope=board%3Aplay%20challenge%3Aread%20challenge%3Awrite"))
        assertTrue(url.contains("redirect_uri=com.staros.vr%3A%2F%2Flichess-auth"))
        val state = url.substringAfter("&state=")
        assertTrue(auth.isRedirect("com.staros.vr://lichess-auth?code=abc&state=$state"))
        assertFalse(auth.isRedirect("https://lichess.org/oauth"))
        assertEquals(LichessAuth.Outcome("liu_abc", false, null), auth.read("com.staros.vr://lichess-auth?code=liu_abc&state=$state"))
        assertEquals("state", auth.read("com.staros.vr://lichess-auth?code=liu_abc&state=forged").error)
        val no = auth.read("com.staros.vr://lichess-auth?error=access_denied&error_description=user+cancelled&state=$state")
        assertTrue(no.denied); assertNull(no.code)
        assertNotNull(LichessAuth().read("com.staros.vr://lichess-auth?code=x&state=y").error) // nothing started
    }
}
