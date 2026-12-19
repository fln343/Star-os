package com.staros.vr.input

/** Limit work to the user's ceiling. Rate changes use completed frames, never render-loop ticks. */
class TrackingBudget {
    @Volatile var ceiling = 30
    @Volatile var pressure = false
    @Volatile var lowRam = false
    @Volatile var processingMs = 0f
        private set
    @Volatile private var sustainable = 30
    private var slow = 0
    private var fast = 0

    val rate: Int get() = minOf(ceiling.coerceIn(10, 30), sustainable, if (pressure) 15 else 30)

    fun observe(workMs: Float) {
        if (!workMs.isFinite() || workMs <= 0f) return
        processingMs = if (processingMs == 0f) workMs else processingMs + 0.12f * (workMs - processingMs)
        slow = if (processingMs * sustainable > 1150f) slow + 1 else 0
        fast = if (processingMs * (sustainable + 5) < 950f) fast + 1 else 0
        when {
            slow >= 8 -> {
                sustainable = (sustainable - 5).coerceAtLeast(10)
                slow = 0
            }
            fast >= 45 -> {
                sustainable = (sustainable + 5).coerceAtMost(30)
                fast = 0
            }
        }
    }

    fun step(w: Int, h: Int, gpu: Boolean): Int {
        val maxSide = when {
            pressure || lowRam -> 480
            !gpu || sustainable < 25 -> 640
            else -> 960
        }
        return ((maxOf(w, h) + maxSide - 1) / maxSide).coerceAtLeast(1)
    }
}

/** Keep camera cadence across delivery jitter. An early arrival must not halve a 30 Hz stream. */
class FramePacer {
    private var dueNs = 0L
    private var lastNs = 0L

    private var previousInterval = 0L

    fun accept(timeNs: Long, rate: Int): Boolean {
        if (timeNs <= lastNs || rate <= 0) return false
        val interval = 1_000_000_000L / rate
        if (previousInterval != interval) {
            previousInterval = interval
            dueNs = if (lastNs == 0L) timeNs else lastNs+interval
        }
        val early = minOf(10_000_000L, interval / 4)
        if (timeNs < dueNs - early || (lastNs > 0 && timeNs-lastNs < interval/2)) return false
        // Absorb normal delivery jitter. Resync to the next real capture after a missing
        // frame instead of accepting a burst of catch-up images.
        dueNs = (if (timeNs-dueNs > interval*3/4) timeNs else dueNs) + interval
        lastNs = timeNs
        return true
    }
}
