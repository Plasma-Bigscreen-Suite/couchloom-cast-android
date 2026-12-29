package io.github.plasmabigscreensuite.couchloomcast.voice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** The sound the TV gets, from whatever a phone can record. */
class SpeechTest {
    private fun tone(hz: Double, rate: Int, channels: Int = 1, ms: Int = 1_000, volume: Double = 8_000.0, gain: (Int) -> Double = { 1.0 }): ByteArray {
        val out = ByteArray(rate * ms / 1000 * channels * 2)
        for (i in 0 until out.size / 2) {
            val v = (volume * gain(i % channels) * sin(2 * PI * hz * (i / channels) / rate)).toInt()
            out[2 * i] = v.toByte(); out[2 * i + 1] = (v shr 8).toByte()
        }
        return out
    }

    private fun convert(pcm: ByteArray, rate: Int, channels: Int, chunk: Int = pcm.size): List<ByteArray> {
        val frames = SpeechFrames(rate, channels)
        val out = mutableListOf<ByteArray>()
        for (at in pcm.indices step chunk) pcm.copyOfRange(at, minOf(at + chunk, pcm.size)).let { frames.feed(it, it.size, out::add) }
        return out
    }

    private fun samples(frames: List<ByteArray>) = frames.flatMap { f -> List(f.size / 2) { Speech.sample(f, it) } }
    private fun rms(s: List<Double>) = sqrt(s.sumOf { it * it } / s.size)
    /** How much of [s] is the tone at [hz], as an amplitude; over whole periods. */
    private fun amplitude(s: List<Double>, hz: Double): Double {
        val a = s.take(s.size / 1_600 * 1_600)
        val re = a.indices.sumOf { a[it] * sin(2 * PI * hz * it / Speech.RATE) }
        val im = a.indices.sumOf { a[it] * sin(2 * PI * hz * it / Speech.RATE + PI / 2) }
        return 2 * sqrt(re * re + im * im) / a.size
    }

    @Test fun sixteenKilohertzMonoGoesThroughUntouchedInFramesOfTwentyMilliseconds() {
        val pcm = tone(440.0, 16_000)
        // Odd-sized reads: the frames do not follow the recorder's.
        val out = convert(pcm, 16_000, 1, chunk = 602)
        assertTrue(out.all { it.size == Speech.FRAME })
        assertArrayEquals(pcm, out.reduce { a, b -> a + b })
    }

    @Test fun aLastPieceShorterThanAFrameIsDropped() {
        assertEquals(listOf(640, 640), convert(ByteArray(640 * 2 + 200), 16_000, 1).map { it.size })
    }

    @Test fun otherRatesKeepTheSpeech() {
        for ((rate, channels) in listOf(48_000 to 1, 44_100 to 1, 48_000 to 2, 8_000 to 1)) {
            val s = samples(convert(tone(1_000.0, rate, channels), rate, channels, chunk = rate / 50 * 2 * channels))
            assertTrue("$rate/$channels: a second stays a second, ${s.size}", s.size in 15_360..16_000)
            assertEquals("$rate/$channels", 8_000.0, amplitude(s.drop(320), 1_000.0), 80.0)
            assertTrue("$rate/$channels: nothing else is added", abs(rms(s.drop(320)) - 8_000 / sqrt(2.0)) < 60)
        }
    }

    /** 12 kHz has no place in 16 kHz sound; without a filter it would come back as a 4 kHz whistle. */
    @Test fun whatSixteenKilohertzCannotHoldIsLeftOut() {
        for (rate in listOf(48_000, 44_100)) {
            val s = samples(convert(tone(12_000.0, rate), rate, 1)).drop(320)
            assertTrue("$rate: ${rms(s)}", rms(s) < 20)
        }
    }

    @Test fun theSizeOfTheReadsChangesNothing() {
        val pcm = tone(700.0, 44_100)
        val whole = convert(pcm, 44_100, 1)
        for (chunk in listOf(2, 1_764, 5_000)) {
            val parts = convert(pcm, 44_100, 1, chunk)
            assertEquals(whole.size, parts.size)
            whole.zip(parts).forEach { (a, b) -> assertArrayEquals(a, b) }
        }
    }

    @Test fun twoChannelsAreMixedToOne() {
        val s = samples(convert(tone(500.0, 48_000, channels = 2) { if (it == 0) 1.0 else 0.0 }, 48_000, 2)).drop(320)
        assertEquals("half from the one side", 4_000.0, amplitude(s, 500.0), 40.0)
    }

    @Test fun loudSoundIsClippedNotWrapped() {
        val square = ByteArray(96_000)
        for (i in 0 until square.size / 2) { val v = if (i / 24 % 2 == 0) 32767 else -32768; square[2 * i] = v.toByte(); square[2 * i + 1] = (v shr 8).toByte() }
        val s = samples(convert(square, 48_000, 1)).drop(320)
        assertEquals("the edges ring over the limit and stay at it", 32767.0, s.max(), 0.0)
        // 1 kHz: the sign changes every 8 samples. Wrapped, it would also change inside a half.
        assertTrue(s.zipWithNext().count { (a, b) -> a * b < 0 } <= s.size / 8 + 2)
    }

    @Test fun theLevelFollowsTheLoudness() {
        assertEquals(0f, Speech.level(ByteArray(640)), 0f)
        assertEquals(0f, Speech.level(ByteArray(0)), 0f)
        assertEquals("room noise", 0f, Speech.level(tone(300.0, 16_000, ms = 20, volume = 40.0)), 0f)
        val speech = Speech.level(tone(300.0, 16_000, ms = 20, volume = 2_000.0))
        assertTrue("$speech", speech in 0.4f..0.7f)
        assertEquals("shouting", 1f, Speech.level(tone(300.0, 16_000, ms = 20, volume = 32_000.0)), 0f)
    }

    @Test fun theContractsToneIsASecondOfThisSound() {
        val pcm = File(System.getProperty("couchloom.contractDir") ?: "../contract", "fixtures/voice/tone-1s.pcm").readBytes()
        assertEquals(1_000 * Speech.BYTES_PER_MS, pcm.size)
        assertEquals(50, convert(pcm, Speech.RATE, Speech.CHANNELS).size)
    }
}
