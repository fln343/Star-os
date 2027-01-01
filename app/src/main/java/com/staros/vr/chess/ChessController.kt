package com.staros.vr.chess

import android.os.SystemClock
import android.util.Log
import com.staros.vr.StarSystem
import com.staros.vr.vr.Vec3
import java.io.Closeable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * 3D chess: the game being played, the board in the room, the computer, and Lichess. The chess
 * window shows and drives it. UI thread, except where it hands work to the GL thread or the
 * computer's thread.
 */
class ChessController(private val sys: StarSystem) {
    enum class Mode { LOCAL, COMPUTER, LICHESS }

    val scene = ChessScene({ sys.renderer.lib }, { r -> sys.main.post(r) })
    val lichess = LichessService(sys.activity, sys.main)
    /** Something changed: the window redraws (UI thread). */
    var onChange: (() -> Unit)? = null
    /** Only the clocks moved. */
    var onClock: (() -> Unit)? = null

    var mode = Mode.LOCAL; private set
    var game = ChessGame(); private set
    var whiteNear = true; private set
    var level = sys.settings.chessLevel; private set
    var thinking = false; private set
    var match: LichessMatch? = null; private set
    /** A Lichess game started while a game here was going: offered, not forced. */
    var waitingOnline: String? = null; private set
    var isOpen = false; private set

