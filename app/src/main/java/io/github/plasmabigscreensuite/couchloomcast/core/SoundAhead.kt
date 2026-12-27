package io.github.plasmabigscreensuite.couchloomcast.core

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * One look at a track that is playing: the frames the phone's mixer had taken at [now], and the
 * frame that left the phone at [heardAt] (`AudioTrack.getTimestamp`). Times in nanoseconds.
 */
data class SoundReading(val taken: Long, val heard: Long, val heardAt: Long, val now: Long)

/**
 * `sound_ahead` (CONTRACT section 10): by how much the stamps on a mirror's sound are earlier than
 * those on its picture. Android hands captured sound over as the mixer takes it, but players show
 * a picture when its sound is heard, one output delay later. So the sound runs ahead by the output
 * delay, which is measured, less what the rest of the path takes back, [REST], which is assumed.
 */
object SoundAhead {
    const val RATE = 48_000

    /** Looks a measurement needs, 10 ms apart: several blocks of any mixer. */
    const val LOOKS = 24

    /**
     * Seconds; an estimate, not a measurement: about 40 ms until captured sound can be read (two
     * mixer blocks of 20 ms) and 5 ms for reading it in pieces of 10, plus 20 ms because libwebrtc
     * stamps an Opus packet when it is complete, less 20 ms from drawing a picture to its stamp.
     * To correct it, compare the logged output delay with a flash and beep (docs/DEVICE-CHECKS.md, D6J).
     */
    const val REST = 0.045

    private const val LIMIT = 0.5
    private const val STEADY = 0.025

    /** Seconds from the mixer to the ear over the last [LOOKS] looks; null while it is not steady. */
    fun outputDelay(looks: List<SoundReading>): Double? {
        if (looks.size < LOOKS) return null
        val delays = looks.takeLast(LOOKS).map { (it.taken - it.heard) / RATE.toDouble() - (it.now - it.heardAt) / 1e9 }
        val mean = delays.average()
        val drift = abs(delays.take(LOOKS / 2).average() - delays.takeLast(LOOKS / 2).average())
        return mean.takeIf { it > 0 && it < 1 && drift < STEADY }
    }

    /** What the TV is told, to the millisecond; null when it is outside what the contract allows. */
    fun of(outputDelay: Double): Double? =
        (((outputDelay - REST) * 1000).roundToInt() / 1000.0).takeIf { it in -LIMIT..LIMIT }
}
