package io.github.plasmabigscreensuite.couchloomcast.qr

import android.content.Context
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.Executor

/** CameraX on the device: preview plus a keep-latest analysis stream into the QR analyzer. */
object CameraXQrCamera : QrCamera {
    override fun start(context: Context, owner: LifecycleOwner, view: PreviewView, executor: Executor, analyzer: ImageAnalysis.Analyzer) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(executor, analyzer)
            provider.unbindAll()
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        }, ContextCompat.getMainExecutor(context))
    }

    override fun stop(context: Context) {
        runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
    }
}
