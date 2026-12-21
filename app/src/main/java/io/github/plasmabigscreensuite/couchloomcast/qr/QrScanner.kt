package io.github.plasmabigscreensuite.couchloomcast.qr

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import io.github.plasmabigscreensuite.couchloomcast.ui.components.InfoNote
import io.github.plasmabigscreensuite.couchloomcast.ui.components.NavIcon
import io.github.plasmabigscreensuite.couchloomcast.ui.components.PrimaryButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.ScreenScaffold
import io.github.plasmabigscreensuite.couchloomcast.ui.components.SecondaryButton
import io.github.plasmabigscreensuite.couchloomcast.ui.components.TitleBar
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.Cc
import java.util.EnumMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Offline QR decoding with ZXing core. No network, no Play services. */
object QrDecode {
    private val hints: Map<DecodeHintType, Any> = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
        put(DecodeHintType.POSSIBLE_FORMATS, listOf(BarcodeFormat.QR_CODE))
        put(DecodeHintType.TRY_HARDER, true)
        put(DecodeHintType.CHARACTER_SET, "UTF-8")
    }

    fun decode(luminance: ByteArray, width: Int, height: Int, rowStride: Int = width): String? {
        val src = PlanarYUVLuminanceSource(luminance, rowStride, height, 0, 0, width, height, false)
        for (bitmap in listOf(BinaryBitmap(HybridBinarizer(src)), BinaryBitmap(HybridBinarizer(src.invert())))) {
            try { return QRCodeReader().decode(bitmap, hints).text } catch (_: ReaderException) {}
        }
        return null
    }
}

class QrAnalyzer(private val onText: (String) -> Unit) : ImageAnalysis.Analyzer {
    private val done = AtomicBoolean(false)
    override fun analyze(image: ImageProxy) {
        try {
            if (done.get()) return
            val plane = image.planes[0]
            val buf = plane.buffer
            val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
            val text = QrDecode.decode(bytes, image.width, image.height, plane.rowStride)
            if (text != null && done.compareAndSet(false, true)) onText(text)
        } finally {
            image.close()
        }
    }
}

/** Scans the TV's pairing QR (T03). Camera only while this screen is visible. */
@Composable
fun QrScanScreen(onResult: (String) -> Unit, onEnterCode: () -> Unit, onClose: () -> Unit, error: String? = null) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var asked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it; asked = true }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
    ScreenScaffold(header = { TitleBar("Scan the TV code", NavIcon.Close, onClose) }, footer = {
        if (!granted && asked) PrimaryButton("Allow camera", { launcher.launch(Manifest.permission.CAMERA) }, icon = Icons.Outlined.CameraAlt)
        SecondaryButton("Enter the code instead", onEnterCode)
    }) {
        Spacer(Modifier.height(16.dp))
        Text("On the TV, open Pair a phone and point your camera at the code.", style = MaterialTheme.typography.bodyLarge, color = Cc.Secondary)
        Spacer(Modifier.height(16.dp))
        if (granted) CameraPreview(onResult, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(20.dp))
            .border(2.dp, Cc.MintEdge, RoundedCornerShape(20.dp)).semantics { contentDescription = "Camera viewfinder" })
        else if (asked) InfoNote("Camera access is off. Allow it to scan, or type the code shown on the TV. The camera is used only on this screen and nothing is uploaded.",
            Icons.Outlined.Info, tint = Cc.Warning, textColor = Cc.Text)
        if (error != null) { Spacer(Modifier.height(12.dp)); InfoNote(error, Icons.Outlined.Info, tint = Cc.Warning, textColor = Cc.Text) }
    }
}

@Composable
private fun CameraPreview(onResult: (String) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val main = remember { ContextCompat.getMainExecutor(context) }
    Box(modifier) {
        AndroidView(factory = { ctx ->
            val view = PreviewView(ctx)
            val future = ProcessCameraProvider.getInstance(ctx)
            future.addListener({
                val provider = future.get()
                val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                analysis.setAnalyzer(executor, QrAnalyzer { text -> main.execute { onResult(text) } })
                provider.unbindAll()
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            }, main)
            view
        }, modifier = Modifier.fillMaxSize())
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
            executor.shutdown()
        }
    }
}
