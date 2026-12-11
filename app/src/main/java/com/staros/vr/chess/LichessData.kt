package com.staros.vr.chess

import org.json.JSONObject

/*
 * What the Lichess Board API sends, read into plain objects. The API streams one JSON object per
 * line (ndjson); empty lines are keep-alives. Docs: https://lichess.org/api (Board, Challenges).
 * Everything here is pure (no network) so it is checked by unit tests on sample lines.
 */

/** A player as Lichess shows them; [aiLevel] is set for the Lichess computer. */
data class LichessPlayer(val id: String?, val name: String, val rating: Int?, val aiLevel: Int?)

/** The game's state: every move so far, the clocks in ms, and the status. */
data class LichessState(
    val moves: String,
    val wtime: Long,
    val btime: Long,
    val winc: Long,
    val binc: Long,
    val status: String,
    val winner: String?,
    val whiteOffersDraw: Boolean,
    val blackOffersDraw: Boolean,
) {
    val moveCount get() = moves.split(' ').count { it.isNotEmpty() }
    /** created or started: still being played. */
    val ongoing get() = status == "started" || status == "created"
}

data class LichessGameFull(
    val id: String,
    val white: LichessPlayer,
    val black: LichessPlayer,
    /** A FEN ("startpos" already turned into the start FEN). */
    val initialFen: String,
    /** ms; null for games without a clock (correspondence, unlimited). */
    val clockInitial: Long?,
    val clockIncrement: Long?,
    val rated: Boolean,
    val speed: String?,
    val variant: String,
    val state: LichessState,
)

/** Lines of the game stream. */
sealed class LichessGameEvent {
    data class Full(val game: LichessGameFull) : LichessGameEvent()
    data class State(val state: LichessState) : LichessGameEvent()
    data class OpponentGone(val gone: Boolean, val claimWinInSeconds: Int?) : LichessGameEvent()
}

data class LichessChallenge(
    val id: String,
    val url: String?,
    val challenger: LichessPlayer?,
    val destUser: LichessPlayer?,
    val rated: Boolean,
    /** Seconds; null when the challenge has no clock. */
    val limitSec: Int?,
    val incrementSec: Int?,
    val speed: String?,
    val variant: String,
    /** The colour the challenger asked for: white, black or random. */
    val color: String?,
    /** "in" (someone challenges us) or "out" (ours), when Lichess says. */
    val direction: String?,
)

/** Lines of the account's event stream. */
sealed class LichessEvent {
    data class GameStart(val gameId: String, val color: String?, val opponent: String?, val boardCompatible: Boolean) : LichessEvent()
    data class GameFinish(val gameId: String) : LichessEvent()
    data class Challenge(val challenge: LichessChallenge) : LichessEvent()
    /** A challenge went away: canceled by its sender or declined by its receiver. */
    data class ChallengeGone(val id: String, val declined: Boolean) : LichessEvent()
}

object LichessJson {
    /** One line of the account event stream; null for keep-alives and lines we do not use. */
    fun event(line: String): LichessEvent? {
        val o = obj(line) ?: return null
        return when (o.optString("type")) {
            "gameStart" -> o.optJSONObject("game")?.let { g ->
                val id = str(g, "gameId") ?: str(g, "id") ?: return null
                val compat = g.optJSONObject("compat")
                LichessEvent.GameStart(id, str(g, "color"), g.optJSONObject("opponent")?.let { str(it, "username") },
                    compat?.optBoolean("board", true) ?: true)
            }
            "gameFinish" -> o.optJSONObject("game")?.let { g ->
                LichessEvent.GameFinish(str(g, "gameId") ?: str(g, "id") ?: return null)
            }
            "challenge" -> o.optJSONObject("challenge")?.let { challenge(it) }?.let { LichessEvent.Challenge(it) }
            "challengeCanceled", "challengeDeclined" -> o.optJSONObject("challenge")?.let { c ->
                LichessEvent.ChallengeGone(str(c, "id") ?: return null, o.optString("type") == "challengeDeclined")
            }
            else -> null
        }
    }

    /** One line of a game stream; null for keep-alives, chat and lines we do not use. */
    fun gameEvent(line: String): LichessGameEvent? {
        val o = obj(line) ?: return null
        return when (o.optString("type")) {
            "gameFull" -> gameFull(o)?.let { LichessGameEvent.Full(it) }
            "gameState" -> LichessGameEvent.State(state(o))
            "opponentGone" -> LichessGameEvent.OpponentGone(o.optBoolean("gone"),
                if (o.has("claimWinInSeconds")) o.optInt("claimWinInSeconds") else null)
            else -> null
        }
    }

