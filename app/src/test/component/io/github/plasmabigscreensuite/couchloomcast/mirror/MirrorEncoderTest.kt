package io.github.plasmabigscreensuite.couchloomcast.mirror

import io.github.plasmabigscreensuite.couchloomcast.core.MirrorMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.webrtc.EncodedImage
import org.webrtc.JavaI420Buffer
import org.webrtc.VideoCodecInfo
import org.webrtc.VideoCodecStatus
import org.webrtc.VideoEncoder
import org.webrtc.VideoEncoderFactory
import org.webrtc.VideoEncoderFallback
import org.webrtc.VideoFrame
import java.nio.ByteBuffer

/** Stands in for a phone's hardware encoder; every answer differs from the interface's default. */
private class FakeEncoder : VideoEncoder {
    val calls = mutableListOf<String>()
    var callback: VideoEncoder.Callback? = null
    var busy = false
    val limits = arrayOf(VideoEncoder.ResolutionBitrateLimits(1, 2, 3, 4))
    val info = VideoEncoder.EncoderInfo(2, true)
    override fun initEncode(settings: VideoEncoder.Settings, callback: VideoEncoder.Callback) = VideoCodecStatus.OK.also { calls += "init ${settings.width}x${settings.height}"; this.callback = callback }
    override fun release() = VideoCodecStatus.OK.also { calls += "release" }
    override fun encode(frame: VideoFrame, info: VideoEncoder.EncodeInfo) = if (busy) VideoCodecStatus.NO_OUTPUT else VideoCodecStatus.OK
    override fun setRateAllocation(allocation: VideoEncoder.BitrateAllocation, framerate: Int) = VideoCodecStatus.OK.also { calls += "allocation ${allocation.sum} $framerate" }
    override fun setRates(rates: VideoEncoder.RateControlParameters) = VideoCodecStatus.OK.also { calls += "rates ${rates.bitrate.sum} ${rates.framerateFps}" }
    override fun getScalingSettings(): VideoEncoder.ScalingSettings = VideoEncoder.ScalingSettings.OFF
    override fun getImplementationName() = "c2.vendor.avc.encoder"
    override fun getEncoderInfo() = info
    override fun getResolutionBitrateLimits() = limits
    override fun isHardwareEncoder() = true
}

