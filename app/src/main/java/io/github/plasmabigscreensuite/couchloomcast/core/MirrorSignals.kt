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

    /**
     * Only LAN host candidates are offered: no server-reflexive or relay ones, and no public
     * address (a phone has a public IPv6 one on most Wi-Fi). The TV drops the same ones.
     */
    fun isLocalHost(candidate: String): Boolean {
        val parts = candidate.split(' ')
        val type = parts.indexOf("typ")
        return parts.getOrNull(type + 1) == "host" && type > 4 && isLan(parts[4])
    }

    private fun isLan(address: String): Boolean {
        val a = address.lowercase()
        if (a.endsWith(".local")) return true
        val v4 = a.split('.').map { it.toIntOrNull() ?: -1 }
        if (v4.size == 4) return v4[0] == 10 || (v4[0] == 172 && v4[1] in 16..31) || (v4[0] == 192 && v4[1] == 168) || (v4[0] == 169 && v4[1] == 254)
        // fc00::/7 (unique local) and fe80::/10 (link-local).
        val first = a.substringBefore(':').toIntOrNull(16) ?: return false
        return first and 0xfe00 == 0xfc00 || first and 0xffc0 == 0xfe80
    }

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
