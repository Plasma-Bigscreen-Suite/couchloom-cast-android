package io.github.plasmabigscreensuite.couchloomcast.core

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNamingStrategy
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Wire types for the Couchloom Cast contract version 1 (couchloom-cast protocol/CONTRACT.md). Seconds everywhere, 0..1 volume, UTC ISO 8601.
 * Unknown fields are ignored so additive contract changes never break an installed app.
 */
@OptIn(ExperimentalSerializationApi::class)
val WireJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
    encodeDefaults = true
    namingStrategy = JsonNamingStrategy.SnakeCase
}

const val PROTOCOL_VERSION = 1

@Serializable
data class Media(
    val type: String,
    val ref: JsonObject = JsonObject(emptyMap()),
    val title: String = "",
    val subtitle: String? = null,
    val source: String? = null,
    val artwork: String? = null,
    val duration: Double? = null,
    val live: Boolean = false,
) {
    /** A search the TV opens in an app: nothing plays until a person picks a result there. */
    val isSearch: Boolean get() = type == "music_search"
    /** The title, or the words a search looks for. */
    val label: String get() = (ref["query"] as? JsonPrimitive)?.contentOrNull?.takeIf { isSearch && it.isNotBlank() } ?: title
}

@Serializable
data class PlayerRef(val id: String, val name: String)

@Serializable
data class Sender(val id: String = "", val name: String = "", val device: String? = null, val role: String = "device")

/**
 * What a status has to add. [phase] (`resolving`, `opening_app`, `searching`, `shown`, `playing`), [shown]
 * (`item`, `search`, `now_playing`, `app`) and [partial] come from receivers that report progress; an
 * older one leaves them out, and values this app doesn't know are ignored.
 */
@Serializable
data class Detail(
    val code: String = "",
    val message: String = "",
    val player: String? = null,
    /** The name of [player], for one that was not among the preview's; null from an older receiver. */
    val playerName: String? = null,
    val phase: String? = null,
    val shown: String? = null,
    val partial: Partial? = null,
)

/** Playback started but something else did not; `retry: "show"` means opening the app's screen can be tried again. */
@Serializable
data class Partial(val code: String = "", val message: String = "", val retry: String? = null)

@Serializable
data class Volume(
    val mode: String = "none",
    val level: Double? = null,
    val muted: Boolean = false,
    val target: String? = null,
)

@Serializable
data class NowPlaying(
    /** Blank, like [status], when [private]: then the receiver sends nothing else. */
    val itemId: String = "",
    val commandId: String? = null,
    val status: String = "",
    val media: Media? = null,
    val player: PlayerRef? = null,
    val sender: Sender? = null,
    val position: Double? = null,
    val positionAt: String? = null,
    val duration: Double? = null,
    val rate: Double = 0.0,
    val capabilities: List<String> = emptyList(),
    val volume: Volume? = null,
    val detail: Detail? = null,
    /** Set by the receiver when another device's private session is redacted for this viewer. */
    val private: Boolean = false,
)

@Serializable
data class QueueItem(
    /** Blank when [private]: such an item can't be named to the TV. */
    val itemId: String = "",
    val commandId: String? = null,
    val status: String = "queued",
    val media: Media = Media("private", title = "Private"),
    val player: PlayerRef? = null,
    val sender: Sender? = null,
    val addedAt: String? = null,
    val can: List<String> = emptyList(),
    /** Set when another device's private session is redacted for this viewer; then nothing else is sent. */
    val private: Boolean = false,
)

@Serializable
data class Queue(
    val items: List<QueueItem> = emptyList(),
    val contributors: Int = 0,
    val pausedReason: String? = null,
    val revision: Long? = null,
)

@Serializable
data class CastRequest(
    val requestId: String,
    val commandId: String? = null,
    val sender: Sender? = null,
    val media: Media? = null,
    val willPause: String? = null,
    val expiresAt: String? = null,
    val defaultAction: String = "queue",
)

/** [id] and [title] are null for photos chosen one by one rather than as an album. */
@Serializable
data class Album(val id: String? = null, val title: String? = null, val count: Int = 0)

@Serializable
data class PhotoItem(
    val assetId: String,
    val kind: String = "photo",
    val duration: Double? = null,
    val thumb: String? = null,
    val location: String? = null,
)

@Serializable
data class PhotoOptions(
    val duration: Int = 8,
    val transition: String = "crossfade",
    val loop: Boolean = true,
    val fit: String = "fit",
    val live: Boolean = false,
)

@Serializable
data class Photos(
    val album: Album? = null,
    val items: List<PhotoItem> = emptyList(),
    val index: Int = 0,
    val playing: Boolean = false,
    val options: PhotoOptions = PhotoOptions(),
)

