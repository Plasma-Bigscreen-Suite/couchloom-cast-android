package io.github.plasmabigscreensuite.couchloomcast.integration

import io.github.plasmabigscreensuite.couchloomcast.core.BoundCode
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.Pin
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * A receiver on loopback that speaks the contract's wire format: real TLS with its own self-signed key, JSON
 * shaped like contract/fixtures, and the events socket. It starts from the device snapshot fixture and keeps
 * one revision counter, so every change is an ordered event exactly as the TV sends it. Faults (a lost
 * response, a dropped socket, a queue changed elsewhere, revocation) are switched on by the test.
 */
class FakeReceiver : AutoCloseable {
    private val held = HeldCertificate.Builder().commonName("Couchloom Cast TV").addSubjectAlternativeName("127.0.0.1").ecdsa256().build()
    val pin: String = Pin.of(held.certificate.publicKey)
    private val server = MockWebServer()
    private val json = Json

    private var snapshot: JsonObject = Fixtures.text("responses/snapshot-device.json").let { json.parseToJsonElement(it).jsonObject["value"]!!.jsonObject }
    val tvId: String = snapshot["tv"]!!.jsonObject["id"]!!.jsonPrimitive.content
    val revision: Long @Synchronized get() = snapshot["revision"]!!.jsonPrimitive.long

    private val tokens = mutableSetOf<String>()
    private val approved = CountDownLatch(1)
    private val commands = LinkedHashMap<String, JsonObject>()
    private val sockets = CopyOnWriteArrayList<WebSocket>()
    private val upload = ByteArrayOutputStream()
    private var transfer: JsonObject? = null

    /** Every request as "METHOD /path", and what the phone sent on the socket. */
    val log = CopyOnWriteArrayList<String>()
    val fromPhone = CopyOnWriteArrayList<JsonObject>()
    val received: ByteArray @Synchronized get() = upload.toByteArray()

    /** While set, the way back to the phone fails: commands are stored but their responses and the socket's events are lost. */
    @Volatile var linkDown = false

    val host: String get() = server.hostName
    val port: Int get() = server.port

