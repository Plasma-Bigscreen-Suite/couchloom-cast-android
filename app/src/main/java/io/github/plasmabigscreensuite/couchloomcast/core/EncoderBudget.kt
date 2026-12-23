package io.github.plasmabigscreensuite.couchloomcast.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * What bitrate to tell a hardware encoder so that it cannot save up bits while the screen is still.
 *
 * An encoder that holds a constant bitrate credits each picture with one picture's share of it,
 * keeps what the picture does not use, and later spends the savings at its finest quality. Measured
 * on a phone (`c2.google.avc.encoder`): a picture is credited 1/30 s however long it took to come,
 * and up to about five seconds' worth is kept, 40 Mbit at 8 Mbit/s. A still screen uses almost
 * nothing of its share, so the next scroll came out at two to three times the target for seconds,
 * and WebRTC's frame dropper then left out most pictures.
 *
 * This keeps the same account. Once [ALLOWED] seconds' worth is saved the encoder is told only
 * what its pictures really use, so the savings stop growing; as soon as motion spends them it is
 * told the full [target] again. That needs no guess about when the screen moves, and it holds for
 * light motion before heavy motion too.
 *
 * The account is only a model, so the encoder's own quantizer has the last word: while it has bits
 * to spare it stays at its finest, and a coarser picture means that nothing is saved. An encoder
 * that does not tell its quantizer always gets the full target.
 *
 * [next] is asked before each picture, [encoded] told after it, on another thread.
 */
class EncoderBudget(private val fps: Int) {
    /** Bits a second WebRTC asks for. */
    @get:Synchronized @set:Synchronized var target = 0

    /** Bits a second the encoder was last told. */
    @get:Synchronized var told = 0
        private set

    /** Bits the encoder has probably saved. */
    @get:Synchronized var saved = 0.0
        private set

    /** Bits a picture used lately. */
    private var used = 0.0

    /** The lowest quantizer seen. */
    private var finest = Int.MAX_VALUE
    private var full = true

    /** A new encoder has saved nothing. */
    @Synchronized fun reset() { saved = 0.0; used = 0.0; told = 0; full = true }

    /** The encoder made a picture of [size] bytes at [quantizer], null when it does not tell. */
    @Synchronized fun encoded(size: Int, quantizer: Int?) {
        val bits = size * 8.0
        used += (bits - used) / SMOOTHING
        if (quantizer != null) finest = min(finest, quantizer)
        val spare = quantizer != null && quantizer <= finest + NEARLY_FINEST
        saved = if (spare) max(0.0, saved + told.toDouble() / fps - bits) else 0.0
    }

    /** What to tell the encoder now, in bits a second. */
    @Synchronized fun next(): Int {
        val allowed = target * ALLOWED
        if (saved > allowed) full = false else if (saved < allowed / 2) full = true
        if (full) { told = target; return told }
        val excess = saved - allowed
        // What pictures use, and a little less or more to stay at what is allowed.
        val want = min(target, max(LOWEST, ((used - excess / SMOOTHING) * fps).toInt()))
        if (told > target || abs(want - told) > told / 10) told = want
        return told
    }

    private companion object {
        /** Seconds of the target an encoder may save: enough for a sharp picture after motion, too little for a burst. */
        const val ALLOWED = 0.25
        /** Pictures the average runs over, and an excess drains over. */
        const val SMOOTHING = 8
        /** The least an encoder is told, unless [target] is lower still. */
        const val LOWEST = 100_000
        /** How far above the finest quantizer still counts as having bits to spare. */
        const val NEARLY_FINEST = 2
    }
}
