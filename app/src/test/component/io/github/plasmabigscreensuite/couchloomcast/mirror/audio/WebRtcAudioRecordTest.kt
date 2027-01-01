package io.github.plasmabigscreensuite.couchloomcast.mirror.audio

import android.Manifest
import android.app.Application
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.internal.bytecode.Interceptor
import org.robolectric.internal.bytecode.MethodRef
import org.robolectric.internal.bytecode.MethodSignature
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.util.Function
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.MediaConstraints
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpCapabilities
import org.webrtc.RtpParameters
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.audio.JavaAudioDeviceModule
import java.lang.invoke.MethodHandle
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The two calls libwebrtc's audio input makes to its native side: here they end in this test. */
@Implements(className = "org.webrtc.audio.WebRtcAudioRecord")
class ShadowWebRtcAudioRecord {
    @Implementation fun nativeCacheDirectBufferAddress(native: Long, buffer: ByteBuffer) { shared = buffer }
    @Implementation fun nativeDataIsRecorded(native: Long, bytes: Int, timestamp: Long) {
        delivered.offer(ByteArray(bytes).also { shared!!.duplicate().apply { rewind() }.get(it) })
    }

    companion object {
        var shared: ByteBuffer? = null
        val delivered = LinkedBlockingQueue<ByteArray>()
    }
}

/** libwebrtc's factory and peer connection without the native library: they keep what they were asked. */
@Implements(PeerConnectionFactory::class)
class ShadowFactory {
    @Implementation fun createAudioSource(c: MediaConstraints): AudioSource { constraints = c; return AudioSource(1) }
    @Implementation fun createAudioTrack(id: String, source: AudioSource): AudioTrack = AudioTrack(2)
    @Implementation fun getRtpSenderCapabilities(type: MediaStreamTrack.MediaType): RtpCapabilities {
        val codecs = listOf("opus", "red", "PCMU").map { n -> RtpCapabilities.CodecCapability().apply { name = n; kind = type } }
        return Shadow.newInstanceOf(RtpCapabilities::class.java).apply { this.codecs = codecs }
    }

    companion object { var constraints: MediaConstraints? = null }
}

@Implements(PeerConnection::class)
class ShadowPeer {
    @Implementation fun addTransceiver(track: MediaStreamTrack, init: RtpTransceiver.RtpTransceiverInit): RtpTransceiver {
        added = init; return Shadow.newInstanceOf(RtpTransceiver::class.java)
    }

    @Implementation fun setAudioRecording(on: Boolean) { recording!!(on) }

    companion object {
        var added: RtpTransceiver.RtpTransceiverInit? = null
        /** What the native side does with [setAudioRecording]. */
        var recording: ((Boolean) -> Unit)? = null
    }
}

/**
 * As Android, a released record throws when its timestamp is read (Robolectric's does not).
 * libwebrtc's reader does that after every read; a test can hold it right there.
 */
class RecordTimestamps : Interceptor(MethodRef(AudioRecord::class.java, "getTimestamp")) {
    override fun handle(signature: MethodSignature): Function<Any, Any> =
        Function { _, record, args -> read(record as AudioRecord, args[0] as AudioTimestamp, args[1] as Int) }
    override fun getMethodHandle(name: String, type: MethodType): MethodHandle =
        MethodHandles.lookup().findStatic(RecordTimestamps::class.java, "read", type)

    companion object {
        @Volatile var hold: CountDownLatch? = null
        @Volatile var reached = CountDownLatch(1)

        @JvmStatic
        @Suppress("UNUSED_PARAMETER")
        fun read(record: AudioRecord, timestamp: AudioTimestamp, timebase: Int): Int {
            hold?.let { reached.countDown(); it.await(5, TimeUnit.SECONDS) }
            check(record.state == AudioRecord.STATE_INITIALIZED) { "Unable to retrieve AudioRecord pointer for getTimestamp()" }
            return AudioRecord.SUCCESS
        }
    }
}

@Implements(RtpTransceiver::class)
class ShadowTransceiver {
    @Implementation fun getSender(): RtpSender = Shadow.newInstanceOf(RtpSender::class.java)
    @Implementation fun setCodecPreferences(codecs: List<RtpCapabilities.CodecCapability>) { preferred = codecs.map { it.name } }

