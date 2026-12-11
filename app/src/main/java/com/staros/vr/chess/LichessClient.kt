package com.staros.vr.chess

import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Lichess sign-in with OAuth 2 and PKCE, the way Lichess asks third-party boards to do it: the
 * person signs in on lichess.org's own page (in our browser panel), approves what we may do, and
 * Lichess hands back a token. We never see the password. No client secret exists or is needed.
 * Docs: https://lichess.org/api#tag/OAuth
 */
class LichessAuth(private val base: String = LichessApi.BASE) {
    private var verifier: String? = null
    private var state: String? = null

    /** Opens a new sign-in: the page to show. */
    fun start(): String {
        val v = randomToken(48)
        val s = randomToken(16)
        verifier = v; state = s
        return "$base/oauth?response_type=code" +
            "&client_id=" + enc(CLIENT_ID) +
            "&redirect_uri=" + enc(REDIRECT) +
            "&code_challenge_method=S256" +
            "&code_challenge=" + challengeOf(v) +
            "&scope=" + enc(SCOPES) +
            "&state=" + s
    }

    /** Is this the address Lichess sends the browser back to? */
    fun isRedirect(url: String) = url.startsWith(REDIRECT)

    /**
     * The address Lichess sent the browser back to: the code to trade for a token, or why not
     * ([Outcome.denied] when the person said no, [Outcome.error] for anything else).
     */
    fun read(url: String): Outcome {
        val q = url.substringAfter('?', "").split('&').mapNotNull {
            val k = it.substringBefore('='); val v = it.substringAfter('=', "")
            if (k.isEmpty()) null else k to java.net.URLDecoder.decode(v, "UTF-8")
        }.toMap()
        if (state == null || q["state"] != state) return Outcome(null, false, "state")
        q["error"]?.let { return Outcome(null, it == "access_denied", it) }
        val code = q["code"] ?: return Outcome(null, false, "no code")
        return Outcome(code, false, null)
    }

    data class Outcome(val code: String?, val denied: Boolean, val error: String?)

    /** Trades the code for a token (network: call off the main thread). */
    fun token(code: String, api: LichessApi): String {
        val v = verifier ?: throw IOException("no sign-in in progress")
        val body = api.post("/api/token", mapOf(
            "grant_type" to "authorization_code",
            "code" to code,
            "code_verifier" to v,
            "redirect_uri" to REDIRECT,
            "client_id" to CLIENT_ID,
        ), auth = false)
        verifier = null; state = null
        return LichessJson.accessToken(body) ?: throw IOException("no token")
    }

    companion object {
        const val CLIENT_ID = "star-os"
        /** Never loaded: the browser panel catches it before it would leave the phone. */
        const val REDIRECT = "com.staros.vr://lichess-auth"
        /** Play games on the Board API, see and send challenges. Nothing else (no email, no messages). */
        const val SCOPES = "board:play challenge:read challenge:write"

        private val random = SecureRandom()

        fun randomToken(bytes: Int): String {
            val b = ByteArray(bytes); random.nextBytes(b)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(b)
        }

        /** RFC 7636 S256: base64url(sha256(verifier)), no padding. */
        fun challengeOf(verifier: String): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    }
}

/**
 * The Lichess Board API over plain HTTPS. Blocking calls: use off the main thread. The token is
 * sent only to lichess.org and never written to the log.
 */
class LichessApi(private val token: () -> String?, private val base: String = BASE) {

    class HttpError(val code: Int, val body: String) : IOException("HTTP $code")

    fun get(path: String): String = call("GET", path, null, true)

    fun post(path: String, form: Map<String, String> = emptyMap(), auth: Boolean = true): String = call("POST", path, form, auth)

    fun delete(path: String): String = call("DELETE", path, null, true)

    fun account(): Pair<String, String> = LichessJson.account(get("/api/account")) ?: throw IOException("account")

    /** Signs out on Lichess too (the token stops working). */
    fun revoke() { delete("/api/token") }

    fun move(gameId: String, uci: String, offeringDraw: Boolean = false) {
        post("/api/board/game/$gameId/move/$uci" + if (offeringDraw) "?offeringDraw=true" else "")
    }
    fun resign(gameId: String) { post("/api/board/game/$gameId/resign") }
    fun abort(gameId: String) { post("/api/board/game/$gameId/abort") }
    /** Offer or accept a draw (yes), or decline one (no). */
    fun draw(gameId: String, yes: Boolean) { post("/api/board/game/$gameId/draw/${if (yes) "yes" else "no"}") }
    /** When the opponent has left and Lichess allows it. */
    fun claimVictory(gameId: String) { post("/api/board/game/$gameId/claim-victory") }

    /** A game against the Lichess computer (level 1–8); returns the game's id. */
    fun challengeAi(level: Int, limitSec: Int, incrementSec: Int, color: String): String =
        LichessJson.createdGameId(post("/api/challenge/ai", mapOf(
            "level" to level.coerceIn(1, 8).toString(),
            "clock.limit" to limitSec.toString(),
            "clock.increment" to incrementSec.toString(),
            "color" to color,
            "variant" to "standard",
        ))) ?: throw IOException("no game")

