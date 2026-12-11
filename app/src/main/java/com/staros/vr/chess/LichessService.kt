package com.staros.vr.chess

import android.content.Context
import android.os.Handler
import android.util.Log
import java.io.Closeable
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The person's Lichess account on this phone: signing in (OAuth in our browser panel), the
 * account's event stream (games starting, challenges), seeks, challenges to friends and to the
 * Lichess computer, and each game's stream. Talks only to lichess.org, and only while chess is
 * open and the person has signed in. The token stays in the app's private storage (no backup) and
 * is never logged. State lives on the UI thread; network calls run on [io].
 */
class LichessService(context: Context, private val main: Handler) {
    private val prefs = context.getSharedPreferences("lichess", Context.MODE_PRIVATE)
    @Volatile private var token: String? = prefs.getString("token", null)
    var userId: String? = prefs.getString("id", null); private set
    var username: String? = prefs.getString("username", null); private set
    val api = LichessApi({ token })
    private val auth = LichessAuth()
    private val io: ExecutorService = Executors.newFixedThreadPool(2) { r -> Thread(r, "lichess").apply { isDaemon = true } }

    val signedIn get() = token != null && userId != null

    enum class Link { OFF, CONNECTING, ONLINE, RETRYING }
    var link = Link.OFF; private set
    /** Something to tell the person (a key into the window's texts), or null. */
    var notice: Notice? = null
    enum class Notice { SIGN_IN_FAILED, SIGN_IN_DENIED, SIGNED_OUT_BY_LICHESS, NETWORK, TOO_MANY, NOT_FOUND, REFUSED, DECLINED }
    /** Lichess's own words for the last refusal, when it gave some. */
    var noticeText: String? = null

    val incoming = ArrayList<LichessChallenge>()
    var outgoing: LichessChallenge? = null; private set
    var seeking = false; private set

    /** Something changed: redraw (UI thread). */
    var onChange: (() -> Unit)? = null
    /** A game this phone can play started (or was already going when we connected). */
    var onGameStart: ((gameId: String, color: String?) -> Unit)? = null
    var onGameFinish: ((gameId: String) -> Unit)? = null

    private var events: Closeable? = null
    private var seek: Closeable? = null
    private var seekArgs: Triple<Int, Int, Boolean>? = null
    private var wanted = false
    private var retryMs = 2000L
    private val reconnect = Runnable { if (wanted) openEvents() }

    // ---------------------------------------------------------------- signing in

    /** The Lichess page to sign in on (opened in our browser panel). */
    fun signInUrl(): String = auth.start()

    fun isRedirect(url: String) = auth.isRedirect(url)

    /** The sign-in page sent us back: finish signing in. */
    fun finishSignIn(url: String, done: (Boolean) -> Unit) {
        val o = auth.read(url)
        val code = o.code
        if (code == null) {
            say(if (o.denied) Notice.SIGN_IN_DENIED else Notice.SIGN_IN_FAILED)
            done(false); return
        }
        io.execute {
            try {
                val t = auth.token(code, api)
                val (id, name) = LichessApi({ t }).account()
                ui {
                    token = t; userId = id.lowercase(); username = name
                    prefs.edit().putString("token", t).putString("id", userId).putString("username", name).apply()
                    notice = null
                    if (wanted) openEvents()
                    changed(); done(true)
                }
            } catch (e: IOException) {
                Log.w(TAG, "sign-in failed: ${e.javaClass.simpleName}")
                ui { say(Notice.SIGN_IN_FAILED); done(false) }
            }
        }
    }

    fun signOut() {
        val t = token
        forget()
        // Tell Lichess to forget the token too.
        if (t != null) io.execute { try { LichessApi({ t }).revoke() } catch (_: IOException) {} }
        changed()
    }

    private fun forget() {
        token = null; userId = null; username = null
        prefs.edit().clear().apply()
        closeAll()
        incoming.clear(); outgoing = null
    }

    // ---------------------------------------------------------------- the account's events

    /** Chess is open: listen for games and challenges (when signed in). */
    fun start() {
        wanted = true
        if (signedIn && events == null) openEvents()
    }

    /** Chess closed: no more network. */
    fun stop() {
        wanted = false
        closeAll()
        changed()
    }

    private fun closeAll() {
        main.removeCallbacks(reconnect)
        events?.close(); events = null
        seek?.close(); seek = null; seeking = false; seekArgs = null
        link = Link.OFF
    }

    private fun openEvents() {
        if (!signedIn) return
        main.removeCallbacks(reconnect)
        events?.close()
        link = Link.CONNECTING
        changed()
        var first = true
        events = api.events(onLine = { line ->
            val e = LichessJson.event(line)
            ui {
                if (first) { first = false; link = Link.ONLINE; retryMs = 2000L }
                if (e != null) onEvent(e)
                changed()
            }
        }, onEnd = { err -> ui { eventsEnded(err) } })
        // The stream sends nothing until something happens: count an open connection as online.
        main.postDelayed({ if (link == Link.CONNECTING && events != null) { link = Link.ONLINE; changed() } }, 3000)
    }

    private fun eventsEnded(err: Throwable?) {
        events = null
        if (!wanted) return
        val code = (err as? LichessApi.HttpError)?.code
        if (code == 401) { forget(); say(Notice.SIGNED_OUT_BY_LICHESS); return }
        // 429: Lichess asks to wait a full minute.
        val wait = if (code == 429) 60_000L else retryMs
        if (code == 429) say(Notice.TOO_MANY) else if (err != null) notice = Notice.NETWORK
        retryMs = (retryMs * 2).coerceAtMost(60_000L)
        link = Link.RETRYING
        main.postDelayed(reconnect, wait)
        changed()
    }

