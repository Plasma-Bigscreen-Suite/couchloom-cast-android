package io.github.plasmabigscreensuite.couchloomcast.voice

import android.Manifest
import android.app.Application
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.test.core.app.ApplicationProvider
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.PlaybackAudioSource
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.ShadowRecordBuilder
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.projection
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The recorder against Android's API, without Android's audio server: what is asked for, and that it is always given back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [ShadowRecordBuilder::class])
class AudioRecordMicrophoneTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val manager get() = app.getSystemService(AudioManager::class.java)
    private val microphone by lazy { AudioRecordMicrophone(app) }
    private val built get() = ShadowRecordBuilder.built
    /** What a read gives: bytes, or an error. */
    @Volatile private var result: (Int) -> Int = { it }

    private inner class Heard : Microphone.Listener {
        val frames = LinkedBlockingQueue<ByteArray>()
        val ends = LinkedBlockingQueue<Microphone.End>()
        val starts = CopyOnWriteArrayList<Unit>()
        override fun started() { starts += Unit }
        override fun audio(frame: ByteArray) { frames += frame }
        override fun ended(why: Microphone.End) { ends += why }
        fun frame(): ByteArray = checkNotNull(frames.poll(5, TimeUnit.SECONDS)) { "no sound" }
        fun end(): Microphone.End = checkNotNull(ends.poll(5, TimeUnit.SECONDS)) { "it goes on" }
    }

    @Before fun reset() {
        ShadowRecordBuilder.reset()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowAudioRecord.setSourceProvider {
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInByteArray(audioData: ByteArray, offset: Int, size: Int, blocking: Boolean): Int {
                    Thread.sleep(1)
                    audioData.fill(7, offset, offset + size)
                    return result(size)
                }
            }
        }
    }

    @After fun end() { result = { AudioRecord.ERROR }; finished(); ShadowAudioRecord.clearSource() }

    private fun threads() = Thread.getAllStackTraces().keys.filter { it.name == "voice-microphone" }
    private fun finished() = threads().forEach { it.join(5_000); assertTrue("the recorder's thread ends", !it.isAlive) }
    /** Nothing is left open: no thread, no record, and other apps may play again. */
    private fun assertGivenBack() {
        finished()
        assertTrue(built.filter { it.audioSource != null }.all { it.record.state == AudioRecord.STATE_UNINITIALIZED })
        assertSame(shadowOf(manager).lastAudioFocusRequest?.audioFocusRequest, shadowOf(manager).lastAbandonedAudioFocusRequest)
    }

    @Test fun recordsSpeechAtSixteenKilohertzAndGivesItBack() {
        val heard = Heard()
        val recording = microphone.open(heard)
        repeat(3) { heard.frame().let { assertEquals(640, it.size); assertEquals(7, it[0].toInt()) } }
        assertEquals(1, heard.starts.size)
        val one = built.single()
        assertEquals(MediaRecorder.AudioSource.VOICE_RECOGNITION, one.audioSource)
        assertNull("no playback capture", one.config)
        assertEquals(listOf(16_000, 1), listOf(one.format!!.sampleRate, one.format.channelCount))
        assertTrue("room for half a second", one.bufferSize >= 16_000)
        val focus = shadowOf(manager).lastAudioFocusRequest.audioFocusRequest
        assertEquals("other apps pause meanwhile", AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE, focus.focusGain)
        recording.close(); recording.close()
        assertGivenBack()
        assertNull("closed is not an end of its own", heard.ends.poll())
    }

    @Test fun aPhoneWithOtherFormatsIsConverted() {
        ShadowRecordBuilder.refuses = { it.sampleRate != 48_000 || it.channelCount != 2 }
        val heard = Heard()
        val recording = microphone.open(heard)
        assertEquals(640, heard.frame().size)
        assertEquals(listOf(48_000, 2), built.single().format!!.let { listOf(it.sampleRate, it.channelCount) })
        recording.close()
        assertGivenBack()
    }

    @Test fun withoutThePermissionNothingIsOpened() {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        assertEquals(Microphone.End.DENIED, Heard().also { microphone.open(it) }.end())
        assertTrue(built.isEmpty())
        assertNull("nor is anyone's playback touched", shadowOf(manager).lastAudioFocusRequest)
    }

    @Test fun aPhoneWithoutAMicrophoneSaysSo() {
        ShadowRecordBuilder.refuses = { true }
        assertEquals(Microphone.End.FAILED, Heard().also { microphone.open(it) }.end())
        assertGivenBack()
    }

    @Test fun aRecorderThatDoesNotStartOrBreaksIsReported() {
        ShadowRecordBuilder.onBuilt = { it.release() }
        assertEquals(Microphone.End.FAILED, Heard().also { microphone.open(it) }.end())
        assertGivenBack()
        ShadowRecordBuilder.onBuilt = {}
        val heard = Heard()
        microphone.open(heard); heard.frame()
        result = { AudioRecord.ERROR_DEAD_OBJECT }
        assertEquals(Microphone.End.FAILED, heard.end())
        assertGivenBack()
    }

    @Test fun duringACallItIsNotOpened() {
        manager.mode = AudioManager.MODE_IN_COMMUNICATION
        assertEquals(Microphone.End.TAKEN, Heard().also { microphone.open(it) }.end())
        manager.mode = AudioManager.MODE_NORMAL
        shadowOf(manager).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        assertEquals(Microphone.End.TAKEN, Heard().also { microphone.open(it) }.end())
        assertTrue(built.isEmpty())
    }

    @Test fun aCallThatComesInTakesIt() {
        val heard = Heard()
        microphone.open(heard); heard.frame()
        val focus = shadowOf(manager).lastAudioFocusRequest.listener
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertNotNull(heard.frame())
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(Microphone.End.TAKEN, heard.end())
        assertGivenBack()
    }

    /** Another app with precedence, or the microphone switched off for all apps: Android gives silence, not an error. */
    @Test fun aSilencedMicrophoneIsNotListenedTo() {
        val heard = Heard()
        microphone.open(heard); heard.frame()
        fun config(session: Int, silenced: Boolean) = shadowOf(manager).createActiveRecordingConfiguration(session, MediaRecorder.AudioSource.VOICE_RECOGNITION, app.packageName)
            .also { ReflectionHelpers.setField(it, "mClientSilenced", silenced) }
        val ours = built.single().record.audioSessionId
        shadowOf(manager).setActiveRecordingConfigurations(listOf(config(ours, false), config(ours + 1, true)), true)
        heard.frames.clear(); heard.frame(); heard.frame()
        assertNull("someone else's silence is not ours", heard.ends.poll())
        shadowOf(manager).setActiveRecordingConfigurations(listOf(config(ours, true)), true)
        assertEquals(Microphone.End.TAKEN, heard.end())
        assertGivenBack()
    }

    @Test fun theNextRecordingWaitsForTheLast() {
        val hold = CountDownLatch(1); val reading = CountDownLatch(1)
        result = { reading.countDown(); hold.await(5, TimeUnit.SECONDS); it }
        val first = microphone.open(Heard())
        assertTrue(reading.await(5, TimeUnit.SECONDS))
        first.close()
        val given = Heard()
        microphone.open(given).close()
        val third = Heard()
        val recording = microphone.open(third)
        Thread.sleep(50)
        assertEquals("one record at a time", 1, built.size)
        result = { it }
        hold.countDown()
        third.frame()
        assertEquals("the one closed while it waited never opened", 2, built.size)
        assertEquals(0, given.starts.size)
        recording.close()
        assertGivenBack()
    }

    /** A mirror with device audio and a spoken request at the same time: two records that know nothing of each other. */
    @Test fun aMirrorsSoundGoesOnBesideIt() {
        val mirror = PlaybackAudioSource(app)
        assertTrue(mirror.start(projection()))
        val playback = built.single()
        val heard = Heard()
        val recording = microphone.open(heard)
        heard.frame()
        assertEquals(2, built.size)
        val speech = built.last()
        assertNotSame(playback.record, speech.record)
        assertNotNull(playback.config); assertNull("the mirror's record has no microphone", playback.audioSource)
        assertNull("the microphone's has no playback", speech.config); assertNotNull(speech.audioSource)
        recording.close(); finished()
        assertEquals(AudioRecord.STATE_INITIALIZED, playback.record.state)
        // And the other way round: the mirror ends while someone speaks.
        val again = Heard()
        val second = microphone.open(again)
        again.frame()
        mirror.stop(); mirror.dispose()
        again.frames.clear(); again.frame()
        assertNull(again.ends.poll())
        second.close()
        assertGivenBack()
    }
}
