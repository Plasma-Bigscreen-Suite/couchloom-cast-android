package io.github.plasmabigscreensuite.couchloomcast.net

import io.github.plasmabigscreensuite.couchloomcast.core.EventEnvelope
import io.github.plasmabigscreensuite.couchloomcast.core.Snapshot
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.atomic.AtomicBoolean

sealed interface StreamMessage {
    data class Opened(val socket: WebSocket) : StreamMessage
    data class SnapshotMsg(val snapshot: Snapshot) : StreamMessage
    data class Event(val envelope: EventEnvelope) : StreamMessage
    /** WebRTC signalling for the mirror sender (CONTRACT §7). */
    data class MirrorSignal(val raw: JsonObject) : StreamMessage
    data class Closed(val code: Int, val reason: String, val failure: Throwable?) : StreamMessage
}

/**
 * The authenticated events socket (`GET /api/v1/events`). The first message is the snapshot; after it,
 * ordered events. One socket per connected TV; the flow ends when the socket closes, and the caller
 * reconnects with backoff and takes a fresh snapshot.
 */
class EventStream(private val api: CastApi) {
    fun open(): Flow<StreamMessage> = callbackFlow {
        val url = api.endpoint.url("/api/v1/events").toString().replaceFirst("https://", "wss://")
        val req = Request.Builder().url(url).apply { api.endpoint.token?.let { header("Authorization", "Bearer $it") } }.build()
        val opened = AtomicBoolean()
        val ws = api.client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened.set(true)
                trySendBlocking(StreamMessage.Opened(webSocket))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.length > 4_000_000) return
                val obj = runCatching { WireJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                val msg = when (obj["type"]?.jsonPrimitive?.content) {
                    "snapshot" -> runCatching { StreamMessage.SnapshotMsg(WireJson.decodeFromJsonElement<Snapshot>(obj)) }.getOrNull()
                    "event" -> runCatching { StreamMessage.Event(WireJson.decodeFromJsonElement<EventEnvelope>(obj)) }.getOrNull()
                    "mirror_signal" -> StreamMessage.MirrorSignal(obj)
                    else -> null
                } ?: return
                trySendBlocking(msg)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                trySendBlocking(StreamMessage.Closed(code, reason, null)); channel.close()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                api.client.dropKeptConnections()
                trySendBlocking(StreamMessage.Closed(response?.code ?: -1, t.message ?: "", t)); channel.close()
            }
        })
        // A try to connect ends here too: closing it politely would first let it reach the TV.
        awaitClose { if (opened.get()) ws.close(1000, null) else ws.cancel() }
    }
}
