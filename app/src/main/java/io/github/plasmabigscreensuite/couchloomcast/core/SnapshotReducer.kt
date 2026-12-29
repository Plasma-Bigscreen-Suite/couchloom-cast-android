package io.github.plasmabigscreensuite.couchloomcast.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive

/** Result of folding one event into the snapshot. */
sealed interface Folded {
    data class Updated(val snapshot: Snapshot) : Folded
    /** Revision gap, unknown shape or new session: fetch a fresh snapshot. */
    data object NeedSnapshot : Folded
    data class Command(val snapshot: Snapshot, val commandId: String, val status: String, val detail: Detail?) : Folded
    data object Revoked : Folded
    /** Already applied (old or duplicate revision). */
    data object Ignored : Folded
}

object SnapshotReducer {
    fun fold(s: Snapshot, e: EventEnvelope): Folded {
        val rev = e.revision ?: return Folded.NeedSnapshot
        if (rev <= s.revision) return Folded.Ignored
        if (rev != s.revision + 1) return Folded.NeedSnapshot
        val data = e.data ?: JsonNull
        val next = s.copy(revision = rev)
        return runCatching {
            when (e.event) {
                "now_playing" -> Folded.Updated(next.copy(nowPlaying = if (data is JsonNull) null else WireJson.decodeFromJsonElement<NowPlaying>(data)))
                "queue" -> Folded.Updated(next.copy(queue = WireJson.decodeFromJsonElement<Queue>(data)))
                "photos" -> Folded.Updated(next.copy(photos = if (data is JsonNull) null else WireJson.decodeFromJsonElement<Photos>(data)))
                "mirror" -> Folded.Updated(next.copy(mirror = if (data is JsonNull) null else WireJson.decodeFromJsonElement<MirrorState>(data)))
                "receiver" -> Folded.Updated(next.copy(receiver = WireJson.decodeFromJsonElement<ReceiverInfo>(data)))
                "permissions" -> {
                    val perms = WireJson.decodeFromJsonElement<Permissions>((data as JsonObject)["permissions"] ?: data)
                    Folded.Updated(next.copy(you = (next.you ?: You()).copy(permissions = perms)))
                }
                "request" -> Folded.Updated(next.copy(requests = foldRequests(next.requests, data)))
                "transfer" -> {
                    val t = WireJson.decodeFromJsonElement<TransferState>(data)
                    Folded.Updated(next.copy(transfers = next.transfers.filter { it.transferId != t.transferId } + t))
                }
                "text_input" -> Folded.Updated(next.copy(textInput = WireJson.decodeFromJsonElement<TextInputState>(data)))
                "assist" -> Folded.Updated(next.copy(assist = WireJson.decodeFromJsonElement<AssistState>(data)))
                "history" -> Folded.Updated(next.copy(history = (data as? JsonArray)?.map { WireJson.decodeFromJsonElement<HistoryRow>(it) } ?: next.history))
                "command" -> {
                    val o = data as JsonObject
                    Folded.Command(next, o["command_id"]!!.jsonPrimitive.content, o["status"]!!.jsonPrimitive.content,
                        // The status counts even when a newer TV words its detail in a way this app can't read.
                        o["detail"]?.takeIf { it !is JsonNull }?.let { d -> runCatching { WireJson.decodeFromJsonElement<Detail>(d) }.getOrNull() })
                }
                "revoked" -> Folded.Revoked
                else -> Folded.NeedSnapshot
            }
        }.getOrElse { Folded.NeedSnapshot }
    }

    private fun foldRequests(current: List<CastRequest>, data: JsonElement): List<CastRequest> {
        if (data is JsonArray) return data.map { WireJson.decodeFromJsonElement<CastRequest>(it) }
        val o = data as JsonObject
        (o["requests"] as? JsonArray)?.let { arr -> return arr.map { WireJson.decodeFromJsonElement<CastRequest>(it) } }
        val r = WireJson.decodeFromJsonElement<CastRequest>(o)
        val status = o["status"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
        val rest = current.filter { it.requestId != r.requestId }
        return if (status != null && status in Status.terminal + setOf(Status.QUEUED, Status.PLAYING, Status.OPENING)) rest else rest + r
    }
}
