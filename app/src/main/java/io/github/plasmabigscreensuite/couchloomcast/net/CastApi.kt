package io.github.plasmabigscreensuite.couchloomcast.net

import io.github.plasmabigscreensuite.couchloomcast.core.CommandBody
import io.github.plasmabigscreensuite.couchloomcast.core.CommandResult
import io.github.plasmabigscreensuite.couchloomcast.core.ErrorEnvelope
import io.github.plasmabigscreensuite.couchloomcast.core.HistoryResponse
import io.github.plasmabigscreensuite.couchloomcast.core.HistoryRow
import io.github.plasmabigscreensuite.couchloomcast.core.ImmichAlbumDetail
import io.github.plasmabigscreensuite.couchloomcast.core.ImmichAlbumSummary
import io.github.plasmabigscreensuite.couchloomcast.core.InfoResponse
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorCreated
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorTvStats
import io.github.plasmabigscreensuite.couchloomcast.core.PairPollResponse
import io.github.plasmabigscreensuite.couchloomcast.core.PairStartBody
import io.github.plasmabigscreensuite.couchloomcast.core.PairStartResponse
import io.github.plasmabigscreensuite.couchloomcast.core.StaleRevision
import io.github.plasmabigscreensuite.couchloomcast.core.ResolveResponse
import io.github.plasmabigscreensuite.couchloomcast.core.Snapshot
import io.github.plasmabigscreensuite.couchloomcast.core.SnapshotReader
import io.github.plasmabigscreensuite.couchloomcast.core.TransferCreated
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import kotlin.coroutines.resumeWithException

/** The TV answered with something this app can't read. An [IOException]: what became of the request is unknown. */
class UnreadableAnswerException(cause: Throwable) : IOException("The TV’s answer couldn’t be read", cause)

/** A receiver error (`{"ok":false,"error":{code,message}}`) with the raw body for extras like the current queue. */
class ApiException(val code: String, override val message: String, val http: Int, val body: JsonObject?) : Exception(message)

/** Where and how to reach one TV over the native TLS listener. */
data class Endpoint(val host: String, val port: Int, val pin: String?, val token: String?) {
    fun url(path: String): HttpUrl = HttpUrl.Builder().scheme("https").host(host).port(port).encodedPath(path).build()
}

private val JSON_TYPE = "application/json".toMediaType()
private val OCTET = "application/octet-stream".toMediaType()

/**
 * `/api/v1` over the pinned client. One instance per TV endpoint. [log] gets each request that failed on the
 * way: which kind, how ([kinds]), after how long, and whether it used a connection kept from an earlier one.
 */
class CastApi(val endpoint: Endpoint, onPinSeen: (String) -> Unit = {}, private val log: (String) -> Unit = {}) : ReceiverApi {
    val client: OkHttpClient = PinnedClients.forPin(endpoint.pin, onPinSeen)

    private fun req(path: String): Request.Builder = Request.Builder().url(endpoint.url(path)).apply {
        endpoint.token?.let { header("Authorization", "Bearer $it") }
        header("Accept", "application/json")
    }

    /**
     * [r], and when [repeatable] once more if its connection broke: a connection kept from an earlier request
     * can be dead without the phone knowing, and only using it shows that. Repeatable is what changes nothing
     * the second time: reads, a preview, and the requests every released TV knows again by their command id.
     * Not `/control`: the TV remembers its id only once the player answered, so a repeat could skip twice.
     */
    private suspend fun call(r: Request, repeatable: Boolean = false): JsonElement {
        var again = false
        while (true) {
            val call = client.newCall(r)
            val connection = ConnectionUse().also(call::addEventListener)
            val began = System.nanoTime()
            try {
                return ask(call)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val retry = repeatable && !again && e.isLostLink()
                // What the TV refused is said on screen; for the log it only matters where a retry could.
                if (repeatable || e !is ApiException) {
                    log("${r.method} ${r.url.pathSegments[2]}: ${e.kinds()} after ${(System.nanoTime() - began) / 1_000_000} ms on a $connection connection" +
                        if (retry) "; trying once more" else "")
                }
                if (!retry) throw e
            }
            again = true
            delay(RETRY_WAIT_MS)
        }
    }

