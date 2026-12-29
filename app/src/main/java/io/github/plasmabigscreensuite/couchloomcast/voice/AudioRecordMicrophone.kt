package io.github.plasmabigscreensuite.couchloomcast.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread

/**
 * [Microphone] with Android's `AudioRecord` and its speech recognition source, which every Android phone has
 * without Google Play services. It records from what Android picks for that source: a wired or USB headset's
 * microphone when one is plugged in, else the phone's own. A Bluetooth headset's microphone is not used: it
 * needs a call-like audio link that takes a second or more to set up, which would cost the first words, and
 * that link would also turn what the phone plays into call quality.
 *
 * While it records, other apps' playback pauses (exclusive audio focus), so speech is not mixed with it. A
 * mirror with device audio goes on: Android lets a playback capture and the microphone record side by side,
 * and each has a record of its own. The TV just gets what the phone then plays, which may be silence.
 */
class AudioRecordMicrophone(private val context: Context) : Microphone {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var last: Thread? = null

    override fun open(listener: Microphone.Listener): Microphone.Recording {
        val capture = Capture(listener, last)
        // Opening the recorder takes too long for the main thread, and only the thread that reads it may release it.
        last = thread(name = "voice-microphone") { capture.run() }
        return capture
    }

    private inner class Capture(private val listener: Microphone.Listener, private val previous: Thread?) : Microphone.Recording {
        private val lock = Any()
        private var record: AudioRecord? = null
        private var closed = false
        private var taken = false

        override fun close() = synchronized(lock) { closed = true; halt() }

        /** The read under way returns, and [run] cleans up. */
        private fun halt() { record?.stop() }

        private fun take() = synchronized(lock) { taken = true; halt() }

        fun run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            // The recorder before this one gives the microphone back first.
            previous?.join()
            if (synchronized(lock) { closed }) return
            val end = when {
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> Microphone.End.DENIED
                audio.mode != AudioManager.MODE_NORMAL -> Microphone.End.TAKEN
                else -> withFocus(::record)
            }
            if (!synchronized(lock) { closed }) listener.ended(end)
        }

        /** A call, and whatever else needs the sound for itself, takes the focus away. */
        private fun withFocus(block: () -> Microphone.End): Microphone.End {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener({ change -> if (change < 0) take() }, main)
                .build()
            if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return Microphone.End.TAKEN
            try { return block() } finally { audio.abandonAudioFocusRequest(request) }
        }

        private fun record(): Microphone.End {
            for (format in FORMATS) {
                val r = build(format) ?: continue
                try { return read(r, format) } finally {
                    synchronized(lock) { record = null }
                    r.release()
                }
            }
            return Microphone.End.FAILED
        }

        /** Null when this phone can't record in [format]. */
        @SuppressLint("MissingPermission") // run() checks it first.
        private fun build(format: Format): AudioRecord? = try {
            val smallest = AudioRecord.getMinBufferSize(format.rate, format.mask, AudioFormat.ENCODING_PCM_16BIT)
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(format.rate).setChannelMask(format.mask).build())
                // Room for a late reader; it takes 20 ms at a time, so a larger buffer adds no delay.
                .setBufferSizeInBytes(maxOf(smallest, format.bytesPer20Ms * 25))
                .build()
        } catch (e: RuntimeException) {
            Log.w(TAG, "no recorder at ${format.rate} Hz: ${e.javaClass.simpleName}")
            null
        }

        private fun read(r: AudioRecord, format: Format): Microphone.End {
            val frames = SpeechFrames(format.rate, format.channels)
            val buffer = ByteArray(format.bytesPer20Ms)
            val silenced = watch(r.audioSessionId)
            audio.registerAudioRecordingCallback(silenced, main)
            try {
                synchronized(lock) {
                    if (closed || taken) return Microphone.End.TAKEN
                    r.startRecording()
                    record = r
                }
                listener.started()
                while (true) {
                    val n = r.read(buffer, 0, buffer.size)
                    if (n <= 0 || synchronized(lock) { closed || taken }) break
                    frames.feed(buffer, n, listener::audio)
                }
            } catch (e: IllegalStateException) {
                Log.w(TAG, "the recorder didn't start: ${e.message}")
            } finally {
                audio.unregisterAudioRecordingCallback(silenced)
            }
            return if (synchronized(lock) { taken }) Microphone.End.TAKEN else Microphone.End.FAILED
        }

        /** From Android 10 an app gets silence, not an error, while something else has the microphone. */
        private fun watch(session: Int) = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
                if (Build.VERSION.SDK_INT >= 29 && configs.any { it.clientAudioSessionId == session && it.isClientSilenced }) take()
            }
        }
    }

    /** What to record in, best first: Android converts to 16 kHz mono itself on nearly every phone. */
    private data class Format(val rate: Int, val channels: Int) {
        val mask = if (channels == 1) AudioFormat.CHANNEL_IN_MONO else AudioFormat.CHANNEL_IN_STEREO
        val bytesPer20Ms = rate / 50 * 2 * channels
    }

    private companion object {
        const val TAG = "CouchloomVoice"
        val FORMATS = listOf(Format(Speech.RATE, 1), Format(48_000, 1), Format(44_100, 1), Format(48_000, 2))
    }
}
