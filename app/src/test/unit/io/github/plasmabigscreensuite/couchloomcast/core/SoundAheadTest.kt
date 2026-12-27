package io.github.plasmabigscreensuite.couchloomcast.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SoundAheadTest {
    private val ms = SoundAhead.RATE / 1000L

    /** Looks 10 ms apart at a phone whose mixer takes [block] ms at a time and whose sound is heard [delay] ms later on average. */
    private fun looks(count: Int = SoundAhead.LOOKS, block: Long = 20, delay: (Int) -> Long = { 99 }) = (0 until count).map { i ->
        val t = 1_000L + 10 * i
        // Taken in blocks: half a block more than the steady clock on average. The time stamp is 7 ms old.
        SoundReading(taken = (t / block * block + block / 2) * ms, heard = (t - delay(i) - 7) * ms, heardAt = (t - 7) * 1_000_000, now = t * 1_000_000)
    }

    @Test fun theOutputDelayIsWhatTheMixerTookLessWhatWasHeard() {
        assertEquals(0.099, SoundAhead.outputDelay(looks())!!, 0.006)
        assertEquals("a large mixer block", 0.099, SoundAhead.outputDelay(looks(block = 80))!!, 0.021)
        assertEquals("Bluetooth", 0.250, SoundAhead.outputDelay(looks { 250 })!!, 0.006)
    }

    @Test fun onlyASteadyDelayCounts() {
        assertNull("too few looks", SoundAhead.outputDelay(looks(SoundAhead.LOOKS - 1)))
        assertNull("still settling", SoundAhead.outputDelay(looks { 300L - 10 * it }))
        assertNull("heard before it was taken", SoundAhead.outputDelay(looks { -60 }))
        assertNull("a stale time stamp", SoundAhead.outputDelay(looks { 1_500 }))
        // What came before it settled is forgotten.
        assertEquals(0.099, SoundAhead.outputDelay(looks(2 * SoundAhead.LOOKS) { if (it < SoundAhead.LOOKS) 400 else 99 })!!, 0.006)
    }

    @Test fun theRestOfThePathIsTakenOff() {
        assertEquals(0.054, SoundAhead.of(SoundAhead.REST + 0.0541)!!, 0.0)
        assertEquals("a phone that is quicker to play than to capture", -0.02, SoundAhead.of(SoundAhead.REST - 0.02)!!, 0.0)
    }

    /** Output delays a Pixel 10 gave at six starts, its own speaker; its stamps are about 71 ms apart. */
    @Test fun aPixel10SaysWhatWasMeasuredOnIt() {
        for (delay in listOf(0.1580, 0.1562, 0.1568, 0.1604, 0.1597, 0.1658)) assertEquals("$delay", 0.071, SoundAhead.of(delay)!!, 0.010)
    }

    @Test fun nothingOutsideTheContractsRangeIsSaid() {
        assertEquals(0.5, SoundAhead.of(SoundAhead.REST + 0.5)!!, 0.0)
        assertNull(SoundAhead.of(SoundAhead.REST + 0.502))
        assertNull(SoundAhead.of(SoundAhead.REST - 0.502))
    }
}
