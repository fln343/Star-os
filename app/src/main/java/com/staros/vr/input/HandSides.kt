package com.staros.vr.input

import com.staros.vr.vr.Vec3

/**
 * Which side (left or right pointer, and drawn hand) each hand the camera finds goes to. A hand stays the hand it
 * was: one found close to where a hand was a moment ago is that hand, whatever name the camera gives it (moving
 * fast, it sometimes calls the right hand "left", which drew a second hand for a moment). The same hand found twice
 * is drawn once. A hand found away from both is new and goes by its name.
 */
object HandSides {
    const val LEFT = 0
    const val RIGHT = 1
    const val DROP = -1
    /** Two hands closer than this (palm middles, metres) are one hand found twice. */
    const val SAME_M = 0.06f
    /** A hand this close to where a hand was is that hand. */
    const val NEAR_M = 0.14f

    /** One hand alone in view, one moment to the next, is the same hand within this. */
    const val LONE_M = 0.30f

    /**
     * How far apart two places of a hand are, as the camera at [eye] can tell: across its view it sees well, but how
     * far away a hand is it only guesses, and the guess swings by a third from picture to picture.
     */
    fun apart(a: Vec3, b: Vec3, eye: Vec3?): Float {
        val d = a - b
        if (eye == null) return d.length()
        val way = (a + b) * 0.5f - eye; val far = way.length()
        if (far < 0.05f) return d.length()
        val along = d.dot(way) / far; val across2 = d.dot(d) - along * along
        return kotlin.math.sqrt(maxOf(0f, across2) + along * along * 0.09f)
    }

    /**
     * [prevLeft]/[prevRight]: where each hand was (palm middle), null when not seen lately. [centres]: the new hands'
     * palm middles; [labelsRight]: what the camera called them. Returns each new hand's side, or [DROP].
     */
    fun assign(prevLeft: Vec3?, prevRight: Vec3?, centres: List<Vec3>, labelsRight: List<Boolean>, eye: Vec3? = null): IntArray {
        val out = IntArray(centres.size) { DROP }
        val keep = ArrayList<Int>()
        for (i in centres.indices) if (keep.none { (centres[it] - centres[i]).length() < SAME_M }) keep += i
        if (keep.isEmpty()) return out
        val prev = arrayOf(prevLeft, prevRight)
        fun near(i: Int, side: Int) = prev[side]?.let { apart(centres[i], it, eye) } ?: Float.MAX_VALUE
        // One hand then and one hand now: the same one, unless it is far off, however quick it was.
        val lone = keep.size == 1 && (prevLeft == null) != (prevRight == null)
        val reach = if (lone) LONE_M else NEAR_M
        fun wanted(i: Int): Int {
            val dl = near(i, LEFT); val dr = near(i, RIGHT)
            return when {
                minOf(dl, dr) < reach -> if (dl < dr) LEFT else RIGHT
                else -> if (labelsRight[i]) RIGHT else LEFT
            }
        }
        if (keep.size == 1) { out[keep[0]] = wanted(keep[0]); return out }
        val a = keep[0]; val b = keep[1]
        val wa = wanted(a); val wb = wanted(b)
        if (wa != wb) { out[a] = wa; out[b] = wb; return out }
        // Both want the same side: the one nearer where that hand was (or, new, the first) keeps it.
        val aFirst = near(a, wa) <= near(b, wb)
        out[a] = if (aFirst) wa else 1 - wa
        out[b] = if (aFirst) 1 - wb else wb
        for (i in keep.drop(2)) out[i] = DROP
        return out
    }
}

/**
 * Puts right a hand that took the wrong side. [HandSides] keeps a hand on its side through a picture or two with the
 * wrong name, but a right hand passing where the left one was took the left's side and kept it for good: the left
 * hand's shape bent over a right hand's joints, fingers folding backwards. The camera's name is right most of the time,
 * so the hand changes side once the names against it outweigh those for it.
 */
class HandSideCheck {
    /** How sure each side's hand is of its side: up with every picture that agrees, down faster with one that does not. */
    private val sure = FloatArray(2) { NEW }

    /** The side whose hand is the less sure of the two: when one hand was read as two, that one was the mistake. */
    fun weaker(): Int = if (sure[HandSides.LEFT] < sure[HandSides.RIGHT]) HandSides.LEFT else HandSides.RIGHT

    /** [sides]: from [HandSides.assign], put right here. Returns true when the hands changed sides. */
    fun correct(sides: IntArray, labelsRight: List<Boolean>): Boolean {
        val at = IntArray(2) { side -> sides.indexOf(side) }
        for (side in 0..1) {
            val i = at[side]
            sure[side] = if (i < 0) maxOf(NEW, sure[side] * 0.7f)
                else if (labelsRight[i] == (side == HandSides.RIGHT)) minOf(MOST, sure[side] + 1f)
                else sure[side] - AGAINST
        }
        val both = at[0] >= 0 && at[1] >= 0
        // Two hands given one name cannot both have it: only when both are called the other side do they trade.
        val swap = if (both) sure[0] < 0f && sure[1] < 0f else (at[0] >= 0 && sure[0] < 0f) || (at[1] >= 0 && sure[1] < 0f)
        for (side in 0..1) sure[side] = maxOf(sure[side], -AGAINST)
        if (!swap) return false
        for (i in sides.indices) if (sides[i] != HandSides.DROP) sides[i] = 1 - sides[i]
        sure[0] = NEW; sure[1] = NEW
        return true
    }

    companion object {
        /** Just found: a wrong name is put right on the next picture. */
        const val NEW = 1f
        /** Known a while: a run of wrong names (an edge-on or blurred hand) must last to turn it over. */
        const val MOST = 80f
        const val AGAINST = 1f
    }
}
