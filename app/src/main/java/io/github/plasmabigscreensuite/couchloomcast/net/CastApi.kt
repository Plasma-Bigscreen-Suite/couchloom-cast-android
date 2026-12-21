package io.github.plasmabigscreensuite.couchloomcast.net

import io.github.plasmabigscreensuite.couchloomcast.core.CommandBody
import io.github.plasmabigscreensuite.couchloomcast.core.CommandResult
import io.github.plasmabigscreensuite.couchloomcast.core.ErrorEnvelope
import io.github.plasmabigscreensuite.couchloomcast.core.HistoryResponse
import io.github.plasmabigscreensuite.couchloomcast.core.ImmichAlbumDetail
import io.github.plasmabigscreensuite.couchloomcast.core.ImmichAlbumSummary
import io.github.plasmabigscreensuite.couchloomcast.core.InfoResponse
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorCreated
import io.github.plasmabigscreensuite.couchloomcast.core.PairPollResponse
import io.github.plasmabigscreensuite.couchloomcast.core.PairStartBody
import io.github.plasmabigscreensuite.couchloomcast.core.PairStartResponse
import io.github.plasmabigscreensuite.couchloomcast.core.PlayersResponse
import io.github.plasmabigscreensuite.couchloomcast.core.StaleRevision
import io.github.plasmabigscreensuite.couchloomcast.core.ResolveResponse
import io.github.plasmabigscreensuite.couchloomcast.core.SessionInfo
import io.github.plasmabigscreensuite.couchloomcast.core.Snapshot
import io.github.plasmabigscreensuite.couchloomcast.core.TransferCreated
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import kotlinx.coroutines.suspendCancellableCoroutine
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
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resumeWithException

/** A receiver error (`{"ok":false,"error":{code,message}}`) with the raw body for extras like the current queue. */
class ApiException(val code: String, override val message: String, val http: Int, val body: JsonObject?) : Exception(message)

/** Where and how to reach one TV over the native TLS listener. */
data class Endpoint(val host: String, val port: Int, val pin: String?, val token: String?) {
    fun url(path: String): HttpUrl = HttpUrl.Builder().scheme("https").host(host).port(port).encodedPath(path).build()
}

private val JSON_TYPE = "application/json".toMediaType()
private val OCTET = "application/octet-stream".toMediaType()

/** `/api/v1` over the pinned client. One instance per TV endpoint. */
class CastApi(val endpoint: Endpoint, onPinSeen: (String) -> Unit = {}, clientOverride: OkHttpClient? = null) {
    val client: OkHttpClient = clientOverride ?: PinnedClients.forPin(endpoint.pin, onPinSeen)

    private fun req(path: String): Request.Builder = Request.Builder().url(endpoint.url(path)).apply {
        endpoint.token?.let { header("Authorization", "Bearer $it") }
        header("Accept", "application/json")
    }

