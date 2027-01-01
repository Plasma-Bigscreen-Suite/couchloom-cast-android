package io.github.plasmabigscreensuite.couchloomcast.app

import io.github.plasmabigscreensuite.couchloomcast.core.CastProgress
import io.github.plasmabigscreensuite.couchloomcast.core.CastStage
import io.github.plasmabigscreensuite.couchloomcast.core.HistoryRow
import io.github.plasmabigscreensuite.couchloomcast.core.ImmichAlbumSummary
import io.github.plasmabigscreensuite.couchloomcast.core.Media
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorDetails
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorTvStats
import io.github.plasmabigscreensuite.couchloomcast.core.MediaApp
import io.github.plasmabigscreensuite.couchloomcast.core.QuickShare
import io.github.plasmabigscreensuite.couchloomcast.core.OutgoingCommand
import io.github.plasmabigscreensuite.couchloomcast.core.PairingState
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.core.PhotoItem
import io.github.plasmabigscreensuite.couchloomcast.core.QueueView
import io.github.plasmabigscreensuite.couchloomcast.core.ResolveResponse
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.core.SharedLink
import io.github.plasmabigscreensuite.couchloomcast.core.Snapshot
import io.github.plasmabigscreensuite.couchloomcast.store.PairedTv
import io.github.plasmabigscreensuite.couchloomcast.store.Settings

sealed interface Connection {
    data object None : Connection
    data object Connecting : Connection
    data object Online : Connection
    data class Offline(val reason: String) : Connection
    /** The TV presented a key other than the pinned one. Nothing is sent until the person re-pairs. */
    data object IdentityChanged : Connection
    /** The TV removed this phone. */
    data object Revoked : Connection
}

/** P08: what will happen, before anything is sent. */
data class PreviewUi(
    val tvId: String,
    val tvName: String,
    val link: SharedLink? = null,
    val inputLabel: String? = null,
    val loading: Boolean = true,
    val resolve: ResolveResponse? = null,
    val candidate: Int = 0,
    val player: String? = null,
    val startTimeOn: Boolean = true,
    val rememberPlayer: Boolean = false,
    val error: String? = null,
    val sending: Boolean = false,
    /** Created once per intent; every retry of this preview uses it. */
    val commandId: String,
    /** The person picked one of the choices the TV offered with its problem. */
    val choiceMade: Boolean = false,
)

/** Quick share: a shared link on its way to the TV, shown on the share sheet. */
data class QuickShareUi(
    val phase: Phase,
    /** What was shared, for trying again. */
    val share: PendingShare.Links? = null,
    /** The TV of the direct-share target the person tapped, if any. */
    val shortcutTvId: String? = null,
    val tvId: String? = null,
    val tvName: String? = null,
    /** Why the full app takes over ([Phase.REVIEW]). */
    val reason: QuickShare.Reason? = null,
    /** On review: the preview is already resolved, so the app opens it rather than taking the share again. */
    val opensPreview: Boolean = false,
    val commandId: String? = null,
    val media: Media? = null,
    /** A refusal, a failure, or why Undo couldn't work. */
    val message: String? = null,
    /** The files that came along ([Phase.CHOOSE], [Phase.PICTURE_ONLY]); sent only when the person says so. */
    val files: PendingShare.Files? = null,
    /** The app that gave only a picture ([Phase.PICTURE_ONLY]). */
    val app: MediaApp? = null,
) {
    enum class Phase {
        /** The link or the files: the person decides. */
        CHOOSE,
        /** A media app shared a picture and no link. */
        PICTURE_ONLY,
        CONNECTING, CHECKING, SENDING,
        /** The command went out; how it goes is in the command itself ([CastProgress]). */
        SENT,
        REVIEW, REFUSED,
        /** The TV didn't answer; nothing was sent. */
        OFFLINE,
        /** The TV can't open it; nothing was sent. */
        BLOCKED,
        UNDOING, UNDONE, STOPPED, CANT_UNDO,
    }

    val url: String get() = share?.chosen?.url ?: ""
}

data class TransferUi(
    val tvId: String,
    val item: SharedItem,
    val name: String,
    val size: Long,
    val sent: Long = 0,
    val phase: Phase = Phase.PREPARING,
    val transferId: String? = null,
    val message: String? = null,
) {
    enum class Phase { PREPARING, SENDING, VALIDATING, READY, FAILED, CANCELED }
    val percent: Int get() = if (size <= 0) 0 else ((sent * 100) / size).toInt().coerceIn(0, 100)
}

data class ImmichUi(
    val albums: List<ImmichAlbumSummary> = emptyList(),
    val albumId: String? = null,
    val albumTitle: String = "",
    val items: List<PhotoItem> = emptyList(),
    val selected: Set<String> = emptySet(),
    val live: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
)

data class MirrorUi(
    val phase: Phase = Phase.IDLE,
    val message: String? = null,
    val mirrorId: String? = null,
    /** Live, but the TV shows something else: nobody sees the screen, and nothing is captured. */
    val waiting: Boolean = false,
    /** What the running session's quality came to on this phone and TV. */
    val quality: String? = null,
    /** Someone is looking at the connection details: only then are they gathered. */
    val detailsOpen: Boolean = false,
    val details: List<MirrorDetails.Section> = emptyList(),
    val tvStats: MirrorTvStats? = null,
) {
    enum class Phase { IDLE, AWAITING_CONSENT, CONNECTING, LIVE, FAILED, STOPPED }
}

/**
 * Audio while mirroring. [tvPlays] is the answer of TV [tvId]; [included] says whether the running
 * session carries audio (null: no session) and [note] why it doesn't.
 */
data class MirrorAudioUi(val tvId: String? = null, val tvPlays: Boolean? = null, val included: Boolean? = null, val note: String? = null)

/** This phone's own cast history, read with `GET /api/v1/history` (device snapshots never carry it). */
data class HistoryUi(val enabled: Boolean = true, val items: List<HistoryRow> = emptyList(), val loaded: Boolean = false)

data class AppUi(
    val tvs: List<PairedTv> = emptyList(),
    val activeTvId: String? = null,
    val connection: Connection = Connection.None,
    val snapshot: Snapshot? = null,
    val queue: QueueView? = null,
    val pairing: PairingState = PairingState.Idle(),
    val pendingShare: PendingShare? = null,
    val preview: PreviewUi? = null,
    val commands: List<OutgoingCommand> = emptyList(),
    val transfer: TransferUi? = null,
    val immich: ImmichUi = ImmichUi(),
    val mirror: MirrorUi = MirrorUi(),
    val mirrorAudio: MirrorAudioUi = MirrorAudioUi(),
    val history: HistoryUi = HistoryUi(),
    val notice: String? = null,
    val quick: QuickShareUi? = null,
    val settings: Settings.Values = Settings.Values(),
) {
    val activeTv: PairedTv? get() = tvs.firstOrNull { it.tvId == activeTvId }
    /** Whether the active TV plays phone audio while mirroring; null until it said so. */
    val tvPlaysAudio: Boolean? get() = mirrorAudio.tvPlays.takeIf { mirrorAudio.tvId == activeTvId }
    fun command(id: String?): OutgoingCommand? = commands.lastOrNull { it.commandId == id }
    /** How far the quick share's cast has got, once it was sent. */
    val quickStage: CastStage? get() = command(quick?.commandId)?.let(CastProgress::stage)
    val uncertain: OutgoingCommand? get() = commands.lastOrNull {
        it.phase == OutgoingCommand.Phase.UNCERTAIN || it.phase == OutgoingCommand.Phase.NOT_RECEIVED
    }
}
