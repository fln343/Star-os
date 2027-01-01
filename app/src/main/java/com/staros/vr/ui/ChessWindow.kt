package com.staros.vr.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.staros.vr.R
import com.staros.vr.StarSystem
import com.staros.vr.VrWindow
import com.staros.vr.chess.ChessClock
import com.staros.vr.chess.ChessController
import com.staros.vr.chess.ChessPolicy
import com.staros.vr.chess.ChessTheme
import com.staros.vr.chess.LichessMatch
import com.staros.vr.chess.LichessPlayer
import com.staros.vr.chess.LichessService
import com.staros.vr.chess.Reason
import com.staros.vr.panel.Panel
import com.staros.vr.web.WebCatalog

/**
 * The chess options, opened from the small board beside the game ([ChessBar]) and closed again to play: a new game
 * (the computer, or two players), Lichess (sign in, find an opponent, challenge a friend, answer challenges), and the
 * game's own page (players, resign, draw, claim, the move list and the board's place and look).
 */
class ChessWindow(private val sys: StarSystem, private val chess: ChessController, start: Int, private val closed: () -> Unit) {
    private val ctx = sys.ui
    val window: VrWindow
    private val frame = WindowFrame(ctx, ctx.getString(R.string.chess_title))
    private val body = FrameLayout(ctx)
    private var page = 0
    private val tabs: Choices

    // The game page.
    private val farName = ctx.label("", 20f, bold = true)
    private val farClock = ctx.label("", 30f, bold = true, gravity = Gravity.END or Gravity.CENTER_VERTICAL)
    private val nearName = ctx.label("", 20f, bold = true)
    private val nearClock = ctx.label("", 30f, bold = true, gravity = Gravity.END or Gravity.CENTER_VERTICAL)
    private val status = ctx.label("", 22f, Ui.ACCENT, bold = true, lines = 0)
    private val problem = ctx.label("", 16f, Ui.DANGER, lines = 0)
    private val offers = ctx.vbox(8)
    private val buttons = ctx.hbox(10)
    private val moves = ctx.label("", 17f, lines = 0)
    private val playPage: View
    private var drawRefusedAt = 0L

    // The Lichess page.
    private val onlineDyn = ctx.vbox(8)
    private val onlinePage: View
    private val friend = StringBuilder(sys.settings.chessFriend)
    private var friendBox: TextView? = null

    init {
        tabs = Choices(ctx, listOf(ctx.getString(R.string.chess_tab_play), ctx.getString(R.string.chess_tab_new),
            ctx.getString(R.string.chess_tab_online)), 0) { i -> show(i) }
        playPage = buildPlay()
        onlinePage = buildOnline()
        val col = ctx.vbox(10) {
            addView(tabs, lp(Ui.MATCH, Ui.WRAP))
            addView(body, lp(Ui.MATCH, 0, 1f))
        }
        col.setPadding(ctx.dp(24), ctx.dp(14), ctx.dp(24), ctx.dp(16))
        frame.content.addView(col)
        // Above and behind the board, a little up: the board stays in sight below it.
        val geo = sys.inFront(1.3f, 660f / 820f, 1.75f, pitchOffset = 0.35f)
        window = sys.open(Panel.Kind.WINDOW, frame, 820, 660, geo)
        window.frame = frame
        window.panel.userPlaced = true // it does not come after your eyes onto the board
        frame.curved = geo.curved
        frame.actions = window.actions()
        window.onClosed = closed
        show(start)
    }

    fun bringToFront() {
        val g = sys.inFront(1.3f, 660f / 820f, 1.75f, pitchOffset = 0.35f)
        g.width *= sys.uiScale
        window.gl { p -> p.target.copyFrom(g); p.visible = true; sys.renderer.input.setFocused(p) }
    }

