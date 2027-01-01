package com.staros.vr.input

import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import kotlin.math.roundToInt

/**
 * A short recording of how the hands move, made only when the person asks for it in the settings, to send to whoever
 * is fixing their hand tracking: numbers only (where the camera saw each joint, and where the hand was drawn), never a
 * picture. Text, so it can be read before it is sent. It stays on the phone.
 *
 * Lines: `P` a camera picture (when taken, when read, the view, the head), `H` a hand the reader found in it,
 * `D` a drawn frame and the head, `S` a hand drawn in it. Times are in tenths of a millisecond from the start.
 */
class HandRecorder(private val startNs: Long, header: String, private val seconds: Float = SECONDS) {
    private val out = StringBuilder(1 shl 20).append("star-os hands 1\n").append(header.replace('\n', ' ')).append('\n')
    private var closed = false
    var pictures = 0; private set
    var handsRead = 0; private set

    fun left(nowNs: Long): Float = (seconds - (nowNs - startNs) / 1e9f).coerceAtLeast(0f)
    fun over(nowNs: Long) = left(nowNs) <= 0f

    private fun t(ns: Long) = (ns - startNs) / 100_000L
    private fun StringBuilder.n(v: Float, scale: Float): StringBuilder {
        append(' ')
        return if (v.isFinite()) append((v * scale).roundToInt()) else append('x')
    }
    private fun StringBuilder.pose(q: Quat, p: Vec3) = n(q.x, 1e4f).n(q.y, 1e4f).n(q.z, 1e4f).n(q.w, 1e4f).n(p.x, 1e4f).n(p.y, 1e4f).n(p.z, 1e4f)

    /** A camera picture was read: [hands] hands follow with [hand]. */
    @Synchronized fun picture(takenNs: Long, readNs: Long, hFov: Float, vFov: Float, q: Quat, p: Vec3, hands: Int) {
        if (closed || over(readNs)) return
        pictures++
        out.append("P ").append(t(takenNs)).append(' ').append(t(readNs)).n(hFov, 1e4f).n(vFov, 1e4f).pose(q, p).append(' ').append(hands).append('\n')
    }

    /** One hand of that picture as the reader gave it: joints in the picture (x, y) and in metres (x, y, z). */
    @Synchronized fun hand(right: Boolean, score: Float, image: FloatArray, metric: FloatArray) {
        if (closed || pictures == 0) return
        handsRead++
        out.append("H ").append(if (right) 'R' else 'L').n(score, 100f)
        for (v in image) out.n(v, 1e4f)
        for (v in metric) out.n(v, 1e4f)
        out.append('\n')
    }

    /** A frame was drawn with these hands. */
    @Synchronized fun drawn(nowNs: Long, q: Quat, p: Vec3, hands: List<HandPose>) {
        if (closed || over(nowNs)) return
        out.append("D ").append(t(nowNs)).pose(q, p).append('\n')
        for (h in hands) {
            out.append("S ").append(if (h.right) 'R' else 'L').n(h.alpha, 100f)
            for (i in DRAWN) { val v = h.points[i]; out.n(v.x, 1e4f).n(v.y, 1e4f).n(v.z, 1e4f) }
            out.append('\n')
        }
    }

    /** The whole recording; nothing is added after this. */
    @Synchronized fun finish(): String { closed = true; return out.toString() }

    companion object {
        const val SECONDS = 20f
        /** Of a drawn hand: the wrist, the thumb's and index's knuckles, the middle and little knuckles, the five tips. */
        val DRAWN = intArrayOf(0, 2, 5, 6, 9, 17, 4, 8, 12, 16, 20)
    }
}
