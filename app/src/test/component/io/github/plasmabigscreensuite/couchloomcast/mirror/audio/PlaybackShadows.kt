package io.github.plasmabigscreensuite.couchloomcast.mirror.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList

/** A projection as the consent gives it: it may project audio. */
fun projection(): MediaProjection {
    val binder = Class.forName("android.media.projection.IMediaProjection", false, MediaProjection::class.java.classLoader)
    val impl = Proxy.newProxyInstance(binder.classLoader, arrayOf(binder)) { _, m, _ -> if (m.returnType == Boolean::class.javaPrimitiveType) true else null }
    return Shadow.newInstanceOf(MediaProjection::class.java).also { ReflectionHelpers.setField(it, "mImpl", impl) }
}

/** What was asked of `AudioRecord.Builder` for one record. */
class BuiltRecord(val config: AudioPlaybackCaptureConfiguration?, val audioSource: Int?, val format: AudioFormat?, val bufferSize: Int, val record: AudioRecord) {
    val projection: MediaProjection? get() = config?.let { ReflectionHelpers.callInstanceMethod(it, "getMediaProjection") }
}

/**
 * Robolectric has no audio policy service, so a playback-capture record cannot be built there. This
 * keeps what the app asked for and hands back a plain record that reads from [ShadowAudioRecord].
 */
@Implements(AudioRecord.Builder::class, minSdk = 26)
class ShadowRecordBuilder {
    @RealObject private lateinit var real: AudioRecord.Builder
    private var config: AudioPlaybackCaptureConfiguration? = null
    private var source: Int? = null
    private var format: AudioFormat? = null
    private var buffer = 0

    @Implementation fun setAudioPlaybackCaptureConfig(c: AudioPlaybackCaptureConfiguration): AudioRecord.Builder { config = c; return real }
    @Implementation fun setAudioFormat(f: AudioFormat): AudioRecord.Builder { format = f; return real }
    @Implementation fun setBufferSizeInBytes(bytes: Int): AudioRecord.Builder { buffer = bytes; return real }

    /** As Android: a source it does not know is refused. */
    @Implementation fun setAudioSource(s: Int): AudioRecord.Builder {
        require(s in 0..MediaRecorder.getAudioSourceMax()) { "Invalid audio source $s" }
        source = s; return real
    }

    @SuppressLint("MissingPermission")
    @Implementation fun build(): AudioRecord {
        refusal?.let { throw it }
        val f = format!!
        if (refuses(f)) throw UnsupportedOperationException("Cannot create AudioRecord")
        val record = ReflectionHelpers.callConstructor(AudioRecord::class.java,
            ClassParameter.from(Int::class.javaPrimitiveType, MediaRecorder.AudioSource.DEFAULT), ClassParameter.from(Int::class.javaPrimitiveType, f.sampleRate),
            ClassParameter.from(Int::class.javaPrimitiveType, f.channelMask), ClassParameter.from(Int::class.javaPrimitiveType, f.encoding),
            ClassParameter.from(Int::class.javaPrimitiveType, buffer))
        built += BuiltRecord(config, source, f, buffer, record)
        onBuilt(record)
        return record
    }

    companion object {
        val built = CopyOnWriteArrayList<BuiltRecord>()
        /** Set: Android refuses the capture this way. */
        var refusal: RuntimeException? = null
        /** The formats this phone can't record in. */
        var refuses: (AudioFormat) -> Boolean = { false }
        /** What happens to a record before the app has it. */
        var onBuilt: (AudioRecord) -> Unit = {}
        fun reset() { built.clear(); refusal = null; refuses = { false }; onBuilt = {} }
    }
}
