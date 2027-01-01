package io.github.plasmabigscreensuite.couchloomcast.mirror

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.view.Surface
import io.github.plasmabigscreensuite.couchloomcast.core.FramePacer
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorMeter
import org.webrtc.CapturerObserver
import org.webrtc.SurfaceTextureHelper
import org.webrtc.ThreadUtils
import org.webrtc.VideoCapturer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink

/**
 * Screen capture for libwebrtc that keeps one virtual display for the whole session and resizes
 * it when the phone turns. libwebrtc's own `ScreenCapturerAndroid` (1.3.10) changes size by
 * releasing its virtual display and creating another from the same projection, which Android 14
 * and later refuse (one virtual display per consent), so a rotation ended the picture there.
 *
 * The display itself draws at the captured size, so nothing is scaled or converted here: frames
 * stay textures up to the encoder. [FramePacer] decides which go on, and when a still picture is
 * sent again.
 */
class ProjectionCapturer(private val projection: MediaProjection, private val meter: MirrorMeter) : VideoCapturer, VideoSink {
    private var helper: SurfaceTextureHelper? = null
    private var observer: CapturerObserver? = null
    private var display: VirtualDisplay? = null
    private var surface: Surface? = null
    private var pacer: FramePacer? = null
    /** The next frame is one [tick] asked for: it was already accounted for. */
    private var asked = false
    private var resting = false
    private val tick = Runnable {
        val h = helper ?: return@Runnable
        if (pacer?.repeat(System.nanoTime()) == true) { asked = true; h.forceFrame() }
        schedule(h)
    }

    override fun initialize(helper: SurfaceTextureHelper, context: Context, observer: CapturerObserver) {
        this.helper = helper; this.observer = observer
    }

    override fun startCapture(width: Int, height: Int, framerate: Int) {
        val h = helper!!
        pacer = FramePacer(framerate, meter)
        ThreadUtils.invokeAtFrontUninterruptibly(h.handler) {
            h.setTextureSize(width, height)
            val s = Surface(h.surfaceTexture).also { surface = it }
            display = projection.createVirtualDisplay("Couchloom Cast mirror", width, height, DPI, FLAGS, s, null, null)
        }
        observer?.onCapturerStarted(true)
        h.startListening(this)
    }

    /** The phone turned or the shared app changed size: the same display, a new size. */
    fun resize(width: Int, height: Int) {
        val h = helper ?: return
        ThreadUtils.invokeAtFrontUninterruptibly(h.handler) {
            val d = display ?: return@invokeAtFrontUninterruptibly
            h.setTextureSize(width, height)
            d.resize(width, height, DPI)
        }
    }

    /**
     * True: the display loses its surface, which Android treats as switched off. It draws nothing and
     * no frame comes, but display and consent stay. False: it is switched on and draws the present
     * screen at once, moving or not. Should a phone not do that, [tick] sends the last picture, so that
     * the TV gets one at all.
     */
    fun rest(on: Boolean) {
        val h = helper ?: return
        ThreadUtils.invokeAtFrontUninterruptibly(h.handler) {
            val d = display ?: return@invokeAtFrontUninterruptibly
            resting = on
            h.handler.removeCallbacks(tick)
            d.surface = if (on) null else surface
            if (!on) h.handler.postDelayed(tick, WAKE_MS)
        }
    }

    override fun changeCaptureFormat(width: Int, height: Int, framerate: Int) = resize(width, height)

    /** On the helper's thread. A frame that is not passed on is just given back: no copy, no conversion. */
    override fun onFrame(frame: VideoFrame) {
        val h = helper ?: return
        if (resting) { asked = false; return }  // drawn just before
        val now = System.nanoTime()
        val send = asked || pacer?.changed(now) == true
        asked = false
        // Stamped with the time it is sent: a repeated picture keeps its old capture time, and the
        // encoder skips anything not newer than the frame before.
        if (send) observer?.onFrameCaptured(VideoFrame(frame.buffer, frame.rotation, now))
        schedule(h)
    }

    private fun schedule(h: SurfaceTextureHelper) {
        val wait = pacer?.waitAfter(System.nanoTime()) ?: return
        h.handler.removeCallbacks(tick)
        h.handler.postDelayed(tick, wait / 1_000_000 + 1)
    }

    override fun stopCapture() {
        val h = helper ?: return
        ThreadUtils.invokeAtFrontUninterruptibly(h.handler) {
            pacer = null
            h.handler.removeCallbacks(tick)
            h.stopListening()
            observer?.onCapturerStopped()
            display?.release(); display = null
            surface?.release(); surface = null
        }
    }

    override fun dispose() { helper = null; observer = null }

    override fun isScreencast() = true

    private companion object {
        // As libwebrtc's capturer: a public presentation display at a fixed density.
        const val DPI = 400
        /** Longer than a display takes to draw once it is on. */
        const val WAKE_MS = 500L
        const val FLAGS = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
    }
}
