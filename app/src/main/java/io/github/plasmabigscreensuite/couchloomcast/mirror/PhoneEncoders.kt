package io.github.plasmabigscreensuite.couchloomcast.mirror

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import io.github.plasmabigscreensuite.couchloomcast.core.EncoderAbility

/** This phone's hardware video encoders, as Android lists them. */
class PhoneEncoders : EncoderAbility {
    private val encoders by lazy { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder && isHardware(it) } }

    override fun hardware(codec: String): Boolean = encoders.any { type(codec) in it.supportedTypes }

    /** Both ways round: the phone turns while it mirrors. */
    override fun keepsUp(codec: String, width: Int, height: Int, fps: Int): Boolean = encoders.any { info ->
        val video = if (type(codec) in info.supportedTypes) info.getCapabilitiesForType(type(codec)).videoCapabilities else null
        video != null && video.areSizeAndRateSupported(width, height, fps.toDouble()) && video.areSizeAndRateSupported(height, width, fps.toDouble())
    }

    private fun type(codec: String) = if (codec == "H264") MediaFormat.MIMETYPE_VIDEO_AVC else MediaFormat.MIMETYPE_VIDEO_VP8

    private fun isHardware(info: MediaCodecInfo): Boolean = if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated
        // Before Android 10 only the name tells: these are Android's own software codecs.
        else !info.name.startsWith("OMX.google.") && !info.name.startsWith("c2.android.")
}