private class FakeFactory(private val encoder: VideoEncoder?, private vararg val codecs: String) : VideoEncoderFactory {
    override fun createEncoder(info: VideoCodecInfo) = encoder
    override fun getSupportedCodecs() = codecs.map { VideoCodecInfo(it, emptyMap(), emptyList()) }.toTypedArray()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MirrorEncoderTest {
    private val inner = FakeEncoder()
    private val meter = MirrorMeter()
    private val encoder = MirrorEncoder(inner, meter, 30)

    private fun rates(bps: Int, fps: Double) = VideoEncoder.RateControlParameters(VideoEncoder.BitrateAllocation(arrayOf(intArrayOf(bps))), fps)

    private fun image(bytes: Int, key: Boolean, qp: Int?) = EncodedImage.builder().setBuffer(ByteBuffer.allocateDirect(bytes)) {}
        .setFrameType(if (key) EncodedImage.FrameType.VideoFrameKey else EncodedImage.FrameType.VideoFrameDelta).setQp(qp).createEncodedImage()

    @Test fun whatGoesInAndComesOutIsMeasuredAndPassedOn() {
        val out = mutableListOf<EncodedImage>()
        assertEquals(VideoCodecStatus.OK, encoder.initEncode(VideoEncoder.Settings(1, 570, 1280, 4000, 30, 1, true, VideoEncoder.Capabilities(false))) { image, _ -> out += image })
        val frame = VideoFrame(JavaI420Buffer.wrap(2, 2, ByteBuffer.allocateDirect(4), 2, ByteBuffer.allocateDirect(1), 1, ByteBuffer.allocateDirect(1), 1, null), 0, 1)
        val delta = VideoEncoder.EncodeInfo(arrayOf(EncodedImage.FrameType.VideoFrameDelta))
        assertEquals(VideoCodecStatus.OK, encoder.encode(frame, delta))
        inner.busy = true
        assertEquals(VideoCodecStatus.NO_OUTPUT, encoder.encode(frame, delta))
        val key = image(50_000, key = true, qp = 20)
        inner.callback!!.onEncodedFrame(key, VideoEncoder.CodecSpecificInfo())
        inner.callback!!.onEncodedFrame(image(1_000, key = false, qp = 11), VideoEncoder.CodecSpecificInfo())
        assertSame(key, out.first())
        assertEquals(2, out.size)
        assertEquals("new=0 again=0 left_out=0 offered=2 refused=1 out=2 keys=1 out_kbit=408 largest_kbit=400 qp=11..20 target_kbps=? told_kbps=0..0 saved_kbit=0", meter.take())
        assertEquals(listOf("init 570x1280"), inner.calls)
    }

    @Test fun aStillScreenDoesNotSlowTheEncodersClock() {
        // Scrolling, a still screen's one picture a second, and the first second of the next scroll.
        listOf(29.0, 4.0, 1.0, 1.0, 30.0).forEach { encoder.setRates(rates(4_000_000, it)) }
        assertEquals(List(5) { "rates 4000000 30.0" }, inner.calls)
        // The bitrate still follows the network.
        encoder.setRates(rates(900_000, 1.0))
        assertEquals("rates 900000 30.0", inner.calls.last())
        assertTrue(meter.take().endsWith("target_kbps=900 measured_fps=1 told_fps=30"))
    }

    @Test fun aStillScreenLowersTheEncodersBitrateAndMotionBringsItBack() {
        encoder.initEncode(VideoEncoder.Settings(1, 570, 1280, 8000, 30, 1, true, VideoEncoder.Capabilities(false))) { _, _ -> }
        encoder.setRates(rates(8_000_000, 30.0))
        val frame = VideoFrame(JavaI420Buffer.wrap(2, 2, ByteBuffer.allocateDirect(4), 2, ByteBuffer.allocateDirect(1), 1, ByteBuffer.allocateDirect(1), 1, null), 0, 1)
        fun picture(bytes: Int) {
            encoder.encode(frame, VideoEncoder.EncodeInfo(arrayOf(EncodedImage.FrameType.VideoFrameDelta)))
            inner.callback!!.onEncodedFrame(image(bytes, key = false, qp = 11), VideoEncoder.CodecSpecificInfo())
        }
        repeat(60) { picture(5_000) }
        val still = inner.calls.last().split(' ')
        assertTrue(still.toString(), still[1].toInt() < 2_000_000)
        assertEquals("30.0", still[2])
        // WebRTC repeats its target every second: the still screen's bitrate stays.
        encoder.setRates(rates(8_000_000, 4.0))
        assertTrue(inner.calls.last().split(' ')[1].toInt() < 2_000_000)
        repeat(2) { picture(70_000) }
        encoder.encode(frame, VideoEncoder.EncodeInfo(arrayOf(EncodedImage.FrameType.VideoFrameDelta)))
        assertEquals("rates 8000000 30.0", inner.calls.last())
        // The same bitrate is not told again for each picture.
        val told = inner.calls.size
        repeat(5) { picture(70_000) }
        assertEquals(told, inner.calls.size)
    }

    @Test fun aNewPictureSizeStartsWithTheFullBitrate() {
        val settings = VideoEncoder.Settings(1, 570, 1280, 8000, 30, 1, true, VideoEncoder.Capabilities(false))
        val frame = VideoFrame(JavaI420Buffer.wrap(2, 2, ByteBuffer.allocateDirect(4), 2, ByteBuffer.allocateDirect(1), 1, ByteBuffer.allocateDirect(1), 1, null), 0, 1)
        val delta = VideoEncoder.EncodeInfo(arrayOf(EncodedImage.FrameType.VideoFrameDelta))
        encoder.initEncode(settings) { _, _ -> }
        encoder.setRates(rates(8_000_000, 30.0))
        repeat(60) { encoder.encode(frame, delta); inner.callback!!.onEncodedFrame(image(5_000, key = false, qp = 11), VideoEncoder.CodecSpecificInfo()) }
        encoder.initEncode(settings) { _, _ -> }
        encoder.encode(frame, delta)
        assertEquals("rates 8000000 30.0", inner.calls.last())
    }

    @Test fun theEncodersOwnAnswersAreGivenNotTheInterfacesDefaults() {
        assertEquals("c2.vendor.avc.encoder", encoder.implementationName)
        assertTrue(encoder.isHardwareEncoder)
        assertSame(inner.info, encoder.encoderInfo)
        assertSame(inner.limits, encoder.resolutionBitrateLimits)
        assertSame(VideoEncoder.ScalingSettings.OFF, encoder.scalingSettings)
        encoder.setRateAllocation(VideoEncoder.BitrateAllocation(arrayOf(intArrayOf(5))), 7)
        encoder.release()
        assertEquals(listOf("allocation 5 7", "release"), inner.calls)
    }

    @Test fun theSoftwareEncoderStaysBehindTheHardwareOne() {
        val h264 = VideoCodecInfo("H264", emptyMap(), emptyList())
        val software = FakeEncoder()
        fun create(hard: VideoEncoder?, soft: VideoEncoder?) = MirrorEncoderFactory(FakeFactory(hard), FakeFactory(soft), meter, 30).createEncoder(h264)
        assertTrue(create(inner, software) is VideoEncoderFallback)
        assertTrue(create(inner, null) is MirrorEncoder)
        assertSame(software, create(null, software))
        assertNull(create(null, null))
        val codecs = MirrorEncoderFactory(FakeFactory(null, "H264", "VP8"), FakeFactory(null, "VP8", "AV1"), meter, 30).supportedCodecs.map { it.name }
        assertEquals(listOf("VP8", "AV1", "H264"), codecs)
    }
}