    companion object { var preferred: List<String>? = null }
}

/** As libwebrtc: parameters are a copy, and only setting them changes anything. */
@Implements(RtpSender::class)
class ShadowSender {
    @Implementation fun getParameters(): RtpParameters = Shadow.newInstanceOf(RtpParameters::class.java).also {
        ReflectionHelpers.setField(it, "encodings", mutableListOf(RtpParameters.Encoding(null, active, null)))
    }
    @Implementation fun setParameters(p: RtpParameters): Boolean {
        val next = p.encodings.single().active
        if (next != active) { active = next; sending!!(next) }
        return true
    }

    companion object {
        var active = true
        /** What the native side does when the sound starts or stops being sent. */
        var sending: ((Boolean) -> Unit)? = null
    }
}

@Implements(MediaStreamTrack::class)
class ShadowTrack {
    @Implementation fun setEnabled(on: Boolean): Boolean { enabled = on; return true }

    companion object { var enabled: Boolean? = null }
}

/**
 * Runs libwebrtc's Java audio input off a device. It insists that its direct buffer has a backing
 * array, which is so on Android and never on the JVM, so there it gets a heap buffer.
 */
class LibwebrtcRunner(test: Class<*>) : RobolectricTestRunner(test) {
    override fun findInterceptors(): Collection<Interceptor> = super.findInterceptors() + BackedBuffers() + RecordTimestamps()
}

/** Robolectric makes its own instance inside the sandbox, so this is a class with an empty constructor. */
class BackedBuffers : Interceptor(MethodRef(ByteBuffer::class.java, "allocateDirect")) {
    override fun handle(signature: MethodSignature): Function<Any, Any> = Function { _, _, args -> ByteBuffer.allocate(args[0] as Int) }
    override fun getMethodHandle(name: String, type: MethodType): MethodHandle =
        MethodHandles.lookup().findStatic(ByteBuffer::class.java, "allocate", type)
}

/**
 * Playback capture through libwebrtc's own audio input, as released but for the two calls
 * `PlaybackRecordTransform` rewrites. Only its native functions and Android's audio server are
 * stand-ins, so these tests also fail when a library update stops fitting the rewrite.
 */
@RunWith(LibwebrtcRunner::class)
@Config(sdk = [34], application = Application::class, instrumentedPackages = ["org.webrtc"], shadows = [ShadowRecordBuilder::class,
    ShadowWebRtcAudioRecord::class, ShadowFactory::class, ShadowPeer::class, ShadowTransceiver::class, ShadowSender::class, ShadowTrack::class])
class WebRtcAudioRecordTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val source by lazy { PlaybackAudioSource(app) }
    @Volatile private var failures = 0
    private val sender by lazy { WebRtcAudioSender(app, source) { failures++ } }
    private val input get() = (sender.deviceModule() as JavaAudioDeviceModule).audioInput
    private val built get() = ShadowRecordBuilder.built

    @Volatile private var broken = false
    /** Uncaught exceptions of any thread: on a phone each one ends the app. */
    private val crashes = CopyOnWriteArrayList<Throwable>()
    private val handler = Thread.getDefaultUncaughtExceptionHandler()
    private val recordingCalls = CopyOnWriteArrayList<Boolean>()

    @Before fun reset() {
        Thread.setDefaultUncaughtExceptionHandler { _, e -> crashes += e }
        RecordTimestamps.hold = null
        RecordTimestamps.reached = CountDownLatch(1)
        // As libwebrtc's native side: only a running recording is stopped, before the call returns.
        ShadowPeer.recording = { on ->
            recordingCalls += on
            if (!on && ReflectionHelpers.getField<Any?>(input, "audioThread") != null) call("stopRecording")
        }
        // Likewise: the last stream that stops sending ends the recording, and one that starts makes a new one.
        ShadowSender.active = true
        ShadowSender.sending = { on -> if (on) { if (init() > 0) call("startRecording") } else call("stopRecording") }
        ShadowRecordBuilder.reset()
        ShadowWebRtcAudioRecord.delivered.clear()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        // A tone the phone plays: every sample byte is 7.
        ShadowAudioRecord.setSourceProvider {
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInDirectBuffer(buffer: ByteBuffer, size: Int, blocking: Boolean): Int {
                    Thread.sleep(2)
                    if (broken) return AudioRecord.ERROR_INVALID_OPERATION
                    buffer.duplicate().apply { rewind() }.put(ByteArray(size) { 7 })
                    return size
                }
            }
        }
    }

    @After fun end() {
        RecordTimestamps.hold?.countDown()
        sender.stop(); sender.dispose()
        ShadowAudioRecord.clearSource()
        Thread.setDefaultUncaughtExceptionHandler(handler)
    }

    private fun attach() = sender.attach(Shadow.newInstanceOf(PeerConnectionFactory::class.java), Shadow.newInstanceOf(PeerConnection::class.java), "couchloom-mirror")

    // What libwebrtc's native side calls when the TV took the audio, and when the peer connection closes.
    private fun init(rate: Int = 48_000, channels: Int = 2): Int = ReflectionHelpers.callInstanceMethod(input, "initRecording",
        ClassParameter.from(Int::class.javaPrimitiveType, rate), ClassParameter.from(Int::class.javaPrimitiveType, channels))
    private fun call(name: String): Boolean = ReflectionHelpers.callInstanceMethod(input, name)
    private fun next(): ByteArray? = ShadowWebRtcAudioRecord.delivered.poll(5, TimeUnit.SECONDS)
    private fun recorderThreads() = Thread.getAllStackTraces().keys.count { it.name.startsWith("AudioRecordJavaThread") && it.isAlive }

    @Test fun whatThePhonePlaysReachesLibwebrtcAsStereo48kHz() {
        val p = projection()
        assertTrue(source.start(p))
        assertEquals("10 ms", 480, init())
        assertTrue(call("startRecording"))
        val frame = next()!!
        assertEquals(480 * 2 * 2, frame.size)
        assertTrue(frame.all { it == 7.toByte() })

        // One record, of the session's projection and the phone's playback; no microphone source was ever set.
        val one = built.single()
        assertNull(one.audioSource)
        assertSame(p, one.projection)
        assertEquals(setOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN), one.config!!.matchingUsages.toSet())
        assertEquals(AudioFormat.CHANNEL_IN_STEREO, one.format!!.channelMask)
        assertEquals(48_000, one.format.sampleRate)
        assertTrue("at least 100 ms", one.bufferSize >= 48_000 * 4 / 10)

        // The peer connection closes: libwebrtc's thread ends and the record is released.
        assertTrue(call("stopRecording"))
        assertEquals(0, recorderThreads())
        assertEquals(AudioRecord.STATE_UNINITIALIZED, one.record.state)
        ShadowWebRtcAudioRecord.delivered.clear()
        assertNull(ShadowWebRtcAudioRecord.delivered.poll(100, TimeUnit.MILLISECONDS))
        assertEquals(0, failures)
    }

    @Test fun stopEndsTheCaptureEvenBeforeThePeerConnectionCloses() {
        source.start(projection()); attach(); init(); call("startRecording"); next()
        sender.stop()
        assertEquals("libwebrtc's reader has ended", 0, recorderThreads())
        assertEquals(AudioRecord.STATE_UNINITIALIZED, built.single().record.state)
        assertEquals("a stop is not a failure", 0, failures)
        // Nothing can start again without a new session.
        assertEquals(-1, init())
        assertEquals(1, built.size)
        assertEquals(0, failures)
        // The transport stops it once more, and then lets go of everything.
        sender.stop(); sender.dispose(); sender.stop(); sender.dispose()
        assertEquals("libwebrtc is told once, while its peer connection exists", listOf(false), recordingCalls)
        assertTrue(crashes.isEmpty())
    }

    /** Released under the reader, the record made it throw between a read and its timestamp, which ended the app. */
    @Test fun stopNeverTakesTheRecordAwayFromLibwebrtcsReader() {
        source.start(projection()); attach(); init(); call("startRecording"); next()
        val hold = CountDownLatch(1).also { RecordTimestamps.hold = it }
        assertTrue(RecordTimestamps.reached.await(5, TimeUnit.SECONDS))
        // The reader is between the two now.
        val stopping = thread { sender.stop() }
        stopping.join(300)
        val stateWhileRead = built.single().record.state
        hold.countDown()
        stopping.join(5_000)
        val end = System.currentTimeMillis() + 5_000
        while (recorderThreads() > 0 && System.currentTimeMillis() < end) Thread.sleep(5)
        assertEquals(emptyList<Throwable>(), crashes)
        assertEquals("kept while it is read", AudioRecord.STATE_INITIALIZED, stateWhileRead)
        assertEquals("released once the reader has ended", AudioRecord.STATE_UNINITIALIZED, built.single().record.state)
        assertEquals(0, recorderThreads())
        assertEquals(0, failures)
    }

    @Test fun aRecordLibwebrtcNeverTookIsReleasedAtOnce() {
        source.start(projection()); attach()
        sender.stop()
        assertEquals(AudioRecord.STATE_UNINITIALIZED, built.single().record.state)
    }

    @Test fun aRecordLibwebrtcTookButNeverStartedIsReleasedInTheEnd() {
        source.start(projection()); attach(); init()
        sender.stop()
        assertEquals("libwebrtc may still use it", AudioRecord.STATE_INITIALIZED, built.single().record.state)
        sender.dispose()
        assertEquals(AudioRecord.STATE_UNINITIALIZED, built.single().record.state)
    }

    @Test fun switchedOffThePhoneSendsSilence() {
        source.start(projection()); init(); call("startRecording"); next()
        sender.setEnabled(false)
        ShadowWebRtcAudioRecord.delivered.clear(); next()  // one frame may have been on its way
        assertTrue(next()!!.all { it == 0.toByte() })
        sender.setEnabled(true)
        ShadowWebRtcAudioRecord.delivered.clear(); next()
        assertTrue(next()!!.all { it == 7.toByte() })
        assertEquals("the same record all along", 1, built.size)
        call("stopRecording")
    }

    /** Nothing is read while the TV shows something else; afterwards the same consent gives a new record. */
    @Test fun aMirrorThatWaitsRecordsNothing() {
        val p = projection()
        source.start(p); attach(); init(); call("startRecording"); next()
        sender.rest(true)
        assertEquals(0, recorderThreads())
        assertEquals(AudioRecord.STATE_UNINITIALIZED, built.single().record.state)
        ShadowWebRtcAudioRecord.delivered.clear()
        sender.setEnabled(false); sender.setEnabled(true)
        assertNull("the switch starts nothing", ShadowWebRtcAudioRecord.delivered.poll(100, TimeUnit.MILLISECONDS))
        sender.rest(false)
        assertTrue(next()!!.all { it == 7.toByte() })
        assertEquals(2, built.size)
        assertNull("never the microphone", built.last().audioSource)
        assertSame("the consent of the session", p, built.last().projection)
        assertEquals(0, failures)
        sender.stop()
        assertEquals(AudioRecord.STATE_UNINITIALIZED, built.last().record.state)
        // After the end there is nothing to rest or to wake.
        sender.rest(true); sender.rest(false)
        assertEquals(2, built.size)
        assertTrue(crashes.isEmpty())
    }

    /** Android may refuse the new record. That is the end of the sound, not of the app. */
    @Test fun aCaptureAndroidRefusesAfterTheWaitIsReported() {
        source.start(projection()); attach(); init(); call("startRecording"); next()
        sender.rest(true)
        ShadowRecordBuilder.refusal = SecurityException("not any more")
        sender.rest(false)
        assertEquals(1, failures)
        assertEquals(1, built.size)
        assertTrue(crashes.isEmpty())
    }

    @Test fun withoutASessionThereIsNoRecordAtAll() {
        assertEquals(-1, init())
        assertTrue(built.isEmpty())
        assertEquals(1, failures)
        // Even libwebrtc's default module, which asks for the microphone, gets none.
        val default = JavaAudioDeviceModule.builder(app).createAudioDeviceModule()
        assertEquals(-1, ReflectionHelpers.callInstanceMethod<Int>(default.audioInput, "initRecording",
            ClassParameter.from(Int::class.javaPrimitiveType, 48_000), ClassParameter.from(Int::class.javaPrimitiveType, 1)))
        assertTrue(built.isEmpty())
    }

    @Test fun anotherFormatIsRefused() {
        source.start(projection())
        assertEquals(-1, init(rate = 44_100))
        assertEquals(-1, init(channels = 1))
        assertThrows(UnsupportedOperationException::class.java) {
            PlaybackAudioSource.open(PlaybackAudioSource.NO_MICROPHONE, 48_000, PlaybackAudioSource.CHANNELS, AudioFormat.ENCODING_PCM_FLOAT, 0)
        }
        assertEquals(1, built.size)
    }

    @Test fun recordingAgainInTheSessionGetsANewPlaybackRecord() {
        source.start(projection()); init(); call("startRecording"); call("stopRecording")
        assertEquals(480, init())
        assertEquals(2, built.size)
        assertTrue(built.all { it.config != null && it.audioSource == null })
    }

    @Test fun aCaptureThatCannotStartIsReported() {
        source.start(projection()); init()
        built.single().record.release()
        assertFalse(call("startRecording"))
        assertEquals(1, failures)
    }

    @Test fun aCaptureThatBreaksIsReported() {
        source.start(projection()); init(); call("startRecording"); next()
        broken = true  // Android took it away
        val end = System.currentTimeMillis() + 5_000
        while (failures == 0 && System.currentTimeMillis() < end) Thread.sleep(5)
        assertEquals(1, failures)
        // The session drops the audio and goes on with the picture.
        attach(); sender.stop()
        assertEquals(0, recorderThreads())
        assertEquals(1, failures)
        assertTrue(crashes.isEmpty())
    }

    @Test fun theTrackIsSendOnlyOpusWithoutVoiceProcessing() {
        val factory = Shadow.newInstanceOf(PeerConnectionFactory::class.java)
        val peer = Shadow.newInstanceOf(PeerConnection::class.java)
        assertSame(sender.deviceModule(), sender.deviceModule())
        sender.setEnabled(false)
        sender.attach(factory, peer, "couchloom-mirror")
        assertEquals("the switch was already off", false, ShadowTrack.enabled)
        assertEquals(mapOf("googEchoCancellation" to "false", "googAutoGainControl" to "false", "googNoiseSuppression" to "false", "googHighpassFilter" to "false"),
            ShadowFactory.constraints!!.mandatory.associate { it.key to it.value })
        val init = ShadowPeer.added!!
        assertEquals(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY, ReflectionHelpers.getField(init, "direction"))
        assertEquals(listOf("couchloom-mirror"), ReflectionHelpers.getField(init, "streamIds"))
        assertEquals(listOf("opus"), ShadowTransceiver.preferred)
        sender.setEnabled(true)
        assertEquals(true, ShadowTrack.enabled)
        val module = sender.deviceModule()
        sender.dispose()
        assertNotNull(module)
        // Everything native was let go: the switch no longer reaches a track.
        sender.setEnabled(false)
        assertEquals(true, ShadowTrack.enabled)
    }
}

