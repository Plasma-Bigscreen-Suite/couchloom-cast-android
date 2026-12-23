package io.github.plasmabigscreensuite.couchloomcast.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MirrorPacingTest {
    private val ms = 1_000_000L
    private val second = 1_000 * ms

    /** How many of a panel's frames in one second go to the encoder. */
    private fun sentPerSecond(panel: Int, fps: Int): Int {
        val pacer = FramePacer(fps)
        return (0 until panel * 10).count { pacer.changed(5 * second + it * second / panel) } / 10
    }

    /** Runs the timer from [from] to [until] as the capturer does; the times a picture was repeated. */
    private fun FramePacer.repeats(from: Long, until: Long): List<Long> {
        val out = mutableListOf<Long>()
        var now = from + waitAfter(from)
        while (now < until) {
            if (repeat(now)) out += now
            now += waitAfter(now).coerceAtLeast(ms)
        }
        return out
    }

    @Test fun aFastPanelIsHeldToTheChosenRate() {
        assertEquals(30, sentPerSecond(120, 30))
        assertEquals(30, sentPerSecond(90, 30))
        assertEquals(30, sentPerSecond(60, 30))
        assertEquals(60, sentPerSecond(120, 60))
        assertTrue(sentPerSecond(90, 60) in 58..60)
        // A slower source is passed on whole.
        assertEquals(24, sentPerSecond(24, 30))
        assertEquals(30, sentPerSecond(30, 30))
    }

    @Test fun arrivalJitterDoesNotCostFrames() {
        val pacer = FramePacer(30)
        val sent = (0 until 300).count { pacer.changed(second + it * second / 30 + (if (it % 2 == 0) 0 else 2 * ms)) }
        assertEquals(300, sent)
    }

    @Test fun aChangeAfterAStillScreenGoesOutAtOnce() {
        val pacer = FramePacer(30)
        assertTrue(pacer.changed(0))
        pacer.repeats(0, 10 * second)
        // Between two repeats, long after the last change.
        assertTrue(pacer.changed(10 * second + 500 * ms))
        // And the pause earned no burst: the next one is held to the rate.
        assertFalse(pacer.changed(10 * second + 508 * ms))
    }

    @Test fun theLastChangeBeforeTheScreenGoesStillIsSent() {
        val pacer = FramePacer(30)
        assertTrue(pacer.changed(0))
        assertFalse(pacer.changed(8 * ms))
        // Owed when its turn comes, not a repeat interval later.
        assertFalse(pacer.repeat(20 * ms))
        val wait = pacer.waitAfter(8 * ms)
        assertTrue("$wait", wait in 25 * ms..26 * ms)
        assertTrue(pacer.repeat(8 * ms + wait))
    }

    @Test fun aStillScreenSharpensThenRepeatsOnceASecond() {
        val pacer = FramePacer(30)
        pacer.changed(0)
        val times = pacer.repeats(0, 20 * second)
        val gaps = (listOf(0L) + times).zipWithNext { a, b -> (b - a) / ms }
        assertEquals("a few soon: $gaps", 3, times.count { it < second + 100 * ms })
        assertTrue("then slower: $gaps", gaps.drop(4).all { it in 1_000..1_100 })
        // A change starts over.
        pacer.changed(20 * second)
        assertTrue(pacer.repeats(20 * second, 20 * second + 200 * ms).isNotEmpty())
    }

    @Test fun thePicturesAreCounted() {
        val meter = MirrorMeter()
        val pacer = FramePacer(30, meter)
        pacer.changed(0)
        pacer.changed(8 * ms)
        // The one left out is owed and goes on as new; after that the same picture is sent again.
        assertTrue(pacer.repeat(34 * ms))
        assertTrue(pacer.repeat(second))
        assertTrue(meter.take().startsWith("new=2 again=1 left_out=1 "))
    }
}