@Serializable
data class MirrorState(
    val mirrorId: String,
    val sender: Sender? = null,
    val kind: String = "webrtc",
    val state: String = "connecting",
    val width: Int? = null,
    val height: Int? = null,
    /** `off`, `playing` or `unavailable`; absent on older receivers. */
    val audio: String? = null,
)

@Serializable
data class TransferState(
    val transferId: String,
    val name: String = "",
    val size: Long = 0,
    val received: Long = 0,
    val state: String = "receiving",
)

@Serializable
data class HistoryRow(
    val historyId: String,
    val at: String,
    /** The receiver has no title for some casts; they are called what the app calls any cast. */
    val title: String = "Cast",
    val player: String? = null,
    val detail: String? = null,
    val artwork: String? = null,
)

@Serializable
data class Permissions(
    val interrupt: String = "ask",
    val wake: Boolean = false,
    val remote: Boolean = false,
    val privateAlbums: Boolean = false,
    val history: Boolean = false,
    /** The assistant: any use, this phone's microphone, typed requests. Null on a receiver without voice. */
    val assistUse: Boolean? = null,
    val assistRemoteAudio: Boolean? = null,
    val assistText: Boolean? = null,
)

@Serializable
data class You(
    val role: String = "device",
    val id: String = "",
    val name: String = "",
    val permissions: Permissions = Permissions(),
    val privateSession: Boolean = false,
)

@Serializable
data class TvInfo(val id: String, val name: String, val version: String? = null)

@Serializable
data class Cec(val connected: Boolean = false, val tvPower: String = "unknown", val activeSource: Boolean = false)

@Serializable
data class ReceiverInfo(val state: String = "ready", val browserOrigin: String? = null, val cec: Cec? = null)

/** Whether the TV's assistant can be used now, and if not, why; only for a phone that may use it. */
@Serializable
data class AssistState(val available: Boolean = false, val reason: String? = null)

/** Optional focused-text-field report; text entry is offered only while this says so. */
@Serializable
data class TextInputState(val focused: Boolean = false, val authorized: Boolean = false, val label: String? = null)

@Serializable
data class Snapshot(
    val type: String = "snapshot",
    val protocol: Int = PROTOCOL_VERSION,
    val sessionId: String,
    val revision: Long,
    val tv: TvInfo,
    val receiver: ReceiverInfo? = null,
    val nowPlaying: NowPlaying? = null,
    val queue: Queue = Queue(),
    val requests: List<CastRequest> = emptyList(),
    val photos: Photos? = null,
    val mirror: MirrorState? = null,
    val transfers: List<TransferState> = emptyList(),
    val history: List<HistoryRow> = emptyList(),
    val you: You? = null,
    val textInput: TextInputState? = null,
    val assist: AssistState? = null,
)

@Serializable
data class EventEnvelope(
    val type: String,
    val revision: Long? = null,
    val event: String? = null,
    val data: JsonElement? = null,
    val mirrorId: String? = null,
    val sdp: JsonElement? = null,
    val candidate: JsonElement? = null,
)

@Serializable
data class ProblemInfo(val code: String, val message: String = "", val alternatives: List<String> = emptyList())

@Serializable
data class PlayerOption(
    val id: String,
    val name: String,
    val verified: Boolean = false,
    val default: Boolean = false,
    val note: String? = null,
    /** `ready`, `launchable`, `unreachable`, `uncontrollable` or `missing`; null from an older receiver. */
    val availability: String? = null,
) {
    /** Why this player can't open anything now, or null when it can as far as the TV says. */
    val problem: String? get() = when (availability) {
        "uncontrollable" -> "$name is installed but cannot be controlled."
        "unreachable" -> "$name isn’t answering right now."
        "missing" -> "$name isn’t installed on this TV."
        else -> null
    }
}

@Serializable
data class Candidate(
    val media: Media,
    val startTime: Double? = null,
    val startTimeSource: String? = null,
    val players: List<PlayerOption> = emptyList(),
    val actions: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
)

@Serializable
data class ResolveResponse(
    /** Null when there is no candidate: there is nothing to send, and [problem] says why. */
    val previewId: String? = null,
    val candidates: List<Candidate> = emptyList(),
    val ambiguous: Boolean = false,
    val problem: ProblemInfo? = null,
)

@Serializable
data class CommandBody(
    val commandId: String,
    val tvId: String,
    val previewId: String,
    val candidate: Int = 0,
    val action: String,
    val player: String? = null,
    val startTime: Double? = null,
    val rememberPlayer: Boolean = false,
    val private: Boolean = false,
)

