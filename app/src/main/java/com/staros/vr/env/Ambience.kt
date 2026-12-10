package com.staros.vr.env

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Background sound made on the phone (no audio files): rain with thunder, a forest stream with
 * birds, or wind. Also drives the lightning flash the renderer shows a moment before each thunder.
 */
class Ambience {
    enum class Kind { NONE, RAIN, STREAM, WIND }

    @Volatile var kind = Kind.NONE
    @Volatile var volume = 0.6f
    @Volatile private var running = false
    private var thread: Thread? = null

    /** Lightning brightness 0..1 for the sky, read by the renderer each frame. */
    @Volatile var flash = 0f
        private set

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "StarAmbience").apply { priority = Thread.NORM_PRIORITY; start() }
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
        flash = 0f
    }

    private fun loop() {
        val rate = 22050
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(maxOf(minBuf, 8192))
                .setTransferMode(AudioTrack.MODE_STREAM).build()
        } catch (t: Throwable) { running = false; return }
        track.play()
        val synth = Synth(rate)
        val frames = 1024
        val buf = ShortArray(frames * 2)
        var gain = 0f
        while (running) {
            val k = kind
            val target = if (k == Kind.NONE) 0f else volume
            synth.render(k, buf, frames, gain, target)
            gain = target
            flash = synth.flashLevel()
            if (track.write(buf, 0, buf.size) < 0) break
        }
        try { track.stop() } catch (_: Throwable) {}
        track.release()
    }

    /** All the sound generation; plain math so it can be unit-tested. */
    class Synth(private val rate: Int, seed: Int = 1) {
        private val rnd = Random(seed)
        private var t = 0L
        private val lpL = FloatArray(4); private val lpR = FloatArray(4)
        private var brown = 0f
        private var rumbleLp = 0f
        // drops
        private val dropPhase = FloatArray(6); private val dropFreq = FloatArray(6)
        private val dropAmp = FloatArray(6); private val dropPan = FloatArray(6)
        // thunder
        private var nextLightning = (rate * (8 + rnd.nextInt(20))).toLong()
        private var flashAt = -1L
        private var thunderAt = -1L
        private var thunderStrength = 0f
        private var thunderLen = 1f
        // birds
        private var birdAt = (rate * 3).toLong()
        private var birdLeft = 0
        private var birdPhase = 0f
        private var birdF0 = 3000f
        private var birdPan = 0.5f
        private var birdNote = 0
        private var birdNotes = 0
        private var lastKind = Kind.NONE

        private fun white() = rnd.nextFloat() * 2f - 1f

        fun flashLevel(): Float {
            if (flashAt < 0) return 0f
            val dt = (t - flashAt).toFloat() / rate
            if (dt < 0f || dt > 0.6f) return 0f
            // two quick flickers
            val a = exp(-dt * 9f)
            val flicker = if (dt in 0.09f..0.14f) 0.3f else 1f
            return (a * flicker).coerceIn(0f, 1f)
        }

        fun render(kind: Kind, out: ShortArray, frames: Int, gainFrom: Float, gainTo: Float) {
            if (kind != lastKind) { lastKind = kind; flashAt = -1; thunderAt = -1 }
            for (i in 0 until frames) {
                val g = gainFrom + (gainTo - gainFrom) * i / frames
                var l = 0f; var r = 0f
                when (kind) {
                    Kind.RAIN -> { val s = rain(); l = s.first; r = s.second }
                    Kind.STREAM -> { val s = stream(); l = s.first; r = s.second }
                    Kind.WIND -> { val s = wind(); l = s.first; r = s.second }
                    Kind.NONE -> {}
                }
                out[i * 2] = (softClip(l * g) * 32000f).toInt().toShort()
                out[i * 2 + 1] = (softClip(r * g) * 32000f).toInt().toShort()
                t++
            }
        }

        private fun softClip(x: Float) = if (x > 1f) 1f else if (x < -1f) -1f else x - x * x * x / 6f

        private fun onePole(state: FloatArray, idx: Int, x: Float, a: Float): Float {
            state[idx] += a * (x - state[idx]); return state[idx]
        }

        private fun rain(): Pair<Float, Float> {
            // Steady hiss: band-limited noise per ear.
            val nl = white(); val nr = white()
            val hl = onePole(lpL, 0, nl, 0.45f) - onePole(lpL, 1, nl, 0.02f)
            val hr = onePole(lpR, 0, nr, 0.45f) - onePole(lpR, 1, nr, 0.02f)
            val swell = 0.85f + 0.15f * sin(2f * PI.toFloat() * t / (rate * 7.3f))
            var l = hl * 0.30f * swell; var r = hr * 0.30f * swell
            // Single drops hitting leaves.
            if (rnd.nextFloat() < 40f / rate) {
                val k = rnd.nextInt(dropAmp.size)
                dropAmp[k] = 0.10f + rnd.nextFloat() * 0.18f; dropFreq[k] = 1800f + rnd.nextFloat() * 3500f
                dropPhase[k] = 0f; dropPan[k] = rnd.nextFloat()
            }
            for (k in dropAmp.indices) if (dropAmp[k] > 0.001f) {
                dropPhase[k] += dropFreq[k] / rate
                val s = sin(2f * PI.toFloat() * dropPhase[k]) * dropAmp[k]
                dropAmp[k] *= 0.9965f; dropFreq[k] *= 0.99985f
                l += s * (1f - dropPan[k]); r += s * dropPan[k]
            }
            // Lightning, then thunder a little later.
            if (t >= nextLightning) {
                flashAt = t
                val near = rnd.nextFloat()
                thunderAt = t + (rate * (0.4f + (1f - near) * 2.6f)).toLong()
                thunderStrength = 0.55f + near * 0.6f
                thunderLen = 3.5f + rnd.nextFloat() * 3f
                nextLightning = t + (rate * (22 + rnd.nextInt(45))).toLong()
            }
            if (thunderAt in 0..t) {
                val dt = (t - thunderAt).toFloat() / rate
                if (dt > thunderLen + 1f) thunderAt = -1 else {
                    brown = (brown + white() * 0.06f) * 0.998f
                    rumbleLp += 0.03f * (brown - rumbleLp)
                    val env = (dt / 0.06f).coerceAtMost(1f) * exp(-dt * 4.5f / thunderLen) *
                        (0.75f + 0.25f * sin(2f * PI.toFloat() * dt * 1.7f))
                    val crack = if (dt < 0.25f) white() * 0.25f * exp(-dt * 18f) * thunderStrength else 0f
                    val s = (rumbleLp * 5.5f * thunderStrength + crack) * env
                    l += s; r += s * 0.92f
                }
            }
            return Pair(l, r)
        }

        private fun stream(): Pair<Float, Float> {
            val nl = white(); val nr = white()
            val bub = 0.6f + 0.4f * sin(2f * PI.toFloat() * t / (rate * 0.37f)) * sin(2f * PI.toFloat() * t / (rate * 1.9f))
            val bl = onePole(lpL, 0, nl, 0.18f) - onePole(lpL, 1, nl, 0.04f)
            val br = onePole(lpR, 0, nr, 0.18f) - onePole(lpR, 1, nr, 0.04f)
            var l = bl * 0.35f * bub; var r = br * 0.35f * (1.2f - bub * 0.4f)
            // Birds: a few chirps now and then.
            if (birdLeft <= 0 && t >= birdAt) {
                birdNotes = 2 + rnd.nextInt(5); birdNote = 0
                birdF0 = 2400f + rnd.nextFloat() * 2600f; birdPan = rnd.nextFloat()
                birdLeft = (rate * 0.09f).toInt()
                birdAt = t + (rate * (3 + rnd.nextInt(8))).toLong()
            }
            if (birdLeft > 0) {
                val n = (rate * 0.09f)
                val p = 1f - birdLeft / n
                val f = birdF0 * (1f + 0.35f * sin(PI.toFloat() * p))
                birdPhase += f / rate
                val env = sin(PI.toFloat() * p)
                val s = sin(2f * PI.toFloat() * birdPhase) * env * 0.08f
                l += s * (1f - birdPan); r += s * birdPan
                birdLeft--
                if (birdLeft == 0 && ++birdNote < birdNotes) {
                    birdLeft = (rate * (0.05f + rnd.nextFloat() * 0.07f)).toInt()
                    birdF0 *= 0.9f + rnd.nextFloat() * 0.25f
                }
            }
            return Pair(l, r)
        }

        private fun wind(): Pair<Float, Float> {
            val gust = 0.55f + 0.45f * sin(2f * PI.toFloat() * t / (rate * 9.1f)) * sin(2f * PI.toFloat() * t / (rate * 3.7f))
            val a = 0.008f + 0.03f * gust
            val l = onePole(lpL, 2, white(), a) * 2.6f * gust
            val r = onePole(lpR, 2, white(), a) * 2.6f * gust
            return Pair(l, r)
        }

        /** For tests: seconds until the next lightning. */
        fun secondsToLightning() = (nextLightning - t).toFloat() / rate
    }
}
