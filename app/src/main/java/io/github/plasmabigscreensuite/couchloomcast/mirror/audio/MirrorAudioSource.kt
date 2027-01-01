package io.github.plasmabigscreensuite.couchloomcast.mirror.audio

import android.media.projection.MediaProjection
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.audio.AudioDeviceModule

/** Device playback audio for one mirror session. Never the microphone. */
interface MirrorAudioSource {
    /** Whether this phone can capture what it plays now, or why not. */
    fun availability(): AudioAvailability

    /** Seconds the captured sound's stamps run ahead of the picture's (`sound_ahead`), before [start]; null: not known. */
    suspend fun soundAhead(): Double?

    /** Called by the transport once the shared [MediaProjection] exists; false means video-only. */
    fun start(projection: MediaProjection): Boolean

    /** Stops or resumes sending the sound within the session, without a new offer. */
    fun setEnabled(enabled: Boolean)

    /**
     * Ends the capture. A record libwebrtc's thread may still read stays until that thread has ended:
     * libwebrtc releases it then, and [dispose] whatever is left.
     */
    fun stop()

    /** Releases everything still held. Only after the peer connection is closed. */
    fun dispose()
}

/**
 * [MirrorAudioSource] plus what the transport needs to put it in its peer connection. In order:
 * [deviceModule] goes to the factory's builder, [start] once the projection exists, [attach] (only
 * when [start] said yes) before the offer, [stop] first when the session ends (or earlier, when
 * only the audio ends) and [dispose] after the peer connection is closed.
 */
interface MirrorAudioSender : MirrorAudioSource {
    fun deviceModule(): AudioDeviceModule
    fun attach(factory: PeerConnectionFactory, peer: PeerConnection, streamId: String)

    /**
     * True: nobody hears the sound for now, so nothing is captured or sent until false. The session,
     * its consent and its place in the offer stay; [setEnabled] is the person's switch and stays its own.
     */
    fun rest(on: Boolean)
}
