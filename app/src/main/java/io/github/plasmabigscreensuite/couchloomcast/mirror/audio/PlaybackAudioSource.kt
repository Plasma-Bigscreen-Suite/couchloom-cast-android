package io.github.plasmabigscreensuite.couchloomcast.mirror.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import io.github.plasmabigscreensuite.couchloomcast.core.SoundAhead

/**
 * Captures what the phone plays with the mirror's own [MediaProjection] (Android 10 and later). The
 * record is built from a playback-capture configuration and has no audio source, so it can never be
 * the microphone. Apps that opted out of capture and protected content stay silent.
 *
 * libwebrtc's recording thread reads the record: the build points its `WebRtcAudioRecord` at
 * [open] instead of the microphone record it would make (`PlaybackRecordTransform` in
 * `app/build.gradle.kts`).
 */
class PlaybackAudioSource(private val context: Context, private val outputDelay: suspend () -> Double? = OutputDelay()::measure) : MirrorAudioSource {
    private var projection: MediaProjection? = null
    private var ready: AudioRecord? = null
    /** Every record made. One that [open] handed out is libwebrtc's to release; [dispose] is for those it did not. */
    private val records = mutableListOf<AudioRecord>()

    override fun availability(): AudioAvailability = MirrorAudio.availability(
        Build.VERSION.SDK_INT,
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
    )

    override suspend fun soundAhead(): Double? {
        val delay = outputDelay()
        return delay?.let(SoundAhead::of).also { Log.i(TAG, "sound ahead: output delay $delay s, assumed for the rest ${SoundAhead.REST} s, says $it") }
    }

    /** Builds the record right away, so a refusal is known before the offer. Nothing is read until libwebrtc sends. */
    override fun start(projection: MediaProjection): Boolean {
        if (Build.VERSION.SDK_INT < MirrorAudio.MIN_SDK || availability() != AudioAvailability.Available) return false
        synchronized(lock) {
            this.projection = projection
            try {
                ready = record(projection)
            } catch (e: RuntimeException) {
                // UnsupportedOperationException (the audio policy was refused) or SecurityException.
                Log.w(TAG, "playback capture refused: ${e.message}")
                this.projection = null
                return false
            }
            current = this
            return true
        }
    }

    /** The record keeps running while audio is off; the sender drops what it reads. */
    override fun setEnabled(enabled: Boolean) {}

    /**
     * No record is handed out any more. One libwebrtc has is not touched: its thread reads it
     * without a lock, and a release between two of its calls ends the app.
     */
    override fun stop() = synchronized(lock) {
        if (current === this) current = null
        projection = null
        ready?.release()
        ready = null
    }

    override fun dispose() = synchronized(lock) {
        records.forEach { it.release() }
        records.clear()
    }

    @RequiresApi(MirrorAudio.MIN_SDK)
    @SuppressLint("MissingPermission") // start() checks RECORD_AUDIO first.
    private fun record(projection: MediaProjection): AudioRecord {
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val format = AudioFormat.Builder().setEncoding(ENCODING).setSampleRate(SAMPLE_RATE).setChannelMask(CHANNELS).build()
        // Room for a late reader; the reader takes 10 ms at a time, so a larger buffer adds no delay.
        val buffer = maxOf(4 * AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNELS, ENCODING), SAMPLE_RATE * FRAME_BYTES / 10)
        val record = AudioRecord.Builder().setAudioPlaybackCaptureConfig(config).setAudioFormat(format).setBufferSizeInBytes(buffer).build()
        records += record
        return record
    }

    companion object {
        const val SAMPLE_RATE = 48_000
        const val CHANNELS = AudioFormat.CHANNEL_IN_STEREO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        private const val FRAME_BYTES = 4
        private const val TAG = "CouchloomMirror"

        /**
         * Given to libwebrtc as its audio source. Not a source Android knows: should the build step
         * ever stop applying, `AudioRecord.Builder` refuses it and there is no audio, never the microphone.
         */
        const val NO_MICROPHONE = -1

        private val lock = Any()
        @SuppressLint("StaticFieldLeak") // Only while a mirror runs: stop() clears it.
        private var current: PlaybackAudioSource? = null

        /**
         * Stands in for libwebrtc's `WebRtcAudioRecord.createAudioRecordOn…` with its signature. Its
         * caller treats [UnsupportedOperationException] as "no recording".
         */
        @JvmStatic
        @Suppress("UNUSED_PARAMETER")
        fun open(audioSource: Int, sampleRate: Int, channels: Int, encoding: Int, bufferSize: Int): AudioRecord = synchronized(lock) {
            val source = current
            val projection = source?.projection
            if (Build.VERSION.SDK_INT < MirrorAudio.MIN_SDK || projection == null) throw UnsupportedOperationException("No playback capture is running")
            if (sampleRate != SAMPLE_RATE || channels != CHANNELS || encoding != ENCODING) throw UnsupportedOperationException("Not the format captured")
            // libwebrtc releases the record when it stops recording; if it starts again it gets a new one.
            source.ready?.also { source.ready = null } ?: try {
                source.record(projection)
            } catch (e: SecurityException) {
                throw UnsupportedOperationException(e.message)  // the only refusal the caller knows
            }
        }
    }
}
