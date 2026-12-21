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
) {
    enum class Phase {
        /** Request written, no answer yet. */
        SENDING,
        /** The connection dropped before an answer: it may or may not have reached the TV. */
        UNCERTAIN,
        /** The TV has it; [result] is the TV's outcome. */
        CONFIRMED,
        /** Reconciled as never received: the person decides whether to send it again. */
        NOT_RECEIVED,
        /** The TV refused it (permission, conflict, invalid). */
        REJECTED,
    }

    val commandId: String get() = body.commandId
}

object CommandIds {
    fun new(): String = UUID.randomUUID().toString()
}

/** What the app should do after looking up an uncertain command on reconnect. */
sealed interface Reconciliation {
    data class Known(val result: CommandResult) : Reconciliation
    /** The TV never saw it. Show P22 with "Not sent" and wait for the person. */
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

    fun apply(cmd: OutgoingCommand, r: Reconciliation): OutgoingCommand = when (r) {
        is Reconciliation.Known -> cmd.copy(phase = OutgoingCommand.Phase.CONFIRMED, result = r.result)
        Reconciliation.AskBeforeResend -> cmd.copy(phase = OutgoingCommand.Phase.NOT_RECEIVED)
        is Reconciliation.WrongTv, Reconciliation.StillUncertain -> cmd.copy(phase = OutgoingCommand.Phase.UNCERTAIN)
    }

    /** Only a command that is known not to have arrived may be sent again, and only by the person, to the same TV. */
    fun mayResend(cmd: OutgoingCommand, connectedTvId: String?): Boolean =
        cmd.phase == OutgoingCommand.Phase.NOT_RECEIVED && connectedTvId == cmd.body.tvId

    /**
     * Sending the same intent to a different TV is a new command: new id, new tv_id, new preview.
     * Callers must have an explicit choice from the person before calling this.
     */
    fun retarget(cmd: OutgoingCommand, newTvId: String, newTvName: String, newPreviewId: String): OutgoingCommand =
        cmd.copy(
            body = cmd.body.copy(commandId = CommandIds.new(), tvId = newTvId, previewId = newPreviewId),
            tvName = newTvName, phase = OutgoingCommand.Phase.SENDING, result = null,
        )

    /** Folds a `command` event into the journal entry with the same id. */
    fun onEvent(cmd: OutgoingCommand, commandId: String, status: String, detail: Detail?): OutgoingCommand {
        if (commandId != cmd.commandId) return cmd
        val base = cmd.result ?: CommandResult(commandId = commandId, status = status)
        return cmd.copy(phase = OutgoingCommand.Phase.CONFIRMED, result = base.copy(status = status, detail = detail))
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
