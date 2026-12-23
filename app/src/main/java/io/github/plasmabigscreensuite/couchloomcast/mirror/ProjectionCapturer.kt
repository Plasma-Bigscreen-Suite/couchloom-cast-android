package io.github.plasmabigscreensuite.couchloomcast.mirror

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.view.Surface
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
 */
class ProjectionCapturer(private val consent: Intent, private val callback: MediaProjection.Callback) : VideoCapturer, VideoSink {
    private var helper: SurfaceTextureHelper? = null
    private var observer: CapturerObserver? = null
    private var context: Context? = null
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var surface: Surface? = null

    override fun initialize(helper: SurfaceTextureHelper, context: Context, observer: CapturerObserver) {
        this.helper = helper; this.context = context; this.observer = observer
    }

    override fun startCapture(width: Int, height: Int, framerate: Int) {
        val h = helper!!
        val manager = context!!.getSystemService(MediaProjectionManager::class.java)
        val p = manager.getMediaProjection(Activity.RESULT_OK, consent) ?: throw IllegalStateException("no projection")
        projection = p
        // Android 14+: the callback must be registered before the virtual display is created.
        p.registerCallback(callback, h.handler)
        ThreadUtils.invokeAtFrontUninterruptibly(h.handler) {
            h.setTextureSize(width, height)
            val s = Surface(h.surfaceTexture).also { surface = it }
            display = p.createVirtualDisplay("Couchloom Cast mirror", width, height, DPI, FLAGS, s, null, null)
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

    override fun changeCaptureFormat(width: Int, height: Int, framerate: Int) = resize(width, height)

    override fun onFrame(frame: VideoFrame) { observer?.onFrameCaptured(frame) }

    override fun stopCapture() {
        val h = helper ?: return
        ThreadUtils.invokeAtFrontUninterruptibly(h.handler) {
            h.stopListening()
            observer?.onCapturerStopped()
            display?.release(); display = null
            surface?.release(); surface = null
            projection?.unregisterCallback(callback)
            projection?.stop(); projection = null
        }
    }

    override fun dispose() { helper = null; observer = null; context = null }

    override fun isScreencast() = true

    private companion object {
        // As libwebrtc's capturer: a public presentation display at a fixed density.
        const val DPI = 400
        const val FLAGS = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
    }
}