    init {
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(held).build().sslSocketFactory())
        // The receiver's HTTP server speaks HTTP/1.1 only.
        server.protocols = listOf(Protocol.HTTP_1_1)
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = handle(request) }
        server.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    override fun close() { dropSockets(); turns.forEach { it.close(1001) }; server.close() }

    // ---- test controls ------------------------------------------------------------------------------------

    /** What `/api/v1/resolve` answers with (a fixture in `responses/`). */
    @Volatile var resolveFixture = "resolve.json"

    /** The status a started command (not queued, not asked) reports: `playing`, or `opening` while the player loads. */
    @Volatile var startStatus = "playing"

    /**
     * What `/api/v1/info` says about mirroring. Null is the released receiver (0.4.1): it says
     * nothing, has no stats route and refuses a mirror request with keys it doesn't know.
     */
    @Volatile var mirrorCapabilities: JsonObject? = null

    /** The status, code and message a mirror request is refused with. Null: it is not. */
    @Volatile var mirrorRefusal: Triple<Int, String, String>? = null

    /** The bodies of the mirror requests, refused ones too. */
    val mirrorRequests = CopyOnWriteArrayList<JsonObject>()

    /** The mirrors the TV started, by the command that asked: a repeated command gets the same one, as on the TV. */
    private val mirrors = LinkedHashMap<String, String>()
    val mirrorIds: List<String> @Synchronized get() = mirrors.values.toList()

    /** How many of the next mirror requests lose their connection: before the TV has them, or with its answer. */
    val mirrorsCut = AtomicInteger()
    val mirrorAnswersCut = AtomicInteger()

    /** The TV closes the connection behind each answer to this path, without saying so in the answer. */
    @Volatile var hangsUpAfter: String? = null

    /**
     * The fixture `GET /api/v1/assist` answers with. Null is a receiver from before voice: neither its info nor its
     * snapshot mentions the assistant, and it has no such route.
     */
    @Volatile private var assist: String? = null

    /** A receiver with voice; [allowed]: the owner lets this phone use it. */
    @Synchronized fun offerAssist(status: String = "assist-status.json", allowed: Boolean = true) {
        assist = status
        val with = fixture("snapshot-device-assist.json").jsonObject
        val you = snapshot["you"]!!.jsonObject
        val assistant = with["you"]!!.jsonObject["permissions"]!!.jsonObject.filterKeys { it.startsWith("assist_") }.mapValues { JsonPrimitive(allowed) }
        snapshot = JsonObject(snapshot + ("you" to JsonObject(you + ("permissions" to JsonObject(you["permissions"]!!.jsonObject + assistant)))) +
            (if (allowed) mapOf("assist" to with["assist"]!!) else emptyMap()))
    }

    /** One turn as the TV sees it; the test plays the TV's part of it. */
    inner class Turn : WebSocketListener() {
        private lateinit var socket: WebSocket
        private val open = CountDownLatch(1)
        /** Messages as JSON and sound as bytes, in the order they came; "closed <code>" or "lost" at the end. */
        val heard = LinkedBlockingQueue<Any>()
        fun say(fixture: String) = send(Fixtures.voice("$fixture.json"))
        fun send(message: JsonElement) { open.await(5, TimeUnit.SECONDS); socket.send(message.toString()) }
        fun close(code: Int) { open.await(5, TimeUnit.SECONDS); socket.close(code, null) }

        override fun onOpen(webSocket: WebSocket, response: Response) { socket = webSocket; open.countDown() }
        override fun onMessage(webSocket: WebSocket, text: String) { heard += json.parseToJsonElement(text).jsonObject }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) { heard += bytes.toByteArray() }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { heard += "closed $code"; webSocket.close(code, null) }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { heard += "lost" }
    }

    /** Every session socket the phone opened. */
    val turns = LinkedBlockingQueue<Turn>()

    /** The status the session socket is refused with; null: it is not. */
    @Volatile var assistRefusal: Int? = null

    /** How many of the next answers to a command are lost: the TV has the command, the phone can't know. */
    val commandAnswersCut = AtomicInteger()

    /** What `/api/v1/resolve` answers with instead of a fixture. */
    @Volatile var resolveBody: JsonElement? = null

    /** While set, the TV's changes to commands are kept but not announced: the phone has to ask. */
    @Volatile var silent = false

    /** While set, the link breaks before a command is taken: the TV never has it. */
    @Volatile var dropCommands = false

    /** What the TV answers to `…/show`: the status and detail afterwards. */
    @Volatile var showAnswer: Pair<String, JsonObject?> = "playing" to null

    /** The TV moves on with a command: the app opens, plays, fails … */
    @Synchronized fun report(id: String, status: String, detail: JsonObject? = null) {
        val d: JsonElement = detail ?: JsonNull
        commands[id] = JsonObject(commands.getValue(id) + mapOf("status" to JsonPrimitive(status), "detail" to d))
        if (!silent) emit("command", buildJsonObject { put("command_id", id); put("status", status); put("detail", d) })
        commands[id] = JsonObject(commands.getValue(id) + ("revision" to JsonPrimitive(revision)))
    }

    /** Another device plays, queues and shows photos in a private session. */
    @Synchronized fun hideFromPhone() { snapshot = Fixtures.hidden(snapshot) }

    /** A phone paired earlier, with [token]. */
    @Synchronized fun trust(token: String) { tokens += token }

    /** The owner sets this phone's interrupt permission (`play_now`, `ask` …) on the TV. */
    @Synchronized fun allowInterrupt(level: String) {
        val you = snapshot["you"]!!.jsonObject
        val permissions = JsonObject(you["permissions"]!!.jsonObject + ("interrupt" to JsonPrimitive(level)))
        snapshot = JsonObject(snapshot + ("you" to JsonObject(you + ("permissions" to permissions))))
    }

    /** The TV's `mirror` block, null once the mirror ended; the phone hears of it unless its link is down. */
    @Synchronized fun showMirror(id: String?) {
        val block: JsonElement = id?.let { buildJsonObject { put("mirror_id", it); put("sender", JsonNull); put("kind", "webrtc"); put("state", "live"); put("width", 1080); put("height", 2400) } } ?: JsonNull
        snapshot = JsonObject(snapshot + ("mirror" to block))
        emit("mirror", block)
    }

    /** The commands the TV took, by id. */
    val commandIds: List<String> @Synchronized get() = commands.keys.toList()

    /** The owner approves the waiting phone on the TV. */
    fun approve() = approved.countDown()

    /** The TV's side gives up on every events socket (going away), as when the link has failed. */
    fun dropSockets() { sockets.forEach { it.close(1001, "going away") }; sockets.clear() }

    /** Someone else reorders the queue; the phone hears nothing until it asks. */
    @Synchronized fun reverseQueueQuietly() {
        val q = snapshot["queue"]!!.jsonObject
        setQueue(JsonArray(q["items"]!!.jsonArray.reversed()), announce = false)
    }

    /** The owner removes this phone on the TV. */
    @Synchronized fun revoke() {
        tokens.clear()
        emit("revoked", buildJsonObject { })
    }

    // ---- wire -----------------------------------------------------------------------------------------------

    private fun ok(body: JsonElement, code: Int = 200) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body.toString()).build()

    private fun error(http: Int, code: String, message: String, extra: JsonObject.() -> JsonObject = { this }) = ok(buildJsonObject {
        put("ok", false)
        put("error", buildJsonObject { put("code", code); put("message", message) })
    }.extra(), http)

    private fun fixture(name: String) = Fixtures.response(name)

    private val cut = SocketEffect.CloseSocket(closeSocket = true, shutdownInput = false, shutdownOutput = false)

    private fun handle(r: RecordedRequest): MockResponse =
        answer(r).let { if (r.url.encodedPath == hangsUpAfter) it.newBuilder().onResponseEnd(cut).build() else it }

    private fun answer(r: RecordedRequest): MockResponse {
        val path = r.url.encodedPath
        log += "${r.method} $path"
        val body = r.body?.utf8()?.takeIf { it.isNotBlank() && r.headers["Content-Type"]?.startsWith("application/json") == true }
            ?.let { json.parseToJsonElement(it).jsonObject }
        // Signed-out routes.
        when {
            path == "/api/v1/info" -> return ok(JsonObject(Fixtures.olderInfo() + mapOf(
                "tv_id" to JsonPrimitive(tvId), "pin" to JsonPrimitive(pin), "pairing" to JsonPrimitive("available")) +
                (if (mirrorCapabilities == null && assist == null) emptyMap() else mapOf("capabilities" to buildJsonObject {
                    mirrorCapabilities?.let { put("mirror", it) }
                    assist?.let { put("assist", fixture("info-assist.json").jsonObject["capabilities"]!!.jsonObject["assist"]!!) }
                }))))
            path == "/api/v1/pair/start" -> return ok(buildJsonObject {
                // A code typed on the phone is answered with the code both screens then show; an offer has a fixed one.
                val typed = body?.get("code")?.let { it as? JsonPrimitive }?.contentOrNull
                put("pairing_id", "p-1"); put("expires_at", "2099-01-01T00:00:00Z")
                put("confirm_code", typed?.let { BoundCode.compute(it, pin, body["client_nonce"]!!.jsonPrimitive.content) } ?: "7KQ4-MXD2")
            })
            path == "/api/v1/pair/p-1" -> {
                // Long poll: held until the owner answers or the wait ends.
                if (!approved.await(25, TimeUnit.SECONDS)) return ok(buildJsonObject { put("state", "pending") })
                val token = "fixture-token-d-1"
                synchronized(this) { tokens += token }
                return ok(buildJsonObject { put("state", "approved"); put("device_id", "d-1"); put("token", token) })
            }
        }
        val token = r.headers["Authorization"]?.removePrefix("Bearer ")
        if (synchronized(this) { token !in tokens }) return error(401, "unauthorized", "This device isn’t paired.")
        return synchronized(this) { route(r, path, body) }
    }

    private fun route(r: RecordedRequest, path: String, body: JsonObject?): MockResponse = when {
        path == "/api/v1/events" -> MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                synchronized(this@FakeReceiver) { sockets += webSocket; webSocket.send(snapshot.toString()) }
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = json.parseToJsonElement(text).jsonObject
                fromPhone += msg
                if (msg["type"]?.jsonPrimitive?.content == "mirror_signal") {
                    // The TV answers the phone's offer with one SDP answer (fixture), for the same session.
                    val answer = fixture("mirror-signal-out.json").jsonObject
                    webSocket.send(JsonObject(answer + ("mirror_id" to msg["mirror_id"]!!)).toString())
                }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
        }).build()
        path == "/api/v1/state" -> ok(snapshot)
        path == "/api/v1/assist" && assist != null -> ok(fixture(assist!!))
        path == "/api/v1/assist/session" && assist != null -> assistRefusal?.let { error(it, "refused", "Not now.") }
            ?: MockResponse.Builder().webSocketUpgrade(Turn().also { turns += it }).build()
        path == "/api/v1/history" -> ok(fixture("history.json"))
        path == "/api/v1/resolve" -> ok(resolveBody ?: fixture(resolveFixture))
        path.startsWith("/api/v1/commands/") && path.endsWith("/cancel") -> cancel(path.removeSuffix("/cancel").substringAfterLast('/'))
        path.startsWith("/api/v1/commands/") && path.endsWith("/show") -> {
            val id = path.removeSuffix("/show").substringAfterLast('/')
            report(id, showAnswer.first, showAnswer.second)
            ok(commands.getValue(id))
        }
        path == "/api/v1/commands" && r.method == "POST" && dropCommands -> MockResponse.Builder()
            .onResponseStart(SocketEffect.CloseSocket(closeSocket = true, shutdownInput = false, shutdownOutput = false)).build()
        path == "/api/v1/commands" && r.method == "POST" -> command(body!!)
        path.startsWith("/api/v1/commands/") && r.method == "GET" ->
            commands[path.substringAfterLast('/')]?.let { ok(it) } ?: error(404, "not_found", "No such command.")
        path == "/api/v1/queue/move" -> move(body!!)
        path == "/api/v1/transfers" -> {
            transfer = buildJsonObject {
                put("transfer_id", "t-1"); put("name", body!!["name"]!!); put("size", body["size"]!!); put("received", 0); put("state", "receiving")
            }
            ok(buildJsonObject { put("transfer_id", "t-1"); put("chunk", 65536) })
        }
        path == "/api/v1/transfers/t-1" && r.method == "PUT" -> put(r)
        path == "/api/v1/mirror" && mirrorsCut.getAndDecrement() > 0 -> MockResponse.Builder().onResponseStart(cut).build()
        path == "/api/v1/mirror" -> mirror(body!!).let { if (mirrorAnswersCut.getAndDecrement() > 0) it.newBuilder().onResponseStart(cut).build() else it }
        path == "/api/v1/mirror/m-1/stats" && mirrorCapabilities != null -> ok(buildJsonObject {
            put("connection", "connected"); put("since", 3.5)
            put("video", buildJsonObject { put("codec", "H264"); put("presented_fps", 29.8); put("jitter", JsonNull) })
        })
        else -> error(404, "not_found", "Unknown route.")
    }

    private fun mirror(b: JsonObject): MockResponse {
        mirrorRequests += b
        val known = if (mirrorCapabilities == null) setOf("command_id") else setOf("command_id", "profile", "audio") +
            (if (mirrorCapabilities?.get("sound_ahead")?.jsonPrimitive?.content == "true") setOf("sound_ahead") else emptySet())
        val unknown = b.keys - known
        if (unknown.isNotEmpty()) return error(400, "invalid_request", "unknown keys: ${unknown.joinToString()}")
        mirrorRefusal?.let { (http, code, message) -> return error(http, code, message) }
        // It plays the sound only when the phone asked for it and it can.
        val audio = b["audio"]?.jsonPrimitive?.content == "true" && mirrorCapabilities?.get("audio")?.jsonPrimitive?.content == "true"
        val id = mirrors.getOrPut(b["command_id"]!!.jsonPrimitive.content) { "m-${mirrors.size + 1}" }
        return ok(buildJsonObject { put("mirror_id", id); if (mirrorCapabilities != null) put("audio", audio) })
    }

    private fun command(b: JsonObject): MockResponse {
        val id = b["command_id"]!!.jsonPrimitive.content
        // Idempotent by command_id, as on the TV: a resend never queues twice.
        val result = commands.getOrPut(id) {
            val action = b["action"]!!.jsonPrimitive.content
            val queued = action == "queue"
            // Asking waits for someone at the TV; playing now starts at once.
            val status = when (action) { "queue" -> "queued"; "ask" -> "awaiting_approval"; else -> startStatus }
            if (queued) {
                val items = snapshot["queue"]!!.jsonObject["items"]!!.jsonArray
                val item = JsonObject(items.first().jsonObject + mapOf(
                    "item_id" to JsonPrimitive("i-$id"), "command_id" to JsonPrimitive(id),
                    "media" to fixture("resolve.json").jsonObject["candidates"]!!.jsonArray.first().jsonObject["media"]!!))
                setQueue(JsonArray(items + item), announce = true)
            }
            emit("command", buildJsonObject { put("command_id", id); put("status", status) })
            buildJsonObject { put("command_id", id); put("status", status); put("revision", revision) }
        }
        // The headers go out, then the connection breaks before the body: the phone can't know the outcome.
        if (linkDown || commandAnswersCut.getAndDecrement() > 0) return MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(result.toString())
            .onResponseBody(SocketEffect.CloseSocket(closeSocket = true, shutdownInput = false, shutdownOutput = false)).build()
        return ok(result)
    }

    /** Like the receiver, only a request still waiting on the TV or in the queue can be taken back; anything further along (opening, playing) is a conflict. */
    private fun cancel(id: String): MockResponse {
        val c = commands[id] ?: return error(404, "not_found", "No such command.")
        if (c["status"]!!.jsonPrimitive.content !in setOf("awaiting_approval", "queued")) return error(409, "conflict", "It already started.")
        commands[id] = JsonObject(c + ("status" to JsonPrimitive("canceled")))
        emit("command", buildJsonObject { put("command_id", id); put("status", "canceled") })
        return ok(buildJsonObject { put("ok", true) })
    }

    private fun move(b: JsonObject): MockResponse {
        val base = b["base_revision"]!!.jsonPrimitive.long
        if (base != revision) return error(409, "stale_revision", "The queue changed.") {
            JsonObject(this + mapOf("queue" to snapshot["queue"]!!, "revision" to JsonPrimitive(revision)))
        }
        val items = snapshot["queue"]!!.jsonObject["items"]!!.jsonArray.toMutableList()
        val moving = items.first { it.jsonObject["item_id"]!!.jsonPrimitive.content == b["item_id"]!!.jsonPrimitive.content }
        items.remove(moving)
        val before = (b["before"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
        val at = before?.let { id -> items.indexOfFirst { it.jsonObject["item_id"]!!.jsonPrimitive.content == id } } ?: items.size
        items.add(at, moving)
        setQueue(JsonArray(items), announce = true)
        return ok(buildJsonObject { put("ok", true); put("revision", revision) })
    }

    private fun put(r: RecordedRequest): MockResponse {
        val t = transfer!!
        val offset = r.url.queryParameter("offset")!!.toLong()
        if (offset != upload.size().toLong()) return error(409, "conflict", "Offset ${upload.size()} expected.")
        upload.write(r.body!!.toByteArray())
        val size = t["size"]!!.jsonPrimitive.long
        val done = upload.size().toLong() == size
        transfer = JsonObject(t + mapOf("received" to JsonPrimitive(upload.size()), "state" to JsonPrimitive(if (done) "ready" else "receiving")))
        if (done) {
            snapshot = JsonObject(snapshot + ("transfers" to JsonArray(listOf(transfer!!))))
            emit("transfer", transfer!!)
        }
        return ok(buildJsonObject { put("received", upload.size()) })
    }

    private fun setQueue(items: JsonArray, announce: Boolean) {
        val q = JsonObject(snapshot["queue"]!!.jsonObject + mapOf("items" to items, "revision" to JsonPrimitive(revision + 1)))
        snapshot = JsonObject(snapshot + mapOf("queue" to q, "revision" to JsonPrimitive(revision + 1)))
        if (announce) send("queue", q)
    }

    /** A change that is not part of the queue: the revision still moves on. */
    private fun emit(event: String, data: JsonElement) {
        snapshot = JsonObject(snapshot + ("revision" to JsonPrimitive(revision + 1)))
        send(event, data)
    }

    private fun send(event: String, data: JsonElement) {
        val env = buildJsonObject { put("type", "event"); put("revision", revision); put("event", event); put("data", data) }.toString()
        if (!linkDown) sockets.forEach { it.send(env) }
    }
}
