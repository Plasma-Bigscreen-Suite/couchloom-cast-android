package io.github.plasmabigscreensuite.couchloomcast.core

import io.github.plasmabigscreensuite.couchloomcast.core.MirrorRateControl.Setting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MirrorRateControlTest {
    private var now = 0.0
    private var report = 0L

    private fun sample(loss: Double? = 0.0, rtt: Double? = 0.01, reports: Long? = ++report) = MirrorSample(now, fractionLost = loss, rtt = rtt, reports = reports)

    private fun MirrorRateControl.run(seconds: Int, loss: Double = 0.0, rtt: Double = 0.01): List<Pair<Double, Setting>> =
        (1..seconds).mapNotNull { now += 1; update(sample(loss, rtt), now)?.let { s -> now to s } }

    @Test fun aHealthyLinkKeepsTheFloorAndTheSize() {
        val c = MirrorRateControl(1500)
        assertEquals(Setting(1500, 1.0), c.setting)
        assertTrue(c.run(60).isEmpty())
        // A little Wi-Fi loss is retransmitted; it is not congestion.
        assertTrue(c.run(60, loss = 0.05).isEmpty())
    }

    @Test fun lossBringsTheFloorDownAndTheSizeWithIt() {
        val c = MirrorRateControl(1500)
        val steps = c.run(12, loss = 0.4).map { it.second }
        assertEquals(Setting(750, 1.5), steps.first())
        assertEquals(Setting(200, 2.0), steps.last())
    }

    @Test fun aGrowingRoundTripIsCongestionToo() {
        val c = MirrorRateControl(1500)
        c.run(3)
        assertEquals(750, c.run(1, rtt = 0.2).single().second.floorKbps)
        // A route that is always slow is not congested.
        assertTrue(MirrorRateControl(1500).run(20, rtt = 0.3).isEmpty())
    }

    @Test fun theFloorComesBackInStepsAndTheSizeLater() {
        val c = MirrorRateControl(1500)
        c.run(2, loss = 0.4)
        assertEquals(Setting(375, 1.5), c.setting)
        val back = c.run(60)
        assertEquals(Setting(1500, 1.0), back.last().second)
        assertTrue(back.map { it.second.floorKbps }.let { it == it.sorted() })
        val sizes = (listOf(1.0 to Setting(750, 1.5)) + back).filterIndexed { i, s -> i > 0 && s.second.reduce != (if (i == 1) 1.5 else back[i - 2].second.reduce) }
        assertTrue("at least $sizes apart", sizes.zipWithNext().all { (a, b) -> b.first - a.first >= MirrorRateControl.GROW_WAIT || b.second.reduce > a.second.reduce })
    }

    @Test fun aLinkThatFailsAgainIsTriedLessOften() {
        fun tries(c: MirrorRateControl, seconds: Int): Int {
            var ups = 0
            repeat(seconds) {
                now += 1
                val before = c.setting.floorKbps
                // This link carries 500 kbit/s: anything above loses packets.
                c.update(sample(if (before > 500) 0.3 else 0.0), now)
                if (c.setting.floorKbps > before) ups++
            }
            return ups
        }
        val c = MirrorRateControl(1500)
        tries(c, 60)
        val early = tries(c, 120)
        repeat(3) { tries(c, 120) }
        assertTrue("later tries are fewer than $early", tries(c, 120) < early)
    }

    @Test fun nothingNewChangesNothing() {
        val c = MirrorRateControl(1500)
        assertNull("no report from the TV yet", c.update(sample(loss = 0.9, reports = null), 1.0))
        assertEquals(750, c.update(sample(loss = 0.9, reports = 1), 2.0)!!.floorKbps)
        assertNull("the same report again", c.update(sample(loss = 0.9, reports = 1), 3.0))
        // A report without a measurement counts as nothing wrong.
        assertNull(c.update(sample(loss = null, rtt = null, reports = 2), 4.0))
    }

    @Test fun aLargerPictureShrinksEarlier() {
        // 1250 kbit/s is plenty for 720p and too little for 1080p.
        assertEquals(Setting(1250, 1.5), MirrorRateControl(2500, 1920).run(1, loss = 0.4).single().second)
        assertEquals(Setting(1250, 1.0), MirrorRateControl(2500, 1280).run(1, loss = 0.4).single().second)
    }
}
