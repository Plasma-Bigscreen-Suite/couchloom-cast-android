package io.github.plasmabigscreensuite.couchloomcast.mirror

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorSignals
import kotlinx.serialization.json.JsonObject
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

/**
 * WebRTC sender (io.getstream:stream-webrtc-android, a maintained build of libwebrtc with no Play
 * services). Media is encrypted with DTLS-SRTP as WebRTC requires; signalling uses the TV's
 * authenticated events socket. Host candidates only: no STUN/TURN, the stream stays on the LAN.
 * Video only: phone audio is not captured, so protected and restricted audio stays on the phone.
 */
class WebRtcMirrorTransport(private val context: Context) : MirrorTransport {
    private var egl: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var capturer: ScreenCapturerAndroid? = null
    private var helper: SurfaceTextureHelper? = null
    private var source: VideoSource? = null
    private var track: VideoTrack? = null
    private var pc: PeerConnection? = null

    override fun start(projectionResult: Intent, width: Int, height: Int, send: (JsonObject) -> Boolean, onEvent: (MirrorTransport.Event) -> Unit) {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions())
        val e = EglBase.create().also { egl = it }
        val f = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(e.eglBaseContext, true, true))
            .createPeerConnectionFactory().also { factory = it }
        val cap = ScreenCapturerAndroid(projectionResult, object : MediaProjection.Callback() {
            override fun onStop() { onEvent(MirrorTransport.Event.Revoked) }
        }).also { capturer = it }
        val h = SurfaceTextureHelper.create("couchloom-mirror", e.eglBaseContext).also { helper = it }
        val src = f.createVideoSource(true).also { source = it }
        cap.initialize(h, context.applicationContext, src.capturerObserver)
        cap.startCapture(width, height, 30)
        val t = f.createVideoTrack("screen", src).also { track = it }
        val cfg = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            // Gather once so the end of candidates can be signalled (candidate: null).
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
        }
        val peer = f.createPeerConnection(cfg, object : PeerConnection.Observer {
            override fun onIceCandidate(c: IceCandidate) {
                if (MirrorSignals.isHost(c.sdp)) send(MirrorSignals.candidate(c.sdp, c.sdpMid, c.sdpMLineIndex))
            }
            override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
                when (state) {
                    PeerConnection.PeerConnectionState.CONNECTED -> onEvent(MirrorTransport.Event.Connected)
                    PeerConnection.PeerConnectionState.FAILED -> onEvent(MirrorTransport.Event.Failed("The link to the TV failed."))
                    PeerConnection.PeerConnectionState.CLOSED -> onEvent(MirrorTransport.Event.Failed("The TV closed the mirror."))
                    else -> {}
                }
            }
            override fun onSignalingChange(p0: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(p0: PeerConnection.IceConnectionState?) {}
            override fun onIceConnectionReceivingChange(p0: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {
                if (state == PeerConnection.IceGatheringState.COMPLETE) send(MirrorSignals.endOfCandidates())
            }
            override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) {}
            override fun onAddStream(p0: MediaStream?) {}
            override fun onRemoveStream(p0: MediaStream?) {}
            override fun onDataChannel(p0: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(p0: RtpReceiver?, p1: Array<out MediaStream>?) {}
        }) ?: run { onEvent(MirrorTransport.Event.Failed("Couldn’t prepare the video link.")); return }
        pc = peer
        peer.addTrack(t, listOf("couchloom-mirror"))
        peer.createOffer(object : SdpAdapter() {
            override fun onCreateSuccess(sdp: SessionDescription) {
                // The offer goes out before gathering starts, so the TV always sees it first.
                send(MirrorSignals.offer(sdp.description))
                peer.setLocalDescription(SdpAdapter(), sdp)
            }
            override fun onCreateFailure(error: String?) { onEvent(MirrorTransport.Event.Failed("Couldn’t prepare the video link.")) }
        }, MediaConstraints())
    }

    override fun onSignal(signal: JsonObject) {
        val peer = pc ?: return
        when (val m = MirrorSignals.parse(signal)) {
            // One answer only; a repeated answer is ignored.
            is MirrorSignals.Incoming.Answer -> if (peer.remoteDescription == null)
                peer.setRemoteDescription(SdpAdapter(), SessionDescription(SessionDescription.Type.ANSWER, m.sdp))
            is MirrorSignals.Incoming.Candidate -> peer.addIceCandidate(IceCandidate(m.sdpMid, m.sdpMLineIndex, m.candidate))
            MirrorSignals.Incoming.EndOfCandidates, null -> {}
        }
    }

    override fun resize(width: Int, height: Int) { runCatching { capturer?.changeCaptureFormat(width, height, 30) } }

    override fun stop() {
        runCatching { capturer?.stopCapture() }
        capturer?.dispose(); capturer = null
        pc?.dispose(); pc = null
        track?.dispose(); track = null
        source?.dispose(); source = null
        helper?.dispose(); helper = null
        factory?.dispose(); factory = null
        egl?.release(); egl = null
    }

    private open class SdpAdapter : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }
}
