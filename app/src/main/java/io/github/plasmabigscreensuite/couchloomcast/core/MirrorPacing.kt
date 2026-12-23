package io.github.plasmabigscreensuite.couchloomcast.core

/**
 * Decides which captured frames go to the encoder. The virtual display produces a frame for every
 * screen change, up to the panel's 90 or 120 Hz, and none while the screen is still. So:
 *
 * - frames beyond [fps] are dropped, on an even grid rather than by gaps, so 90 Hz still gives 30;
 * - the last change before the screen goes still is never lost: a dropped frame is owed, and sent
 *   when its turn comes;
 * - a change after a still moment goes out at once;
 * - a still screen repeats its picture: a few times quickly, so the text sharpens, then once a
 *   second. The TV can then always get a whole picture (a keyframe is only made from a next frame).
 *
 * Times are nanoseconds of one monotonic clock.
 */
class FramePacer(fps: Int, private val meter: MirrorMeter = MirrorMeter()) {
    private val interval = 1_000_000_000L / fps
    /** When the next frame's turn is; null before the first one. */
    private var due: Long? = null
    private var owed = false
    private var repeats = 0

    /** A new picture arrived at [now]; true: encode it, false: skip it. */
    fun changed(now: Long): Boolean {
        repeats = 0
        if (now < (due ?: now) - SLACK) { owed = true; meter.skipped(); return false }
        meter.fresh()
        sent(now)
        return true
    }

    /** The timer ran at [now]; true: send the current picture again. */
    fun repeat(now: Long): Boolean {
        if (due == null || now < next(now)) return false
        if (owed) meter.fresh() else { repeats++; meter.again() }
        sent(now)
        return true
    }

    /** How long to wait after [now] until [repeat] has something to do. */
    fun waitAfter(now: Long): Long = (next(now) - now).coerceAtLeast(0)

    private fun next(now: Long): Long = (due ?: now) + if (owed) 0 else interval * ((4L shl repeats.coerceAtMost(8)) - 1).coerceAtMost(REPEAT / interval)

    private fun sent(now: Long) {
        owed = false
        // Keep to the grid while frames keep coming; start a new one after a pause.
        val last = due
        due = (if (last != null && now - last < interval) last else now) + interval
    }

    private companion object {
        /** Arrival jitter that still counts as on time. */
        const val SLACK = 3_000_000L
        /** The slowest repeat of a still picture. */
        const val REPEAT = 1_000_000_000L
    }
}
