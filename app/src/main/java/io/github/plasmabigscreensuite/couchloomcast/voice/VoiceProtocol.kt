package io.github.plasmabigscreensuite.couchloomcast.voice

import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** `GET /api/v1/assist`: what the TV's assistant offers and what this phone may use of it. */
@Serializable
data class AssistStatus(
    val available: Boolean = false,
    val reason: String? = null,
    val allowed: AssistAllowed = AssistAllowed(),
    val sources: List<String> = emptyList(),
    val destinations: List<String> = emptyList(),
    val audio: AssistAudio? = null,
)

@Serializable
data class AssistAllowed(val use: Boolean = false, val audio: Boolean = false, val text: Boolean = false)

@Serializable
data class AssistAudio(val encoding: String = "", val sampleRate: Int = 0, val channels: Int = 0) {
    /** The one format this app sends. */
    val ours: Boolean get() = encoding == Speech.ENCODING && sampleRate == Speech.RATE && channels == Speech.CHANNELS
}

/** What the phone says on the session socket. Built by hand: the TV refuses a key it doesn't expect, also one with a default. */
object VoiceOut {
    const val PHONE = "phone_microphone"
    const val TEXT = "text"
    /** The TV refuses a longer request. It counts Unicode code points, after trimming. */
    const val TEXT_MAX = 500

    fun speak(commandId: String, hold: Boolean, destination: Destination, newConversation: Boolean): JsonObject =
        start(commandId, PHONE, destination, newConversation) {
            put("mode", if (hold) "hold" else "tap")
            putJsonObject("audio") { put("encoding", Speech.ENCODING); put("sample_rate", Speech.RATE); put("channels", Speech.CHANNELS) }
        }

    fun write(commandId: String, text: String, destination: Destination, newConversation: Boolean): JsonObject =
        start(commandId, TEXT, destination, newConversation) { put("text", text) }

    private fun start(commandId: String, source: String, destination: Destination, newConversation: Boolean, more: JsonObjectBuilder.() -> Unit) = buildJsonObject {
        put("type", "start"); put("command_id", commandId); put("source", source)
        more()
        put("destination", destination.wire); put("new_conversation", newConversation)
    }

    val audioEnd: JsonObject = buildJsonObject { put("type", "audio_end") }
    val cancel: JsonObject = buildJsonObject { put("type", "cancel") }

    /** Typed text as the TV takes it, in one line: line breaks, control characters and halves of a character become spaces. */
    fun clean(text: String): String = text.codePoints().toArray().map { if (Character.getType(it).toByte() in REFUSED) ' '.code else it }
        .toIntArray().let { String(it, 0, it.size) }.trim()

    private val REFUSED = setOf(Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SURROGATE)
}

/** What the TV says on the session socket. Types and keys this app doesn't know are ignored. */
@Serializable
data class VoiceIn(
    val type: String = "",
    val state: String = "",
    val limits: Limits = Limits(),
    val text: String = "",
    val final: Boolean = false,
    val transcript: String? = null,
    val response: String? = null,
    val followUp: Boolean = false,
    val replySeconds: Double = 0.0,
    val code: String = "",
    val reason: String = "",
    val actionMayHaveRun: Boolean = false,
) {
    @Serializable
    data class Limits(val listenSeconds: Double = 15.0, val holdSeconds: Double = 30.0)

    companion object {
        fun parse(text: String): VoiceIn? = runCatching { WireJson.decodeFromString<VoiceIn>(text) }.getOrNull()
    }
}

/** What the TV's codes mean here. */
object VoiceProblems {
    fun unavailable(reason: String?): Availability.Reason = when (reason) {
        "not_installed" -> Availability.Reason.NotInstalled
        "outdated" -> Availability.Reason.Outdated
        "not_configured" -> Availability.Reason.NotConfigured
        "disconnected" -> Availability.Reason.Disconnected
        "locked" -> Availability.Reason.Locked
        else -> Availability.Reason.Unknown
    }

    /** An `error` message. */
    fun error(code: String, reason: String): Problem.Code = when (reason) {
        "permission" -> Problem.Code.NotAllowed
        "busy" -> Problem.Code.Busy
        "not_installed" -> Problem.Code.NotInstalled
        "outdated" -> Problem.Code.Outdated
        "not_configured" -> Problem.Code.NotConfigured
        "disconnected" -> Problem.Code.Disconnected
        "locked" -> Problem.Code.Locked
        "assist_gone" -> Problem.Code.AssistGone
        "stalled", "overflow" -> Problem.Code.Stalled
        "source", "destination", "encoding" -> Problem.Code.Unsupported
        "too_long" -> Problem.Code.TooLong
        "no_speech" -> Problem.Code.NoSpeech
        "timeout" -> Problem.Code.Timeout
        "speech" -> Problem.Code.SpeechFailed
        "intent" -> Problem.Code.AgentFailed
        else -> when (code) {
            "forbidden" -> Problem.Code.NotAllowed
            "rate_limited" -> Problem.Code.RateLimited
            "unsupported" -> Problem.Code.Unsupported
            else -> Problem.Code.Internal
        }
    }

    /** A `cancelled` message; null when it was the phone itself. */
    fun cancelled(reason: String): Problem.Code? = when (reason) {
        "client" -> null
        "locked" -> Problem.Code.Locked
        "revoked" -> Problem.Code.Revoked
        "permission" -> Problem.Code.NotAllowed
        "shutdown" -> Problem.Code.TvShutDown
        else -> Problem.Code.StoppedOnTv
    }

    /** The TV refused the socket itself, or ([http] null) never answered. */
    fun refused(http: Int?): Problem.Code = when (http) {
        null -> Problem.Code.Offline
        401 -> Problem.Code.Revoked
        403 -> Problem.Code.NotAllowed
        404 -> Problem.Code.Unsupported
        429 -> Problem.Code.RateLimited
        else -> Problem.Code.Internal
    }

    /** The socket closed before the TV said how the turn ended. */
    fun closed(code: Int?): Problem.Code = when (code) {
        1001 -> Problem.Code.TvShutDown
        4401 -> Problem.Code.Revoked
        4403 -> Problem.Code.NotAllowed
        4409 -> Problem.Code.Stalled
        1008, 4408 -> Problem.Code.Internal
        else -> Problem.Code.ConnectionLost
    }
}
