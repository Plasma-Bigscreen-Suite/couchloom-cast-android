package io.github.plasmabigscreensuite.couchloomcast.core

import org.junit.Assert.assertEquals
import org.junit.Test

class MirrorQualityTest {
    /** A phone with these hardware encoders, which keep up with sizes to [longEdge] at [fps]. */
    private class Phone(vararg val codecs: String, val longEdge: Int = 1920, val fps: Int = 60) : EncoderAbility {
        override fun hardware(codec: String) = codec in codecs
        override fun keepsUp(codec: String, width: Int, height: Int, fps: Int) = width <= longEdge && fps <= this.fps
    }

    private val tv = MirrorCapabilities(videoCodecs = listOf("VP8", "H264"), stats = true)

    @Test fun profilesAreStoredByTheContractsNames() {
        assertEquals(listOf("auto", "low_latency", "balanced", "high"), MirrorProfile.entries.map { it.id })
        MirrorProfile.entries.forEach { assertEquals(it, MirrorProfile.of(it.id)) }
        assertEquals(MirrorProfile.AUTO, MirrorProfile.of(null))
        assertEquals(MirrorProfile.AUTO, MirrorProfile.of("ultra"))
        MirrorProfile.entries.forEach { p -> assertEquals(p.name, true, p.floorKbps < p.startKbps && p.startKbps <= p.maxKbps) }
    }

    @Test fun aCapablePhoneAndTvGetTheWholeProfile() {
        val p = MirrorPlan.of(MirrorProfile.HIGH, Phone("H264", "VP8"), tv)
        assertEquals(MirrorPlan(MirrorProfile.HIGH, 1920, 1080, 60, 10000, 8000, 16000, listOf("H264", "VP8")), p)
        assertEquals("High quality: up to 1080p, 60 frames a second", p.summary)
        assertEquals(true, MirrorPlan.of(MirrorProfile.AUTO, Phone(), tv, audio = true).audio)
    }

    @Test fun anOlderTvNeverGetsMoreThanThirtyFrames() {
        val p = MirrorPlan.of(MirrorProfile.HIGH, Phone("H264"), null)
        assertEquals(30, p.fps)
        assertEquals(1920, p.longEdge)
        assertEquals(listOf("H264", "VP8"), p.codecs)
    }

    @Test fun aPhoneThatCannotKeepUpGetsLess() {
        MirrorPlan.of(MirrorProfile.HIGH, Phone("H264", fps = 30), tv).let { assertEquals(listOf(1920, 30, 16000), listOf(it.longEdge, it.fps, it.maxKbps)) }
        // Not 1080p at all: 720p, with the bitrate a 720p picture can use.
        val small = MirrorPlan.of(MirrorProfile.HIGH, Phone("H264", longEdge = 1280), tv)
        assertEquals(MirrorPlan(MirrorProfile.HIGH, 1280, 720, 30, 6000, 3000, 6000, listOf("H264", "VP8")), small)
        assertEquals("High quality: up to 720p, 30 frames a second", small.summary)
    }

    @Test fun softwareEncodingGoesWithVp8At720p() {
        val p = MirrorPlan.of(MirrorProfile.BALANCED, Phone(), tv)
        assertEquals(listOf("VP8", "H264"), p.codecs)
        assertEquals(listOf(1280, 720, 30), listOf(p.longEdge, p.shortEdge, p.fps))
        // Hardware for VP8 alone: that one.
        assertEquals(listOf("VP8", "H264"), MirrorPlan.of(MirrorProfile.BALANCED, Phone("VP8"), tv).codecs)
    }

    @Test fun onlyWhatTheTvAdvertisesIsPutFirst() {
        assertEquals(listOf("VP8"), MirrorPlan.of(MirrorProfile.AUTO, Phone("H264"), tv.copy(videoCodecs = listOf("vp8", "AV1"))).codecs)
        // Nothing this phone knows, or nothing said: the usual order, and the TV's answer decides.
        assertEquals(listOf("H264", "VP8"), MirrorPlan.of(MirrorProfile.AUTO, Phone("H264"), tv.copy(videoCodecs = listOf("AV1"))).codecs)
        assertEquals(listOf("H264", "VP8"), MirrorPlan.of(MirrorProfile.AUTO, Phone("H264"), MirrorCapabilities()).codecs)
    }

    @Test fun sizesFitTheBoxEitherWayRoundWithEvenEdges() {
        assertEquals(576 to 1280, MirrorSizing.scale(1080, 2400))
        assertEquals(1280 to 576, MirrorSizing.scale(2400, 1080))
        assertEquals(1920 to 864, MirrorSizing.scale(2400, 1080, 1920, 1080))
        // A tablet's or a split screen's squarer shape is held by the short edge.
        assertEquals(960 to 720, MirrorSizing.scale(2000, 1500))
        assertEquals(720 to 720, MirrorSizing.scale(1080, 1080))
        // Small content is never enlarged, and no size at all gets the box.
        assertEquals(320 to 470, MirrorSizing.scale(321, 471))
        assertEquals(2 to 1280, MirrorSizing.scale(1, 4000))
        assertEquals(720 to 1280, MirrorSizing.scale(0, 0))
        // On a slow link: smaller, same shape.
        assertEquals(384 to 852, MirrorSizing.scale(1080, 2400, reduce = 1.5))
        assertEquals(640 to 288, MirrorSizing.scale(2400, 1080, reduce = 2.0))
    }
}
