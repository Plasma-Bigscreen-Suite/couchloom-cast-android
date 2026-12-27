package io.github.plasmabigscreensuite.couchloomcast.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

class MirrorDiagnosticsTest {
    /** Types as libwebrtc's Java API gives them: Long, Double, BigInteger. */
    private val stats = listOf(
        MirrorStat("outbound-rtp", "OA", mapOf("kind" to "audio", "bytesSent" to BigInteger("999"))),
        MirrorStat("outbound-rtp", "OV", mapOf("kind" to "video", "codecId" to "C1", "encoderImplementation" to "c2.exynos.h264.encoder", "frameWidth" to 576L,
            "frameHeight" to 1280L, "framesEncoded" to 90L, "bytesSent" to BigInteger("1000000"), "qualityLimitationReason" to "bandwidth")),
        MirrorStat("codec", "C0", mapOf("mimeType" to "audio/opus")),
        MirrorStat("codec", "C1", mapOf("mimeType" to "video/H264")),
        MirrorStat("remote-inbound-rtp", "R", mapOf("kind" to "video", "packetsLost" to 3, "fractionLost" to 0.01, "jitter" to 0.004, "roundTripTime" to 0.012, "roundTripTimeMeasurements" to 7)),
        MirrorStat("media-source", "S", mapOf("kind" to "video", "width" to 576L, "height" to 1280L, "frames" to 100L)),
    )
    private val sample = MirrorSample.of(stats, 10.0)

    private fun values(sections: List<MirrorDetails.Section>, title: String) = sections.first { it.title == title }.rows.associate { it.label to it.value }

    @Test fun theVideoStreamIsReadOutOfTheReport() {
        assertEquals(MirrorSample(10.0, "H264", "c2.exynos.h264.encoder", 576, 1280, 576, 1280, 100, 90, 1000000, 3, 0.01, 0.004, 0.012, 7, "bandwidth"), sample)
        assertEquals(MirrorSample(1.0), MirrorSample.of(emptyList(), 1.0))
    }

    @Test fun ratesComeFromTwoSamples() {
        val later = sample.copy(at = 12.0, captured = 160, encoded = 148, bytes = 1500000)
        val phone = values(MirrorDetails.sections("CONNECTED", later, sample, null), "Phone")
        assertEquals("Connected", phone["Connection"])
        assertEquals("H264", phone["Video format"])
        assertEquals("Hardware (c2.exynos.h264.encoder)", phone["Encoder"])
        assertEquals("576 × 1280", phone["Captured size"])
        assertEquals("30 frames a second", phone["Captured"])
        assertEquals("29 frames a second", phone["Encoded"])
        assertEquals("2.0 Mbit/s", phone["Bitrate"])
        assertEquals("3", phone["Packets lost"])
        assertEquals("4 ms", phone["Jitter"])
        assertEquals("12 ms", phone["Round trip"])
        assertEquals("Network", phone["Held back by"])
    }

    @Test fun theEncodersTargetAndSharpnessAreShown() {
        val measured = MirrorSample.of(stats.map { if (it.id == "OV") it.copy(members = it.members + mapOf("targetBitrate" to 4_000_000.0, "qpSum" to BigInteger("990"))) else it }, 10.0)
        val later = measured.copy(at = 11.0, encoded = 100, qpSum = 1100)
        val phone = values(MirrorDetails.sections(null, later, measured, null), "Phone")
        assertEquals("4.0 Mbit/s", phone["Bitrate asked for"])
        assertEquals("11 (lower is sharper)", phone["Compression"])
        // No frame in between has no quality.
        assertEquals(MirrorDetails.MISSING, values(MirrorDetails.sections(null, measured.copy(at = 11.0), measured, null), "Phone")["Compression"])
    }

    @Test fun aSecondIsOneLineOfNumbers() {
        val meter = MirrorStat(MirrorStat.METER, MirrorStat.METER, mapOf("line" to "new=5 again=1"))
        val first = MirrorSample.of(stats + meter, 10.0).copy(qpSum = 100)
        val now = first.copy(at = 11.0, captured = 130, encoded = 95, bytes = 2_000_000, qpSum = 155)
        assertEquals("second encoder=c2.exynos.h264.encoder size=576x1280 in=30 encoded=5 sent_kbps=8000 qp_avg=11 limited=bandwidth loss=0.01 rtt_ms=12 wifi_lock=low-latency new=5 again=1", MirrorDetails.line(now, first, "low-latency"))
        assertEquals("second encoder=? size=?x? in=? encoded=? sent_kbps=? qp_avg=? limited=? loss=? rtt_ms=? wifi_lock=none", MirrorDetails.line(MirrorSample(1.0), null, "none"))
    }

