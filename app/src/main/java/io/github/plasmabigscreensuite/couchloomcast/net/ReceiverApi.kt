package io.github.plasmabigscreensuite.couchloomcast.net

import io.github.plasmabigscreensuite.couchloomcast.core.CommandBody
import io.github.plasmabigscreensuite.couchloomcast.core.CommandResult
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
import io.github.plasmabigscreensuite.couchloomcast.voice.AssistStatus
import io.github.plasmabigscreensuite.couchloomcast.voice.VoiceSocket
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** What the phone tells a TV about a mirror it starts. [soundAhead]: only for a TV whose capabilities take it. */
data class MirrorOptions(val profile: String, val audio: Boolean, val soundAhead: Double? = null)

/**
 * What the app asks of one TV (`/api/v1` and the events socket, CONTRACT §10). [CastApi] speaks it
 * over the pinned TLS client; the controller and the uploader only see this interface.
 */
interface ReceiverApi {
    // Pairing
    suspend fun info(): InfoResponse
    suspend fun pairStart(b: PairStartBody): PairStartResponse
    suspend fun pairPoll(id: String): PairPollResponse
    suspend fun pairCancel(id: String)

    // Session and state
    suspend fun setPrivate(private: Boolean)
    suspend fun state(): Snapshot

    /** The events socket: the snapshot first, then ordered events; the flow ends when the socket closes. */
    fun events(): Flow<StreamMessage>

    // Media and commands
    suspend fun resolve(input: JsonObject): ResolveResponse
    suspend fun command(b: CommandBody): CommandResult
    suspend fun commandStatus(id: String): CommandResult
    suspend fun commandCancel(id: String)
    suspend fun commandToQueue(id: String): CommandResult
    /** Opens the app's screen again for a cast that plays without it; it never starts another playback. */
    suspend fun commandShow(id: String): CommandResult

    // Queue
    suspend fun queueMove(itemId: String, before: String?, baseRevision: Long): JsonElement
    suspend fun queueRemove(itemId: String)
    suspend fun queueRetry(itemId: String)

    // Control and remote
    suspend fun control(commandId: String, action: String, itemId: String, value: Double? = null)
    suspend fun remoteKey(key: String)
    suspend fun remoteText(text: String)
    suspend fun power(on: Boolean)

    // Photos
    suspend fun photos(action: String, index: Int? = null, options: JsonObject? = null)
    suspend fun immichAlbums(): List<ImmichAlbumSummary>
    suspend fun immichAlbum(id: String): ImmichAlbumDetail

    // Transfers
    suspend fun transferCreate(name: String, size: Long, mime: String): TransferCreated
    suspend fun transferPut(id: String, offset: Long, bytes: ByteArray, len: Int)
    suspend fun transferDelete(id: String)

    // Mirror
    /** [options] only for a receiver with `capabilities.mirror`: older ones refuse a body they don't know. */
    suspend fun mirrorStart(commandId: String, options: MirrorOptions? = null): MirrorCreated
    /** The TV's side of a running mirror; a receiver without it answers `not_found`. */
    suspend fun mirrorStats(id: String): MirrorTvStats
    suspend fun mirrorStop(id: String)

    // History
    suspend fun history(): HistoryResponse
    suspend fun historyDelete(id: String)
    suspend fun historyClear()

    // Assistant: only for a receiver with `capabilities.assist`
    suspend fun assist(): AssistStatus
    /** Opens the socket of one turn; what happens on it goes to [listener]. */
    fun assistSession(listener: VoiceSocket.Listener): VoiceSocket
}
