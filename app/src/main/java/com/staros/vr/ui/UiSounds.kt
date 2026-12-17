package com.staros.vr.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Star OS's own interface sounds: a soft tick for clicks, two short chimes for windows opening
 * and closing, and the chess board's knocks and chimes. Made here from sine waves (no sound files from anyone), written once to the app's
 * cache as WAV for SoundPool.
 */
class UiSounds(context: Context) {
    private val pool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        .build()
    private val loaded = HashSet<Int>()
    private val click: Int
    private val open: Int
    private val close: Int
    private val chessMove: Int
    private val chessCapture: Int
    private val chessCheck: Int
    private val chessEnd: Int
    private val chessNo: Int
    private val punch: Int
    private val slash: Int
    @Volatile var enabled = true

    init {
        pool.setOnLoadCompleteListener { _, id, status -> if (status == 0) synchronized(loaded) { loaded.add(id) } }
        val dir = File(context.cacheDir, "sounds").apply { mkdirs() }
        click = load(dir, "click_v1", tone(listOf(Note(2100f, 0f, 0.028f, 0.5f), Note(1050f, 0f, 0.028f, 0.25f))))
        open = load(dir, "open_v1", tone(listOf(Note(880f, 0f, 0.09f, 0.35f), Note(1320f, 0.045f, 0.11f, 0.35f))))
        close = load(dir, "close_v1", tone(listOf(Note(1320f, 0f, 0.08f, 0.3f), Note(880f, 0.04f, 0.10f, 0.3f))))
        // A piece set down: a short low knock with a little wood in it; a capture knocks twice.
        chessMove = load(dir, "chess_move_v1", tone(listOf(Note(310f, 0f, 0.06f, 0.55f), Note(620f, 0f, 0.035f, 0.3f), Note(1900f, 0f, 0.01f, 0.12f))))
        chessCapture = load(dir, "chess_capture_v1", tone(listOf(Note(290f, 0f, 0.06f, 0.5f), Note(580f, 0f, 0.03f, 0.25f),
            Note(350f, 0.07f, 0.07f, 0.55f), Note(700f, 0.07f, 0.035f, 0.3f))))
        chessCheck = load(dir, "chess_check_v1", tone(listOf(Note(988f, 0f, 0.12f, 0.28f), Note(1480f, 0.06f, 0.16f, 0.28f))))
        chessEnd = load(dir, "chess_end_v1", tone(listOf(Note(523f, 0f, 0.25f, 0.28f), Note(659f, 0.12f, 0.25f, 0.28f), Note(784f, 0.24f, 0.4f, 0.28f))))
        chessNo = load(dir, "chess_no_v1", tone(listOf(Note(220f, 0f, 0.09f, 0.35f), Note(196f, 0.08f, 0.12f, 0.35f))))
        // A hit on the robot: a deep thud with a knock on top.
        // The blade through the robot's neck: a bright ring of steel over a heavy cut.
        slash = load(dir, "slash_v1", tone(listOf(Note(2600f, 0f, 0.05f, 0.22f), Note(1700f, 0.01f, 0.12f, 0.2f), Note(110f, 0f, 0.18f, 0.75f),
            Note(70f, 0.03f, 0.22f, 0.6f))))
        punch = load(dir, "punch_v1", tone(listOf(Note(95f, 0f, 0.16f, 0.8f), Note(62f, 0f, 0.2f, 0.6f), Note(240f, 0f, 0.05f, 0.35f),
            Note(1300f, 0f, 0.012f, 0.18f))))
    }

    fun click() = play(click, 0.35f)
    fun open() = play(open, 0.3f)
    fun close() = play(close, 0.25f)
    fun chessMove() = play(chessMove, 0.6f)
    fun chessCapture() = play(chessCapture, 0.6f)
    fun chessCheck() = play(chessCheck, 0.4f)
    fun chessEnd() = play(chessEnd, 0.4f)
    fun chessIllegal() = play(chessNo, 0.35f)
    /** A hit on the robot, louder the harder it was ([speed] m/s). */
    fun punch(speed: Float) = play(punch, (0.35f + speed * 0.18f).coerceAtMost(0.95f))
    fun slash() = play(slash, 0.9f)

    fun release() = pool.release()

    private fun play(id: Int, volume: Float) {
        if (!enabled || id == 0 || synchronized(loaded) { id !in loaded }) return
        pool.play(id, volume, volume, 1, 0, 1f)
    }

    private fun load(dir: File, name: String, pcm: ShortArray): Int = try {
        val f = File(dir, "$name.wav")
        if (!f.exists()) {
            val tmp = File(dir, "$name.tmp")
            FileOutputStream(tmp).use { it.write(wav(pcm)) }
            tmp.renameTo(f)
        }
        pool.load(f.path, 1)
    } catch (t: Throwable) {
        Log.w("UiSounds", "sound $name", t); 0
    }

    private class Note(val hz: Float, val start: Float, val length: Float, val gain: Float)

    /** Sine notes with a quick attack and a soft exponential fade. */
    private fun tone(notes: List<Note>): ShortArray {
        val end = notes.maxOf { it.start + it.length }
        val out = FloatArray((end * RATE).toInt() + 1)
        for (n in notes) {
            val from = (n.start * RATE).toInt()
            val len = (n.length * RATE).toInt()
            for (i in 0 until len) {
                val t = i.toFloat() / RATE
                val attack = (t / 0.003f).coerceAtMost(1f)
                val env = attack * exp(-t / (n.length * 0.3f))
                out[from + i] += n.gain * env * sin(2 * PI * n.hz * t).toFloat()
            }
        }
        return ShortArray(out.size) { (out[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() }
    }

    private fun wav(pcm: ShortArray): ByteArray {
        val data = pcm.size * 2
        val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(data)
        for (s in pcm) b.putShort(s)
        return b.array()
    }

    companion object {
        const val RATE = 44100
    }
}