    private fun onEvent(e: LichessEvent) {
        when (e) {
            is LichessEvent.GameStart -> {
                // A game began: the seek or challenge that made it is done.
                stopSeeking()
                outgoing = null
                if (e.boardCompatible) onGameStart?.invoke(e.gameId, e.color)
            }
            is LichessEvent.GameFinish -> onGameFinish?.invoke(e.gameId)
            is LichessEvent.Challenge -> {
                val c = e.challenge
                val mine = c.challenger?.id?.lowercase() == userId
                if (c.direction == "out" || mine) outgoing = c
                else if (incoming.none { it.id == c.id }) incoming.add(c)
            }
            is LichessEvent.ChallengeGone -> {
                incoming.removeAll { it.id == e.id }
                if (outgoing?.id == e.id) {
                    outgoing = null
                    if (e.declined) say(Notice.DECLINED)
                }
            }
        }
    }

    // ---------------------------------------------------------------- finding a game

    /** A public seek (rapid or classical): stays open until someone takes it. */
    fun seek(minutes: Int, incrementSec: Int, rated: Boolean) {
        if (!signedIn) return
        stopSeeking()
        seekArgs = Triple(minutes, incrementSec, rated)
        seeking = true
        openSeek()
        changed()
    }

    private fun openSeek() {
        val (m, i, r) = seekArgs ?: return
        var mine: Closeable? = null
        val s = api.seek(m, i, r) { err ->
            ui {
                if (!seeking || seek !== mine) return@ui
                seek = null
                // A quiet connection timing out is not the end: seek again.
                if (err is SocketTimeoutException) { openSeek(); return@ui }
                // Closed by Lichess: usually someone took it and the game is about to start on the
                // event stream. Seek again only if no game came (never two games at once).
                if (err == null) {
                    main.postDelayed({ if (seeking && seek == null) openSeek() }, 6000)
                    return@ui
                }
                seeking = false; seekArgs = null
                fail(err)
                changed()
            }
        }
        mine = s
        seek = s
    }

    fun stopSeeking() {
        seekArgs = null
        seek?.close(); seek = null
        if (seeking) { seeking = false; changed() }
    }

    /** Challenges a friend by their Lichess name; they get it on Lichess, or open its link. */
    fun challenge(name: String, minutes: Int, incrementSec: Int, rated: Boolean, color: String) {
        if (!signedIn || name.isBlank()) return
        io.execute {
            try {
                val c = api.challenge(name, minutes * 60, incrementSec, rated, color)
                ui { outgoing = c; notice = null; changed() }
            } catch (e: IOException) { ui { fail(e) } }
        }
    }

    fun cancelChallenge() {
        val c = outgoing ?: return
        outgoing = null
        changed()
        io.execute { try { api.cancel(c.id) } catch (_: IOException) {} }
    }

    /** A game against the Lichess computer; it starts on the event stream. */
    fun playComputer(level: Int, minutes: Int, incrementSec: Int, color: String) {
        if (!signedIn) return
        io.execute {
            try { api.challengeAi(level, minutes * 60, incrementSec, color) }
            catch (e: IOException) { ui { fail(e) } }
        }
    }

    fun accept(c: LichessChallenge) {
        incoming.removeAll { it.id == c.id }
        changed()
        io.execute { try { api.accept(c.id) } catch (e: IOException) { ui { fail(e) } } }
    }

    fun decline(c: LichessChallenge) {
        incoming.removeAll { it.id == c.id }
        changed()
        io.execute { try { api.decline(c.id) } catch (_: IOException) {} }
    }

    /** A game's moves as they happen; [onEnd] when the stream stops (not after [Closeable.close]). */
    fun watch(gameId: String, onEvent: (LichessGameEvent) -> Unit, onEnd: (Throwable?) -> Unit): Closeable =
        api.game(gameId, onLine = { line -> LichessJson.gameEvent(line)?.let { e -> ui { onEvent(e) } } },
            onEnd = { err -> ui { onEnd(err) } })

    /** The calls a match makes, run here. */
    val moves: LichessMoves = object : LichessMoves {
        override fun move(gameId: String, uci: String) = api.move(gameId, uci)
        override fun resign(gameId: String) = api.resign(gameId)
        override fun abort(gameId: String) = api.abort(gameId)
        override fun draw(gameId: String, yes: Boolean) = api.draw(gameId, yes)
        override fun claimVictory(gameId: String) = api.claimVictory(gameId)
    }

    fun background(block: () -> Unit) = io.execute(block)

    // ---------------------------------------------------------------- helpers

    private fun fail(e: Throwable?) {
        val http = e as? LichessApi.HttpError
        noticeText = http?.let { LichessJson.error(it.body) }
        say(when (http?.code) {
            null -> Notice.NETWORK
            401 -> { forget(); Notice.SIGNED_OUT_BY_LICHESS }
            404 -> Notice.NOT_FOUND
            429 -> Notice.TOO_MANY
            else -> Notice.REFUSED
        })
    }

    private fun say(n: Notice) { notice = n; if (n != Notice.REFUSED) noticeText = null; changed() }

    private fun changed() = onChange?.invoke()

    fun ui(block: () -> Unit) { main.post(block) }

    fun release() { stop(); io.shutdownNow() }

    companion object { private const val TAG = "Lichess" }
}