    /** Challenges a friend by username; they accept on Lichess or from the challenge's link. */
    fun challenge(username: String, limitSec: Int, incrementSec: Int, rated: Boolean, color: String): LichessChallenge =
        LichessJson.createdChallenge(post("/api/challenge/" + URLEncoder.encode(username.trim(), "UTF-8"), mapOf(
            "rated" to rated.toString(),
            "clock.limit" to limitSec.toString(),
            "clock.increment" to incrementSec.toString(),
            "color" to color,
            "variant" to "standard",
        ))) ?: throw IOException("no challenge")

    fun accept(challengeId: String) { post("/api/challenge/$challengeId/accept") }
    fun decline(challengeId: String) { post("/api/challenge/$challengeId/decline", mapOf("reason" to "generic")) }
    fun cancel(challengeId: String) { post("/api/challenge/$challengeId/cancel") }

    /** The account's events (games starting and ending, challenges). */
    fun events(onLine: (String) -> Unit, onEnd: (Throwable?) -> Unit): Stream =
        Stream("GET", "/api/stream/event", null, onLine, onEnd).also { it.start() }

    /** One game's moves and clocks, as they happen. */
    fun game(gameId: String, onLine: (String) -> Unit, onEnd: (Throwable?) -> Unit): Stream =
        Stream("GET", "/api/board/game/stream/$gameId", null, onLine, onEnd).also { it.start() }

    /**
     * A public seek: Lichess keeps it while this connection stays open, and closes it when someone
     * accepts (the game then starts on the event stream). Real-time seeks on the Board API are rapid
     * or classical.
     */
    fun seek(minutes: Int, incrementSec: Int, rated: Boolean, onEnd: (Throwable?) -> Unit): Stream =
        Stream("POST", "/api/board/seek", mapOf(
            "rated" to rated.toString(),
            "time" to minutes.toString(),
            "increment" to incrementSec.toString(),
            "variant" to "standard",
            "color" to "random",
        ), {}, onEnd).also { it.start() }

    /** A long-lived request read line by line on its own thread; [close] ends it quietly. */
    inner class Stream internal constructor(
        private val method: String,
        private val path: String,
        private val form: Map<String, String>?,
        private val onLine: (String) -> Unit,
        private val onEnd: (Throwable?) -> Unit,
    ) : Closeable {
        @Volatile private var closed = false
        @Volatile private var conn: HttpURLConnection? = null
        private val thread = Thread({ run() }, "lichess-stream")

        internal fun start() { thread.isDaemon = true; thread.start() }

        val isOpen get() = !closed && thread.isAlive

        private fun run() {
            var error: Throwable? = null
            try {
                val c = open(method, path, form, true, streaming = true)
                conn = c
                if (closed) return
                val code = c.responseCode
                if (code !in 200..299) throw HttpError(code, readBody(c, error = true))
                BufferedReader(InputStreamReader(c.inputStream, Charsets.UTF_8)).use { r ->
                    while (!closed) {
                        val line = r.readLine() ?: break
                        if (line.isNotBlank()) onLine(line)
                    }
                }
            } catch (t: Throwable) {
                error = t
            } finally {
                conn?.disconnect()
                if (!closed) onEnd(error)
                closed = true
            }
        }

        override fun close() {
            closed = true
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun call(method: String, path: String, form: Map<String, String>?, auth: Boolean): String {
        val c = open(method, path, form, auth, streaming = false)
        try {
            val code = c.responseCode
            val body = readBody(c, error = code !in 200..299)
            if (code !in 200..299) throw HttpError(code, body)
            return body
        } finally {
            c.disconnect()
        }
    }

    private fun open(method: String, path: String, form: Map<String, String>?, auth: Boolean, streaming: Boolean): HttpURLConnection {
        val c = URL(base + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 15_000
        // Streams send a keep-alive line every few seconds; a long silence means the link is gone.
        c.readTimeout = if (streaming) 30_000 else 20_000
        c.instanceFollowRedirects = false
        c.setRequestProperty("User-Agent", "StarOS")
        c.setRequestProperty("Accept", if (streaming) "application/x-ndjson" else "application/json")
        if (auth) token()?.let { c.setRequestProperty("Authorization", "Bearer $it") }
        if (form != null || method == "POST") {
            val body = (form ?: emptyMap()).entries.joinToString("&") {
                URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
            }.toByteArray(Charsets.UTF_8)
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
        }
        return c
    }

    private fun readBody(c: HttpURLConnection, error: Boolean): String {
        val s = (if (error) c.errorStream else c.inputStream) ?: return ""
        return s.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = input.read(buf); if (n < 0) break
                total += n; if (total > 1_000_000) break
                out.write(buf, 0, n)
            }
            out.toString("UTF-8")
        }
    }

    companion object {
        const val BASE = "https://lichess.org"
    }
}
