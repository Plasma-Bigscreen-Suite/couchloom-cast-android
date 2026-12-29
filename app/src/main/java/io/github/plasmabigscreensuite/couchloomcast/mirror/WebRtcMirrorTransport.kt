package io.github.plasmabigscreensuite.couchloomcast.mirror

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.util.Log
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorLink
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorMeter
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorPlan
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorRateControl
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorStat
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.MirrorAudioSender
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.EglBase
import org.webrtc.HardwareVideoEncoderFactory
import org.webrtc.IceCandidate
import org.webrtc.Logging
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpParameters
import org.webrtc.RtpReceiver
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SoftwareVideoEncoderFactory
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

/**
 * WebRTC sender (io.getstream:stream-webrtc-android, a maintained build of libwebrtc with no Play
 * services). Media is encrypted with DTLS-SRTP as WebRTC requires; signalling uses the TV's
 * authenticated events socket. Host candidates only: no STUN/TURN, the stream stays on the LAN.
 * The one [MediaProjection] is made here and shared with [audio]; without [MirrorPlan.audio] the offer
 * has video only.
 *
 * Only glue to the native library lives here; what to send and when is [MirrorLink]'s, the numbers
 * are [MirrorPlan]'s and [MirrorRateControl]'s, all in tested code.
 *
 * The video section is send-only. Before, it was send-receive on a factory with encoders and
 * no decoders: libwebrtc offers such a section only the codecs it can both send and receive, which
 * was none, so the offer went out with the section rejected (`m=video 0`, no codecs) and the TV
 * never got a picture. The factory now also has decoders: libwebrtc aborts the whole app when it
 * sets up a video section without a decoder factory, even a send-only one.
 */
class WebRtcMirrorTransport(private val context: Context, private val audio: MirrorAudioSender) : MirrorTransport {
    private var egl: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var projection: MediaProjection? = null
    private var capturer: ProjectionCapturer? = null
    private var helper: SurfaceTextureHelper? = null
    private var source: VideoSource? = null
    private var track: VideoTrack? = null
    private var pc: PeerConnection? = null
    private var sender: RtpSender? = null
    private var plan: MirrorPlan? = null
    private var listener: MirrorTransport.Listener? = null
    private val meter = MirrorMeter()
    private val projectionEvents = object : MediaProjection.Callback() {
        override fun onStop() { listener?.revoked() }
        override fun onCapturedContentResize(width: Int, height: Int) { listener?.contentSize(width, height) }
    }

    override fun start(projectionResult: Intent, width: Int, height: Int, plan: MirrorPlan, listener: MirrorTransport.Listener) {
        this.listener = listener
        this.plan = plan
        val sound = audio.takeIf { plan.audio }
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions())
        Logging.enableLogToDebugOutput(Logging.Severity.LS_WARNING)
        val e = EglBase.create().also { egl = it }
        val f = PeerConnectionFactory.builder()
            // The phone's hardware encoders, with libwebrtc's software ones behind them.
            .setVideoEncoderFactory(MirrorEncoderFactory(HardwareVideoEncoderFactory(e.eglBaseContext, true, true), SoftwareVideoEncoderFactory(), meter, plan.fps))
            // Never used to show anything, but libwebrtc aborts the process when it sets up the
            // section's receive side without one.
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(e.eglBaseContext))
            // Mobile data never reaches the TV. A VPN stays: it can be the way home.
            .setOptions(PeerConnectionFactory.Options().apply {
                networkIgnoreMask = PeerConnectionFactory.Options.ADAPTER_TYPE_LOOPBACK or PeerConnectionFactory.Options.ADAPTER_TYPE_CELLULAR
            })
            .apply { if (sound != null) setAudioDeviceModule(sound.deviceModule()) }
            .createPeerConnectionFactory().also { factory = it }
        val h = SurfaceTextureHelper.create("couchloom-mirror", e.eglBaseContext).also { helper = it }
        val src = f.createVideoSource(true).also { source = it }
        val shared: MediaProjection
        try {
            shared = context.getSystemService(MediaProjectionManager::class.java).getMediaProjection(Activity.RESULT_OK, projectionResult)
                ?: throw IllegalStateException("no projection")
            projection = shared
            // Android 14+: the callback must be registered before the virtual display is created.
            shared.registerCallback(projectionEvents, h.handler)
            val cap = ProjectionCapturer(shared, meter).also { capturer = it }
            cap.initialize(h, context.applicationContext, src.capturerObserver)
            cap.startCapture(width, height, plan.fps)
        } catch (error: RuntimeException) {
            listener.failed("Android didn’t let the app capture the screen.")
            return
        }
        val withSound = sound?.start(shared) == true
        val t = f.createVideoTrack("screen", src).also { track = it }
        val cfg = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            // Gather once so the end of candidates can be signalled (candidate: null).
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
            // The TV only takes UDP.
            tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED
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
        val video = peer.addTransceiver(t, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY, listOf(STREAM)))
        sender = video.sender
        // The plan's codecs first; the others (and retransmission) stay in the offer behind them.
        val rank = { name: String -> plan.codecs.indexOfFirst { it.equals(name, ignoreCase = true) }.let { if (it < 0) plan.codecs.size else it } }
        runCatching { video.setCodecPreferences(f.getRtpSenderCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO).codecs.sortedBy { rank(it.name) }) }
            .onFailure { Log.w(TAG, "codec order not applied: ${it.message}") }
        limitEncoder()
        peer.setBitrate(plan.floorKbps * 1000, plan.startKbps * 1000, plan.maxKbps * 1000)
        if (withSound) audio.attach(f, peer, STREAM)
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

    /**
     * MAINTAIN_RESOLUTION: libwebrtc must not change the picture's size by itself. It would do so
     * often and by odd factors, and each change is a keyframe here and a player restart on an older
     * TV. [MirrorRateControl] changes the size instead, rarely, at the virtual display.
     */
    private fun limitEncoder() {
        val s = sender ?: return
        val p = plan ?: return
        s.parameters = s.parameters.apply {
            degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
            encodings.forEach { it.maxBitrateBps = p.maxKbps * 1000; it.maxFramerate = p.fps }
        }
    }

    override fun setFloor(kbps: Int) {
        val p = plan ?: return
        pc?.setBitrate(kbps * 1000, null, p.maxKbps * 1000)
    }

    override fun stats(result: (List<MirrorStat>) -> Unit) {
        val s = sender ?: return
        pc?.getStats(s) { report -> result(report.statsMap.values.map { MirrorStat(it.type, it.id, it.members) } + MirrorStat(MirrorStat.METER, MirrorStat.METER, mapOf("line" to meter.take()))) }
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

    /**
     * The picture stops at its source: no frame comes, so the encoder has nothing to do and nothing is
     * sent. When the TV shows the mirror again it asks for a whole picture itself (a PLI).
     */
    override fun rest(on: Boolean) {
        capturer?.rest(on)
        if (plan?.audio == true) audio.rest(on)
    }

    override fun stop() {
        listener = null
        audio.stop()
        runCatching { capturer?.stopCapture() }
        capturer = null
        projection?.unregisterCallback(projectionEvents)
        projection?.stop(); projection = null
        sender = null
        pc?.dispose(); pc = null
        track?.dispose(); track = null
        source?.dispose(); source = null
        audio.dispose()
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

    private companion object {
        const val TAG = "CouchloomMirror"
        /** One stream for picture and sound, so the TV keeps them in step. */
        const val STREAM = "couchloom-mirror"
    }
}