/** When Android has no playback capture to give. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [ShadowRecordBuilder::class])
class PlaybackAudioSourceTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before fun reset() = ShadowRecordBuilder.reset()

    @Test fun withoutThePermissionNothingIsCaptured() {
        val s = PlaybackAudioSource(app)
        assertEquals(AudioAvailability.Unavailable(MirrorAudio.NOT_ALLOWED), s.availability())
        assertFalse(s.start(projection()))
        assertTrue(ShadowRecordBuilder.built.isEmpty())
    }

    @Test fun aRefusedCaptureIsVideoOnly() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowRecordBuilder.refusal = UnsupportedOperationException("Error: could not register audio policy")
        val s = PlaybackAudioSource(app)
        assertEquals(AudioAvailability.Available, s.availability())
        assertFalse(s.start(projection()))
        assertThrows(UnsupportedOperationException::class.java) {
            PlaybackAudioSource.open(PlaybackAudioSource.NO_MICROPHONE, 48_000, PlaybackAudioSource.CHANNELS, PlaybackAudioSource.ENCODING, 0)
        }
    }

    @Test @Config(sdk = [28]) fun android9HasNoPlaybackCapture() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val s = PlaybackAudioSource(app)
        assertEquals(AudioAvailability.Unavailable(MirrorAudio.TOO_OLD), s.availability())
        assertFalse(s.start(projection()))
    }
}
