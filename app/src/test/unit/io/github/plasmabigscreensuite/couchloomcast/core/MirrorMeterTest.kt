package io.github.plasmabigscreensuite.couchloomcast.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MirrorMeterTest {
    @Test fun aSecondIsCountedAndThenStartsOver() {
        val meter = MirrorMeter()
        assertEquals("new=0 again=0 left_out=0 offered=0 refused=0 out=0 keys=0 out_kbit=0 largest_kbit=0 qp=? target_kbps=?", meter.take())
        repeat(3) { meter.fresh() }
        meter.again(); meter.skipped()
        meter.rates(4_000_000, 4.0, 30.0)
        meter.offered(taken = true); meter.offered(taken = false)
        meter.encoded(25_000, key = true, quantizer = 14)
        meter.encoded(200_000, key = false, quantizer = 11)
        meter.encoded(1_000, key = false, quantizer = null)
        assertEquals("new=3 again=1 left_out=1 offered=2 refused=1 out=3 keys=1 out_kbit=1808 largest_kbit=1600 qp=11..14 target_kbps=4000 measured_fps=4 told_fps=30", meter.take())
        // What WebRTC last asked for still holds.
        assertEquals("new=0 again=0 left_out=0 offered=0 refused=0 out=0 keys=0 out_kbit=0 largest_kbit=0 qp=? target_kbps=4000 measured_fps=4 told_fps=30", meter.take())
    }

    @Test fun whatTheEncoderWasToldIsTheSecondsRangeAndItsSavingsTheLast() {
        val meter = MirrorMeter()
        meter.rates(8_000_000, 30.0, 30.0)
        meter.budget(8_000_000, 0.0)
        meter.budget(1_800_000, 2_100_000.0)
        meter.budget(2_000_000, 1_900_000.0)
        assertTrue(meter.take().endsWith("told_fps=30 told_kbps=1800..8000 saved_kbit=1900"))
        assertTrue(meter.take().endsWith("told_fps=30"))
    }
}