    private fun show(i: Int) {
        page = i
        if (tabs.selected != i) tabs.pick(i, notify = false)
        body.removeAllViews()
        body.addView(when (i) { 0 -> playPage; 1 -> buildNew(); else -> onlinePage }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        refresh()
    }

    fun refresh() {
        if (page == 0) refreshPlay()
        if (page == 2) refreshOnline()
    }

    private fun str(id: Int, vararg a: Any) = ctx.getString(id, *a)

    // ================================================================ the game

    private fun buildPlay(): View {
        fun playerRow(name: TextView, clock: TextView) = ctx.hbox(12) {
            addView(name, lp(0, Ui.WRAP, 1f))
            addView(clock, lp(Ui.WRAP, Ui.WRAP))
        }
        val board = ctx.hbox(8) {
            addView(ctx.pill(str(R.string.chess_closer), Glyph.Kind.NEAR) { chess.nearer(0.05f) })
            addView(ctx.pill(str(R.string.chess_farther), Glyph.Kind.FAR) { chess.nearer(-0.05f) })
            addView(ctx.pill(str(R.string.chess_bigger), Glyph.Kind.PLUS) { chess.resize(1.1f) })
            addView(ctx.pill(str(R.string.chess_smaller), Glyph.Kind.MINUS) { chess.resize(1f / 1.1f) })
        }
        val board2 = ctx.hbox(8) {
            addView(ctx.pill(str(R.string.chess_up)) { chess.raise(0.04f) })
            addView(ctx.pill(str(R.string.chess_down)) { chess.raise(-0.04f) })
            addView(ctx.pill(str(R.string.chess_here), Glyph.Kind.RECENTER) { chess.recenter() })
            addView(ctx.pill(str(R.string.chess_flip), Glyph.Kind.RELOAD) { chess.flip() })
        }
        val theme = ctx.hbox(12) {
            addView(ctx.label(str(R.string.chess_theme), 18f, bold = true), lp(Ui.WRAP, Ui.WRAP))
            addView(Choices(ctx, listOf(str(R.string.chess_wood), str(R.string.chess_marble)),
                if (chess.theme == ChessTheme.MARBLE) 1 else 0) { i -> chess.setTheme(if (i == 1) ChessTheme.MARBLE else ChessTheme.WOOD) })
        }
        val col = ctx.vbox(8) {
            addView(playerRow(farName, farClock))
            addView(playerRow(nearName, nearClock))
            addView(status, lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(6) })
            addView(problem)
            addView(offers, lp(Ui.MATCH, Ui.WRAP))
            addView(buttons, lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(4) })
            addView(ctx.sectionTitle(str(R.string.chess_moves)))
            addView(moves)
            addView(ctx.sectionTitle(str(R.string.chess_board)))
            addView(board); addView(board2)
            addView(theme, lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(8) })
            addView(ctx.label(str(R.string.chess_how), 15f, Ui.TEXT2, lines = 0), lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(12) })
        }
        return ctx.scroll(col)
    }

    private fun refreshPlay() {
        val g = chess.game
        val m = chess.match
        val online = chess.mode == ChessController.Mode.LICHESS
        val nearWhite = chess.whiteNear
        nearName.text = playerName(nearWhite)
        farName.text = playerName(!nearWhite)
        clocks()
        val r = g.result
        status.text = statusText(ctx, chess)
        problem.text = when {
            online && m?.problem == LichessMatch.Problem.MOVE_REFUSED -> str(R.string.chess_problem_move)
            online && m?.problem == LichessMatch.Problem.NETWORK -> str(R.string.chess_problem_net)
            online && m?.problem == LichessMatch.Problem.NOT_READABLE -> str(R.string.chess_problem_read)
            SystemClock.uptimeMillis() - drawRefusedAt < 4000 -> str(R.string.chess_draw_declined)
            else -> ""
        }
        problem.visibility = if (problem.text.isEmpty()) View.GONE else View.VISIBLE

        offers.removeAllViews()
        chess.waitingOnline?.let { id ->
            offers.addView(row(str(R.string.chess_resume), ctx.pill(str(R.string.chess_resume_btn), Glyph.Kind.PLAY, primary = true) { chess.playOnline(id) }))
        }
        if (online && m != null && r == null) {
            if (m.opponentOffersDraw) offers.addView(row(str(R.string.chess_their_draw),
                ctx.pill(str(R.string.chess_accept), Glyph.Kind.CHECK, primary = true) { chess.answerDraw(true) },
                ctx.pill(str(R.string.chess_decline), Glyph.Kind.CLOSE) { chess.answerDraw(false) }))
            else if (m.iOfferDraw) offers.addView(ctx.label(str(R.string.chess_draw_offered), 17f, Ui.TEXT2, lines = 0))
            if (m.opponentGone) {
                if (m.canClaim) offers.addView(row(str(R.string.chess_gone), ctx.pill(str(R.string.chess_claim), Glyph.Kind.CHECK, primary = true) { chess.claimVictory() }))
                else offers.addView(goneLabel.also { it.text = str(R.string.chess_gone_wait, m.claimInSeconds ?: 0) })
            }
        }

        buttons.removeAllViews()
        if (r == null && !(online && m?.game == null)) {
            val abort = online && m?.canAbort == true
            buttons.addView(ctx.pill(str(if (abort) R.string.chess_abort else R.string.chess_resign), Glyph.Kind.CLOSE) { chess.resign() })
            if (!abort) buttons.addView(ctx.pill(str(if (chess.mode == ChessController.Mode.LOCAL) R.string.chess_draw_local else R.string.chess_draw)) {
                if (!chess.offerDraw()) { drawRefusedAt = SystemClock.uptimeMillis(); refreshPlay() }
            })
        } else if (r != null) {
            buttons.addView(ctx.pill(str(R.string.chess_tab_new), Glyph.Kind.PLAY, primary = true) { show(1) })
        }

        val lines = chess.moveLines()
        moves.text = if (lines.isEmpty()) str(R.string.chess_no_moves) else lines.takeLast(12).joinToString("\n")
        moves.setTextColor(if (lines.isEmpty()) Ui.TEXT2 else Ui.TEXT)
    }

    private val goneLabel = ctx.label("", 17f, Ui.TEXT2, lines = 0)

    /** The clocks (10 times a second), and the claim countdown. */
    fun clocks() {
        if (page != 0) return
        val g = chess.game
        val c: ChessClock? = g.clock
        val nearWhite = chess.whiteNear
        nearClock.text = c?.let { ChessClock.text(it.remaining(nearWhite)) } ?: ""
        farClock.text = c?.let { ChessClock.text(it.remaining(!nearWhite)) } ?: ""
        val toMove = g.result == null && c?.running != null
        val whiteRuns = c?.running
        nearClock.setTextColor(if (toMove && whiteRuns == nearWhite) Ui.ACCENT else Ui.TEXT)
        farClock.setTextColor(if (toMove && whiteRuns == !nearWhite) Ui.ACCENT else Ui.TEXT)
        val m = chess.match
        if (m != null && m.opponentGone && !m.canClaim && goneLabel.parent != null) goneLabel.text = str(R.string.chess_gone_wait, m.claimInSeconds ?: 0)
        if (m != null && m.opponentGone && m.canClaim && goneLabel.parent != null) refreshPlay()
    }

    private fun playerName(white: Boolean): String {
        val g = chess.game
        return when (chess.mode) {
            ChessController.Mode.LOCAL -> str(if (white) R.string.chess_white else R.string.chess_black)
            ChessController.Mode.COMPUTER ->
                if (white == g.humanWhite) str(R.string.chess_you) + " (" + str(if (white) R.string.chess_white else R.string.chess_black) + ")"
                else str(R.string.chess_computer_name, chess.level)
            ChessController.Mode.LICHESS -> {
                val info = chess.match?.info ?: return ""
                lichessName(if (white) info.white else info.black)
            }
        }
    }

    private fun lichessName(p: LichessPlayer): String =
        p.aiLevel?.let { str(R.string.chess_lichess_ai, it) } ?: (p.name + (p.rating?.let { " ($it)" } ?: ""))

    private fun row(text: String, vararg actions: View) = ctx.hbox(10) {
        addView(ctx.label(text, 17f, bold = true, lines = 0), lp(0, Ui.WRAP, 1f))
        actions.forEach { addView(it) }
    }

    // ================================================================ a new game here

    private fun buildNew(): View {
        val s = sys.settings
        fun timeLabels(list: List<Pair<Int, Int>?>) = list.map { t -> t?.let { str(R.string.chess_time_fmt, it.first, it.second) } ?: str(R.string.chess_no_clock) }
        val localTime = Choices(ctx, timeLabels(ChessPolicy.LOCAL_TIMES), s.chessTime.coerceIn(0, ChessPolicy.LOCAL_TIMES.size - 1)) { s.chessTime = it }
        val local = ctx.vbox(10) {
            addView(ctx.sectionTitle(str(R.string.chess_mode_local)))
            addView(labelled(str(R.string.chess_time), localTime))
            addView(labelled(str(R.string.chess_autoflip), Toggle(ctx, s.chessAutoFlip) { s.chessAutoFlip = it }))
            addView(ctx.pill(str(R.string.chess_start), Glyph.Kind.PLAY, primary = true) {
                chess.newLocal(ChessPolicy.LOCAL_TIMES[s.chessTime.coerceIn(0, ChessPolicy.LOCAL_TIMES.size - 1)]); window.close()
            }, lp(Ui.WRAP, Ui.WRAP))
        }

        val signedIn = chess.lichess.signedIn
        var useLichess = false
        val levelLabel = ctx.label(str(R.string.chess_level, s.chessLevel), 18f, bold = true)
        val level = ctx.slider(7, s.chessLevel.coerceIn(1, 8) - 1) { v -> s.chessLevel = v + 1; levelLabel.text = str(R.string.chess_level, v + 1) }
        val color = Choices(ctx, listOf(str(R.string.chess_white), str(R.string.chess_black), str(R.string.chess_either)), s.chessColor.coerceIn(0, 2)) { s.chessColor = it }
        val timeHere = Choices(ctx, timeLabels(ChessPolicy.LOCAL_TIMES), s.chessTime.coerceIn(0, ChessPolicy.LOCAL_TIMES.size - 1)) { s.chessTime = it }
        val timeOnline = Choices(ctx, timeLabels(ChessPolicy.ONLINE_TIMES), s.chessOnlineTime.coerceIn(0, ChessPolicy.ONLINE_TIMES.size - 1)) { s.chessOnlineTime = it }
        val timeRow = ctx.vbox()
        fun showTimes() { timeRow.removeAllViews(); timeRow.addView(labelled(str(R.string.chess_time), if (useLichess) timeOnline else timeHere)) }
        showTimes()
        val engine = Choices(ctx, listOf(str(R.string.chess_engine_here), str(R.string.chess_engine_lichess)), 0) { i ->
            if (i == 1 && !chess.lichess.signedIn) { show(2); return@Choices }
            useLichess = i == 1; showTimes()
        }
        val computer = ctx.vbox(10) {
            addView(ctx.sectionTitle(str(R.string.chess_mode_computer)))
            addView(engine)
            addView(levelLabel)
            addView(level, lp(Ui.MATCH, Ui.WRAP))
            addView(labelled(str(R.string.chess_color), color))
            addView(timeRow)
            addView(ctx.pill(str(R.string.chess_start), Glyph.Kind.PLAY, primary = true) {
                if (useLichess && signedIn) {
                    chess.newLichessComputer(s.chessLevel, s.chessColor, ChessPolicy.ONLINE_TIMES[s.chessOnlineTime.coerceIn(0, ChessPolicy.ONLINE_TIMES.size - 1)])
                } else chess.newComputer(s.chessLevel, s.chessColor, ChessPolicy.LOCAL_TIMES[s.chessTime.coerceIn(0, ChessPolicy.LOCAL_TIMES.size - 1)])
                window.close()
            }, lp(Ui.WRAP, Ui.WRAP))
        }
        val col = ctx.vbox(6) {
            addView(local)
            addView(computer, lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(10) })
        }
        return ctx.scroll(col)
    }

    private fun labelled(text: String, v: View) = ctx.hbox(12) {
        addView(ctx.label(text, 18f, lines = 0), lp(0, Ui.WRAP, 1f))
        addView(v, lp(Ui.WRAP, Ui.WRAP))
    }

    // ================================================================ Lichess

    private fun buildOnline(): View {
        val chessCom = WebCatalog.all.firstOrNull { it.id == "chess" }
        val col = ctx.vbox(8) {
            addView(ctx.label(str(R.string.chess_online_note), 16f, Ui.TEXT2, lines = 0))
            addView(onlineDyn, lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(8) })
            if (chessCom != null) {
                addView(ctx.sectionTitle(str(R.string.chess_chesscom)))
                addView(ctx.pill(str(R.string.chess_chesscom), Glyph.Kind.GLOBE) { sys.openWebApp(chessCom) }, lp(Ui.WRAP, Ui.WRAP))
                addView(ctx.label(str(R.string.chess_chesscom_note), 15f, Ui.TEXT2, lines = 0))
            }
        }
        return ctx.scroll(col)
    }

    private fun refreshOnline() {
        val l = chess.lichess
        val s = sys.settings
        onlineDyn.removeAllViews()
        noticeText(l)?.let { onlineDyn.addView(ctx.label(it, 17f, Ui.DANGER, lines = 0)) }
        if (!l.signedIn) {
            onlineDyn.addView(ctx.pill(str(R.string.chess_sign_in), Glyph.Kind.LOCK, primary = true) { signIn() }, lp(Ui.WRAP, Ui.WRAP))
            return
        }
        onlineDyn.addView(row(str(R.string.chess_signed_in, l.username ?: ""), ctx.pill(str(R.string.chess_sign_out)) { l.signOut() }))
        onlineDyn.addView(ctx.label(str(when (l.link) {
            LichessService.Link.ONLINE -> R.string.chess_link_online
            LichessService.Link.RETRYING -> R.string.chess_link_retry
            else -> R.string.chess_link_connecting
        }), 15f, if (l.link == LichessService.Link.ONLINE) Ui.OK else Ui.TEXT2))
        chess.waitingOnline?.let { id ->
            onlineDyn.addView(row(str(R.string.chess_resume), ctx.pill(str(R.string.chess_resume_btn), Glyph.Kind.PLAY, primary = true) { chess.playOnline(id); show(0) }))
        }
        for (c in l.incoming.toList()) {
            val tc = if (c.limitSec != null) str(R.string.chess_time_fmt, c.limitSec / 60, c.incrementSec ?: 0) else "∞"
            onlineDyn.addView(row(str(R.string.chess_incoming, c.challenger?.let { lichessName(it) } ?: "?", tc),
                ctx.pill(str(R.string.chess_accept), Glyph.Kind.CHECK, primary = true) { chess.accept(c); show(0) },
                ctx.pill(str(R.string.chess_decline), Glyph.Kind.CLOSE) { l.decline(c) }))
        }

        // Find an opponent.
        val times = ChessPolicy.ONLINE_TIMES.map { str(R.string.chess_time_fmt, it.first, it.second) }
        val time = { ChessPolicy.ONLINE_TIMES[s.chessOnlineTime.coerceIn(0, ChessPolicy.ONLINE_TIMES.size - 1)] }
        onlineDyn.addView(ctx.sectionTitle(str(R.string.chess_seek)))
        onlineDyn.addView(labelled(str(R.string.chess_time), Choices(ctx, times, s.chessOnlineTime.coerceIn(0, times.size - 1)) { s.chessOnlineTime = it }))
        onlineDyn.addView(labelled(str(R.string.chess_rated), Toggle(ctx, s.chessRated) { s.chessRated = it }))
        if (l.seeking) onlineDyn.addView(row(str(R.string.chess_seeking), ctx.pill(str(R.string.chess_seek_cancel), Glyph.Kind.CLOSE) { l.stopSeeking() }))
        else onlineDyn.addView(ctx.pill(str(R.string.chess_seek), Glyph.Kind.SEARCH, primary = true) { chess.seek(time(), s.chessRated) }, lp(Ui.WRAP, Ui.WRAP))

        // Challenge a friend.
        onlineDyn.addView(ctx.sectionTitle(str(R.string.chess_friend)))
        val out = l.outgoing
        if (out != null) {
            onlineDyn.addView(ctx.label(str(R.string.chess_friend_sent, out.url ?: ("lichess.org/" + out.id)), 17f, lines = 0))
            onlineDyn.addView(ctx.pill(str(R.string.chess_cancel), Glyph.Kind.CLOSE) { l.cancelChallenge() }, lp(Ui.WRAP, Ui.WRAP))
        } else {
            val box = ctx.label("", 18f, lines = 1).apply {
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = round(Ui.CARD, dp(10).toFloat())
                setOnClickListener { sys.showKeyboard(nameInput, window.panel) }
            }
            friendBox = box
            showFriend()
            onlineDyn.addView(box, lp(Ui.MATCH, Ui.WRAP))
            onlineDyn.addView(ctx.pill(str(R.string.chess_friend_send), Glyph.Kind.FORWARD, primary = true) {
                val name = friend.toString().trim()
                if (name.isNotEmpty()) { s.chessFriend = name; sys.keyboard.hide(); chess.challenge(name, time(), s.chessRated, s.chessColor) }
            }, lp(Ui.WRAP, Ui.WRAP))
        }
    }

    private fun noticeText(l: LichessService): String? = when (l.notice) {
        null -> null
        LichessService.Notice.SIGN_IN_FAILED -> str(R.string.chess_n_sign_in_failed)
        LichessService.Notice.SIGN_IN_DENIED -> str(R.string.chess_n_denied)
        LichessService.Notice.SIGNED_OUT_BY_LICHESS -> str(R.string.chess_n_signed_out)
        LichessService.Notice.NETWORK -> str(R.string.chess_n_network)
        LichessService.Notice.TOO_MANY -> str(R.string.chess_n_too_many)
        LichessService.Notice.NOT_FOUND -> str(R.string.chess_n_not_found)
        LichessService.Notice.REFUSED -> str(R.string.chess_n_refused) + (l.noticeText?.let { "\n$it" } ?: "")
        LichessService.Notice.DECLINED -> str(R.string.chess_n_declined)
    }

    /** Sign in on Lichess's own page in our browser panel; its answer comes back to us, not to another app. */
    private fun signIn() {
        val l = chess.lichess
        val w = sys.openBrowser(l.signInUrl())
        w.interceptExternal = { uri ->
            val u = uri.toString()
            if (l.isRedirect(u)) {
                l.finishSignIn(u) { ok -> if (ok) { show(2); bringToFront() } }
                w.window.close()
                true
            } else false
        }
    }

    private val nameInput = object : TextTarget {
        override fun insert(text: String) { if (friend.length < 30) friend.append(text.filter { !it.isWhitespace() }); showFriend() }
        override fun backspace() { if (friend.isNotEmpty()) friend.setLength(friend.length - 1); showFriend() }
        override fun enter() { sys.keyboard.hide() }
        override val hint get() = ctx.getString(R.string.chess_friend_hint)
    }

    private fun showFriend() {
        val b = friendBox ?: return
        b.text = if (friend.isEmpty()) str(R.string.chess_friend_hint) else friend
        b.setTextColor(if (friend.isEmpty()) Ui.TEXT2 else Ui.TEXT)
    }

    companion object {
        /** Whose turn it is, check, or how the game ended. */
        fun statusText(ctx: Context, chess: ChessController): String {
            fun str(id: Int) = ctx.getString(id)
            val g = chess.game
            return when {
                chess.mode == ChessController.Mode.LICHESS && chess.match?.game == null -> str(R.string.chess_link_connecting)
                g.result != null -> resultText(ctx, chess)
                chess.thinking -> str(R.string.chess_thinking)
                else -> {
                    val turn = when (chess.mode) {
                        ChessController.Mode.LOCAL -> str(if (g.position.whiteToMove) R.string.chess_turn_white else R.string.chess_turn_black)
                        else -> str(if (g.humanCanMove()) R.string.chess_your_turn else R.string.chess_their_turn)
                    }
                    if (g.position.inCheck()) str(R.string.chess_check) + "  " + turn else turn
                }
            }
        }

        private fun resultText(ctx: Context, chess: ChessController): String {
            fun str(id: Int, vararg a: Any) = ctx.getString(id, *a)
            val r = chess.game.result ?: return ""
            if (r.reason == Reason.ABORTED) return str(R.string.chess_aborted)
            val who = when {
                r.winnerWhite == null -> str(R.string.chess_draw_result)
                chess.mode == ChessController.Mode.LOCAL -> str(if (r.winnerWhite) R.string.chess_white_wins else R.string.chess_black_wins)
                else -> str(if (r.winnerWhite == chess.game.humanWhite) R.string.chess_you_win else R.string.chess_you_lose)
            }
            val why = str(when (r.reason) {
                Reason.CHECKMATE -> R.string.chess_r_checkmate
                Reason.STALEMATE -> R.string.chess_r_stalemate
                Reason.INSUFFICIENT_MATERIAL -> R.string.chess_r_material
                Reason.FIFTY_MOVES -> R.string.chess_r_fifty
                Reason.REPETITION -> R.string.chess_r_repetition
                Reason.RESIGN -> R.string.chess_r_resign
                Reason.TIMEOUT -> R.string.chess_r_timeout
                Reason.DRAW_AGREED -> R.string.chess_r_agreed
                else -> R.string.chess_r_other
            })
            return str(R.string.chess_result_fmt, who, why)
        }


        /** Our own icon for 3D chess: a white knight on Star OS's colours. */
        fun icon(ctx: Context, px: Int): Bitmap {
            val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.shader = LinearGradient(0f, 0f, px.toFloat(), px.toFloat(), 0xFF3A5F8F.toInt(), 0xFF1B2433.toInt(), Shader.TileMode.CLAMP)
            c.drawRoundRect(RectF(0f, 0f, px.toFloat(), px.toFloat()), px * 0.22f, px * 0.22f, p)
            val g = Glyph(Glyph.Kind.KNIGHT)
            val m = (px * 0.16f).toInt()
            g.setBounds(m, m, px - m, px - m)
            g.draw(c)
            return b
        }
    }
}
