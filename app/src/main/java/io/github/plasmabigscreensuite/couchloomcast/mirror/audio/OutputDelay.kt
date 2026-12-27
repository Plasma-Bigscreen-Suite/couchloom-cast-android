package io.github.plasmabigscreensuite.couchloomcast.mirror.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.util.Log
import io.github.plasmabigscreensuite.couchloomcast.core.SoundAhead
import io.github.plasmabigscreensuite.couchloomcast.core.SoundReading
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Measures how long sound takes from the phone's mixer to where it is heard now (speaker, cable or
 * Bluetooth), with a silent track set up as media players set up theirs. It takes no audio focus,
 * so whatever plays goes on.
 */
class OutputDelay {
    /** Seconds, or null when the phone gave no steady answer within [TRIES] looks (0.7 s). */
    suspend fun measure(): Double? = withContext(Dispatchers.Default) {
        val track = try { silence() } catch (e: RuntimeException) { return@withContext refused(e) }
        try {
            try { track.play() } catch (e: IllegalStateException) { return@withContext refused(e) }
            val looks = mutableListOf<SoundReading>()
            val stamp = AudioTimestamp()
            repeat(TRIES) {
                delay(EVERY_MS)
                track.write(ZEROS, 0, ZEROS.size, AudioTrack.WRITE_NON_BLOCKING)
                if (track.getTimestamp(stamp)) looks += SoundReading(track.playbackHeadPosition.toLong(), stamp.framePosition, stamp.nanoTime, System.nanoTime())
                SoundAhead.outputDelay(looks)?.let { return@withContext it }
            }
            null
        } finally {
            track.release()
        }
    }

    private fun silence(): AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SoundAhead.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
        .setBufferSizeInBytes(ZEROS.size)
        .build().also { it.write(ZEROS, 0, ZEROS.size, AudioTrack.WRITE_NON_BLOCKING) }

    private fun refused(e: RuntimeException): Double? {
        Log.w("CouchloomMirror", "output delay not measured: ${e.message}")
        return null
    }

    private companion object {
        const val EVERY_MS = 10L
        const val TRIES = 70
        /** 250 ms of stereo: as large as players' buffers, so Android picks the same output for it. */
        val ZEROS = ByteArray(SoundAhead.RATE)
    }
}
