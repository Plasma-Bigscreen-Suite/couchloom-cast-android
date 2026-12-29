package io.github.plasmabigscreensuite.couchloomcast.voice

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** The sound the TV takes: signed 16-bit little-endian, 16 kHz, mono. */
object Speech {
    const val ENCODING = "pcm_s16le"
    const val RATE = 16_000
    const val CHANNELS = 1
    const val BYTES_PER_MS = 32
    /** 20 ms, one message on the socket. */
    const val FRAME = 20 * BYTES_PER_MS

    /** How loud [pcm] is for the eye: 0 for silence and room noise, 1 for loud speech close by. */
    fun level(pcm: ByteArray): Float {
        var sum = 0.0
        for (i in 0 until pcm.size / 2) sample(pcm, i).let { sum += it * it }
        val rms = sqrt(sum / (pcm.size / 2).coerceAtLeast(1)) / 32768
        return if (rms == 0.0) 0f else ((20 * log10(rms) + QUIET_DB) / (QUIET_DB - LOUD_DB)).toFloat().coerceIn(0f, 1f)
    }

    private const val QUIET_DB = 55
    private const val LOUD_DB = 10

    fun sample(pcm: ByteArray, i: Int): Double = ((pcm[2 * i].toInt() and 0xff) or (pcm[2 * i + 1].toInt() shl 8)).toDouble()
}

/**
 * Turns what a recorder reads into [Speech.FRAME]s. A phone that records at 16 kHz mono, which nearly all do,
 * is passed through; anything else is mixed to one channel and resampled with a low-pass filter, so
 * nothing above 8 kHz folds into the speech. A last piece shorter than a frame is dropped. Holds state
 * between calls: one per recording.
 */
class SpeechFrames(rate: Int, private val channels: Int) {
    private val direct = rate == Speech.RATE && channels == Speech.CHANNELS
    private val divisor = gcd(rate, Speech.RATE)
    /** Output sample n lies at input sample n * down / up. */
    private val up = Speech.RATE / divisor
    private val down = rate / divisor
    private val half = ceil(ZERO_CROSSINGS * maxOf(1.0, rate.toDouble() / Speech.RATE)).toInt()
    /** One filter per position an output sample can have between two input samples. */
    private val filters = Array(up) { phase -> filter(phase.toDouble() / up, minOf(1.0, Speech.RATE.toDouble() / rate) * PASS) }
    private var input = DoubleArray(half - 1)
    private var at = half - 1
    private var phase = 0

    private val frame = ByteArray(Speech.FRAME)
    private var filled = 0

    fun feed(pcm: ByteArray, length: Int, emit: (ByteArray) -> Unit) {
        if (direct) { for (i in 0 until length) put(pcm[i], emit); return }
        input += DoubleArray(length / 2 / channels) { i -> (0 until channels).sumOf { Speech.sample(pcm, i * channels + it) } / channels }
        while (at + half < input.size) {
            val f = filters[phase]
            var v = 0.0
            for (k in f.indices) v += f[k] * input[at - half + 1 + k]
            val s = v.roundToInt().coerceIn(-32768, 32767)
            put(s.toByte(), emit); put((s shr 8).toByte(), emit)
            phase += down
            at += phase / up
            phase %= up
        }
        val used = at - half + 1
        input = input.copyOfRange(used, input.size)
        at -= used
    }

    private fun put(b: Byte, emit: (ByteArray) -> Unit) {
        frame[filled++] = b
        if (filled == frame.size) { emit(frame.copyOf()); filled = 0 }
    }

    /** A windowed sinc around [offset], [cutoff] as a part of the input's half rate, that keeps a constant as it is. */
    private fun filter(offset: Double, cutoff: Double): DoubleArray {
        val f = DoubleArray(2 * half) { k ->
            val x = k - half + 1 - offset
            val sinc = if (x == 0.0) cutoff else sin(PI * cutoff * x) / (PI * x)
            sinc * (0.5 + 0.5 * cos(PI * x / half))
        }
        val sum = f.sum()
        return DoubleArray(f.size) { f[it] / sum }
    }

    private companion object {
        const val ZERO_CROSSINGS = 12
        const val PASS = 0.92
        fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
    }
}