    @Test fun nothingIsInventedForWhatIsNotMeasured() {
        fun phone(now: MirrorSample, before: MirrorSample?) = values(MirrorDetails.sections(null, now, before, null), "Phone")
        assertTrue(MirrorDetails.sections(null, MirrorSample(1.0), null, null).flatMap { it.rows }.all { it.value == MirrorDetails.MISSING })
        // One sample has no rate; neither do two at the same moment, or a counter that started over.
        assertEquals(MirrorDetails.MISSING, phone(sample, null)["Encoded"])
        assertEquals(MirrorDetails.MISSING, phone(sample, sample)["Encoded"])
        assertEquals(MirrorDetails.MISSING, phone(sample.copy(at = 11.0, encoded = 5), sample)["Encoded"])
        assertEquals(MirrorDetails.MISSING, phone(sample.copy(at = 11.0, encoded = null), sample)["Encoded"])
        assertEquals(MirrorDetails.MISSING, phone(sample.copy(at = 11.0), sample.copy(encoded = null))["Encoded"])
    }

    @Test fun encodersAndLimitsInWords() {
        fun row(label: String, s: MirrorSample) = values(MirrorDetails.sections(null, s, null, null), "Phone")[label]
        assertEquals("Software (libvpx)", row("Encoder", sample.copy(encoder = "libvpx")))
        assertEquals("Software (c2.android.avc.encoder)", row("Encoder", sample.copy(encoder = "c2.android.avc.encoder")))
        assertEquals("Hardware (OMX.qcom.video.encoder.avc)", row("Encoder", sample.copy(encoder = "OMX.qcom.video.encoder.avc")))
        // An unknown name is shown as it is, with no claim.
        assertEquals("SomethingNew", row("Encoder", sample.copy(encoder = "SomethingNew")))
        assertEquals("Nothing", row("Held back by", sample.copy(limitedBy = "none")))
        assertEquals("Phone’s processor", row("Held back by", sample.copy(limitedBy = "cpu")))
        assertEquals("Other", row("Held back by", sample.copy(limitedBy = "other")))
    }

    @Test fun theTvsNumbersAreShownAsItSendsThem() {
        val tv: MirrorTvStats = WireJson.decodeFromString("""{"connection":"connected","since":12.5,"video":{"codec":"H264","decoder":"software","width":576,"height":1280,
            "received_fps":30.0,"decoded_fps":29.6,"presented_fps":null,"bitrate":2000000,"packets_lost":0,"jitter":0.002,"dropped":4,"pending":1,"longest_stall":0.25,
            "renderer":{"backpressure":false,"restarts":2}},"audio":{"state":"playing","codec":"opus","drift":0.0}}""")
        val rows = values(MirrorDetails.sections(null, sample, null, tv), "TV")
        assertEquals("H264, software", rows["Decoder"])
        assertEquals("576 × 1280", rows["Picture size"])
        assertEquals("30 frames a second", rows["Received"])
        assertEquals("30 frames a second", rows["Decoded"])
        assertEquals(MirrorDetails.MISSING, rows["Shown"])
        assertEquals("4", rows["Dropped"])
        assertEquals("1", rows["Waiting"])
        assertEquals("250 ms", rows["Longest pause"])
        assertEquals("Yes", rows["Player keeps up"])
        assertEquals("2", rows["Player restarts"])
        assertEquals("Playing", rows["Sound"])
        val busy = MirrorTvStats(video = MirrorTvVideo(renderer = MirrorTvRenderer(backpressure = true)))
        assertEquals("No", values(MirrorDetails.sections(null, sample, null, busy), "TV")["Player keeps up"])
        // The picture goes on when the TV can't play the sound, and the panel says so.
        val silent = MirrorTvStats(audio = MirrorTvAudio("unavailable"))
        assertEquals("Unavailable", values(MirrorDetails.sections(null, sample, null, silent), "TV")["Sound"])
    }

    @Test fun onlyLocalHostCandidatesLeaveThePhone() {
        fun local(address: String, type: String = "host") = MirrorSignals.isLocalHost("candidate:1 1 udp 2122260223 $address 50000 typ $type generation 0")
        listOf("10.1.2.3", "172.16.0.1", "172.31.255.1", "192.168.1.5", "169.254.1.1", "fd12:3456::1", "FC00::1", "fe80::1", "febf::1", "1f2e-3d.local").forEach { assertTrue(it, local(it)) }
        listOf("203.0.113.9", "172.32.0.1", "172.15.0.1", "192.169.0.1", "169.253.0.1", "100.64.0.1", "2001:db8::1", "fec0::1", "::1", "example").forEach { assertTrue(it, !local(it)) }
        assertTrue(!local("192.168.1.2", "srflx"))
        assertTrue(!MirrorSignals.isLocalHost("typ host"))
        assertTrue(!MirrorSignals.isLocalHost("nonsense"))
    }
}
