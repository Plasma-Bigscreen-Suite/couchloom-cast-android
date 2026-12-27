package io.github.plasmabigscreensuite.couchloomcast.mirror.audio

import android.media.AudioTimestamp
import android.media.AudioTrack
import androidx.test.core.app.ApplicationProvider
import io.github.plasmabigscreensuite.couchloomcast.TestApp
import io.github.plasmabigscreensuite.couchloomcast.core.SoundAhead
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.shadows.ShadowLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, shadows = [ShadowOutput::class])
class OutputDelayTest {
    @Before fun reset() = ShadowOutput.reset()

    @Test fun aSilentTrackTellsHowLongSoundTakesToTheSpeaker() {
        val written = mutableListOf<Byte>()
        val listener = ShadowAudioTrack.OnAudioDataWrittenListener { _, data, _ -> synchronized(written) { written += data.toList() } }
        ShadowAudioTrack.addAudioDataListener(listener)
        val delay = runBlocking { OutputDelay().measure() }
        ShadowAudioTrack.removeAudioDataListener(listener)
        assertEquals(0.099, delay!!, 0.001)
        assertTrue("it plays silence", written.isNotEmpty() && written.all { it == 0.toByte() })
        assertEquals("the track is given back", 1, ShadowOutput.released)
    }

    @Test fun aPhoneThatDoesNotSayIsNotGuessedAt() {
        ShadowOutput.stamps = false
        assertNull(runBlocking { OutputDelay().measure() })
        assertEquals(1, ShadowOutput.released)
    }

    @Test fun aTrackAndroidRefusesIsNoMeasurement() {
        ShadowAudioTrack.enableIllegalStateOnPlay(true)
        try { assertNull(runBlocking { OutputDelay().measure() }) } finally { ShadowAudioTrack.enableIllegalStateOnPlay(false) }
        assertEquals(1, ShadowOutput.released)
    }

    @Test fun aMirrorStoppedMeanwhileEndsTheMeasurement() = runBlocking {
        ShadowOutput.stamps = false
        val job = launch(Dispatchers.IO, CoroutineStart.UNDISPATCHED) { OutputDelay().measure() }
        assertTrue(ShadowOutput.asked.await(5, TimeUnit.SECONDS))
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(1, ShadowOutput.released)
    }

    @Test fun theSourceSaysWhatItMeasuredAndWhatItAssumes() {
        fun source(delay: Double?) = PlaybackAudioSource(ApplicationProvider.getApplicationContext()) { delay }
        assertEquals(0.054, runBlocking { source(SoundAhead.REST + 0.054).soundAhead() }!!, 0.0)
        assertNull(runBlocking { source(null).soundAhead() })
        val log = ShadowLog.getLogsForTag("CouchloomMirror").map { it.msg }
        assertTrue("$log", "sound ahead: output delay ${SoundAhead.REST + 0.054} s, assumed for the rest ${SoundAhead.REST} s, says 0.054" in log)
        assertTrue("$log", "sound ahead: output delay null s, assumed for the rest ${SoundAhead.REST} s, says null" in log)
    }
}

/** An audio output that has taken 99 ms more than was heard. */
@Implements(AudioTrack::class)
class ShadowOutput : ShadowAudioTrack() {
    @Implementation override fun getPlaybackHeadPosition() = 48 * 1_099

    @Implementation fun getTimestamp(stamp: AudioTimestamp): Boolean {
        asked.countDown()
        stamp.framePosition = 48L * 1_000
        stamp.nanoTime = System.nanoTime()
        return stamps
    }

    @Implementation fun release() { released++ }

    companion object {
        var stamps = true
        @Volatile var released = 0
        var asked = CountDownLatch(1)
        fun reset() { stamps = true; released = 0; asked = CountDownLatch(1) }
    }
}
