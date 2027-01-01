package io.github.plasmabigscreensuite.couchloomcast.mirror.audio

import android.content.Context
import android.util.Log
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.MediaConstraints
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.audio.AudioDeviceModule
import org.webrtc.audio.JavaAudioDeviceModule

/**
 * Sends [capture] as one Opus track in the mirror's own peer connection: 48 kHz stereo, with
 * libwebrtc's voice processing off so music is left alone. libwebrtc starts reading only when the
 * TV's answer takes the audio, and its thread ends in [stop], before the peer connection does.
 *
 * [onFailed] is called on libwebrtc's threads when the capture breaks during a session.
 */
class WebRtcAudioSender(
    private val context: Context,
    private val capture: MirrorAudioSource,
    private val onFailed: () -> Unit,
) : MirrorAudioSender, MirrorAudioSource by capture {
    private var module: JavaAudioDeviceModule? = null
    private var source: AudioSource? = null
    private var track: AudioTrack? = null
    private var peer: PeerConnection? = null
    private var sender: RtpSender? = null
    private var enabled = true
    @Volatile private var stopped = false

    override fun deviceModule(): AudioDeviceModule = module ?: JavaAudioDeviceModule.builder(context)
        .setAudioSource(PlaybackAudioSource.NO_MICROPHONE)
        .setAudioFormat(PlaybackAudioSource.ENCODING)
        .setInputSampleRate(PlaybackAudioSource.SAMPLE_RATE)
        .setUseStereoInput(true)
        .setUseHardwareAcousticEchoCanceler(false)
        .setUseHardwareNoiseSuppressor(false)
        .setAudioRecordErrorCallback(errors)
        .createAudioDeviceModule().also { module = it }

    override fun attach(factory: PeerConnectionFactory, peer: PeerConnection, streamId: String) {
        this.peer = peer
        val s = factory.createAudioSource(MediaConstraints().apply { VOICE_PROCESSING.forEach { mandatory += MediaConstraints.KeyValuePair(it, "false") } }).also { source = it }
        val t = factory.createAudioTrack("audio", s).also { track = it }
        // The same stream id as the picture's track, so the TV keeps the two in step.
        val transceiver = peer.addTransceiver(t, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY, listOf(streamId)))
        transceiver.setCodecPreferences(factory.getRtpSenderCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO).codecs.filter { it.name.equals("opus", ignoreCase = true) })
        sender = transceiver.sender
        setEnabled(enabled)
    }

    /** Off: zeros replace the sound before libwebrtc sees it, and the muted track sends silence. No new offer. */
    override fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
        module?.setMicrophoneMute(!enabled)
        track?.setEnabled(enabled)
        capture.setEnabled(enabled)
    }

    /**
     * Without an active encoding libwebrtc ends its recording as in [stop]; with one it starts a new
     * recording. `PeerConnection.setAudioRecording` would not do: it does not start again once stopped.
     */
    override fun rest(on: Boolean) {
        val s = sender ?: return
        s.parameters = s.parameters.apply { encodings.forEach { it.active = !on } }
    }

    /**
     * First no new records, then libwebrtc ends its recording: it tells its thread to stop, waits
     * for it and releases the record, all before [PeerConnection.setAudioRecording] returns.
     */
    override fun stop() {
        stopped = true
        sender = null
        capture.stop()
        peer?.setAudioRecording(false); peer = null
    }

    override fun dispose() {
        track?.dispose(); track = null
        source?.dispose(); source = null
        module?.release(); module = null
        capture.dispose()
    }

    private val errors = object : JavaAudioDeviceModule.AudioRecordErrorCallback {
        override fun onWebRtcAudioRecordInitError(message: String?) = failed(message)
        override fun onWebRtcAudioRecordStartError(code: JavaAudioDeviceModule.AudioRecordStartErrorCode?, message: String?) = failed(message)
        override fun onWebRtcAudioRecordError(message: String?) = failed(message)
    }

    private fun failed(message: String?) {
        // After stop() libwebrtc may still ask for a record, and reports that it gets none.
        if (stopped) return
        Log.w(TAG, "audio capture failed: $message")
        onFailed()
    }

    private companion object {
        const val TAG = "CouchloomMirror"
        val VOICE_PROCESSING = listOf("googEchoCancellation", "googAutoGainControl", "googNoiseSuppression", "googHighpassFilter")
    }
}
