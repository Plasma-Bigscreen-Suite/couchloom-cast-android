package io.github.plasmabigscreensuite.couchloomcast.mirror.audio

import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.AudioAvailability.Available
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.AudioAvailability.Unavailable
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.MirrorAudio.Switch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When audio is shared, why it is not, and what the switch says. */
class MirrorAudioTest {
    @Test fun captureNeedsAndroid10AndThePermission() {
        assertEquals(Unavailable(MirrorAudio.TOO_OLD), MirrorAudio.availability(28, true))
        assertEquals(Unavailable(MirrorAudio.NOT_ALLOWED), MirrorAudio.availability(29, false))
        assertEquals(Available, MirrorAudio.availability(29, true))
    }

    @Test fun thePermissionIsAskedForOnlyWhenItWouldBeUsed() {
        assertTrue(MirrorAudio.needsPermission(true, 34, true, false))
        assertFalse("switch off", MirrorAudio.needsPermission(false, 34, true, false))
        assertFalse("Android 9", MirrorAudio.needsPermission(true, 28, true, false))
        assertFalse("the TV can't", MirrorAudio.needsPermission(true, 34, false, false))
        assertFalse("the TV hasn't said", MirrorAudio.needsPermission(true, 34, null, false))
        assertFalse("allowed already", MirrorAudio.needsPermission(true, 34, true, true))
    }

    @Test fun audioIsAskedOfTheTvOnlyWhenEverythingAgrees() {
        assertNull(MirrorAudio.withoutAudio(true, Available, true))
        assertEquals(MirrorAudio.OFF_AT_START, MirrorAudio.withoutAudio(false, Available, true))
        assertEquals(MirrorAudio.TV_CANNOT, MirrorAudio.withoutAudio(true, Available, false))
        assertEquals("an older receiver never says", MirrorAudio.TV_CANNOT, MirrorAudio.withoutAudio(true, Available, null))
        assertEquals("denied", MirrorAudio.withoutAudio(true, Unavailable("denied"), true))
    }

    @Test fun theSwitchBeforeMirroring() {
        assertEquals(Switch(false, false, MirrorAudio.TOO_OLD), MirrorAudio.switch(28, true, true))
        assertEquals(Switch(false, false, MirrorAudio.CHECKING), MirrorAudio.switch(34, true, null))
        assertEquals(Switch(false, false, MirrorAudio.TV_CANNOT), MirrorAudio.switch(34, true, false))
        assertEquals(Switch(false, true, MirrorAudio.OFFER), MirrorAudio.switch(34, false, true))
        assertEquals(Switch(true, true, MirrorAudio.OFFER, explainPermission = true), MirrorAudio.switch(34, true, true))
    }

    @Test fun theSwitchDuringASession() {
        assertEquals(Switch(true, true, MirrorAudio.SHARING), MirrorAudio.switch(34, true, true, included = true, tvAudio = "playing"))
        assertEquals(Switch(true, true, MirrorAudio.TV_FAILED), MirrorAudio.switch(34, true, true, included = true, tvAudio = "unavailable"))
        assertEquals(Switch(false, true, MirrorAudio.PAUSED), MirrorAudio.switch(34, false, true, included = true))
        assertEquals(Switch(true, true, MirrorAudio.WAITING), MirrorAudio.switch(34, true, true, included = true, tvAudio = "off", waiting = true))
        assertEquals("off stays off", Switch(false, true, MirrorAudio.PAUSED), MirrorAudio.switch(34, false, true, included = true, waiting = true))
        assertEquals("no sound to come back", Switch(false, false, MirrorAudio.REFUSED), MirrorAudio.switch(34, true, true, included = false, note = MirrorAudio.REFUSED, waiting = true))
        assertEquals(Switch(false, false, MirrorAudio.REFUSED), MirrorAudio.switch(34, true, true, included = false, note = MirrorAudio.REFUSED))
        assertEquals(Switch(false, false, MirrorAudio.OFF_AT_START), MirrorAudio.switch(34, true, true, included = false))
    }
}

/** Opus for music in the offer and the answer. */
class MirrorAudioSdpTest {
    private fun sdp(vararg lines: String) = lines.joinToString("") { "$it\r\n" }

    private val video = arrayOf("m=video 9 UDP/TLS/RTP/SAVPF 96", "a=rtpmap:96 VP8/90000", "a=fmtp:96 x=1")
    private val offer = sdp("v=0", "a=group:BUNDLE 0 1", *video,
        "m=audio 9 UDP/TLS/RTP/SAVPF 111 63", "a=sendonly", "a=rtpmap:111 opus/48000/2", "a=fmtp:111 minptime=10;useinbandfec=1", "a=rtpmap:63 red/48000/2", "a=fmtp:63 111/111")

    @Test fun theOfferAnnouncesStereoAndNothingElseChanges() {
        assertEquals(offer.replace("minptime=10;useinbandfec=1", "minptime=10;useinbandfec=1;stereo=1;sprop-stereo=1"), MirrorAudioSdp.offer(offer))
        val videoOnly = sdp("v=0", *video)
        assertEquals(videoOnly, MirrorAudioSdp.offer(videoOnly))
    }

    @Test fun theAnswerAsksForStereoAtAMusicBitrate() {
        val answer = sdp("v=0", *video, "m=audio 9 UDP/TLS/RTP/SAVPF 111", "a=recvonly", "a=rtpmap:111 opus/48000/2", "a=fmtp:111 stereo=0; useinbandfec=1")
        assertTrue(MirrorAudioSdp.answer(answer).contains("\r\na=fmtp:111 useinbandfec=1;stereo=1;maxaveragebitrate=160000;usedtx=0\r\n"))
        // Without an fmtp line of its own (aiortc may leave it out) one is added after the codec.
        val bare = sdp("v=0", "m=audio 9 UDP/TLS/RTP/SAVPF 96", "a=rtpmap:96 opus/48000/2", "a=recvonly")
        assertEquals(sdp("v=0", "m=audio 9 UDP/TLS/RTP/SAVPF 96", "a=rtpmap:96 opus/48000/2", "a=fmtp:96 stereo=1;maxaveragebitrate=160000;usedtx=0", "a=recvonly"), MirrorAudioSdp.answer(bare))
        // No Opus: nothing to say.
        val pcm = sdp("v=0", "m=audio 9 UDP/TLS/RTP/SAVPF 0", "a=rtpmap:0 PCMU/8000")
        assertEquals(pcm, MirrorAudioSdp.answer(pcm))
    }

    @Test fun anAnswerTakesTheAudioOrNot() {
        fun audio(port: Int, direction: String) = sdp("v=0", *video, "m=audio $port UDP/TLS/RTP/SAVPF 111", "a=rtpmap:111 opus/48000/2", direction)
        assertTrue(MirrorAudioSdp.accepted(audio(9, "a=recvonly")))
        assertFalse(MirrorAudioSdp.accepted(audio(0, "a=recvonly")))
        assertFalse(MirrorAudioSdp.accepted(audio(9, "a=inactive")))
        assertFalse(MirrorAudioSdp.accepted(audio(9, "a=sendonly")))
        assertFalse("no audio section", MirrorAudioSdp.accepted(sdp("v=0", *video)))
    }
}
