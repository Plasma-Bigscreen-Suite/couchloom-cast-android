package io.github.plasmabigscreensuite.couchloomcast.core

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * `mirror_signal` payloads (CONTRACT §10). The phone always offers, then may send candidates and
 * `candidate: null` for the end. The TV answers once with an SDP that already carries its host
 * candidates; other receivers may also send `candidate` messages in the same shape. A TV that ends
 * a mirror before it showed a picture first sends `problem {code, message}` with the reason.
 * The controller adds `type` and `mirror_id`.
 */
object MirrorSignals {
    fun offer(sdp: String): JsonObject = buildJsonObject { put("sdp", buildJsonObject { put("type", "offer"); put("sdp", sdp) }) }

    fun candidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int?): JsonObject = buildJsonObject {
        put("candidate", buildJsonObject {
            put("candidate", candidate); sdpMid?.let { put("sdpMid", it) }; sdpMLineIndex?.let { put("sdpMLineIndex", it) }
        })
    }

    fun endOfCandidates(): JsonObject = buildJsonObject { put("candidate", JsonNull) }

    /** Only LAN host candidates are offered: no server-reflexive or relay addresses. */
    fun isHost(candidate: String): Boolean = Regex("""\btyp host\b""").containsMatchIn(candidate)

    sealed interface Incoming {
        data class Answer(val sdp: String) : Incoming
        data class Candidate(val candidate: String, val sdpMid: String?, val sdpMLineIndex: Int) : Incoming
        data object EndOfCandidates : Incoming
        /** The TV ended the mirror; [message] is written for the person holding the phone. */
        data class Problem(val code: String, val message: String) : Incoming
    }

    /** Reads one TV → phone message; anything else (another offer, unknown shapes) is ignored. */
    fun parse(signal: JsonObject): Incoming? {
        (signal["problem"] as? JsonObject)?.let { p ->
            val message = runCatching { p["message"]?.jsonPrimitive?.content }.getOrNull()
            if (message.isNullOrBlank()) return null
            return Incoming.Problem(runCatching { p["code"]?.jsonPrimitive?.content }.getOrNull() ?: "internal", message)
        }
        (signal["sdp"] as? JsonObject)?.let { s ->
            val type = runCatching { s["type"]?.jsonPrimitive?.content }.getOrNull()
            val sdp = runCatching { s["sdp"]?.jsonPrimitive?.content }.getOrNull()
            return if (type == "answer" && !sdp.isNullOrEmpty()) Incoming.Answer(sdp) else null
        }
        if (!signal.containsKey("candidate")) return null
        val c = signal["candidate"]
        if (c == null || c is JsonNull) return Incoming.EndOfCandidates
        val o = c as? JsonObject ?: return null
        val cand = runCatching { o["candidate"]?.jsonPrimitive?.content }.getOrNull() ?: return null
        return Incoming.Candidate(cand, runCatching { o["sdpMid"]?.jsonPrimitive?.content }.getOrNull(),
            runCatching { o["sdpMLineIndex"]?.jsonPrimitive?.content?.toInt() }.getOrNull() ?: 0)
    }
}
