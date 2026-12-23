package io.github.plasmabigscreensuite.couchloomcast.core

/**
 * How low the video bitrate may go, and how large the picture is, second by second.
 *
 * The TV's WebRTC library answers with a receiver-side estimate (REMB) and no transport-wide
 * feedback. It starts that estimate from what it has received, and lets it grow to only 1.5 times
 * that. A phone screen is mostly still, so the estimate falls to almost nothing on a perfect
 * network, and the next scroll gets a frame every few seconds. A floor under the bitrate stops
 * that. But a floor above what the link carries is worse than none: everything is lost. So the
 * floor halves when the TV reports loss or the round trip grows, and comes back in steps, waiting
 * longer each time it was wrong. Under a low floor the picture gets smaller rather than slower.
 *
 * The size changes at most every [SHRINK_WAIT] s down and [GROW_WAIT] s up: each change costs a
 * keyframe, and an older TV restarts its player for it.
 */
class MirrorRateControl(private val fullKbps: Int, longEdge: Int = 1280) {
    /** How much more a full-size picture needs than the 720p the size limits are written for. */
    private val area = (longEdge / 1280.0).let { it * it }

    data class Setting(val floorKbps: Int, val reduce: Double)

    var setting = Setting(fullKbps, 1.0)
        private set
    private var floor = fullKbps.toDouble()
    private var lastReport: Long? = null
    private var baseRtt = Double.MAX_VALUE
    private var healthy = 0
    private var needed = FIRST_WAIT
    private var sizedAt: Double? = null

    /** One look at the link at [now] seconds; a new setting, or null when nothing changes. */
    fun update(sample: MirrorSample, now: Double): Setting? {
        // The TV reports about once a second; the same report twice is not news.
        val report = sample.reports ?: return null
        if (report == lastReport) return null
        lastReport = report
        val loss = sample.fractionLost ?: 0.0
        val rtt = sample.rtt
        if (rtt != null) baseRtt = minOf(baseRtt, rtt)
        val delay = if (rtt != null) rtt - baseRtt else 0.0
        when {
            loss >= LOSS_BAD || delay > DELAY_BAD -> {
                // Bad again soon after a step up: wait longer before the next one.
                if (floor < fullKbps && healthy < needed) needed = (needed * 2).coerceAtMost(LAST_WAIT)
                healthy = 0
                floor = (floor / 2).coerceAtLeast(minOf(LOWEST_KBPS, fullKbps).toDouble())
            }
            loss < LOSS_GOOD && delay < DELAY_GOOD -> {
                healthy++
                if (floor < fullKbps && healthy >= needed) {
                    floor = (floor * 1.25).coerceAtMost(fullKbps.toDouble())
                    healthy = needed - 2
                }
            }
        }
        val want = when { floor >= FULL_SIZE_KBPS * area || floor >= fullKbps -> 1.0; floor >= MEDIUM_SIZE_KBPS * area -> 1.5; else -> 2.0 }
        val wait = now - (sizedAt ?: Double.NEGATIVE_INFINITY)
        val reduce = if ((want > setting.reduce && wait >= SHRINK_WAIT) || (want < setting.reduce && wait >= GROW_WAIT)) want else setting.reduce
        val next = Setting(floor.toInt(), reduce)
        if (next == setting) return null
        if (next.reduce != setting.reduce) sizedAt = now
        setting = next
        return next
    }

    companion object {
        const val SHRINK_WAIT = 4.0
        const val GROW_WAIT = 15.0
        private const val LOWEST_KBPS = 200
        private const val FULL_SIZE_KBPS = 1000
        private const val MEDIUM_SIZE_KBPS = 450
        private const val LOSS_BAD = 0.08
        private const val LOSS_GOOD = 0.03
        private const val DELAY_BAD = 0.15
        private const val DELAY_GOOD = 0.06
        private const val FIRST_WAIT = 5
        private const val LAST_WAIT = 40
    }
}
