package io.github.plasmabigscreensuite.couchloomcast.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import io.github.plasmabigscreensuite.couchloomcast.app.AppController
import io.github.plasmabigscreensuite.couchloomcast.app.AppUi
import io.github.plasmabigscreensuite.couchloomcast.core.BoundCode
import io.github.plasmabigscreensuite.couchloomcast.core.PairStartResponse
import io.github.plasmabigscreensuite.couchloomcast.core.Permissions
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.core.Snapshot
import io.github.plasmabigscreensuite.couchloomcast.core.You
import io.github.plasmabigscreensuite.couchloomcast.net.DiscoveredTv
import io.github.plasmabigscreensuite.couchloomcast.net.StreamMessage
import io.github.plasmabigscreensuite.couchloomcast.qr.LocalQrCamera
import io.github.plasmabigscreensuite.couchloomcast.qr.QrCamera
import io.github.plasmabigscreensuite.couchloomcast.store.Settings
import io.github.plasmabigscreensuite.couchloomcast.store.TvStore
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeReceiverApi
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeVoice
import io.github.plasmabigscreensuite.couchloomcast.testing.MemoryPrefs
import io.github.plasmabigscreensuite.couchloomcast.testing.PlainSealer
import io.github.plasmabigscreensuite.couchloomcast.transfer.SourceMeta
import io.github.plasmabigscreensuite.couchloomcast.transfer.SourceReader
import io.github.plasmabigscreensuite.couchloomcast.ui.components.LocalFakeInsets
import io.github.plasmabigscreensuite.couchloomcast.ui.components.LocalImmediateArtwork
import io.github.plasmabigscreensuite.couchloomcast.ui.theme.CouchloomTheme
import io.github.plasmabigscreensuite.couchloomcast.update.UpdateControls
import io.github.plasmabigscreensuite.couchloomcast.voice.VoiceActions
import io.github.plasmabigscreensuite.couchloomcast.voice.VoiceUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import java.io.ByteArrayInputStream
import java.io.InputStream

const val PIN = "q3Vt8bW1fixtureZp0Lk7Hn2xYcR5sDmA9eJ4uGvT6o"

/** The Activity's side of the app, recorded. The assistant's part is [voice]; [NavHarness.launch] shows its state. */
open class FakeHost(val voice: FakeVoice = FakeVoice(VoiceUi())) : HostActions, VoiceActions by voice {
    val calls = mutableListOf<String>()
    var clipboard: String? = null
    var pinnable = true
    override val version = "0.1.0"
    override val discovered = MutableStateFlow<List<DiscoveredTv>>(emptyList())
    override val discoveryProblem = MutableStateFlow<String?>(null)
    override val searching = MutableStateFlow(false)
    override fun startDiscovery() { calls += "startDiscovery" }
    override fun stopDiscovery() { calls += "stopDiscovery" }
    override fun fixDiscoveryPermission() { calls += "fixDiscoveryPermission" }
    override fun openAppSettings() { calls += "openAppSettings" }
    override fun pickPhoneMedia() { calls += "pickPhoneMedia" }
    override fun pickFile() { calls += "pickFile" }
    override fun requestMirrorConsent() { calls += "requestMirrorConsent" }
    override fun stopMirror() { calls += "stopMirror" }
    override fun clipboardText(): String? { calls += "clipboardText"; return clipboard }
    override fun canPinShortcuts(): Boolean = pinnable
    override fun pinRemote() { calls += "pinRemote" }
    override fun pinLink() { calls += "pinLink" }
    override fun pinPreferredRoom() { calls += "pinPreferredRoom" }
    override fun startRemoteSession() { calls += "startRemoteSession" }
    override fun allowMicrophone() { calls += "allowMicrophone" }
}

class NamedHost : FakeHost(), DeviceNamed { override val deviceName = "Alex’s Pixel" }

/** Reads [SharedItem]s as their own name, size and type; the bytes are zeros. */
class ItemReader : SourceReader {
    override fun describe(item: SharedItem) = SourceMeta(item.displayName ?: "clip.mp4", item.size ?: 0, item.mimeType ?: "application/octet-stream")
    override fun open(item: SharedItem): InputStream = ByteArrayInputStream(ByteArray((item.size ?: 0).toInt()))
}

/** A camera that hands one frame to the analyzer as soon as the scan screen starts it. */
class OneFrameCamera(private val frame: androidx.camera.core.ImageProxy) : QrCamera {
    var stopped = false
    override fun start(context: android.content.Context, owner: androidx.lifecycle.LifecycleOwner, view: androidx.camera.view.PreviewView,
                       executor: java.util.concurrent.Executor, analyzer: androidx.camera.core.ImageAnalysis.Analyzer) = analyzer.analyze(frame)
    override fun stop(context: android.content.Context) { stopped = true }
}

