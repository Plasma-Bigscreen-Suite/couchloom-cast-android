package io.github.plasmabigscreensuite.couchloomcast.mirror.audio

import androidx.test.core.app.ApplicationProvider
import io.github.plasmabigscreensuite.couchloomcast.TestApp
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorCapabilities
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorCreated
import io.github.plasmabigscreensuite.couchloomcast.core.TvCapabilities
import io.github.plasmabigscreensuite.couchloomcast.idle
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeAudioSender
import io.github.plasmabigscreensuite.couchloomcast.testing.apiError
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class MirrorAudioSessionTest {
    private val app: TestApp get() = ApplicationProvider.getApplicationContext()
    private val sender = FakeAudioSender()
    private val audio get() = app.controller.ui.value.mirrorAudio
    private val answer = "v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=rtpmap:111 opus/48000/2\r\na=recvonly\r\n"

    /** A session the TV agreed to play audio for, unless [tvAccepts] is false. */
    private fun session(tvAccepts: Boolean = true): MirrorAudioSession {
        val info = app.api.onInfo()
        app.api.onInfo = { info.copy(capabilities = TvCapabilities(MirrorCapabilities(audio = true))) }
        app.api.onMirrorStart = { MirrorCreated("m-1", audio = tvAccepts) }
        app.pair()
        want(true)
        return MirrorAudioSession(app.controller, sender, app.scope).also { runBlocking { it.create(app.encoders) } }
    }

    private fun want(on: Boolean) { app.controller.setSetting("mirror_audio", on); idle() }

    @Test fun theSwitchPausesAndResumesTheSoundWithinTheSession() {
        val s = session()
        assertTrue(app.api.called("mirrorStart auto true"))
        assertEquals(true, audio.included)
        assertTrue(s.start(projection())); idle()
        want(false); want(true)
        assertEquals(listOf("start", "enabled true", "enabled false", "enabled true"), sender.calls)
        assertEquals(MirrorAudioSdp.offer(answer), s.offer(answer))
        assertEquals(MirrorAudioSdp.answer(answer), s.answer(answer))
        assertEquals("the audio stays in the session", true, audio.included)
        s.stop()
        assertNull(audio.included)
        want(false)
        assertEquals("nothing follows the switch after the end", "stop", sender.calls.last())
    }

    @Test fun aTvThatDeclinesAudioStartsNoCapture() {
        val s = session(tvAccepts = false)
        assertEquals(false, audio.included)
        assertEquals(MirrorAudio.TV_CANNOT, audio.note)
        assertFalse(s.start(projection()))
        assertEquals("a picture-only session is left as it is", answer, s.offer(answer))
        assertEquals("v=0\n", s.answer("v=0\n"))
        s.failed(); idle()
        assertTrue(sender.calls.isEmpty())
    }

    @Test fun anAnswerWithoutTheAudioEndsTheCapture() {
        val s = session()
        s.start(projection()); idle()
        val declined = answer.replace("recvonly", "inactive")
        assertEquals(declined, s.answer(declined))
        assertEquals("stop", sender.calls.last())
        assertEquals(MirrorAudio.TV_CANNOT, audio.note)
    }

    @Test fun aCaptureAndroidRefusesIsVideoOnly() {
        sender.starts = false
        assertFalse(session().start(projection()))
        assertEquals(false, audio.included)
        assertEquals(MirrorAudio.REFUSED, audio.note)
    }

    @Test fun aCaptureThatBreaksLeavesThePicture() {
        val s = session()
        s.start(projection()); idle()
        s.failed(); idle()
        assertEquals("stop", sender.calls.last())
        assertEquals(MirrorAudio.STOPPED, audio.note)
    }

    @Test fun aTvThatRefusesToMirrorHasNoAudioState() {
        app.pair()
        app.api.fail["mirrorStart"] = { apiError("unavailable", 503) }
        assertNull(runBlocking { MirrorAudioSession(app.controller, sender, app.scope).create(app.encoders) })
        assertNull(audio.included)
    }
}
