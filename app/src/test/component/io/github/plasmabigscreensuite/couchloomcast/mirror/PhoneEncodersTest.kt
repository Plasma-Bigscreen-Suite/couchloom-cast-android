package io.github.plasmabigscreensuite.couchloomcast.mirror

import android.media.MediaCodecInfo
import android.media.MediaFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowMediaCodecList

private fun encoder(name: String, mime: String, hardware: Boolean, encoder: Boolean = true, height: Int = 1920) {
    val format = MediaFormat.createVideoFormat(mime, 1920, height)
    ShadowMediaCodecList.addCodec(
        MediaCodecInfoBuilder.newBuilder().setName(name).setIsEncoder(encoder).setIsHardwareAccelerated(hardware).setIsVendor(hardware).setIsSoftwareOnly(!hardware)
            .setCapabilities(MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder().setMediaFormat(format).setIsEncoder(encoder)
                .setProfileLevels(arrayOf(MediaCodecInfo.CodecProfileLevel().apply {
                    profile = MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline; level = MediaCodecInfo.CodecProfileLevel.AVCLevel42
                }))
                .setColorFormats(intArrayOf(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)).build())
            .build(),
    )
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneEncodersTest {
    @Test fun onlyAHardwareEncoderCounts() {
        encoder("c2.exynos.h264.encoder", "video/avc", hardware = true)
        encoder("c2.android.vp8.encoder", "video/x-vnd.on2.vp8", hardware = false)
        encoder("c2.exynos.vp8.decoder", "video/x-vnd.on2.vp8", hardware = true, encoder = false)
        val phone = PhoneEncoders()
        assertTrue(phone.hardware("H264"))
        assertFalse(phone.hardware("VP8"))
        assertTrue(phone.keepsUp("H264", 1280, 720, 30))
        assertFalse("more than any phone encodes", phone.keepsUp("H264", 16384, 16384, 240))
        assertFalse(phone.keepsUp("VP8", 1280, 720, 30))
    }

    @Test fun anEncoderThatCannotDoPortraitDoesNotKeepUp() {
        ShadowMediaCodecList.reset()
        encoder("c2.vendor.h264.encoder", "video/avc", hardware = true, height = 1080)
        assertTrue(PhoneEncoders().hardware("H264"))
        assertFalse(PhoneEncoders().keepsUp("H264", 1920, 1080, 30))
    }
}

/** Before Android 10 the name says whether it is hardware. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhoneEncodersPTest {
    @Test fun androidsOwnCodecsAreSoftware() {
        ShadowMediaCodecList.reset()
        listOf("OMX.google.h264.encoder" to "video/avc", "c2.android.avc.encoder" to "video/avc", "OMX.qcom.video.encoder.vp8" to "video/x-vnd.on2.vp8").forEach { (name, mime) ->
            ShadowMediaCodecList.addCodec(MediaCodecInfoBuilder.newBuilder().setName(name).setIsEncoder(true)
                .setCapabilities(MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder().setMediaFormat(MediaFormat.createVideoFormat(mime, 1280, 720)).setIsEncoder(true)
                    .setProfileLevels(arrayOf(MediaCodecInfo.CodecProfileLevel())).setColorFormats(intArrayOf(1)).build()).build())
        }
        val phone = PhoneEncoders()
        assertEquals(listOf(false, true), listOf(phone.hardware("H264"), phone.hardware("VP8")))
    }
}
