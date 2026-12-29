package io.github.plasmabigscreensuite.couchloomcast.testing

import io.github.plasmabigscreensuite.couchloomcast.core.CommandBody
import io.github.plasmabigscreensuite.couchloomcast.core.CommandResult
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.HistoryResponse
import io.github.plasmabigscreensuite.couchloomcast.core.ImmichAlbumDetail
import io.github.plasmabigscreensuite.couchloomcast.core.ImmichAlbumSummary
import io.github.plasmabigscreensuite.couchloomcast.core.InfoResponse
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorCreated
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorTvStats
import io.github.plasmabigscreensuite.couchloomcast.core.PairPollResponse
import io.github.plasmabigscreensuite.couchloomcast.core.PairStartBody
import io.github.plasmabigscreensuite.couchloomcast.core.PairStartResponse
import io.github.plasmabigscreensuite.couchloomcast.core.ResolveResponse
import io.github.plasmabigscreensuite.couchloomcast.core.Snapshot
import io.github.plasmabigscreensuite.couchloomcast.core.TransferCreated
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import io.github.plasmabigscreensuite.couchloomcast.net.ApiException
import io.github.plasmabigscreensuite.couchloomcast.net.MirrorOptions
import io.github.plasmabigscreensuite.couchloomcast.net.ReceiverApi
import io.github.plasmabigscreensuite.couchloomcast.net.StreamMessage
import io.github.plasmabigscreensuite.couchloomcast.voice.AssistStatus
import io.github.plasmabigscreensuite.couchloomcast.voice.VoiceSocket
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import java.util.concurrent.CopyOnWriteArrayList

/** A socket that records what the app sends (mirror signalling). */
class FakeSocket(var accept: Boolean = true) : WebSocket {
    val sent = CopyOnWriteArrayList<String>()
    override fun request(): Request = Request.Builder().url("https://127.0.0.1/api/v1/events").build()
    override fun queueSize() = 0L
    override fun send(text: String): Boolean { sent += text; return accept }
    override fun send(bytes: ByteString) = accept
    override fun close(code: Int, reason: String?) = true
    override fun cancel() {}
}

/** The snapshot a paired phone gets (`responses/snapshot-device.json`). */
fun deviceSnapshot(): Snapshot = WireJson.decodeFromJsonElement(Fixtures.response("snapshot-device.json"))

fun apiError(code: String, http: Int = 400, body: JsonObject? = null) = ApiException(code, "error $code", http, body)

/**
 * A scriptable receiver for component tests of the controller. Every call is recorded in [calls]
 * ("name arg arg"); [fail] makes a call throw; the `on…` handlers give the answers. The events flow
 * emits the socket, [snapshot], then whatever is sent to [stream] until [drop] ends it.
 */
class FakeReceiverApi(var snapshot: Snapshot = deviceSnapshot()) : ReceiverApi {
    val calls = CopyOnWriteArrayList<String>()
    val fail = HashMap<String, () -> Throwable>()
    val socket = FakeSocket()
    var opens = 0
    private var stream = Channel<Any>(Channel.UNLIMITED)
    private object End

    /** Messages for the open events socket. */
    fun emit(m: StreamMessage) { stream.trySend(m) }
    /** Ends the current events socket (the TV went away). */
    fun drop() { stream.trySend(End) }

    var onEvents: () -> Flow<StreamMessage> = {
        val ch = Channel<Any>(Channel.UNLIMITED).also { stream = it }
        flow {
            emit(StreamMessage.Opened(socket))
            emit(StreamMessage.SnapshotMsg(snapshot))
            for (m in ch) { if (m === End) break; emit(m as StreamMessage) }
        }
    }

    /** An older receiver, unless a test names capabilities. */
    var onInfo: () -> InfoResponse = { WireJson.decodeFromJsonElement(Fixtures.olderInfo()) }
    var onPairStart: (PairStartBody) -> PairStartResponse = { PairStartResponse("p-1", "7KQ4-MXD2", "2026-12-21T20:47:00Z") }
    var onPairPoll: (String) -> PairPollResponse = { PairPollResponse("approved", "d-1", "tok-1") }
    var onResolve: (JsonObject) -> ResolveResponse = { WireJson.decodeFromJsonElement(Fixtures.response("resolve.json")) }
    var onCommand: (CommandBody) -> CommandResult = { CommandResult(it.commandId, "playing", itemId = "i-1") }
    var onCommandStatus: (String) -> CommandResult = { CommandResult(it, "playing") }
    var onCommandShow: (String) -> CommandResult = { CommandResult(it, "playing") }
    var onHistory: () -> HistoryResponse = { WireJson.decodeFromJsonElement(Fixtures.response("history.json")) }
    var onAlbums: () -> List<ImmichAlbumSummary> = {
        Fixtures.response("immich-albums.json").jsonObject["albums"]!!.let { WireJson.decodeFromJsonElement(it) }
    }
    var onAlbum: (String) -> ImmichAlbumDetail = { WireJson.decodeFromJsonElement(Fixtures.response("immich-album.json")) }
    var onTransferCreate: () -> TransferCreated = { TransferCreated("t-1", 65536) }
    var onMirrorStart: () -> MirrorCreated = { MirrorCreated("m-1") }
    var onMirrorStats: () -> MirrorTvStats = { throw apiError("not_found", 404) }
    var onAssist: () -> AssistStatus = { WireJson.decodeFromJsonElement(Fixtures.response("assist-status.json")) }
    /** The session sockets the app opened, first to last. */
    val voice = CopyOnWriteArrayList<FakeVoiceSocket>()
    var onQueueMove: () -> JsonElement = { JsonNull }

