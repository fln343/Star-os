package com.staros.vr.vr

/**
 * Rules for the shared camera (ARCore walking and the hands from one camera that we run): which frame
 * rate to ask for, and when to give up on it. Pure, so it is unit tested.
 */
object CameraShare {
    /** Never slower than this: walking needs pictures often enough to keep its place. */
    const val MIN_FPS = 15
    /** Time for the camera and ARCore to come up. */
    const val START_MS = 6_000L
    /** Pictures stopping for this long means the shared camera is stuck. */
    const val STUCK_MS = 5_000L
    /** The hands get no picture for this long (after starting) means they cannot use the shared camera. */
    const val NO_IMAGES_MS = 8_000L

    /**
     * Auto exposure frame rate range, picked the way the first version picked it (the fastest, then the
     * highest floor), which found hands on the owner's phone: but never above [upper] (ARCore's own rate,
     * 30), so a picture may take up to 1/30 s instead of the 1/60 s that kept ARCore's pictures dark, and
     * never below [MIN_FPS]. Null: leave the camera's own choice.
     */
    fun fps(ranges: List<Pair<Int, Int>>, upper: Int): Pair<Int, Int>? =
        ranges.filter { it.second <= upper && it.first >= MIN_FPS && it.first <= it.second }
            .maxWithOrNull(compareBy<Pair<Int, Int>>({ it.second }, { it.first }))

    /** Why to stop using the shared camera, or null to keep it. Times in milliseconds. */
    fun verdict(ageMs: Long, active: Boolean, msSinceFrame: Long, wantImages: Boolean, msSinceImage: Long): String? = when {
        ageMs < START_MS -> null
        !active -> "ARCore did not start on the shared camera"
        msSinceFrame > STUCK_MS -> "no camera pictures"
        wantImages && ageMs >= NO_IMAGES_MS && msSinceImage > NO_IMAGES_MS -> "no pictures for the hands"
        else -> null
    }
}
