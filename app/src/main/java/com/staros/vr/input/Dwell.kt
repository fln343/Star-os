package com.staros.vr.input

/**
 * "Look to click": looking at the same thing for [seconds] clicks it once. It clicks that thing
 * again only after the look has left it, so staring at a tile never opens it over and over.
 * Pure logic (no Android), called once per gaze update.
 */
class Dwell {
    /** 0..1, for the ring around the gaze dot. */
    var progress = 0f
        private set

    private var target: Any? = null
    private var start = 0L
    private var done: Any? = null
    private var cooldownUntil = 0L

    /** [t] = what the gaze is on (null = nothing clickable). Returns true when it should be clicked now. */
    fun update(t: Any?, now: Long, enabled: Boolean, seconds: Float): Boolean {
        if (t !== done) done = null
        if (!enabled || t == null || now < cooldownUntil || t === done) {
            target = null; progress = 0f
            return false
        }
        if (t !== target) { target = t; start = now }
        val p = (now - start) / (seconds * 1000f)
        progress = p.coerceIn(0f, 1f)
        if (p < 1f) return false
        done = t; target = null; progress = 0f
        cooldownUntil = now + COOLDOWN_MS
        return true
    }

    companion object {
        /** After any click, a short pause before the next look can click. */
        const val COOLDOWN_MS = 900L
    }
}
