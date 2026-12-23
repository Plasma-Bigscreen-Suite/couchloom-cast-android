package io.github.plasmabigscreensuite.couchloomcast.core

/**
 * How far a cast has got, as the TV reports it. Only [success] stages say that something is on the TV;
 * the TV taking a command is not one of them, because it opens the app afterwards.
 */
enum class CastStage(
    /** Something more is expected from the TV. */
    val pending: Boolean = false,
    val success: Boolean = false,
) {
    SENDING(pending = true),
    /** The TV may have this cast: it is being asked. */
    CHECKING(pending = true),
    AWAITING(pending = true),
    RESOLVING(pending = true),
    OPENING(pending = true),
    SEARCHING(pending = true),
    QUEUED(success = true),
    READY(success = true),
    PLAYING(success = true),
    PAUSED(success = true),
    /** It plays, but its app could not be shown. */
    PARTIAL,
    ENDED, DECLINED, EXPIRED, CANCELED, FAILED,
    /** The TV doesn't know it: most likely it never arrived. It may be sent again under its id. */
    NOT_RECEIVED,
    /** The TV never said how it ended, or says it can't tell. It may have worked, so it is not sent again. */
    UNCONFIRMED,
}

object CastProgress {
    fun stage(cmd: OutgoingCommand): CastStage {
        val r = cmd.result
        return when {
            cmd.unconfirmed -> CastStage.UNCONFIRMED
            cmd.phase == OutgoingCommand.Phase.SENDING -> CastStage.SENDING
            cmd.phase == OutgoingCommand.Phase.UNCERTAIN -> CastStage.CHECKING
            cmd.phase == OutgoingCommand.Phase.NOT_RECEIVED -> CastStage.NOT_RECEIVED
            cmd.phase == OutgoingCommand.Phase.REJECTED || r == null -> CastStage.FAILED
            r.detail?.partial != null && r.status in setOf(Status.PLAYING, Status.PAUSED, Status.READY) -> CastStage.PARTIAL
            else -> of(r.status, r.detail)
        }
    }

    private fun of(status: String, detail: Detail?): CastStage = when (status) {
        Status.QUEUED -> CastStage.QUEUED
        Status.AWAITING -> CastStage.AWAITING
        Status.READY -> CastStage.READY
        Status.PLAYING -> CastStage.PLAYING
        Status.PAUSED -> CastStage.PAUSED
        Status.ENDED -> CastStage.ENDED
        Status.DECLINED -> CastStage.DECLINED
        Status.EXPIRED -> CastStage.EXPIRED
        Status.CANCELED -> CastStage.CANCELED
        Status.FAILED -> CastStage.FAILED
        // `opening`, and any status a newer TV may add: never taken for success.
        else -> when {
            // The TV has waited for its app and could not see the item open.
            detail?.code == "uncertain" -> CastStage.UNCONFIRMED
            detail?.phase == "resolving" -> CastStage.RESOLVING
            detail?.phase == "searching" -> CastStage.SEARCHING
            else -> CastStage.OPENING
        }
    }

    /** The stage in a few words, for the sheet's and the status screen's heading. */
    fun headline(cmd: OutgoingCommand): String {
        val tv = cmd.tvName
        val player = cmd.playerName
        val detail = cmd.result?.detail
        return when (stage(cmd)) {
            CastStage.SENDING -> "Sending to $tv…"
            CastStage.CHECKING -> "Checking with $tv…"
            CastStage.AWAITING -> if (detail?.code == "choose_match") "Choose the right title on the TV." else "Waiting for approval on the TV."
            CastStage.RESOLVING -> "Finding it on $tv…"
            CastStage.OPENING -> "Opening in $player…"
            CastStage.SEARCHING -> "Searching in $player…"
            CastStage.QUEUED -> "Added to the queue on $tv."
            CastStage.READY -> when (detail?.shown) { "search" -> "Searching in $player."; "app" -> "Opened $player."; else -> "Opened in $player." }
            CastStage.PLAYING -> "Playing in $player."
            CastStage.PAUSED -> "Paused in $player."
            CastStage.PARTIAL -> "Partly opened on $tv"
            CastStage.ENDED -> "Finished on $tv."
            CastStage.DECLINED -> "Declined on $tv."
            CastStage.EXPIRED -> "Nobody answered on $tv in time."
            CastStage.CANCELED -> "Canceled on $tv."
            CastStage.FAILED -> "Couldn’t open on $tv"
            CastStage.NOT_RECEIVED -> "$tv doesn’t have this cast"
            CastStage.UNCONFIRMED -> "$tv hasn’t confirmed this"
        }
    }

    /** What to know about the stage beyond its [headline], or null. */
    fun note(cmd: OutgoingCommand): String? {
        val detail = cmd.result?.detail
        return when (stage(cmd)) {
            CastStage.QUEUED -> detail?.message?.ifBlank { null }
            CastStage.CHECKING -> "It may already be there, so it isn’t sent again."
            CastStage.SEARCHING -> "Pick the right result on the TV."
            CastStage.READY -> "Pick the right result on the TV.".takeIf { detail?.shown == "search" }
            CastStage.PARTIAL -> detail!!.partial!!.message.ifBlank { "It is playing, but ${cmd.playerName} could not open." }
            CastStage.FAILED -> detail?.message?.ifBlank { null } ?: "${cmd.playerName.replaceFirstChar(Char::uppercase)} couldn’t open this."
            CastStage.NOT_RECEIVED -> "It probably never arrived. You can send it again: the TV won’t open it twice."
            CastStage.UNCONFIRMED -> "Look at the TV before you send it again: it may have opened."
            else -> null
        }
    }

    /** True when only the app's screen is missing and the TV can try to open it again, without playing anything twice. */
    fun canShow(cmd: OutgoingCommand): Boolean = stage(cmd) == CastStage.PARTIAL && cmd.result?.detail?.partial?.retry == "show"
}