@Serializable
data class CommandResult(
    val commandId: String,
    val status: String,
    val itemId: String? = null,
    val requestId: String? = null,
    val revision: Long? = null,
    val detail: Detail? = null,
)

@Serializable
data class InfoResponse(
    val protocol: Int,
    val tvId: String,
    val name: String,
    val version: String? = null,
    val pairing: String = "closed",
    val browserOrigin: String? = null,
    val pin: String,
    /** Owner's link to the signed iOS Shortcut; not used by this app. */
    val shortcutUrl: String? = null,
    /** Always null in version 1: an answer without sign-in never shows what is playing. */
    val artwork: String? = null,
    val androidApk: AndroidApk? = null,
    val airplay: AirPlayInfo? = null,
    /** What this receiver can do beyond protocol 1's basics; `mirror` is null on older receivers. */
    val capabilities: TvCapabilities = TvCapabilities(),
)

@Serializable
data class TvCapabilities(
    val mirror: MirrorCapabilities? = null,
    /** There at all: the receiver has the assistant's routes. It says nothing about the assistant itself, or who may use it. */
    val assist: JsonObject? = null,
)

@Serializable
data class MirrorCapabilities(val audio: Boolean = false, val videoCodecs: List<String> = emptyList(), val stats: Boolean = false, val soundAhead: Boolean = false)

@Serializable
data class AndroidApk(
    val version: String,
    val sha256: String,
    val size: Long,
    val url: String,
    val signerSha256: String? = null,
    val minAndroid: Int? = null,
    val `package`: String? = null,
)

@Serializable
data class AirPlayInfo(val enabled: Boolean = false, val reachable: Boolean = false, val name: String? = null)

@Serializable
data class PairStartBody(
    val deviceName: String,
    val platform: String = "android",
    val code: String? = null,
    val offer: String? = null,
    val clientNonce: String,
)

@Serializable
data class PairStartResponse(val pairingId: String, val confirmCode: String, val expiresAt: String)

@Serializable
data class PairPollResponse(val state: String, val deviceId: String? = null, val token: String? = null)

@Serializable
data class ErrorBody(val code: String, val message: String = "")

@Serializable
data class ErrorEnvelope(val ok: Boolean = false, val error: ErrorBody)

@Serializable
data class TransferCreated(val transferId: String, val chunk: Long)

@Serializable
data class MirrorCreated(
    val mirrorId: String,
    val ice: List<JsonElement> = emptyList(),
    /** The TV plays the phone's sound in this session. */
    val audio: Boolean = false,
)

/** `GET /api/v1/mirror/{id}/stats`: seconds and bits per second; null is not measured. */
@Serializable
data class MirrorTvStats(
    val connection: String? = null,
    val since: Double? = null,
    val video: MirrorTvVideo? = null,
    val audio: MirrorTvAudio? = null,
)

@Serializable
data class MirrorTvVideo(
    val codec: String? = null,
    val decoder: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val receivedFps: Double? = null,
    val decodedFps: Double? = null,
    val presentedFps: Double? = null,
    val bitrate: Double? = null,
    val packetsLost: Long? = null,
    val jitter: Double? = null,
    val dropped: Long? = null,
    val pending: Long? = null,
    val longestStall: Double? = null,
    val renderer: MirrorTvRenderer? = null,
)

@Serializable
data class MirrorTvRenderer(val backpressure: Boolean? = null, val restarts: Int? = null)

@Serializable
data class MirrorTvAudio(val state: String? = null, val codec: String? = null, val drift: Double? = null)

@Serializable
data class ImmichAlbumSummary(val id: String, val title: String, val count: Int = 0, val thumb: String? = null)

@Serializable
data class ImmichAlbumDetail(val album: Album, val items: List<PhotoItem> = emptyList())

/** `GET /api/v1/history`: only this phone's rows. Device snapshots never carry history. */
@Serializable
data class HistoryResponse(val enabled: Boolean = false, val items: List<HistoryRow> = emptyList())

/** `409 stale_revision`: the latest queue this caller may see, at the top level next to `error`. */
@Serializable
data class StaleRevision(val error: ErrorBody, val queue: Queue, val revision: Long)

/** Statuses are distinct results and are never merged (CONTRACT §5). */
object Status {
    const val QUEUED = "queued"
    const val AWAITING = "awaiting_approval"
    const val OPENING = "opening"
    const val READY = "ready"
    const val PLAYING = "playing"
    const val PAUSED = "paused"
    const val ENDED = "ended"
    const val DECLINED = "declined"
    const val EXPIRED = "expired"
    const val CANCELED = "canceled"
    const val FAILED = "failed"

    val terminal = setOf(ENDED, DECLINED, EXPIRED, CANCELED, FAILED)
}