    /** Whether a call opened its connection or was given one kept from an earlier call. */
    private class ConnectionUse : EventListener() {
        @Volatile private var opened = false
        @Volatile private var acquired = false
        override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) { opened = true }
        override fun connectionAcquired(call: Call, connection: Connection) { acquired = true }
        override fun toString() = if (acquired && !opened) "kept" else "new"
    }

    private suspend fun ask(call: Call): JsonElement {
        val answer = call.answer()
        val text = answer.text
        if (!answer.ok) throw toError(answer.code, text)
        if (text.isBlank()) return JsonNull
        val el = readable { WireJson.parseToJsonElement(text) }
        if (el is JsonObject && el["ok"] == JsonPrimitive(false)) throw toError(answer.code, text)
        return el
    }

    private class Answer(val code: Int, val ok: Boolean, val text: String)

    /** The whole answer, read on the client's own thread: callers are on the main thread, which may not wait for the network. */
    private suspend fun Call.answer(): Answer = suspendCancellableCoroutine { cont ->
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                client.dropKeptConnections()
                cont.resumeWith(Result.failure(e))
            }
            override fun onResponse(call: Call, response: Response) =
                cont.resumeWith(runCatching { response.use { Answer(it.code, it.isSuccessful, it.body.string()) } }
                    .onFailure { client.dropKeptConnections() })
        })
        cont.invokeOnCancellation { runCatching { cancel() } }
    }

    private fun toError(http: Int, text: String): ApiException {
        val obj = runCatching { WireJson.parseToJsonElement(text).jsonObject }.getOrNull()
        val env = obj?.let { runCatching { WireJson.decodeFromJsonElement<ErrorEnvelope>(it) }.getOrNull() }
        val code = env?.error?.code ?: when (http) {
            401 -> "unauthorized"; 403 -> "forbidden"; 404 -> "not_found"; 409 -> "conflict"
            413 -> "too_large"; 429 -> "rate_limited"; 503 -> "unavailable"; else -> "internal"
        }
        return ApiException(code, env?.error?.message ?: "The TV answered $http", http, obj)
    }

    private fun json(body: JsonElement): RequestBody = WireJson.encodeToString(JsonElement.serializer(), body).toRequestBody(JSON_TYPE)
    private inline fun <reified T> body(v: T): RequestBody = WireJson.encodeToString(v).toRequestBody(JSON_TYPE)
    private inline fun <reified T> JsonElement.to(): T = readable { WireJson.decodeFromJsonElement(this) }

    /** An answer this app can't read leaves open what became of the request, like none: unknown, not failed. */
    private inline fun <T> readable(block: () -> T): T =
        try { block() } catch (e: SerializationException) { throw UnreadableAnswerException(e) }

    private suspend fun get(path: String, repeatable: Boolean = false) = call(req(path).get().build(), repeatable)
    private suspend fun post(path: String, b: RequestBody = "{}".toRequestBody(JSON_TYPE), repeatable: Boolean = false) = call(req(path).post(b).build(), repeatable)
    private suspend fun put(path: String, b: RequestBody) = call(req(path).put(b).build())
    private suspend fun delete(path: String) = call(req(path).delete().build())

    // Pairing
    override suspend fun info(): InfoResponse = get("/api/v1/info", repeatable = true).to()
    override suspend fun pairStart(b: PairStartBody): PairStartResponse = post("/api/v1/pair/start", body(b)).to()
    override suspend fun pairPoll(id: String): PairPollResponse = get("/api/v1/pair/${seg(id)}").to()
    override suspend fun pairCancel(id: String) { post("/api/v1/pair/${seg(id)}/cancel") }

    // Session and state
    override suspend fun setPrivate(private: Boolean) { put("/api/v1/session/private", json(buildJsonObject { put("private", private) })) }
    override suspend fun state(): Snapshot = snapshot(get("/api/v1/state", repeatable = true))
    /** The state in [el] without what can't be read; the log says what that was, never what it held. */
    internal fun snapshot(el: JsonElement): Snapshot =
        try { SnapshotReader.read(el) { log("state: part of $it can’t be read") } } catch (e: SerializationException) {
            log("state: can’t be read"); throw UnreadableAnswerException(e)
        }
    override fun events(): Flow<StreamMessage> = EventStream(this).open()

    // Media and commands
    override suspend fun resolve(input: JsonObject): ResolveResponse = post("/api/v1/resolve", json(buildJsonObject { put("input", input) }), repeatable = true).to()
    override suspend fun command(b: CommandBody): CommandResult = post("/api/v1/commands", body(b), repeatable = true).to()
    override suspend fun commandStatus(id: String): CommandResult = get("/api/v1/commands/${seg(id)}", repeatable = true).to()
    override suspend fun commandCancel(id: String) { post("/api/v1/commands/${seg(id)}/cancel") }
    override suspend fun commandToQueue(id: String): CommandResult = post("/api/v1/commands/${seg(id)}/queue").to()
    override suspend fun commandShow(id: String): CommandResult = post("/api/v1/commands/${seg(id)}/show").to()

    // Queue
    override suspend fun queueMove(itemId: String, before: String?, baseRevision: Long): JsonElement =
        post("/api/v1/queue/move", json(buildJsonObject {
            put("item_id", itemId); put("before", before?.let { JsonPrimitive(it) } ?: JsonNull); put("base_revision", baseRevision)
        }))
    override suspend fun queueRemove(itemId: String) { delete("/api/v1/queue/${seg(itemId)}") }
    override suspend fun queueRetry(itemId: String) { post("/api/v1/queue/${seg(itemId)}/retry") }

    // Control and remote
    override suspend fun control(commandId: String, action: String, itemId: String, value: Double?) {
        post("/api/v1/control", json(buildJsonObject {
            put("command_id", commandId); put("action", action); put("item_id", itemId)
            if (value != null) put("value", value)
        }))
    }
    override suspend fun remoteKey(key: String) { post("/api/v1/remote", json(buildJsonObject { put("key", key) })) }
    override suspend fun remoteText(text: String) { post("/api/v1/remote/text", json(buildJsonObject { put("text", text) })) }
    override suspend fun power(on: Boolean) { post("/api/v1/remote/power", json(buildJsonObject { put("on", on) })) }

    // Photos
    override suspend fun photos(action: String, index: Int?, options: JsonObject?) {
        post("/api/v1/photos/control", json(buildJsonObject {
            put("action", action); index?.let { put("index", it) }; options?.let { put("options", it) }
        }))
    }
    override suspend fun immichAlbums(): List<ImmichAlbumSummary> = listFrom(get("/api/v1/immich/albums", repeatable = true), "albums")
    override suspend fun immichAlbum(id: String): ImmichAlbumDetail = get("/api/v1/immich/albums/${seg(id)}", repeatable = true).to()

    // Transfers
    override suspend fun transferCreate(name: String, size: Long, mime: String): TransferCreated =
        post("/api/v1/transfers", json(buildJsonObject { put("name", name); put("size", size); put("mime", mime) })).to()
    override suspend fun transferPut(id: String, offset: Long, bytes: ByteArray, len: Int) {
        val url = endpoint.url("/api/v1/transfers/${seg(id)}").newBuilder().addQueryParameter("offset", offset.toString()).build()
        call(Request.Builder().url(url).apply { endpoint.token?.let { header("Authorization", "Bearer $it") } }
            .put(bytes.toRequestBody(OCTET, 0, len)).build())
    }
    override suspend fun transferDelete(id: String) { delete("/api/v1/transfers/${seg(id)}") }

    // Mirror
    override suspend fun mirrorStart(commandId: String, options: MirrorOptions?): MirrorCreated = post("/api/v1/mirror", json(buildJsonObject {
        put("command_id", commandId)
        if (options != null) { put("profile", options.profile); put("audio", options.audio); options.soundAhead?.let { put("sound_ahead", it) } }
    }), repeatable = true).to()
    override suspend fun mirrorStats(id: String): MirrorTvStats = get("/api/v1/mirror/${seg(id)}/stats").to()
    override suspend fun mirrorStop(id: String) { delete("/api/v1/mirror/${seg(id)}") }

    // History
    override suspend fun history(): HistoryResponse {
        val el = get("/api/v1/history", repeatable = true)
        val rows = (el as? JsonObject)?.get("items") as? JsonArray ?: return el.to()
        val items = listFrom<HistoryRow>(rows, "items")
        if (items.size < rows.size) log("history: an entry can’t be read")
        return JsonObject(el - "items").to<HistoryResponse>().copy(items = items)
    }
    override suspend fun historyDelete(id: String) { delete("/api/v1/history/${seg(id)}") }
    override suspend fun historyClear() { delete("/api/v1/history") }

    /** `{"albums": [...]}` (CONTRACT §10), a bare array or `items`; an entry that doesn't decode is skipped. */
    private inline fun <reified T> listFrom(el: JsonElement, key: String): List<T> {
        val arr = when (el) {
            is JsonArray -> el
            is JsonObject -> el[key] as? JsonArray ?: el["items"] as? JsonArray ?: JsonArray(emptyList())
            else -> JsonArray(emptyList())
        }
        return arr.mapNotNull { runCatching { WireJson.decodeFromJsonElement<T>(it) }.getOrNull() }
    }

    private companion object {
        /** Before the second try: a moment for the network to come back. */
        const val RETRY_WAIT_MS = 500L
    }

    private fun seg(s: String): String = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}

/** The `stale_revision` body: top-level `queue` and `revision` (CONTRACT §10). */
fun ApiException.staleRevision(): StaleRevision? {
    if (code != "stale_revision") return null
    val b = body ?: return null
    return runCatching { WireJson.decodeFromJsonElement<StaleRevision>(b) }.getOrNull()
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (!cont.isCancelled) cont.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) { cont.resume(response) { _, _, _ -> response.close() } }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}
