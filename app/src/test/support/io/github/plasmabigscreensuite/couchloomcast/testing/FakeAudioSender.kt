package io.github.plasmabigscreensuite.couchloomcast.testing

import android.media.projection.MediaProjection
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.AudioAvailability
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.MirrorAudioSender
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.audio.AudioDeviceModule

/** Records what a mirror session asks of the phone's audio capture. */
class FakeAudioSender(var available: AudioAvailability = AudioAvailability.Available, var starts: Boolean = true) : MirrorAudioSender {
    val calls = mutableListOf<String>()
    override fun availability() = available
    var ahead: Double? = null
    override suspend fun soundAhead() = ahead
    override fun start(projection: MediaProjection): Boolean { calls += "start"; return starts }
    override fun setEnabled(enabled: Boolean) { calls += "enabled $enabled" }
    override fun rest(on: Boolean) { calls += "rest $on" }
    override fun stop() { calls += "stop" }
    override fun deviceModule(): AudioDeviceModule = throw UnsupportedOperationException("no libwebrtc here")
    override fun attach(factory: PeerConnectionFactory, peer: PeerConnection, streamId: String) { calls += "attach $streamId" }
    override fun dispose() { calls += "dispose" }
}
