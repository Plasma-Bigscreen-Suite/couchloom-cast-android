package io.github.plasmabigscreensuite.couchloomcast

import android.graphics.Bitmap
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import io.github.plasmabigscreensuite.couchloomcast.core.Pin
import io.github.plasmabigscreensuite.couchloomcast.mirror.WebRtcMirrorTransport
import io.github.plasmabigscreensuite.couchloomcast.mirror.audio.WebRtcAudioSender
import io.github.plasmabigscreensuite.couchloomcast.net.CastApi
import io.github.plasmabigscreensuite.couchloomcast.net.Endpoint
import io.github.plasmabigscreensuite.couchloomcast.net.ReceiverApi
import io.github.plasmabigscreensuite.couchloomcast.store.KeystoreSealer
import io.github.plasmabigscreensuite.couchloomcast.store.TokenSealer
import io.github.plasmabigscreensuite.couchloomcast.voice.AudioRecordMicrophone
import io.github.plasmabigscreensuite.couchloomcast.voice.Microphone
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import java.net.ServerSocket
import org.robolectric.shadows.ShadowLog
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild
import java.io.ByteArrayOutputStream
import java.net.InetAddress

/** Receiver artwork over the pinned TLS connection to the active TV, and the phone's name. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TestApp::class)
class CouchloomApplicationTest {
    private val app: TestApp get() = ApplicationProvider.getApplicationContext()
    private lateinit var server: MockWebServer
    private val held = HeldCertificate.Builder().commonName("Couchloom Cast TV").addSubjectAlternativeName("127.0.0.1").ecdsa256().build()
    private val pin = Pin.of(held.certificate.publicKey)
    private val ref = "/api/v1/art/Q854c8-siAdy"

    @Before fun up() {
        server = MockWebServer()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(held).build().sslSocketFactory())
        server.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    @After fun down() = server.close()

    private fun pairWithServer(pin: String = this.pin) = app.pair(host = "127.0.0.1", port = server.port, pin = pin)

    private fun serve(bytes: ByteArray, code: Int = 200) =
        server.enqueue(MockResponse.Builder().code(code).addHeader("Content-Type", "image/png").body(Buffer().write(bytes)).build())

    private fun png(w: Int, h: Int): ByteArray =
        ByteArrayOutputStream().also { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    @Test fun artworkIsFetchedWithTheTokenAndCached() = runBlocking {
        pairWithServer()
        val bytes = png(3, 2)
        serve(bytes)
        assertArrayEquals(bytes, app.artworkBytes(ref))
        val req = server.takeRequest()
        assertEquals(ref, req.url.encodedPath)
        assertEquals("Bearer tok-1", req.headers["Authorization"])
        assertArrayEquals("the second ask is served from memory", bytes, app.artworkBytes(ref))
        assertEquals(1, server.requestCount)
    }

    @Test fun onlyReceiverArtworkIsFetched() = runBlocking {
        pairWithServer()
        assertNull(app.artworkBytes("https://img.example/cover.jpg"))
        assertNull(app.artworkBytes("/api/v1/state"))
        assertEquals(0, server.requestCount)
    }

    @Test fun nothingIsFetchedWithoutAUsablePairedTv() = runBlocking {
        assertNull("no TV", app.artworkBytes(ref))
        val tv = pairWithServer()
        app.store.markRevoked(tv.tvId); idle()
        assertNull("revoked TV", app.artworkBytes(ref))
        assertEquals(0, server.requestCount)
    }

    @Test fun refusedAndOversizedArtworkIsDropped() = runBlocking {
        pairWithServer()
        serve(ByteArray(0), code = 404)
        assertNull(app.artworkBytes(ref))
        serve(ByteArray(8 * 1024 * 1024 + 1))
        assertNull(app.artworkBytes("$ref-big"))
        assertEquals(2, server.requestCount)
    }

    @Test fun aWrongIdentityGetsNoArtwork() {
        pairWithServer(pin = "A".repeat(43))
        serve(png(1, 1))
        val failure = runCatching { runBlocking { app.artworkBytes(ref) } }.exceptionOrNull()
        assertTrue("the pinned handshake refuses the server: $failure", failure is java.io.IOException)
    }

    @Test fun theLoaderDecodesArtwork() = runBlocking {
        pairWithServer()
        serve(png(5, 4))
        val img = app.artworkLoader.load(ref)!!
        assertEquals(5 to 4, img.width to img.height)
        serve("not a picture".toByteArray())
        assertNull(app.artworkLoader.load("$ref-2"))
        assertNull(app.artworkLoader.load("/elsewhere"))
    }

    @Test fun deviceNamePrefersTheSystemName() {
        Settings.Global.putString(app.contentResolver, Settings.Global.DEVICE_NAME, "Alex’s Pixel")
        assertEquals("Alex’s Pixel", app.deviceName())
        Settings.Global.putString(app.contentResolver, Settings.Global.DEVICE_NAME, "N".repeat(60))
        assertEquals("N".repeat(48), app.deviceName())
    }

    @Test fun deviceNameFallsBackToTheModel() {
        ShadowBuild.setModel("Pixel 9 Pro")
        Settings.Global.putString(app.contentResolver, Settings.Global.DEVICE_NAME, "  ")
        assertEquals("Pixel 9 Pro", app.deviceName())
        ShadowBuild.setModel("M".repeat(50))
        Settings.Global.putString(app.contentResolver, Settings.Global.DEVICE_NAME, null)
        assertEquals("M".repeat(48), app.deviceName())
    }
}

/** The production app, with its factories opened up to look at. */
class BareApp : CouchloomApplication() {
    fun sealer(): TokenSealer = newSealer()
    fun api(e: Endpoint): ReceiverApi = newApi(e) {}
    fun microphone(): Microphone = newMicrophone()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = BareApp::class)
class CouchloomApplicationFactoriesTest {
    /** What fails on the way to the TV is in the log, where a report can take it from. */
    @Test fun aFailedRequestIsLogged() {
        val app = ApplicationProvider.getApplicationContext<BareApp>()
        val closed = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        assertTrue(runCatching { runBlocking { app.api(Endpoint("127.0.0.1", closed, "pin", "tok")).remoteKey("up") } }.isFailure)
        val line = ShadowLog.getLogsForTag("CouchloomMirror").single().msg
        assertTrue(line, line.startsWith("POST remote: ConnectException") && line.endsWith("on a new connection"))
    }

    @Test fun productionUsesTheKeystoreThePinnedApiAndWebRtc() {
        val app = ApplicationProvider.getApplicationContext<BareApp>()
        assertTrue(app.sealer() is KeystoreSealer)
        assertTrue(app.api(Endpoint("192.0.2.10", 8771, "pin", "tok")) is CastApi)
        assertTrue(app.microphone() is AudioRecordMicrophone)
        assertTrue(app.newMirrorTransport(app, app.newMirrorAudio(app) {}) is WebRtcMirrorTransport)
        assertTrue(app.newMirrorAudio(app) {} is WebRtcAudioSender)
        assertTrue(app.controller.ui.value.tvs.isEmpty())
    }
}
