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

    /**
     * [prevLeft]/[prevRight]: where each hand was (palm middle), null when not seen lately. [centres]: the new hands'
     * palm middles; [labelsRight]: what the camera called them. Returns each new hand's side, or [DROP].
     */
    fun assign(prevLeft: Vec3?, prevRight: Vec3?, centres: List<Vec3>, labelsRight: List<Boolean>): IntArray {
        val out = IntArray(centres.size) { DROP }
        val keep = ArrayList<Int>()
        for (i in centres.indices) if (keep.none { (centres[it] - centres[i]).length() < SAME_M }) keep += i
        if (keep.isEmpty()) return out
        val prev = arrayOf(prevLeft, prevRight)
        fun near(i: Int, side: Int) = prev[side]?.let { (centres[i] - it).length() } ?: Float.MAX_VALUE
        fun wanted(i: Int): Int {
            val dl = near(i, LEFT); val dr = near(i, RIGHT)
            return when {
                minOf(dl, dr) < NEAR_M -> if (dl < dr) LEFT else RIGHT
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
 * hand's shape bent over a right hand's joints, fingers folding backwards. The camera's name is right nearly every
 * time, so when it says the other side [SURE] pictures running, the hand changes side.
 */
class HandSideCheck {
    private val against = IntArray(2)

    fun reset(side: Int) { against[side] = 0 }

    /** [sides]: from [HandSides.assign], put right here. Returns true when the hands changed sides. */
    fun correct(sides: IntArray, labelsRight: List<Boolean>): Boolean {
        val at = IntArray(2) { side -> sides.indexOf(side) }
        for (side in 0..1) {
            val i = at[side]
            if (i < 0) against[side] = 0
            else if (labelsRight[i] == (side == HandSides.RIGHT)) against[side] = 0
            else against[side]++
        }
        val both = at[0] >= 0 && at[1] >= 0
        // Two hands given one name cannot both have it: only when both are called the other side do they trade.
        val swap = if (both) against[0] >= SURE && against[1] >= SURE else against[0] >= SURE || against[1] >= SURE
        if (!swap) return false
        for (i in sides.indices) if (sides[i] != HandSides.DROP) sides[i] = 1 - sides[i]
        against[0] = 0; against[1] = 0
        return true
    }

    companion object { const val SURE = 3 }
}
