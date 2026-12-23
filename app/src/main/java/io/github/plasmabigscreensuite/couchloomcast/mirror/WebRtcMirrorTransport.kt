package io.github.plasmabigscreensuite.couchloomcast.mirror

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorLink
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.Logging
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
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
 *
 * Only glue to the native library lives here; what to send and when is [MirrorLink]'s, in tested
 * code. The video section is send-only. Before, it was send-receive on a factory with encoders and
 * no decoders: libwebrtc offers such a section only the codecs it can both send and receive, which
 * was none, so the offer went out with the section rejected (`m=video 0`, no codecs) and the TV
 * never got a picture. The factory now also has decoders: libwebrtc aborts the whole app when it
 * sets up a video section without a decoder factory, even a send-only one.
 */
class WebRtcMirrorTransport(private val context: Context) : MirrorTransport {
    private var egl: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var capturer: ProjectionCapturer? = null
    private var helper: SurfaceTextureHelper? = null
    private var source: VideoSource? = null
    private var track: VideoTrack? = null
    private var pc: PeerConnection? = null
    private var listener: MirrorTransport.Listener? = null

    override fun start(projectionResult: Intent, width: Int, height: Int, listener: MirrorTransport.Listener) {
        this.listener = listener
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions())
        Logging.enableLogToDebugOutput(Logging.Severity.LS_WARNING)
        val e = EglBase.create().also { egl = it }
        val f = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(e.eglBaseContext, true, true))
            // Never used to show anything, but libwebrtc aborts the process when it sets up the
            // section's receive side without one.
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(e.eglBaseContext))
            .createPeerConnectionFactory().also { factory = it }
        val cap = ProjectionCapturer(projectionResult, object : MediaProjection.Callback() {
            override fun onStop() = listener.revoked()
            override fun onCapturedContentResize(width: Int, height: Int) = listener.contentSize(width, height)
        }).also { capturer = it }
        val h = SurfaceTextureHelper.create("couchloom-mirror", e.eglBaseContext).also { helper = it }
        val src = f.createVideoSource(true).also { source = it }
        cap.initialize(h, context.applicationContext, src.capturerObserver)
        try {
            cap.startCapture(width, height, 30)
        } catch (error: RuntimeException) {
            listener.failed("Android didn’t let the app capture the screen.")
            return
        }
        val t = f.createVideoTrack("screen", src).also { track = it }
        val cfg = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            // Gather once so the end of candidates can be signalled (candidate: null).
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
        }
        val peer = f.createPeerConnection(cfg, object : PeerConnection.Observer {
            override fun onIceCandidate(c: IceCandidate) = listener.candidate(c.sdp, c.sdpMid, c.sdpMLineIndex)
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
                if (state == PeerConnection.IceGatheringState.COMPLETE) listener.gatheringComplete()
            }
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = listener.iceState(state.name)
            override fun onConnectionChange(state: PeerConnection.PeerConnectionState) = listener.connectionState(state.name)
            override fun onSignalingChange(p0: PeerConnection.SignalingState?) {}
            override fun onIceConnectionReceivingChange(p0: Boolean) {}
            override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) {}
            override fun onAddStream(p0: MediaStream?) {}
            override fun onRemoveStream(p0: MediaStream?) {}
            override fun onDataChannel(p0: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(p0: RtpReceiver?, p1: Array<out MediaStream>?) {}
        }) ?: run { listener.failed(MirrorLink.PREPARE_FAILED); return }
        pc = peer
        peer.addTransceiver(t, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY, listOf("couchloom-mirror")))
        peer.createOffer(object : SdpAdapter() {
            override fun onCreateSuccess(sdp: SessionDescription) {
                peer.setLocalDescription(object : SdpAdapter() {
                    override fun onSetSuccess() = listener.offer(sdp.description)
                    override fun onSetFailure(error: String?) = listener.failed(MirrorLink.PREPARE_FAILED)
                }, sdp)
            }
            override fun onCreateFailure(error: String?) = listener.failed(MirrorLink.PREPARE_FAILED)
        }, MediaConstraints())
    }

    override fun applyAnswer(sdp: String) {
        pc?.setRemoteDescription(object : SdpAdapter() {
            override fun onSetFailure(error: String?) { listener?.failed(MirrorLink.ANSWER_REFUSED) }
        }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
    }

    override fun addCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int) {
        pc?.addIceCandidate(IceCandidate(sdpMid, sdpMLineIndex, candidate))
    }

    override fun resize(width: Int, height: Int) { capturer?.resize(width, height) }

    override fun stop() {
        listener = null
        runCatching { capturer?.stopCapture() }
        capturer = null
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
