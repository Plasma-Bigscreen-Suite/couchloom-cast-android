package io.github.plasmabigscreensuite.couchloomcast.voice

import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.Pin
import io.github.plasmabigscreensuite.couchloomcast.net.ApiException
import io.github.plasmabigscreensuite.couchloomcast.net.CastApi
import io.github.plasmabigscreensuite.couchloomcast.net.Endpoint
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Protocol
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.ByteString
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The assistant's two routes on the pinned, signed-in client, over real TLS. */
class OkHttpVoiceSocketTest {
    private val server = MockWebServer()
    private val held = HeldCertificate.Builder().commonName("Couchloom Cast TV").addSubjectAlternativeName("127.0.0.1").ecdsa256().build()
    private val seen = LinkedBlockingQueue<Any>()
    private val atTv = LinkedBlockingQueue<Any>()
    private val listener = object : VoiceSocket.Listener {
        override fun opened() { seen += "opened" }
        override fun message(text: String) { seen += text }
        override fun closed(code: Int?, http: Int?) { seen += "closed $code $http" }
    }
    private val tv = object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            atTv += text
            when { text == "hello" -> webSocket.send("hi"); text.startsWith("close ") -> webSocket.close(text.substringAfter(' ').toInt(), null) }
        }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) { atTv += bytes.toByteArray() }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { atTv += "closing $code"; webSocket.close(code, null) }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) { atTv += "lost" }
    }

    @Before fun up() {
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(held).build().sslSocketFactory())
        server.protocols = listOf(Protocol.HTTP_1_1)
        server.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    @After fun down() = server.close()

    private fun api(pin: String = Pin.of(held.certificate.publicKey)) = CastApi(Endpoint(server.hostName, server.port, pin, "tok"))
    private fun upgrade() = server.enqueue(MockResponse.Builder().webSocketUpgrade(tv).build())
    private fun LinkedBlockingQueue<Any>.next(): Any = checkNotNull(poll(10, TimeUnit.SECONDS)) { "nothing came" }

    @Test fun messagesAndSoundGoBothWaysInOrder() {
        upgrade()
        val s = api().assistSession(listener)
        assertEquals("opened", seen.next())
        server.takeRequest().let { assertEquals("/api/v1/assist/session", it.url.encodedPath); assertEquals("Bearer tok", it.headers["Authorization"]) }
        s.send("hello"); s.send(ByteArray(640) { 5 }); s.send("last")
        assertEquals("hello", atTv.next())
        assertArrayEquals(ByteArray(640) { 5 }, atTv.next() as ByteArray)
        assertEquals("last", atTv.next())
        assertEquals("hi", seen.next())
        assertTrue(s.waiting >= 0)
        s.close()
        assertEquals("closing 1000", atTv.next())
        assertEquals("closed 1000 null", seen.next())
    }

    @Test fun theTvsCloseCodeArrives() {
        upgrade()
        val s = api().assistSession(listener)
        seen.next(); s.send("close 4401")
        assertEquals("closed 4401 null", seen.next())
    }

    @Test fun givingUpBreaksTheConnection() {
        upgrade()
        val s = api().assistSession(listener)
        seen.next(); s.abort()
        assertEquals("closed null null", seen.next())
        assertEquals("lost", atTv.next())
    }

    @Test fun aRefusalHasItsStatus() {
        server.enqueue(MockResponse.Builder().code(429).body("{}").build())
        api().assistSession(listener)
        assertEquals("closed null 429", seen.next())
    }

    /** What is said must not reach someone who only answers at the TV's address. */
    @Test fun anotherKeyGetsNothing() {
        upgrade()
        api(pin = "A".repeat(43)).assistSession(listener)
        assertEquals("closed null null", seen.next())
        assertEquals(0, server.requestCount)
    }

    @Test fun theStatus() {
        fun answer(code: Int, body: String) = server.enqueue(MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build())
        answer(200, Fixtures.response("assist-status.json").toString())
        val status = runBlocking { api().assist() }
        assertTrue(status.available && status.audio!!.ours)
        assertEquals("/api/v1/assist", server.takeRequest().url.encodedPath)
        answer(403, """{"ok":false,"error":{"code":"forbidden","message":"No."}}""")
        assertEquals("forbidden", assertThrows(ApiException::class.java) { runBlocking { api().assist() } }.code)
    }
}
