package io.github.plasmabigscreensuite.couchloomcast.net

import io.github.plasmabigscreensuite.couchloomcast.core.CommandBody
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.PairStartBody
import io.github.plasmabigscreensuite.couchloomcast.core.Pin
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Every call's method, path and body against a local pinned TLS server, the error mapping, and the events socket. */
class CastApiTest {
    private lateinit var server: MockWebServer
    private val held = HeldCertificate.Builder().commonName("Couchloom Cast TV").addSubjectAlternativeName("127.0.0.1").ecdsa256().build()
    private val pin = Pin.of(held.certificate.publicKey)
    private val requests = LinkedBlockingQueue<String>()
    @Volatile private var answer: (RecordedRequest) -> MockResponse = { ok("{}") }

    @Before fun up() {
        server = MockWebServer()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(held).build().sslSocketFactory())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body?.utf8().orEmpty()
                requests += "${request.method} ${request.url.encodedPath}${request.url.encodedQuery?.let { "?$it" } ?: ""} $body".trim()
                return answer(request)
            }
        }
        server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
    }

    @After fun down() = server.close()

    private fun api(token: String? = "tok"): ReceiverApi = CastApi(Endpoint(server.hostName, server.port, pin, token))
    private fun ok(body: String, code: Int = 200) = MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()
    private fun response(name: String) = Fixtures.response(name).toString()
    private fun next() = requests.poll(5, TimeUnit.SECONDS)

    /** The contract's two bodies, key for key: an older receiver refuses any key but the first. */
    @Test fun aMirrorIsAskedForAsTheContractSays() = runBlocking {
        answer = { ok(response("mirror-started.json")) }
        fun documented(name: String) = WireJson.parseToJsonElement(Fixtures.text("requests/$name")).jsonObject["value"]!!
        fun sent() = WireJson.parseToJsonElement(next()!!.removePrefix("POST /api/v1/mirror "))
        api().mirrorStart("0123456789abcdef")
        assertEquals(documented("mirror-start.json"), sent())
        assertTrue(api().mirrorStart("0123456789abcdef", MirrorOptions("balanced", audio = true)).audio)
        assertEquals(documented("mirror-start-sound.json"), sent())
    }

    /** The app calls from the main thread, where Android allows no waiting on the network. */
    @Test fun anAnswerThatArrivesSlowlyNeverHoldsTheCallingThread() {
        answer = { ok(response("info.json")).newBuilder().bodyDelay(1_500, TimeUnit.MILLISECONDS).build() }
        val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val longest = main.use {
            runBlocking(it) {
                var last = System.nanoTime()
                var longest = 0L
                fun tick() { val now = System.nanoTime(); longest = maxOf(longest, now - last); last = now }
                val ticks = launch { while (true) { delay(20); tick() } }
                assertEquals("Living Room TV", api().info().name)
                tick()
                ticks.cancel()
                TimeUnit.NANOSECONDS.toMillis(longest)
            }
        }
        assertTrue("the thread was held for $longest ms", longest < 1_000)
    }

    @Test fun everyCallUsesItsDocumentedRoute() = runBlocking {
        val a = api()
        answer = { r ->
            when (r.url.encodedPath) {
                "/api/v1/info" -> ok(response("info.json"))
                "/api/v1/state" -> ok(Fixtures.text("responses/snapshot-device.json").let { WireJson.parseToJsonElement(it).jsonObject["value"].toString() })
                "/api/v1/resolve" -> ok(response("resolve.json"))
                "/api/v1/immich/albums" -> ok(response("immich-albums.json"))
                "/api/v1/immich/albums/al%201" -> ok(response("immich-album.json"))
                "/api/v1/history" -> if (r.method == "GET") ok(response("history.json")) else ok("")
                "/api/v1/pair/start" -> ok("""{"pairing_id":"p 1","confirm_code":"7KQ4-MXD2","expires_at":"2026-12-21T20:47:00Z"}""")
                "/api/v1/pair/p%201" -> ok("""{"state":"approved","device_id":"d-1","token":"tok-1"}""")
                "/api/v1/commands", "/api/v1/commands/c-1", "/api/v1/commands/c-1/queue" -> ok("""{"command_id":"c-1","status":"queued"}""")
                "/api/v1/transfers" -> ok("""{"transfer_id":"t-1","chunk":65536}""")
                "/api/v1/mirror/m-1/stats" -> ok("""{"connection":"connected","video":{"received_fps":30,"presented_fps":null}}""")
                "/api/v1/mirror" -> ok("""{"mirror_id":"m-1"}""")
                else -> ok("")
            }
        }
        assertEquals("Living Room TV", a.info().name); assertEquals("GET /api/v1/info", next())
        assertEquals("p 1", a.pairStart(PairStartBody("Alex’s Pixel", code = "7KQ4MXD2", clientNonce = "n")).pairingId)
        assertTrue(next().startsWith("POST /api/v1/pair/start {"))
        assertEquals("approved", a.pairPoll("p 1").state); assertEquals("GET /api/v1/pair/p%201", next())
        a.pairCancel("p 1"); assertEquals("POST /api/v1/pair/p%201/cancel {}", next())
        a.setPrivate(true); assertEquals("PUT /api/v1/session/private {\"private\":true}", next())
        assertEquals(26L, a.state().revision); assertEquals("GET /api/v1/state", next())
        val input = buildJsonObject { put("kind", "link"); put("url", "https://youtu.be/x") }
        assertEquals("pv-4794144a19994e9e9dce", a.resolve(input).previewId)
        assertEquals("POST /api/v1/resolve {\"input\":{\"kind\":\"link\",\"url\":\"https://youtu.be/x\"}}", next())
        assertEquals("queued", a.command(CommandBody("c-1", "tv", "pv", 0, "queue", "vacuumtube", null)).status)
        assertTrue(next().startsWith("POST /api/v1/commands {\"command_id\":\"c-1\""))
        a.commandStatus("c-1"); assertEquals("GET /api/v1/commands/c-1", next())
        a.commandCancel("c-1"); assertEquals("POST /api/v1/commands/c-1/cancel {}", next())
        a.commandToQueue("c-1"); assertEquals("POST /api/v1/commands/c-1/queue {}", next())
        assertEquals(JsonNull, a.queueMove("i-1", null, 26)); assertEquals("POST /api/v1/queue/move {\"item_id\":\"i-1\",\"before\":null,\"base_revision\":26}", next())
        a.queueMove("i-1", "i-2", 27); assertEquals("POST /api/v1/queue/move {\"item_id\":\"i-1\",\"before\":\"i-2\",\"base_revision\":27}", next())
        a.queueRemove("i-1"); assertEquals("DELETE /api/v1/queue/i-1", next())
        a.queueRetry("i-1"); assertEquals("POST /api/v1/queue/i-1/retry {}", next())
        a.control("c-2", "play", "i-1"); assertEquals("POST /api/v1/control {\"command_id\":\"c-2\",\"action\":\"play\",\"item_id\":\"i-1\"}", next())
        a.control("c-3", "seek", "i-1", 12.5); assertEquals("POST /api/v1/control {\"command_id\":\"c-3\",\"action\":\"seek\",\"item_id\":\"i-1\",\"value\":12.5}", next())
        a.remoteKey("up"); assertEquals("POST /api/v1/remote {\"key\":\"up\"}", next())
        a.remoteText("hi"); assertEquals("POST /api/v1/remote/text {\"text\":\"hi\"}", next())
        a.power(false); assertEquals("POST /api/v1/remote/power {\"on\":false}", next())
        a.photos("next"); assertEquals("POST /api/v1/photos/control {\"action\":\"next\"}", next())
        a.photos("goto", 3, buildJsonObject { put("interval", 5) })
        assertEquals("POST /api/v1/photos/control {\"action\":\"goto\",\"index\":3,\"options\":{\"interval\":5}}", next())
        assertEquals(2, a.immichAlbums().size); assertEquals("GET /api/v1/immich/albums", next())
        assertEquals("Italian summer", a.immichAlbum("al 1").album.title); assertEquals("GET /api/v1/immich/albums/al%201", next())
        assertEquals("t-1", a.transferCreate("clip.mp4", 10, "video/mp4").transferId)
        assertEquals("POST /api/v1/transfers {\"name\":\"clip.mp4\",\"size\":10,\"mime\":\"video/mp4\"}", next())
        a.transferPut("t-1", 65536, "abcdef".toByteArray(), 3); assertEquals("PUT /api/v1/transfers/t-1?offset=65536 abc", next())
        a.transferDelete("t-1"); assertEquals("DELETE /api/v1/transfers/t-1", next())
        assertEquals("m-1", a.mirrorStart("c-4").mirrorId); assertEquals("POST /api/v1/mirror {\"command_id\":\"c-4\"}", next())
        a.mirrorStart("c-5", MirrorOptions("low_latency", audio = true))
        assertEquals("POST /api/v1/mirror {\"command_id\":\"c-5\",\"profile\":\"low_latency\",\"audio\":true}", next())
        a.mirrorStats("m-1").let { s -> assertEquals(30.0, s.video!!.receivedFps!!, 0.0); assertNull(s.video.presentedFps); assertNull(s.audio) }
        assertEquals("GET /api/v1/mirror/m-1/stats", next())
        a.mirrorStop("m-1"); assertEquals("DELETE /api/v1/mirror/m-1", next())
        assertEquals("Alpine Light", a.history().items.single().title); assertEquals("GET /api/v1/history", next())
        a.historyDelete("h-1"); assertEquals("DELETE /api/v1/history/h-1", next())
        a.historyClear(); assertEquals("DELETE /api/v1/history", next())
    }

    @Test fun signedOutCallsCarryNoBearer() = runBlocking {
        answer = { r -> requests += "auth ${r.headers["Authorization"]}"; ok(response("info.json")) }
        api(token = null).info()
        api(token = null).transferPut("t-1", 0, ByteArray(1), 1)
        val seen = generateSequence { requests.poll() }.toList()
        assertEquals(listOf("auth null", "auth null"), seen.filter { it.startsWith("auth") })
        api().transferPut("t-1", 0, ByteArray(1), 1)
        assertTrue(generateSequence { requests.poll() }.toList().contains("auth Bearer tok"))
    }

    @Test fun albumListsAreReadTolerantly() = runBlocking {
        val bodies = ArrayDeque(listOf(
            """[{"id":"a","title":"A"},{"title":"no id"}]""",
            """{"items":[{"id":"b","title":"B"}]}""",
            """{"other":1}""",
            "\"nothing\"",
        ))
        answer = { ok(bodies.removeFirst()) }
        val a = api()
        assertEquals(listOf("a"), a.immichAlbums().map { it.id })
        assertEquals(listOf("b"), a.immichAlbums().map { it.id })
        assertTrue(a.immichAlbums().isEmpty())
        assertTrue(a.immichAlbums().isEmpty())
    }

    @Test fun errorsMapToContractCodes() = runBlocking {
        val a = api()
        mapOf(401 to "unauthorized", 403 to "forbidden", 404 to "not_found", 409 to "conflict", 413 to "too_large",
            429 to "rate_limited", 503 to "unavailable", 500 to "internal", 418 to "internal").forEach { (http, code) ->
            answer = { ok("not json", http) }
            try { a.remoteKey("up"); throw AssertionError("must fail") } catch (e: ApiException) {
                assertEquals(code, e.code); assertEquals(http, e.http); assertEquals("The TV answered $http", e.message); assertNull(e.body)
            }
        }
        // The envelope wins over the status, and a 200 with ok:false is still an error.
        answer = { ok("""{"ok":false,"error":{"code":"unsupported","message":"The player can't seek"}}""", 200) }
        try { a.remoteKey("up"); throw AssertionError("must fail") } catch (e: ApiException) {
            assertEquals("unsupported", e.code); assertEquals("The player can't seek", e.message); assertEquals(200, e.http)
            assertEquals(null, e.staleRevision())
        }
        // A JSON body that isn't an envelope keeps the status mapping and the body.
        answer = { ok("""{"detail":"x"}""", 409) }
        try { a.remoteKey("up"); throw AssertionError("must fail") } catch (e: ApiException) {
            assertEquals("conflict", e.code); assertEquals(buildJsonObject { put("detail", "x") }, e.body)
        }
        // stale_revision without a decodable body.
        answer = { ok("""{"ok":false,"error":{"code":"stale_revision","message":"old"}}""", 409) }
        try { a.queueMove("i", null, 1); throw AssertionError("must fail") } catch (e: ApiException) { assertNull(e.staleRevision()) }
        assertNull(ApiException("stale_revision", "old", 409, null).staleRevision())
    }

    @Test fun aCanceledCallCancelsTheRequest() = runBlocking {
        val gate = java.util.concurrent.CountDownLatch(1)
        answer = { gate.await(5, TimeUnit.SECONDS); ok("{}") }
        val call = async(start = CoroutineStart.UNDISPATCHED) { api().remoteKey("up") }
        withTimeout(5_000) { while (requests.isEmpty()) yield() }
        call.cancel()
        gate.countDown()
        assertTrue(call.isCancelled)
    }

    // ---- events socket ----------------------------------------------------------------------------------

    /** Upgrades /api/v1/events and plays [script] against the phone's socket. */
    private fun socket(script: (WebSocket) -> Unit) {
        answer = { r ->
            requests += "auth ${r.headers["Authorization"]}"
            MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) = script(webSocket)
                override fun onMessage(webSocket: WebSocket, text: String) { requests += "phone $text" }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { requests += "closed $code"; webSocket.close(code, null) }
            }).build()
        }
    }

    private val snapshotText = WireJson.parseToJsonElement(Fixtures.text("responses/snapshot-device.json")).jsonObject["value"].toString()
    private val eventText = WireJson.parseToJsonElement(Fixtures.text("responses/event-text-input.json")).jsonObject["value"].toString()
    private val signalText = WireJson.parseToJsonElement(Fixtures.text("responses/mirror-signal-out.json")).jsonObject["value"].toString()

    @Test fun theSocketDeliversSnapshotEventsAndSignalsThenCloses() = runBlocking {
        socket { ws ->
            listOf("not json", "[1]", """{"type":"hello"}""", """{"type":"snapshot"}""", """{"type":"event","revision":"x"}""",
                "{\"type\":\"event\",\"pad\":\"" + "x".repeat(4_000_001) + "\"}",
                snapshotText, eventText, signalText).forEach(ws::send)
            ws.close(1000, "bye")
        }
        val all = withTimeout(10_000) { api().events().toList() }
        assertTrue(all[0] is StreamMessage.Opened)
        assertEquals(26L, (all[1] as StreamMessage.SnapshotMsg).snapshot.revision)
        assertEquals("text_input", (all[2] as StreamMessage.Event).envelope.event)
        assertEquals("m-00b3ebf912d94eee9481", (all[3] as StreamMessage.MirrorSignal).raw["mirror_id"].toString().trim('"'))
        assertEquals(StreamMessage.Closed(1000, "bye", null), all[4])
        assertEquals(5, all.size)
        assertEquals("auth Bearer tok", requests.first { it.startsWith("auth") })
    }

    @Test fun theSocketCanBeClosedByThePhone() = runBlocking {
        socket { ws -> ws.send(snapshotText) }
        val first = withTimeout(10_000) { api(token = null).events().take(2).toList() }
        assertTrue(first[1] is StreamMessage.SnapshotMsg)
        assertTrue(first[0] is StreamMessage.Opened)
        val seen = mutableListOf<String>()
        withTimeout(10_000) { while ("closed 1000" !in seen) { requests.poll(100, TimeUnit.MILLISECONDS)?.let { seen += it } } }
        assertTrue(seen.toString(), "auth null" in seen)
    }

    @Test fun aRefusedUpgradeIsAFailureWithTheStatus() = runBlocking {
        answer = { ok("""{"ok":false,"error":{"code":"unauthorized","message":"no"}}""", 401) }
        val closed = withTimeout(10_000) { api().events().first() } as StreamMessage.Closed
        assertEquals(401, closed.code)
        assertTrue(closed.failure != null)
    }

    @Test fun anUnreachableTvIsAFailureWithoutStatus() = runBlocking {
        val port = server.port
        server.close()
        val closed = withTimeout(10_000) { CastApi(Endpoint("127.0.0.1", port, pin, "tok")).events().first() } as StreamMessage.Closed
        assertEquals(-1, closed.code)
        assertTrue(closed.failure is java.io.IOException)
    }

    @Test fun anAnswerWithoutAMatchIsAnAnswer() = runBlocking {
        answer = { ok(Fixtures.noMatch().toString()) }
        val r = api().resolve(buildJsonObject { put("kind", "url"); put("url", "https://www.imdb.com/title/tt0560816/") })
        assertNull(r.previewId)
        assertEquals(Fixtures.NO_MATCH, r.problem!!.message)
    }

    @Test fun anAnswerThatCantBeReadIsNotSilence() = runBlocking {
        for (body in listOf("<html>", "{\"candidates\":7}")) {
            answer = { ok(body) }
            val e = runCatching { api().resolve(buildJsonObject { }) }.exceptionOrNull()
            assertTrue("$e", e is UnreadableAnswerException)
            assertEquals("The TV’s answer couldn’t be read", e!!.message)
        }
    }
}
