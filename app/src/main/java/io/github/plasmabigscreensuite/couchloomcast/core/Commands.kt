package io.github.plasmabigscreensuite.couchloomcast.core

import java.util.UUID

/**
 * A command the phone made. The command_id is created once, when the person confirms on P08,
 * and reused for every retry of that same intent; the receiver deduplicates on it.
 */
data class OutgoingCommand(
    val body: CommandBody,
    val tvName: String,
    val title: String,
    val artwork: String? = null,
    val phase: Phase = Phase.SENDING,
    val result: CommandResult? = null,
    /** Names of the candidate's players by id, to say which app the TV means. */
    val players: Map<String, String> = emptyMap(),
    /** The TV was asked for a while and never said how this ended. Any later word from it clears this. */
    val unconfirmed: Boolean = false,
    /** It went out before and may have reached the TV then. */
    val resent: Boolean = false,
) {
    enum class Phase {
        /** Request written, no answer yet. */
        SENDING,
        /** The connection dropped before an answer: it may or may not have reached the TV. */
        UNCERTAIN,
        /** The TV has it; [result] is the TV's outcome. */
        CONFIRMED,
        /**
         * The TV doesn't know it. Most likely it never arrived, but the TV also answers so about a cast from
         * before this phone was paired again and about very old ones: the person decides whether to send it again.
         */
        NOT_RECEIVED,
        /** The TV refused it (permission, conflict, invalid). */
        REJECTED,
    }

    val commandId: String get() = body.commandId
    /** The app the TV uses for this, by name. One the TV reports but never named isn't called by the asked one's name. */
    val playerName: String get() = players[result?.detail?.player ?: body.player] ?: result?.detail?.playerName?.ifBlank { null } ?: "the TV app"
}

object CommandIds {
    fun new(): String = UUID.randomUUID().toString()
}

/** What the app should do after looking up an uncertain command on reconnect. */
sealed interface Reconciliation {
    data class Known(val result: CommandResult) : Reconciliation
    /** The TV doesn't know it. Say so and wait for the person. */
    data object AskBeforeResend : Reconciliation
    /** The connected TV is not the one the command was for: never send it elsewhere silently. */
    data class WrongTv(val connectedTvId: String) : Reconciliation
    /** Could not ask; stay uncertain and offer Try again. */
    data object StillUncertain : Reconciliation
}

sealed interface LookupOutcome {
    data class Found(val result: CommandResult) : LookupOutcome
    data object NotFound : LookupOutcome
    data object Unreachable : LookupOutcome
}

object CommandReconciler {
    fun reconcile(cmd: OutgoingCommand, connectedTvId: String?, lookup: LookupOutcome): Reconciliation {
        if (connectedTvId != null && connectedTvId != cmd.body.tvId) return Reconciliation.WrongTv(connectedTvId)
        return when (lookup) {
            is LookupOutcome.Found ->
                if (lookup.result.commandId == cmd.commandId) Reconciliation.Known(lookup.result) else Reconciliation.StillUncertain
            LookupOutcome.NotFound -> Reconciliation.AskBeforeResend
            LookupOutcome.Unreachable -> Reconciliation.StillUncertain
        }
    }

    /** What a lookup means for [cmd]. A command the TV has taken stays taken, whatever a later lookup fails with. */
    fun apply(cmd: OutgoingCommand, r: Reconciliation): OutgoingCommand = when {
        r is Reconciliation.Known -> adopt(cmd, r.result, inOrder = r.result.revision == null)
        cmd.phase == OutgoingCommand.Phase.CONFIRMED -> cmd
        r == Reconciliation.AskBeforeResend -> cmd.copy(phase = OutgoingCommand.Phase.NOT_RECEIVED)
        else -> cmd.copy(phase = OutgoingCommand.Phase.UNCERTAIN)
    }

    /**
     * The TV's answer to sending the command. It only says how far the TV had got when it answered, and the
     * events about what followed can arrive first: they win.
     */
    fun onAnswer(cmd: OutgoingCommand, result: CommandResult): OutgoingCommand = adopt(cmd, result, inOrder = false)

    /**
     * The TV refused the command with [code]. Sent again, `conflict` means the id was used already and `expired`
     * that the TV no longer has the preview: neither says that it did not open the first time, so it is in doubt
     * and not offered again.
     */
    fun onRefusal(cmd: OutgoingCommand, code: String, message: String): OutgoingCommand = when {
        cmd.resent && cmd.phase == OutgoingCommand.Phase.CONFIRMED -> cmd
        cmd.resent && code in setOf("conflict", "expired") -> cmd.copy(phase = OutgoingCommand.Phase.CONFIRMED, unconfirmed = true)
        else -> cmd.copy(phase = OutgoingCommand.Phase.REJECTED, result = CommandResult(cmd.commandId, Status.FAILED, detail = Detail(code, message)))
    }

    /** Takes [result] unless an event from a later revision already said more ([inOrder]: it is known to be newer). */
    private fun adopt(cmd: OutgoingCommand, result: CommandResult, inOrder: Boolean): OutgoingCommand {
        val known = cmd.result?.takeIf { cmd.phase == OutgoingCommand.Phase.CONFIRMED && it.revision != null }
        if (!inOrder && known != null && (result.revision ?: -1) < known.revision!!) {
            return cmd.copy(result = known.copy(itemId = known.itemId ?: result.itemId, requestId = known.requestId ?: result.requestId))
        }
        val same = cmd.result?.status == result.status && cmd.result.detail == result.detail
        return cmd.copy(phase = OutgoingCommand.Phase.CONFIRMED, result = result, unconfirmed = cmd.unconfirmed && same)
    }

    /** Revisions count within one connection; after a reconnect whatever the TV says next is newer. */
    fun newConnection(cmd: OutgoingCommand): OutgoingCommand = cmd.copy(result = cmd.result?.copy(revision = null))

    /** Only a command the TV says it doesn't know may be sent again, under its id, and only by the person, to the same TV. */
    fun mayResend(cmd: OutgoingCommand, connectedTvId: String?): Boolean =
        cmd.phase == OutgoingCommand.Phase.NOT_RECEIVED && connectedTvId == cmd.body.tvId

    /** Folds a `command` event into the journal entry with the same id. */
    fun onEvent(cmd: OutgoingCommand, commandId: String, status: String, detail: Detail?, revision: Long? = null): OutgoingCommand {
        if (commandId != cmd.commandId) return cmd
        val base = cmd.result ?: CommandResult(commandId = commandId, status = status)
        return cmd.copy(phase = OutgoingCommand.Phase.CONFIRMED, result = base.copy(status = status, detail = detail, revision = revision), unconfirmed = false)
    }
}

/** Labels follow the sender's real permission and what the receiver offers for this candidate. */
object ActionLabels {
    data class Primary(val action: String, val label: String)

    fun primary(candidateActions: List<String>, interrupt: String): Primary? {
        val canPlay = "play_now" in candidateActions && interrupt == "play_now"
        val canAsk = "ask" in candidateActions && interrupt in setOf("ask", "play_now")
        return when {
            interrupt == "block" -> null
            canPlay -> Primary("play_now", "Play now")
            canAsk -> Primary("ask", "Ask on TV")
            else -> null
        }
    }

    fun canQueue(candidateActions: List<String>, interrupt: String): Boolean =
        interrupt != "block" && "queue" in candidateActions
}