    private var seq = 0
    private var shownResult: GameResult? = null
    private var expectOnline = false
    private var matchStream: Closeable? = null
    private val engine = ChessEngine()
    private val thinker: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "chess-engine").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 } }
    @Volatile private var thinkId = 0
    private var artFor: Pair<ChessTheme, Boolean>? = null
    @Volatile private var artId = 0

    val theme get() = if (sys.settings.chessTheme == "marble") ChessTheme.MARBLE else ChessTheme.WOOD

    private val tick = object : Runnable {
        override fun run() {
            if (!isOpen) return
            if (mode != Mode.LICHESS) {
                val before = game.result
                game.tick()
                if (before == null && game.result != null) { stopThinking(); push(null) }
            }
            onClock?.invoke()
            sys.main.postDelayed(this, 100)
        }
    }

    // ---------------------------------------------------------------- opening and closing

    fun open() {
        if (isOpen) return
        isOpen = true
        scene.theme = theme
        scene.visible = true
        scene.onMove = { uci, s -> boardMove(uci, s) }
        scene.onEvent = { e ->
            when (e) {
                ChessScene.Event.ILLEGAL -> sys.sounds.chessIllegal()
                ChessScene.Event.PICKED, ChessScene.Event.PROMOTION -> sys.sounds.click()
            }
        }
        scene.onBoardMoved = { remember() }
        lichess.onChange = { onChange?.invoke() }
        lichess.onGameStart = { id, _ -> gameStarted(id) }
        lichess.onGameFinish = { id -> if (match?.gameId == id) onChange?.invoke() }
        sys.gl {
            placeBoard()
            if (!sys.renderer.layers.contains(scene)) sys.renderer.layers.add(scene)
        }
        lichess.start()
        // Straight to a game: the computer plays against you, at the level and colour chosen last. A game left
        // half way goes on where it was.
        if (ChessPolicy.startsFresh(mode == Mode.LICHESS, game.uciMoves().isEmpty(), game.result != null)) playComputer()
        else {
            push(null)
            if (mode == Mode.COMPUTER && game.result == null && !game.humanCanMove()) think()
        }
        sys.main.post(tick)
    }

    /** A new game against the computer on this phone, as chosen last. */
    fun playComputer() {
        val st = sys.settings
        newComputer(st.chessLevel, st.chessColor, ChessPolicy.LOCAL_TIMES[st.chessTime.coerceIn(0, ChessPolicy.LOCAL_TIMES.size - 1)])
    }

    /** The chess window closed: the board goes, the computer stops, Lichess disconnects (games go on there). */
    fun close() {
        if (!isOpen) return
        isOpen = false
        stopThinking()
        matchStream?.close(); matchStream = null
        lichess.stop()
        sys.main.removeCallbacks(tick)
        scene.onMove = null; scene.onEvent = null; scene.onBoardMoved = null
        sys.gl {
            sys.renderer.layers.remove(scene)
            scene.glRelease()
            sys.renderer.sceneDwellProgress = 0f
            for (p in sys.renderer.input.pointers) p.sceneT = 0f
        }
        artFor = null
    }

    /** Every frame (GL thread). */
    fun glFrame(dt: Float) {
        if (!isOpen) return
        val r = sys.renderer
        scene.glFrame(dt, r.input, sys.settings.dwell && !sys.handsInUse(), sys.settings.dwellSeconds, r.floorY)
        r.sceneDwellProgress = scene.dwellProgress
    }

    /** The app went to the background: no network meanwhile (Lichess games go on there). */
    fun pause() {
        if (!isOpen) return
        matchStream?.close(); matchStream = null
        lichess.stop()
    }

    fun resume() {
        if (!isOpen) return
        lichess.start()
        match?.let { m -> if (!m.over && matchStream == null) watch(m, 0) }
    }

    fun release() {
        close()
        thinker.shutdownNow()
        lichess.release()
    }

    // ---------------------------------------------------------------- the board in the room

    /** GL thread: the board on a table in front of the person, below their eyes, as big and as far as last time. */
    private fun placeBoard() {
        val r = sys.renderer
        val f = r.headPose.rotate(Vec3(0f, 0f, -1f))
        val yaw = atan2(-f.x, -f.z)
        val st = sys.settings
        scene.layout.square = st.chessSquare.coerceIn(BoardLayout.MIN_SQUARE, BoardLayout.MAX_SQUARE)
        scene.layout.placeInFront(r.headPosition.copy3(), yaw, distance = st.chessDistance.coerceIn(DIST_MIN, DIST_MAX),
            below = st.chessBelow.coerceIn(BELOW_MIN, BELOW_MAX))
    }

    /** The hands (or the buttons) moved or sized the board: it opens like that next time. */
    private fun remember() = sys.gl {
        val l = scene.layout
        val h = sys.renderer.headPosition
        val sq = l.square; val c = l.center.copy3()
        val dist = kotlin.math.hypot(c.x - h.x, c.z - h.z)
        val below = h.y - c.y
        sys.main.post {
            sys.settings.chessSquare = sq
            sys.settings.chessDistance = dist.coerceIn(DIST_MIN, DIST_MAX)
            sys.settings.chessBelow = below.coerceIn(BELOW_MIN, BELOW_MAX)
        }
    }

    fun recenter() = sys.gl { placeBoard() }

    /** Moves the board towards (+) or away from (−) the person, in metres. */
    fun nearer(m: Float) = sys.gl {
        val l = scene.layout
        val c = l.center
        l.center = Vec3(c.x + sin(l.yaw) * m, c.y, c.z + cos(l.yaw) * m)
        remember()
    }

    fun raise(m: Float) = sys.gl {
        val c = scene.layout.center
        scene.layout.center = Vec3(c.x, c.y + m, c.z)
        remember()
    }

    fun resize(factor: Float) = sys.gl {
        scene.layout.square = (scene.layout.square * factor).coerceIn(BoardLayout.MIN_SQUARE, BoardLayout.MAX_SQUARE)
        remember()
    }

    fun setTheme(t: ChessTheme) {
        sys.settings.chessTheme = if (t == ChessTheme.MARBLE) "marble" else "wood"
        scene.theme = t
        makeArt()
        onChange?.invoke()
    }

    fun flip() {
        whiteNear = !whiteNear
        push(null)
    }

    // ---------------------------------------------------------------- new games

    /** Two people on this phone. */
    fun newLocal(time: Pair<Int, Int>?) {
        leaveOnline()
        stopThinking()
        mode = Mode.LOCAL
        game = ChessGame(clock = time?.let { ChessClock(it.first * 60_000L, it.second * 1000L) })
        whiteNear = true
        fresh()
    }

    /** Against the computer on this phone (our own engine). */
    fun newComputer(level: Int, colorChoice: Int, time: Pair<Int, Int>?) {
        leaveOnline()
        stopThinking()
        this.level = level.coerceIn(1, 8)
        sys.settings.chessLevel = this.level
        mode = Mode.COMPUTER
        val white = ChessPolicy.humanWhite(colorChoice, Random.nextBoolean())
        game = ChessGame(humanWhite = white, humanBlack = !white, clock = time?.let { ChessClock(it.first * 60_000L, it.second * 1000L) })
        whiteNear = white
        fresh()
        if (!white) think()
    }

    /** Against the Lichess computer (signed in): the game comes back through the event stream. */
    fun newLichessComputer(level: Int, colorChoice: Int, time: Pair<Int, Int>) {
        expectOnline = true
        lichess.playComputer(level, time.first, time.second, ChessPolicy.lichessColor(colorChoice))
    }

    fun seek(time: Pair<Int, Int>, rated: Boolean) { expectOnline = true; lichess.seek(time.first, time.second, rated) }

    fun challenge(name: String, time: Pair<Int, Int>, rated: Boolean, colorChoice: Int) {
        expectOnline = true
        lichess.challenge(name, time.first, time.second, rated, ChessPolicy.lichessColor(colorChoice))
    }

    fun accept(c: LichessChallenge) { expectOnline = true; lichess.accept(c) }

    private fun fresh() {
        shownResult = null
        waitingOnline = null
        push(null)
    }

    // ---------------------------------------------------------------- moves from the board

    private fun boardMove(uci: String, shownSeq: Int) {
        if (shownSeq != seq) { push(null); return } // the board was showing an older position
        if (mode == Mode.LICHESS) {
            val mv = match?.play(uci)
            if (mv == null) { sys.sounds.chessIllegal(); push(null) } else push(mv)
            return
        }
        val before = game.position.copy()
        val m = before.parseUci(uci)
        if (m == null || !game.tryMove(uci)) { sys.sounds.chessIllegal(); push(null); return }
        push(MoveInfo.of(before, m, byHand = true))
        if (game.result != null) return
        when (mode) {
            Mode.COMPUTER -> if (!game.humanCanMove()) think()
            Mode.LOCAL -> if (sys.settings.chessAutoFlip) {
                // Let the move land, then turn the board to the next player.
                val s = seq
                sys.main.postDelayed({
                    if (s == seq && mode == Mode.LOCAL && game.result == null && whiteNear != game.position.whiteToMove) {
                        whiteNear = game.position.whiteToMove; push(null)
                    }
                }, 900)
            }
            Mode.LICHESS -> {}
        }
    }

    private fun think() {
        val id = ++thinkId
        thinking = true
        val g = game
        val pos = g.position.copy()
        val lv = level
        val started = SystemClock.uptimeMillis()
        onChange?.invoke()
        thinker.execute {
            val m = try { engine.bestMove(pos, lv, stop = { thinkId != id }) } catch (t: Throwable) { Log.w(TAG, "engine", t); null }
            sys.main.post {
                if (id != thinkId || g !== game) return@post
                // Not instant: a short pause reads as the other side thinking.
                val wait = (MIN_THINK_MS - (SystemClock.uptimeMillis() - started)).coerceAtLeast(0L)
                sys.main.postDelayed({
                    if (id != thinkId || g !== game) return@postDelayed
                    thinking = false
                    if (m != null && g.result == null) {
                        val before = g.position.copy()
                        if (g.applyOpponent(Move.uci(m))) push(MoveInfo.of(before, m, byHand = false)) else onChange?.invoke()
                    } else onChange?.invoke()
                }, wait)
            }
        }
    }

    private fun stopThinking() {
        thinkId++
        thinking = false
    }

    // ---------------------------------------------------------------- the buttons

    /** Resign (the side to move on a shared phone), or abort an online game that has barely begun. */
    fun resign() {
        when (mode) {
            Mode.LICHESS -> match?.resignOrAbort()
            Mode.COMPUTER -> { stopThinking(); game.resign(game.humanWhite); push(null) }
            Mode.LOCAL -> { game.resign(game.position.whiteToMove); push(null) }
        }
    }

    /** Offer a draw: on a shared phone both are there, so it is agreed; the computer decides; Lichess asks. */
    fun offerDraw(): Boolean {
        when (mode) {
            Mode.LICHESS -> match?.offerDraw()
            Mode.LOCAL -> { game.agreeDraw(); push(null) }
            Mode.COMPUTER -> {
                if (!ChessPolicy.computerTakesDraw(game.position, !game.humanWhite)) { onChange?.invoke(); return false }
                stopThinking(); game.agreeDraw(); push(null)
            }
        }
        return true
    }

    fun answerDraw(yes: Boolean) = match?.answerDraw(yes)

    fun claimVictory() = match?.claimVictory()

    // ---------------------------------------------------------------- Lichess games

    private fun gameStarted(id: String) {
        if (match?.gameId == id) return
        val busy = mode != Mode.LICHESS && game.result == null && game.uciMoves().isNotEmpty()
        if (busy && !expectOnline) { waitingOnline = id; onChange?.invoke(); return }
        playOnline(id)
    }

    /** Plays (or goes back to) a Lichess game. */
    fun playOnline(id: String) {
        val me = lichess.userId ?: return
        stopThinking()
        matchStream?.close()
        expectOnline = false
        waitingOnline = null
        mode = Mode.LICHESS
        shownResult = null
        val m = LichessMatch(id, me, lichess.moves, { lichess.background(it) }, { lichess.ui(it) })
        m.onChange = { mv, jumped -> if (match === m) matchChanged(m, mv, jumped) }
        match = m
        watch(m, 0)
        onChange?.invoke()
    }

    private fun watch(m: LichessMatch, tries: Int) {
        matchStream = lichess.watch(m.gameId, { e -> if (match === m) m.on(e) }) { err ->
            if (match !== m || !isOpen || m.over) return@watch
            Log.w(TAG, "game stream ended: ${err?.javaClass?.simpleName}")
            m.connectionLost()
            // Back in a moment: the game's full state comes again on reconnecting.
            sys.main.postDelayed({ if (match === m && isOpen && !m.over) watch(m, tries + 1) }, (2000L * (tries + 1)).coerceAtMost(30_000L))
        }
    }

    private fun matchChanged(m: LichessMatch, mv: MoveInfo?, jumped: Boolean) {
        val g = m.game ?: return
        val newGame = g !== game
        game = g
        whiteNear = m.iAmWhite
        if (newGame || jumped || mv != null) push(if (newGame || jumped) null else mv) else onChange?.invoke()
    }

    private fun leaveOnline() {
        matchStream?.close(); matchStream = null
        match = null
        lichess.stopSeeking()
    }

    // ---------------------------------------------------------------- showing it

    /** Shows the game as it is now on the board, and plays its sound. */
    private fun push(move: MoveInfo?) {
        seq++
        scene.show(BoardSnapshot.of(game, whiteNear, seq, move))
        if (artFor != theme to whiteNear) makeArt()
        val r = game.result
        when {
            r != null && shownResult == null -> { shownResult = r; sys.sounds.chessEnd() }
            move != null && game.position.inCheck() -> sys.sounds.chessCheck()
            move != null && move.captured != 0 -> sys.sounds.chessCapture()
            move != null -> sys.sounds.chessMove()
        }
        onChange?.invoke()
    }

    /** The board's top with its letters on the player's side, made off the UI thread. */
    private fun makeArt() {
        val key = theme to whiteNear
        artFor = key
        val id = ++artId
        Thread({
            try {
                val b = ChessArt.boardTop(key.first, key.second)
                if (id == artId) scene.setArt(b) else b.recycle()
            } catch (t: Throwable) { Log.w(TAG, "board art", t) }
        }, "chess-art").apply { isDaemon = true; start() }
    }

    /** "1. e4 e5" lines for the move list. */
    fun moveLines(): List<String> {
        val start = Position.fromFen(game.startFen)
        return ChessPolicy.movePairs(game.moveList(), start.whiteToMove, start.fullmove)
    }

    companion object {
        private const val TAG = "Chess"
        private const val MIN_THINK_MS = 450L
        /** The board opens between these distances in front (metres) and heights below the eyes. */
        private const val DIST_MIN = 0.25f
        private const val DIST_MAX = 1.6f
        private const val BELOW_MIN = -0.2f
        private const val BELOW_MAX = 1.1f
    }
}
