package io.github.plasmabigscreensuite.couchloomcast.net

import io.github.plasmabigscreensuite.couchloomcast.core.CommandBody
import io.github.plasmabigscreensuite.couchloomcast.core.Pin
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import io.github.plasmabigscreensuite.couchloomcast.transfer.SourceMeta
import io.github.plasmabigscreensuite.couchloomcast.transfer.SourceReader
import io.github.plasmabigscreensuite.couchloomcast.transfer.TransferUploader
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

/** Real TLS against a local server with its own self-signed identity, like the TV's native listener. */
class PinnedApiTest {
    private lateinit var server: MockWebServer
    private val held = HeldCertificate.Builder().commonName("Couchloom Cast TV").addSubjectAlternativeName("127.0.0.1").ecdsa256().build()
    private val pin = Pin.of(held.certificate.publicKey)

    @Before fun up() {
        server = MockWebServer()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(held).build().sslSocketFactory())
        // A literal address gives one route, so a failed handshake is not retried on another.
        server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
    }

    @After fun down() = server.close()

    private fun api(p: String?, token: String? = "tok", seen: (String) -> Unit = {}) =
        CastApi(Endpoint(server.hostName, server.port, p, token), seen)

    private fun ok(body: String) = MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(body).build()

    @Test fun pinnedRequestSucceedsWithBearer() = runBlocking {
        server.enqueue(ok("""{"command_id":"c-1","status":"playing","item_id":"i-1","request_id":null,"revision":413}"""))
        val r = api(pin).command(CommandBody("c-1", "tv", "pv", 0, "play_now", "vacuumtube", 734.0))
        assertEquals("playing", r.status)
        val req = server.takeRequest()
        assertEquals("Bearer tok", req.headers["Authorization"])
        val sent = WireJson.parseToJsonElement(req.body!!.utf8()).jsonObject
        assertEquals("c-1", sent["command_id"]!!.jsonPrimitive.content)
        assertEquals("734.0", sent["start_time"]!!.jsonPrimitive.content)
        assertEquals("false", sent["remember_player"]!!.jsonPrimitive.content)
    }

    @Test fun wrongPinFailsTheHandshake() = runBlocking {
        server.enqueue(ok("{}"))
        try {
            api("A".repeat(43)).state()
            fail("must not connect")
        } catch (e: java.io.IOException) {
            var found = false
            fun scan(t: Throwable?) {
                if (t == null) return
                if (t is PinMismatchException) { found = true; assertEquals(pin, t.seenPin) }
                t.suppressed.forEach(::scan); scan(t.cause)
            }
            scan(e)
            assertTrue("PinMismatchException in cause chain", found)
        }
    }

    @Test fun learningModeReportsTheKeyForInfoOnly() = runBlocking {
        server.enqueue(ok("""{"protocol":1,"tv_id":"5a1e7c1e-0000-4000-8000-00000000c457","name":"Living Room TV","version":"0.1.0","pairing":"available","browser_origin":null,"pin":"$pin"}"""))
        var seen: String? = null
        val info = api(null, token = null) { seen = it }.info()
        assertEquals(pin, seen)
        assertTrue(Pin.matches(info.pin, seen!!))
        assertEquals(null, server.takeRequest().headers["Authorization"])
    }

    private fun response(name: String): String =
        WireJson.parseToJsonElement(io.github.plasmabigscreensuite.couchloomcast.core.Fixtures.text("responses/$name")).jsonObject["value"].toString()

    @Test fun staleRevisionCarriesTheLatestQueueAtTopLevel() = runBlocking {
        server.enqueue(MockResponse.Builder().code(409).addHeader("Content-Type", "application/json").body(response("stale-revision.json")).build())
        val a = api(pin)
        try { a.queueMove("i", null, 1); fail() } catch (e: ApiException) {
            assertEquals("stale_revision", e.code)
            val st = a.staleRevision(e)!!
            assertEquals(26L, st.revision)
            assertEquals(listOf("Coast by Rail"), st.queue.items.map { it.media.title })
            assertEquals(26L, st.queue.revision)
        }
    }

    @Test fun historyAndPlayersUseTheDocumentedBodies() = runBlocking {
        server.enqueue(ok(response("history.json")))
        server.enqueue(ok(response("players.json")))
        val a = api(pin)
        val h = a.history()
        assertTrue(h.enabled)
        assertEquals("Alpine Light", h.items.single().title)
        val p = a.players("youtube_video")
        assertEquals("vacuumtube", p.players.first().id)
        assertTrue("youtube_video" in p.players.first().mediaTypes)
        assertTrue(p.defaults.isEmpty())
        assertEquals("/api/v1/history", server.takeRequest().url.encodedPath)
        assertEquals("youtube_video", server.takeRequest().url.queryParameter("type"))
    }

    @Test fun commandLookupNotFound() = runBlocking {
        server.enqueue(MockResponse.Builder().code(404).body("""{"ok":false,"error":{"code":"not_found","message":"unknown"}}""").build())
        try { api(pin).commandStatus("c-x"); fail() } catch (e: ApiException) { assertEquals("not_found", e.code) }
        assertEquals("/api/v1/commands/c-x", server.takeRequest().url.encodedPath)
    }

    // ---- transfers --------------------------------------------------------------------------------

    private class Reader(private val bytes: ByteArray, private val failAfter: Int = Int.MAX_VALUE) : SourceReader {
        override fun describe(item: SharedItem) = SourceMeta("Into the blue.mp4", bytes.size.toLong(), "video/mp4")
        override fun open(item: SharedItem): InputStream = object : InputStream() {
            val inner = ByteArrayInputStream(bytes); var n = 0
            override fun read(): Int { if (n++ >= failAfter) throw IOException("source gone"); return inner.read() }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (n >= failAfter) throw IOException("source gone")
                val r = inner.read(b, off, minOf(len, failAfter - n)); if (r > 0) n += r; return r
            }
        }
    }

    private val item = SharedItem("content://media/1", "video/mp4", null, null)

    @Test fun chunkedUploadReportsProgressAndOffsets() = runBlocking {
        val data = ByteArray(200 * 1024) { (it % 251).toByte() }
        server.enqueue(ok("""{"transfer_id":"t-1","chunk":65536}"""))
        repeat(4) { server.enqueue(ok("{}")) }
        val progress = mutableListOf<Long>()
        val r = TransferUploader(api(pin), Reader(data)).upload(item, SourceMeta("Into the blue.mp4", data.size.toLong(), "video/mp4")) { s, _ -> progress += s }
        assertEquals(TransferUploader.Result.Done("t-1"), r)
        assertEquals(listOf(65536L, 131072L, 196608L, 204800L), progress)
        server.takeRequest()
        val offsets = (1..4).map { server.takeRequest().url.queryParameter("offset") }
        assertEquals(listOf("0", "65536", "131072", "196608"), offsets)
    }

    @Test fun sourceLossDeletesThePartialCopy() = runBlocking {
        val data = ByteArray(200 * 1024)
        server.enqueue(ok("""{"transfer_id":"t-2","chunk":65536}"""))
        server.enqueue(ok("{}")) // first chunk
        server.enqueue(ok("{}")) // DELETE
        val r = TransferUploader(api(pin), Reader(data, failAfter = 70_000)).upload(item, SourceMeta("x", data.size.toLong(), "video/mp4")) { _, _ -> }
        assertTrue(r is TransferUploader.Result.Failed)
        server.takeRequest(); server.takeRequest()
        val del = server.takeRequest()
        assertEquals("DELETE", del.method)
        assertEquals("/api/v1/transfers/t-2", del.url.encodedPath)
    }

    @Test fun lowSpaceIsExplained() = runBlocking {
        server.enqueue(MockResponse.Builder().code(413).body("""{"ok":false,"error":{"code":"too_large","message":"no space"}}""").build())
        val r = TransferUploader(api(pin), Reader(ByteArray(10))).upload(item, SourceMeta("x", 10, "video/mp4")) { _, _ -> } as TransferUploader.Result.Failed
        assertEquals("The TV doesn’t have enough space for this file.", r.message)
    }
}
