package io.github.plasmabigscreensuite.couchloomcast.mirror

import io.github.plasmabigscreensuite.couchloomcast.core.MirrorMeter
import org.webrtc.EncodedImage
import org.webrtc.VideoCodecInfo
import org.webrtc.VideoCodecStatus
import org.webrtc.VideoEncoder
import org.webrtc.VideoEncoderFactory
import org.webrtc.VideoEncoderFallback
import org.webrtc.VideoFrame

/**
 * libwebrtc's encoders as its `DefaultVideoEncoderFactory` puts them together (hardware first, its
 * software one behind it), with [MirrorEncoder] around the hardware ones.
 */
class MirrorEncoderFactory(
    private val hardware: VideoEncoderFactory,
    private val software: VideoEncoderFactory,
    private val meter: MirrorMeter,
) : VideoEncoderFactory {
    override fun createEncoder(info: VideoCodecInfo): VideoEncoder? {
        val behind = software.createEncoder(info)
        val first = hardware.createEncoder(info)?.let { MirrorEncoder(it, meter) } ?: return behind
        return if (behind == null) first else VideoEncoderFallback(behind, first)
    }

    override fun getSupportedCodecs(): Array<VideoCodecInfo> = (software.supportedCodecs.toList() + hardware.supportedCodecs).distinct().toTypedArray()
}

/** A hardware encoder with [meter] on what goes in and comes out. */
class MirrorEncoder(private val inner: VideoEncoder, private val meter: MirrorMeter) : VideoEncoder {
    override fun initEncode(settings: VideoEncoder.Settings, callback: VideoEncoder.Callback): VideoCodecStatus =
        inner.initEncode(settings) { image, info ->
            meter.encoded(image.buffer.remaining(), image.frameType == EncodedImage.FrameType.VideoFrameKey, image.qp)
            callback.onEncodedFrame(image, info)
        }

    override fun encode(frame: VideoFrame, info: VideoEncoder.EncodeInfo): VideoCodecStatus =
        inner.encode(frame, info).also { meter.offered(taken = it == VideoCodecStatus.OK) }

    override fun setRates(rates: VideoEncoder.RateControlParameters): VideoCodecStatus {
        meter.rates(rates.bitrate.sum, rates.framerateFps, rates.framerateFps)
        return inner.setRates(rates)
    }

    // Passed on as they are; the ones with a default in the interface too, or its default would answer.
    override fun release(): VideoCodecStatus = inner.release()
    override fun setRateAllocation(allocation: VideoEncoder.BitrateAllocation, framerate: Int): VideoCodecStatus = inner.setRateAllocation(allocation, framerate)
    override fun getScalingSettings(): VideoEncoder.ScalingSettings = inner.scalingSettings
    override fun getImplementationName(): String = inner.implementationName
    override fun getEncoderInfo(): VideoEncoder.EncoderInfo = inner.encoderInfo
    override fun getResolutionBitrateLimits(): Array<VideoEncoder.ResolutionBitrateLimits> = inner.resolutionBitrateLimits
    override fun isHardwareEncoder(): Boolean = inner.isHardwareEncoder
}