    fun gameFull(o: JSONObject): LichessGameFull? {
        val id = str(o, "id") ?: return null
        val fen = str(o, "initialFen").let { if (it == null || it == "startpos") Position.START_FEN else it }
        val clock = o.optJSONObject("clock")
        return LichessGameFull(
            id = id,
            white = player(o.optJSONObject("white")),
            black = player(o.optJSONObject("black")),
            initialFen = fen,
            clockInitial = clock?.let { if (it.has("initial")) it.optLong("initial") else null },
            clockIncrement = clock?.let { if (it.has("increment")) it.optLong("increment") else null },
            rated = o.optBoolean("rated"),
            speed = str(o, "speed"),
            variant = o.optJSONObject("variant")?.let { str(it, "key") } ?: "standard",
            state = state(o.optJSONObject("state") ?: JSONObject()),
        )
    }

    fun state(o: JSONObject) = LichessState(
        moves = o.optString("moves", ""),
        wtime = o.optLong("wtime", 0),
        btime = o.optLong("btime", 0),
        winc = o.optLong("winc", 0),
        binc = o.optLong("binc", 0),
        status = o.optString("status", "started"),
        winner = str(o, "winner"),
        whiteOffersDraw = o.optBoolean("wdraw", false),
        blackOffersDraw = o.optBoolean("bdraw", false),
    )

    fun challenge(c: JSONObject): LichessChallenge? {
        val id = str(c, "id") ?: return null
        val tc = c.optJSONObject("timeControl")
        val clocked = tc != null && tc.optString("type") == "clock"
        return LichessChallenge(
            id = id,
            url = str(c, "url"),
            challenger = c.optJSONObject("challenger")?.let { player(it) },
            destUser = c.optJSONObject("destUser")?.let { player(it) },
            rated = c.optBoolean("rated"),
            limitSec = if (clocked) tc!!.optInt("limit") else null,
            incrementSec = if (clocked) tc!!.optInt("increment") else null,
            speed = str(c, "speed"),
            variant = c.optJSONObject("variant")?.let { str(it, "key") } ?: "standard",
            color = str(c, "color"),
            direction = str(c, "direction"),
        )
    }

    /** The answer to creating a challenge: the challenge itself, or wrapped as {"challenge": …}. */
    fun createdChallenge(body: String): LichessChallenge? {
        val o = obj(body) ?: return null
        return challenge(o.optJSONObject("challenge") ?: o)
    }

    /** The answer to a challenge to the Lichess computer: the new game's id. */
    fun createdGameId(body: String): String? = obj(body)?.let { str(it, "id") }

    /** The account: (id, username). */
    fun account(body: String): Pair<String, String>? {
        val o = obj(body) ?: return null
        val id = str(o, "id") ?: return null
        return id to (str(o, "username") ?: id)
    }

    /** The token endpoint's answer. */
    fun accessToken(body: String): String? = obj(body)?.let { str(it, "access_token") }

    /** Lichess's own error text ({"error": "..."}), for showing the person. */
    fun error(body: String): String? {
        val o = obj(body) ?: return null
        return when (val e = o.opt("error")) {
            is String -> e.takeIf { it.isNotEmpty() }
            // {"error": {"field": ["message"]}}
            is JSONObject -> e.keys().asSequence().firstOrNull()?.let { k -> e.optJSONArray(k)?.optString(0) ?: e.optString(k) }
            else -> null
        }
    }

    private fun player(o: JSONObject?): LichessPlayer {
        if (o == null) return LichessPlayer(null, "?", null, null)
        val ai = if (o.has("aiLevel")) o.optInt("aiLevel") else if (o.has("ai")) o.optInt("ai") else null
        val name = str(o, "name") ?: str(o, "username") ?: str(o, "id") ?: "?"
        return LichessPlayer(str(o, "id"), name, if (o.has("rating")) o.optInt("rating") else null, ai)
    }

    private fun obj(line: String): JSONObject? {
        val t = line.trim()
        if (t.isEmpty() || t[0] != '{') return null
        return try { JSONObject(t) } catch (_: Exception) { null }
    }

    /** A string field, null when missing or JSON null. */
    private fun str(o: JSONObject, key: String): String? =
        if (!o.has(key) || o.isNull(key)) null else o.optString(key).takeIf { it.isNotEmpty() }
}

/** The result of a Lichess game from its state, or null while it is still going. */
fun LichessState.result(position: Position): GameResult? {
    if (ongoing) return null
    val win: Boolean? = when (winner) { "white" -> true; "black" -> false; else -> null }
    val reason = when (status) {
        "mate" -> Reason.CHECKMATE
        "resign" -> Reason.RESIGN
        "stalemate" -> Reason.STALEMATE
        "outoftime" -> Reason.TIMEOUT
        "aborted", "noStart" -> Reason.ABORTED
        "draw" -> when (position.status()) {
            Status.REPETITION -> Reason.REPETITION
            Status.FIFTY_MOVES -> Reason.FIFTY_MOVES
            Status.INSUFFICIENT_MATERIAL -> Reason.INSUFFICIENT_MATERIAL
            else -> Reason.DRAW_AGREED
        }
        else -> Reason.OTHER // timeout (opponent left), cheat, unknownFinish, variantEnd
    }
    return GameResult(win, reason)
}
