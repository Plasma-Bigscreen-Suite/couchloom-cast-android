package io.github.plasmabigscreensuite.couchloomcast.mirror

import io.github.plasmabigscreensuite.couchloomcast.core.EncoderBudget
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
    private val fps: Int,
) : VideoEncoderFactory {
    override fun createEncoder(info: VideoCodecInfo): VideoEncoder? {
        val behind = software.createEncoder(info)
        val first = hardware.createEncoder(info)?.let { MirrorEncoder(it, meter, fps) } ?: return behind
        return if (behind == null) first else VideoEncoderFallback(behind, first)
    }

    override fun getSupportedCodecs(): Array<VideoCodecInfo> = (software.supportedCodecs.toList() + hardware.supportedCodecs).distinct().toTypedArray()
}

/**
 * A hardware encoder that is told a bitrate by [EncoderBudget], so a still screen does not leave it
 * with seconds of saved bits, and always the session's own rate, [fps]. [meter] counts what goes in
 * and comes out.
 *
 * The steady rate does not stop the saving by itself. It keeps the budget's account true on every
 * phone: libwebrtc stamps each picture for the codec by the rate it is told, and the measured rate
 * falls to a few pictures a second on a still screen. An encoder that goes by those stamps would
 * then credit a picture with far more than the one picture's share the budget counts. The stamps are
 * only the codec's: the TV's timing comes from the capture time.
 */
class MirrorEncoder(private val inner: VideoEncoder, private val meter: MirrorMeter, private val fps: Int) : VideoEncoder {
    private val budget = EncoderBudget(fps)

    /** Also called for every new picture size: libwebrtc starts the encoder afresh for it. */
    override fun initEncode(settings: VideoEncoder.Settings, callback: VideoEncoder.Callback): VideoCodecStatus {
        budget.reset()
        return inner.initEncode(settings) { image, info ->
            val size = image.buffer.remaining()
            budget.encoded(size, image.qp)
            meter.encoded(size, image.frameType == EncodedImage.FrameType.VideoFrameKey, image.qp)
            callback.onEncodedFrame(image, info)
        }
    }

    override fun encode(frame: VideoFrame, info: VideoEncoder.EncodeInfo): VideoCodecStatus {
        val before = budget.told
        if (budget.next() != before) tell()
        meter.budget(budget.told, budget.saved)
        return inner.encode(frame, info).also { meter.offered(taken = it == VideoCodecStatus.OK) }
    }

    override fun setRates(rates: VideoEncoder.RateControlParameters): VideoCodecStatus {
        budget.target = rates.bitrate.sum
        budget.next()
        meter.rates(rates.bitrate.sum, rates.framerateFps, fps.toDouble())
        return tell()
    }

    private fun tell(): VideoCodecStatus =
        inner.setRates(VideoEncoder.RateControlParameters(VideoEncoder.BitrateAllocation(arrayOf(intArrayOf(budget.told))), fps.toDouble()))

    // Passed on as they are; the ones with a default in the interface too, or its default would answer.
    override fun release(): VideoCodecStatus = inner.release()
    override fun setRateAllocation(allocation: VideoEncoder.BitrateAllocation, framerate: Int): VideoCodecStatus = inner.setRateAllocation(allocation, framerate)
    override fun getScalingSettings(): VideoEncoder.ScalingSettings = inner.scalingSettings
    override fun getImplementationName(): String = inner.implementationName
    override fun getEncoderInfo(): VideoEncoder.EncoderInfo = inner.encoderInfo
    override fun getResolutionBitrateLimits(): Array<VideoEncoder.ResolutionBitrateLimits> = inner.resolutionBitrateLimits
    override fun isHardwareEncoder(): Boolean = inner.isHardwareEncoder
}