/** A grey-scale camera frame showing [text] as a QR code. */
fun qrFrame(text: String, size: Int = 240): androidx.camera.core.ImageProxy {
    val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, size, size)
    val bytes = ByteArray(size * size) { i -> if (m[i % size, i / size]) 0 else 255.toByte() }
    val plane = java.lang.reflect.Proxy.newProxyInstance(
        androidx.camera.core.ImageProxy.PlaneProxy::class.java.classLoader, arrayOf(androidx.camera.core.ImageProxy.PlaneProxy::class.java),
    ) { _, method, _ ->
        when (method.name) { "getBuffer" -> java.nio.ByteBuffer.wrap(bytes); "getRowStride" -> size; "getPixelStride" -> 1; else -> null }
    } as androidx.camera.core.ImageProxy.PlaneProxy
    return java.lang.reflect.Proxy.newProxyInstance(
        androidx.camera.core.ImageProxy::class.java.classLoader, arrayOf(androidx.camera.core.ImageProxy::class.java),
    ) { _, method, _ ->
        when (method.name) { "getPlanes" -> arrayOf(plane); "getWidth", "getHeight" -> size; else -> null }
    } as androidx.camera.core.ImageProxy
}

/**
 * [CouchloomNav] over a real [AppController] talking to a [FakeReceiverApi]. Coroutines run eagerly on a
 * test scheduler, so the controller's delays (reconnect backoff, pairing poll) only pass with [advance].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NavHarness(private val rule: ComposeContentTestRule, snapshot: Snapshot = household.copy(you = You(permissions = Permissions(remote = true, history = true)))) {
    val scheduler = TestCoroutineScheduler()
    val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
    val api = FakeReceiverApi(snapshot).apply {
        // A code typed on the phone is answered with the code this phone will compute, as a real TV does.
        onPairStart = { b -> PairStartResponse("p-1", b.code?.let { BoundCode.compute(it, PIN, b.clientNonce) } ?: "7KQ4-MXD2", "2099-01-01T00:00:00Z") }
    }
    val tvId = snapshot.tv.id
    val store = TvStore(MemoryPrefs(), PlainSealer())
    val settings = Settings(MemoryPrefs())
    lateinit var c: AppController
    lateinit var nav: NavHostController
    var incoming by mutableStateOf<Incoming?>(null)
    var handled = 0
    var camera: QrCamera? = null

    val ui: AppUi get() = c.ui.value
    val route: String? get() = nav.currentDestination?.route

    /** Receivers at other addresses (each TV is found by its host). */
    val others = HashMap<String, FakeReceiverApi>()

    fun pair(id: String = tvId, name: String = "Living Room TV", host: String = "192.0.2.10") = store.add(id, name, host, 8771, PIN, "d-1", "tok-1")

    /** Pairs a second TV with its own receiver at [host]. */
    fun pairOther(id: String, name: String, host: String): FakeReceiverApi {
        val other = FakeReceiverApi(api.snapshot.copy(tv = api.snapshot.tv.copy(id = id, name = name)))
        others[host] = other
        pair(id, name, host)
        return other
    }

    /** With [ownNav] the screen makes its own controller, so [nav] stays unset. */
    fun launch(host: HostActions, start: String? = null, paired: Boolean = true, online: Boolean = true, ownNav: Boolean = false,
               updates: UpdateControls? = null, voice: FakeVoice? = (host as? FakeHost)?.voice) {
        if (paired) pair()
        c = AppController(scope, store, settings, ItemReader(), { "Alex’s Pixel" }) { e, seen -> seen(PIN); others[e.host] ?: api }
        if (online) c.acquire("app")
        rule.setContent {
            val providers = listOfNotNull(LocalFakeInsets provides PaddingValues(0.dp), LocalImmediateArtwork provides anyArtwork,
                camera?.let { LocalQrCamera provides it })
            CompositionLocalProvider(*providers.toTypedArray()) {
                CouchloomTheme {
                    if (ownNav) CouchloomNav(c, host, start, incoming, { handled++ })
                    else {
                        nav = rememberNavController()
                        if (voice == null) CouchloomNav(c, host, start, incoming, { handled++ }, nav, updates)
                        else CouchloomNav(c, host, start, incoming, { handled++ }, nav, updates, voice.ui)
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    /** Opens [route] as if a screen had navigated there. */
    fun go(route: String) {
        rule.runOnUiThread { nav.navigate(route) }
        rule.waitForIdle()
    }

    /** The TV sends a new snapshot. */
    fun push(s: Snapshot) {
        api.snapshot = s
        api.emit(StreamMessage.SnapshotMsg(s))
        rule.waitForIdle()
    }

    fun advance(ms: Long) { scheduler.advanceTimeBy(ms); scheduler.runCurrent(); rule.waitForIdle() }

    fun close() = scope.cancel()
}
