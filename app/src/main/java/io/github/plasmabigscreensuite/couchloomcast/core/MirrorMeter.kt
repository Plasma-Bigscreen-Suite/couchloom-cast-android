package io.github.plasmabigscreensuite.couchloomcast.core

/**
 * What happened to the pictures of a mirror since the last [take]: how many the screen made, what
 * the encoder was told and what came out. WebRTC's own statistics have no single frame's size, not
 * the lowest and highest quality of a second, and not the frame rate the encoder works with.
 * Counts and sizes only, nothing of what is on the screen. Called from several threads.
 */
class MirrorMeter {
    private var fresh = 0
    private var again = 0
    private var skipped = 0
    private var offered = 0
    private var refused = 0
    private var out = 0
    private var keys = 0
    private var bytes = 0L
    private var largest = 0
    private var qp: IntRange? = null
    private var asked: String? = null
    private var told: IntRange? = null
    private var saved = 0.0

    /** A new picture went on, an unchanged one was sent again, or one beyond the rate was left out. */
    @Synchronized fun fresh() { fresh++ }
    @Synchronized fun again() { again++ }
    @Synchronized fun skipped() { skipped++ }

    /** WebRTC measured [measuredFps] pictures a second going in; the encoder was told [toldFps]. */
    @Synchronized fun rates(bitrate: Int, measuredFps: Double, toldFps: Double) {
        asked = "target_kbps=${bitrate / 1000} measured_fps=${measuredFps.toInt()} told_fps=${toldFps.toInt()}"
    }

    /** The encoder was told [bitrate] ([EncoderBudget]), and has probably saved [bits] by now. */
    @Synchronized fun budget(bitrate: Int, bits: Double) {
        val kbps = bitrate / 1000
        told = told?.let { minOf(it.first, kbps)..maxOf(it.last, kbps) } ?: kbps..kbps
        saved = bits
    }

    /** The encoder was given a picture; not [taken]: it was still busy with the ones before. */
    @Synchronized fun offered(taken: Boolean) { offered++; if (!taken) refused++ }

    @Synchronized fun encoded(size: Int, key: Boolean, quantizer: Int?) {
        out++
        if (key) keys++
        bytes += size
        largest = maxOf(largest, size)
        if (quantizer != null) qp = qp?.let { minOf(it.first, quantizer)..maxOf(it.last, quantizer) } ?: quantizer..quantizer
    }

    /** One line for the log, and everything starts over (the last rates stay: they hold until told otherwise). */
    @Synchronized fun take(): String {
        val line = "new=$fresh again=$again left_out=$skipped offered=$offered refused=$refused out=$out keys=$keys " +
            "out_kbit=${bytes * 8 / 1000} largest_kbit=${largest * 8 / 1000} qp=${qp ?: "?"} ${asked ?: "target_kbps=?"}" +
            (told?.let { " told_kbps=$it saved_kbit=${(saved / 1000).toInt()}" } ?: "")
        fresh = 0; again = 0; skipped = 0; offered = 0; refused = 0; out = 0; keys = 0; bytes = 0; largest = 0; qp = null; told = null
        return line
    }
}