    private fun rec(name: String, vararg args: Any?) {
        calls += (listOf(name) + args.map { it.toString() }).joinToString(" ")
        fail[name]?.let { throw it() }
    }

    fun called(prefix: String) = calls.any { it == prefix || it.startsWith("$prefix ") }

    override suspend fun info(): InfoResponse { rec("info"); return onInfo() }
    override suspend fun pairStart(b: PairStartBody): PairStartResponse { rec("pairStart", b.code, b.offer); return onPairStart(b) }
    override suspend fun pairPoll(id: String): PairPollResponse { rec("pairPoll", id); return onPairPoll(id) }
    override suspend fun pairCancel(id: String) = rec("pairCancel", id)
    override suspend fun setPrivate(private: Boolean) = rec("setPrivate", private)
    override suspend fun state(): Snapshot { rec("state"); return snapshot }
    override fun events(): Flow<StreamMessage> { opens++; calls += "events"; return onEvents() }
    override suspend fun resolve(input: JsonObject): ResolveResponse { rec("resolve", input); return onResolve(input) }
    override suspend fun command(b: CommandBody): CommandResult { rec("command", b.commandId, b.action); return onCommand(b) }
    override suspend fun commandStatus(id: String): CommandResult { rec("commandStatus", id); return onCommandStatus(id) }
    override suspend fun commandCancel(id: String) = rec("commandCancel", id)
    override suspend fun commandToQueue(id: String): CommandResult { rec("commandToQueue", id); return CommandResult(id, "queued") }
    override suspend fun commandShow(id: String): CommandResult { rec("commandShow", id); return onCommandShow(id) }
    override suspend fun queueMove(itemId: String, before: String?, baseRevision: Long): JsonElement {
        rec("queueMove", itemId, before, baseRevision); return onQueueMove()
    }
    override suspend fun queueRemove(itemId: String) = rec("queueRemove", itemId)
    override suspend fun queueRetry(itemId: String) = rec("queueRetry", itemId)
    override suspend fun control(commandId: String, action: String, itemId: String, value: Double?) = rec("control", action, itemId, value)
    override suspend fun remoteKey(key: String) = rec("remoteKey", key)
    override suspend fun remoteText(text: String) = rec("remoteText", text)
    override suspend fun power(on: Boolean) = rec("power", on)
    override suspend fun photos(action: String, index: Int?, options: JsonObject?) = rec("photos", action, index)
    override suspend fun immichAlbums(): List<ImmichAlbumSummary> { rec("immichAlbums"); return onAlbums() }
    override suspend fun immichAlbum(id: String): ImmichAlbumDetail { rec("immichAlbum", id); return onAlbum(id) }
    override suspend fun transferCreate(name: String, size: Long, mime: String): TransferCreated {
        rec("transferCreate", name, size, mime); return onTransferCreate()
    }
    override suspend fun transferPut(id: String, offset: Long, bytes: ByteArray, len: Int) = rec("transferPut", id, offset, len)
    override suspend fun transferDelete(id: String) = rec("transferDelete", id)
    override suspend fun mirrorStart(commandId: String, options: MirrorOptions?): MirrorCreated {
        rec("mirrorStart", *listOfNotNull<Any>(options?.profile, options?.audio, options?.soundAhead).toTypedArray()); return onMirrorStart()
    }
    override suspend fun mirrorStats(id: String): MirrorTvStats { rec("mirrorStats", id); return onMirrorStats() }
    override suspend fun mirrorStop(id: String) = rec("mirrorStop", id)
    override suspend fun history(): HistoryResponse { rec("history"); return onHistory() }
    override suspend fun historyDelete(id: String) = rec("historyDelete", id)
    override suspend fun historyClear() = rec("historyClear")
    override suspend fun assist(): AssistStatus { rec("assist"); return onAssist() }
    override fun assistSession(listener: VoiceSocket.Listener): VoiceSocket { calls += "assistSession"; return FakeVoiceSocket(listener).also { voice += it } }
}
