package com.staros.vr.chess

/** Small decisions of the chess window, kept apart so they are tested. */
object ChessPolicy {
    /** Time controls (minutes, increment seconds); null = no clock. On this phone. */
    val LOCAL_TIMES: List<Pair<Int, Int>?> = listOf(null, 5 to 0, 10 to 0, 15 to 10, 30 to 0)

    /** Online: the Board API plays rapid and classical only (limit + 40 × increment ≥ 8 minutes). */
    val ONLINE_TIMES: List<Pair<Int, Int>> = listOf(10 to 0, 10 to 5, 15 to 10, 30 to 0, 30 to 20)

    /** Does Lichess count this as rapid or slower? */
    fun boardApiAllows(minutes: Int, incrementSec: Int) = minutes * 60 + 40 * incrementSec >= 8 * 60

    /**
     * The computer on this phone takes a draw when it is not ahead (by its own count) and the game
     * has gone on a while: a draw offer on move 2 is not a real one.
     */
    fun computerTakesDraw(p: Position, computerWhite: Boolean): Boolean {
        if (p.history().size < 20) return false
        val forMover = ChessEngine.evaluate(p)
        val forComputer = if (p.whiteToMove == computerWhite) forMover else -forMover
        return forComputer <= 30
    }

    /** Opening the board: a new game against the computer, unless a game is under way (here or on Lichess). */
    fun startsFresh(online: Boolean, noMoves: Boolean, over: Boolean) = !online && (noMoves || over)

    /** The colour the person plays against the computer: 0 white, 1 black, 2 either (by [coin]). */
    fun humanWhite(choice: Int, coin: Boolean) = when (choice) { 0 -> true; 1 -> false; else -> coin }

    /** Lichess's colour word for that choice. */
    fun lichessColor(choice: Int) = when (choice) { 0 -> "white"; 1 -> "black"; else -> "random" }

    /** Move pairs for the move list: "1. e4 e5", "2. Nf3 …". */
    fun movePairs(sans: List<String>, firstWhite: Boolean = true, firstNumber: Int = 1): List<String> {
        val out = ArrayList<String>()
        var i = 0
        var n = firstNumber
        if (!firstWhite && sans.isNotEmpty()) { out.add("$n… ${sans[0]}"); i = 1; n++ }
        while (i < sans.size) {
            out.add(if (i + 1 < sans.size) "$n. ${sans[i]} ${sans[i + 1]}" else "$n. ${sans[i]}")
            i += 2; n++
        }
        return out
    }
}