    private suspend fun call(r: Request): JsonElement {
        val resp = client.newCall(r).await()
        resp.use {
            val text = it.body.string()
            if (!it.isSuccessful) throw toError(it.code, text)
            if (text.isBlank()) return JsonNull
            val el = WireJson.parseToJsonElement(text)
            if (el is JsonObject && el["ok"] == JsonPrimitive(false)) throw toError(it.code, text)
            return el
        }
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
    private inline fun <reified T> JsonElement.to(): T = WireJson.decodeFromJsonElement(this)

    private suspend fun get(path: String) = call(req(path).get().build())
    private suspend fun post(path: String, b: RequestBody = "{}".toRequestBody(JSON_TYPE)) = call(req(path).post(b).build())
    private suspend fun put(path: String, b: RequestBody) = call(req(path).put(b).build())
    private suspend fun delete(path: String) = call(req(path).delete().build())

    // Pairing and session
    suspend fun info(): InfoResponse = get("/api/v1/info").to()
    suspend fun pairStart(b: PairStartBody): PairStartResponse = post("/api/v1/pair/start", body(b)).to()
    suspend fun pairPoll(id: String): PairPollResponse = get("/api/v1/pair/${seg(id)}").to()
    suspend fun pairCancel(id: String) { post("/api/v1/pair/${seg(id)}/cancel") }
    suspend fun session(): SessionInfo = get("/api/v1/session").to()
    suspend fun signOut() { delete("/api/v1/session") }
    suspend fun setPrivate(private: Boolean) { put("/api/v1/session/private", json(buildJsonObject { put("private", private) })) }

    // State
    suspend fun state(): Snapshot = get("/api/v1/state").to()

    // Media and commands
    suspend fun resolveUrl(url: String): ResolveResponse =
        post("/api/v1/resolve", json(buildJsonObject { put("input", buildJsonObject { put("kind", "url"); put("url", url) }) })).to()

    suspend fun resolve(input: JsonObject): ResolveResponse = post("/api/v1/resolve", json(buildJsonObject { put("input", input) })).to()

    suspend fun command(b: CommandBody): CommandResult = post("/api/v1/commands", body(b)).to()
    suspend fun commandStatus(id: String): CommandResult = get("/api/v1/commands/${seg(id)}").to()
    suspend fun commandCancel(id: String) { post("/api/v1/commands/${seg(id)}/cancel") }
    suspend fun commandToQueue(id: String): CommandResult = post("/api/v1/commands/${seg(id)}/queue").to()

    // Queue
    suspend fun queueMove(itemId: String, before: String?, baseRevision: Long): JsonElement =
        post("/api/v1/queue/move", json(buildJsonObject {
            put("item_id", itemId); put("before", before?.let { JsonPrimitive(it) } ?: JsonNull); put("base_revision", baseRevision)
        }))
    suspend fun queueRemove(itemId: String) { delete("/api/v1/queue/${seg(itemId)}") }
    suspend fun queueSkip() { post("/api/v1/queue/skip") }
    suspend fun queueRetry(itemId: String) { post("/api/v1/queue/${seg(itemId)}/retry") }
    suspend fun queueClear() { post("/api/v1/queue/clear") }

    // Control and remote
    suspend fun control(commandId: String, action: String, itemId: String, value: Double? = null) {
        post("/api/v1/control", json(buildJsonObject {
            put("command_id", commandId); put("action", action); put("item_id", itemId)
            if (value != null) put("value", value)
        }))
    }
    suspend fun remoteKey(key: String) { post("/api/v1/remote", json(buildJsonObject { put("key", key) })) }
    suspend fun remoteText(text: String) { post("/api/v1/remote/text", json(buildJsonObject { put("text", text) })) }
    suspend fun power(on: Boolean) { post("/api/v1/remote/power", json(buildJsonObject { put("on", on) })) }

    // Photos
    suspend fun photos(action: String, index: Int? = null, options: JsonObject? = null) {
        post("/api/v1/photos/control", json(buildJsonObject {
            put("action", action); index?.let { put("index", it) }; options?.let { put("options", it) }
        }))
    }
    suspend fun immichAlbums(): List<ImmichAlbumSummary> = listFrom(get("/api/v1/immich/albums"), "albums")
    suspend fun immichAlbum(id: String): ImmichAlbumDetail = get("/api/v1/immich/albums/${seg(id)}").to()

    // Transfers
    suspend fun transferCreate(name: String, size: Long, mime: String): TransferCreated =
        post("/api/v1/transfers", json(buildJsonObject { put("name", name); put("size", size); put("mime", mime) })).to()
    suspend fun transferPut(id: String, offset: Long, bytes: ByteArray, len: Int) {
        val url = endpoint.url("/api/v1/transfers/${seg(id)}").newBuilder().addQueryParameter("offset", offset.toString()).build()
        call(Request.Builder().url(url).apply { endpoint.token?.let { header("Authorization", "Bearer $it") } }
            .put(bytes.toRequestBody(OCTET, 0, len)).build())
    }
    suspend fun transferDelete(id: String) { delete("/api/v1/transfers/${seg(id)}") }

    // Mirror
    suspend fun mirrorStart(commandId: String): MirrorCreated = post("/api/v1/mirror", json(buildJsonObject { put("command_id", commandId) })).to()
    suspend fun mirrorStop(id: String) { delete("/api/v1/mirror/${seg(id)}") }

    // History and players
    suspend fun history(): HistoryResponse = get("/api/v1/history").to()
    suspend fun historyDelete(id: String) { delete("/api/v1/history/${seg(id)}") }
    suspend fun historyClear() { delete("/api/v1/history") }
    suspend fun players(type: String? = null): PlayersResponse {
        val url = endpoint.url("/api/v1/players").newBuilder().apply { type?.let { addQueryParameter("type", it) } }.build()
        return call(req("/api/v1/players").url(url).get().build()).to()
    }
    suspend fun setDefaultPlayer(type: String, player: String) {
        put("/api/v1/players/default", json(buildJsonObject { put("type", type); put("player", player) }))
    }

    /** The `stale_revision` body: top-level `queue` and `revision` (CONTRACT §10). */
    fun staleRevision(e: ApiException): StaleRevision? {
        if (e.code != "stale_revision") return null
        val b = e.body ?: return null
        return runCatching { WireJson.decodeFromJsonElement<StaleRevision>(b) }.getOrNull()
    }

    private inline fun <reified T> listFrom(el: JsonElement, key: String): List<T> {
        val arr = when (el) {
            is JsonArray -> el
            is JsonObject -> el[key] as? JsonArray ?: el["items"] as? JsonArray ?: JsonArray(emptyList())
            else -> JsonArray(emptyList())
        }
        return arr.mapNotNull { runCatching { WireJson.decodeFromJsonElement<T>(it) }.getOrNull() }
    }

    private fun seg(s: String): String = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (!cont.isCancelled) cont.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) { cont.resume(response) { _, _, _ -> response.close() } }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}
