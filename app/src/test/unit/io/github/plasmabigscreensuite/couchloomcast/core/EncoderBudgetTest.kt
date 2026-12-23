package io.github.plasmabigscreensuite.couchloomcast.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A constant-bitrate encoder as a phone's was measured: every picture is credited one picture's
 * share of the bitrate however long it took to come, what a picture does not use is saved up to
 * [keeps] seconds' worth, and until that is spent each picture gets all the bits it can use at the
 * finest quantizer, 11. A new bitrate holds from the picture after next, as libwebrtc passes it on.
 */
private class SavingCodec(private val budget: EncoderBudget?, private val target: Int, private val keeps: Double = 5.0, private val quantizers: Boolean = true) {
    private val fps = 30
    private var bank = 0.0
    private var bps = target
    private var coming = target

    /** Encodes a picture that needs [full] bits at the finest quality; the bits it got. */
    fun encode(full: Int): Int {
        val told = budget?.next() ?: target
        val credit = bps / fps.toDouble()
        bps = coming; coming = told
        val bits = minOf(full.toDouble(), credit + bank)
        bank = (bank + credit - bits).coerceAtMost(keeps * bps)
        budget?.encoded((bits / 8).toInt(), if (!quantizers) null else if (bits < full) 24 else 11)
        return bits.toInt()
    }

    /** One new picture and three repeats a second, as on the phone. */
    fun still(seconds: Int, changed: Int = 120_000, same: Int = 40_000) = repeat(seconds) { encode(changed); repeat(3) { encode(same) } }

    /** Scrolling at 30 a second: the bits of each second. */
    fun scroll(seconds: Int, full: Int = 560_000) = List(seconds) { (1..fps).sumOf { encode(full) } }
}

class EncoderBudgetTest {
    private val target = 8_000_000
    private fun budget() = EncoderBudget(30).also { it.target = target }

    @Test fun withoutABudgetAStillScreenPaysForSecondsOfOvershoot() {
        // The measured fault, so the codec above is the right opponent: twice the target for seconds.
        val codec = SavingCodec(null, target)
        codec.still(60)
        assertTrue(codec.scroll(3).all { it > 2 * target })
    }

    @Test fun aScrollAfterAStillScreenStaysNearTheTarget() {
        for (seconds in listOf(10, 60, 600)) {
            val codec = SavingCodec(budget(), target)
            codec.scroll(5)
            codec.still(seconds)
            val scroll = codec.scroll(5)
            assertTrue("$seconds s still: $scroll", scroll.first() <= target * 1.5)
            assertTrue("$seconds s still: $scroll", scroll.drop(1).all { it in (target * 0.95).toInt()..(target * 1.05).toInt() })
        }
    }

    @Test fun aScreenThatCostsAlmostNothingSavesNothingEither() {
        val codec = SavingCodec(budget(), target)
        codec.still(600, changed = 2_000, same = 500)
        assertTrue(codec.scroll(1).first() <= target * 1.5)
    }

    @Test fun lightMotionIsNotSavedUpForHeavyMotion() {
        val codec = SavingCodec(budget(), target)
        codec.scroll(30, full = 76_000)
        assertTrue(codec.scroll(1).first() <= target * 1.5)
    }

    @Test fun theFullBitrateIsBackWithinTwoPicturesOfAScroll() {
        val b = budget()
        val codec = SavingCodec(b, target)
        codec.still(60)
        assertTrue(b.told < target / 2)
        repeat(2) { codec.encode(560_000) }
        assertEquals(target, b.next())
    }

    @Test fun motionThatNeedsALittleLessThanTheTargetKeepsItsQuality() {
        val codec = SavingCodec(budget(), target)
        // 7 of 8 Mbit/s for a minute: every picture still gets all it asks for.
        assertTrue(codec.scroll(60, full = 233_000).all { it == 30 * 233_000 })
    }

    @Test fun theBudgetFollowsTheTargetAndNeverExceedsIt() {
        val b = budget()
        assertEquals(target, b.next())
        b.target = 900_000
        assertEquals(900_000, b.next())
        repeat(100) { b.encoded(10, 11) }
        assertTrue(b.next() in 1 until 900_000)
        // Paused by the network: nothing, not the least the encoder is otherwise told.
        b.target = 0
        assertEquals(0, b.next())
    }

    @Test fun smallChangesAreNotPassedOn() {
        val b = budget()
        repeat(200) { b.next(); b.encoded(7_500, 11) }
        val told = b.next()
        b.encoded(7_300, 11)
        assertEquals(told, b.next())
    }

    @Test fun aNewEncoderStartsWithNothingSaved() {
        val b = budget()
        repeat(200) { b.next(); b.encoded(1_000, 11) }
        assertTrue(b.saved > 0)
        b.reset()
        assertEquals(0.0, b.saved, 0.0)
        assertEquals(target, b.next())
    }

    @Test fun anEncoderThatSavesNothingIsNeverStarved() {
        // The account would be wrong for it: a coarse picture says so, and the full bitrate returns.
        val b = budget()
        val codec = SavingCodec(b, target, keeps = 0.0)
        codec.still(60)
        val scroll = codec.scroll(3)
        assertTrue("$scroll", scroll.first() >= target * 0.9)
        assertTrue("$scroll", scroll.drop(1).all { it >= target * 0.99 })
    }

    @Test fun anEncoderThatDoesNotTellItsQuantizerKeepsTheFullBitrate() {
        val b = budget()
        val codec = SavingCodec(b, target, quantizers = false)
        codec.still(60)
        assertEquals(target, b.next())
        assertEquals(0.0, b.saved, 0.0)
    }

    @Test fun anEncoderThatKeepsMissingItsTargetIsNotToldLessAndLess() {
        val b = budget()
        b.encoded(5_000, 11)
        repeat(3_000) { val told = b.next(); b.encoded((told / 30 / 8 * 0.95).toInt(), 24) }
        assertEquals(target, b.next())
    }
}
