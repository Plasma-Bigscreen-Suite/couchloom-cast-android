package io.github.plasmabigscreensuite.couchloomcast.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandReconcilerTest {
    private val tv = "5a1e7c1e-0000-4000-8000-00000000c457"
    private val cmd = OutgoingCommand(
        CommandBody(commandId = "c-1", tvId = tv, previewId = "pv", action = "play_now", startTime = 734.0), "Living Room TV", "Alpine Light",
        phase = OutgoingCommand.Phase.UNCERTAIN,
    )

    @Test fun knownResultIsAdoptedNeverResent() {
        val r = CommandReconciler.reconcile(cmd, tv, LookupOutcome.Found(CommandResult("c-1", Status.PLAYING)))
        val out = CommandReconciler.apply(cmd, r)
        assertEquals(OutgoingCommand.Phase.CONFIRMED, out.phase)
        assertEquals(Status.PLAYING, out.result!!.status)
        assertFalse(CommandReconciler.mayResend(out, tv))
    }

    @Test fun notFoundAsksBeforeResendingWithSameId() {
        val out = CommandReconciler.apply(cmd, CommandReconciler.reconcile(cmd, tv, LookupOutcome.NotFound))
        assertEquals(OutgoingCommand.Phase.NOT_RECEIVED, out.phase)
        assertTrue(CommandReconciler.mayResend(out, tv))
        assertEquals("c-1", out.commandId)
    }

    @Test fun unreachableStaysUncertain() {
        assertEquals(Reconciliation.StillUncertain, CommandReconciler.reconcile(cmd, tv, LookupOutcome.Unreachable))
        assertFalse(CommandReconciler.mayResend(cmd, tv))
    }

    @Test fun otherTvIsNeverTargetedSilently() {
        val other = "5a1e7c1e-0000-4000-8000-0000000000b2"
        val r = CommandReconciler.reconcile(cmd, other, LookupOutcome.NotFound)
        assertTrue(r is Reconciliation.WrongTv)
        val notReceived = cmd.copy(phase = OutgoingCommand.Phase.NOT_RECEIVED)
        assertFalse(CommandReconciler.mayResend(notReceived, other))
    }

    @Test fun mismatchedIdInLookupIsIgnored() {
        assertEquals(Reconciliation.StillUncertain, CommandReconciler.reconcile(cmd, tv, LookupOutcome.Found(CommandResult("c-2", Status.PLAYING))))
    }

    @Test fun eventsFoldDistinctStatuses() {
        var c = cmd.copy(phase = OutgoingCommand.Phase.CONFIRMED, result = CommandResult("c-1", Status.OPENING))
        c = CommandReconciler.onEvent(c, "c-1", Status.READY, Detail("stremio_details", "Choose a source"))
        assertEquals(Status.READY, c.result!!.status)
        c = CommandReconciler.onEvent(c, "c-other", Status.FAILED, null)
        assertEquals(Status.READY, c.result!!.status)
    }

    private val confirmed = cmd.copy(phase = OutgoingCommand.Phase.CONFIRMED)

    @Test fun theAnswerNeverHidesWhatFollowed() {
        // The failure's event overtook the answer to the request that started it.
        val failed = CommandReconciler.onEvent(cmd, "c-1", Status.FAILED, Detail("player_missing", "Not installed"), revision = 8)
        val answer = CommandResult("c-1", Status.OPENING, itemId = "i-1", requestId = "r-1", revision = 7)
        val out = CommandReconciler.onAnswer(failed, answer)
        assertEquals(CommandResult("c-1", Status.FAILED, "i-1", "r-1", 8, Detail("player_missing", "Not installed")), out.result)
        assertEquals(Status.FAILED, CommandReconciler.onAnswer(failed, answer.copy(revision = null)).result!!.status)
        assertEquals("i-1", CommandReconciler.onAnswer(out, answer.copy(itemId = "i-2")).result!!.itemId)
        // In the usual order it is taken.
        assertEquals(answer, CommandReconciler.onAnswer(cmd.copy(phase = OutgoingCommand.Phase.SENDING), answer).result)
        assertEquals(Status.PLAYING, CommandReconciler.onAnswer(failed, CommandResult("c-1", Status.PLAYING, revision = 9)).result!!.status)
    }

    @Test fun aLookupAfterAReconnectIsNews() {
        val was = CommandReconciler.onEvent(cmd, "c-1", Status.OPENING, null, revision = 400)
        val found = Reconciliation.Known(CommandResult("c-1", Status.READY, revision = 3))
        assertEquals("an older answer of the same connection", Status.OPENING, CommandReconciler.apply(was, found).result!!.status)
        assertEquals("the TV restarted and counts anew", Status.READY, CommandReconciler.apply(CommandReconciler.newConnection(was), found).result!!.status)
        assertEquals(cmd, CommandReconciler.newConnection(cmd))
    }

    @Test fun aTakenCommandIsNotForgottenByAFailedLookup() {
        val was = confirmed.copy(result = CommandResult("c-1", Status.OPENING))
        for (r in listOf(Reconciliation.AskBeforeResend, Reconciliation.StillUncertain, Reconciliation.WrongTv("x"))) assertEquals(was, CommandReconciler.apply(was, r))
        assertFalse(CommandReconciler.mayResend(was, tv))
    }

    @Test fun aRefusalOfASecondTryIsNoFailure() {
        val first = cmd.copy(phase = OutgoingCommand.Phase.SENDING)
        val again = first.copy(resent = true)
        for (code in listOf("conflict", "expired")) {
            val refused = CommandReconciler.onRefusal(first, code, "why")
            assertEquals(code, OutgoingCommand.Phase.REJECTED, refused.phase)
            assertEquals(Detail(code, "why"), refused.result!!.detail)
            val doubt = CommandReconciler.onRefusal(again, code, "why")
            assertEquals(code, CastStage.UNCONFIRMED, CastProgress.stage(doubt))
            assertFalse("not offered again", CommandReconciler.mayResend(doubt, tv))
        }
        // Any other refusal is one: the TV looks the id up before anything else.
        assertEquals(OutgoingCommand.Phase.REJECTED, CommandReconciler.onRefusal(again, "unavailable", "gone").phase)
        // An event about it overtook the refusal.
        val playing = CommandReconciler.onEvent(again, "c-1", Status.PLAYING, null)
        assertEquals(playing, CommandReconciler.onRefusal(playing, "conflict", "why"))
    }

    @Test fun onlyNewsEndsTheDoubt() {
        val was = confirmed.copy(result = CommandResult("c-1", Status.OPENING), unconfirmed = true)
        assertTrue(CommandReconciler.apply(was, Reconciliation.Known(CommandResult("c-1", Status.OPENING))).unconfirmed)
        assertFalse(CommandReconciler.apply(was, Reconciliation.Known(CommandResult("c-1", Status.READY))).unconfirmed)
        assertFalse(CommandReconciler.apply(was, Reconciliation.Known(CommandResult("c-1", Status.OPENING, detail = Detail("uncertain")))).unconfirmed)
        assertFalse(CommandReconciler.onEvent(was, "c-1", Status.OPENING, null).unconfirmed)
    }

    @Test fun theAppIsNamedAsTheTvReportsIt() {
        val c = confirmed.copy(body = cmd.body.copy(player = "stremio"), players = mapOf("stremio" to "Stremio TV", "browser" to "Web browser"))
        assertEquals("Stremio TV", c.playerName)
        assertEquals("Web browser", c.copy(result = CommandResult("c-1", Status.OPENING, detail = Detail(player = "browser"))).playerName)
        assertEquals("not the one that was asked for", "the TV app", c.copy(result = CommandResult("c-1", Status.OPENING, detail = Detail(player = "new-app"))).playerName)
        fun reported(player: String?, name: String?) = c.copy(result = CommandResult("c-1", Status.OPENING, detail = Detail(player = player, playerName = name))).playerName
        assertEquals("the TV names it", "New App", reported("new-app", "New App"))
        assertEquals("Web browser", reported("browser", "Browser"))
        assertEquals("the TV app", reported("new-app", " "))
        assertEquals("the TV app", confirmed.playerName)
    }

    @Test fun labelsFollowPermissions() {
        val all = listOf("play_now", "ask", "queue")
        assertEquals("Play now", ActionLabels.primary(all, "play_now")!!.label)
        assertEquals("Ask on TV", ActionLabels.primary(all, "ask")!!.label)
        assertNull(ActionLabels.primary(all, "queue_only"))
        assertTrue(ActionLabels.canQueue(all, "queue_only"))
        assertNull(ActionLabels.primary(all, "block"))
        assertFalse(ActionLabels.canQueue(all, "block"))
        assertEquals("Ask on TV", ActionLabels.primary(listOf("ask", "queue"), "play_now")!!.label) // receiver did not offer play_now
    }
}

class QueueSyncTest {
    private fun item(id: String, can: List<String> = listOf("move", "remove")) = QueueItem(id, media = Media("youtube_video", title = id), can = can)
    private val server = listOf(item("violet"), item("coast"), item("blue"))

    @Test fun moveOps() {
        assertEquals(listOf("coast", "violet", "blue"), QueueOps.move(server, "coast", "violet").map { it.itemId })
        assertEquals(listOf("coast", "blue", "violet"), QueueOps.move(server, "violet", null).map { it.itemId })
        assertEquals("violet", QueueOps.beforeForMoveUp(server, "coast")!!.before)
        assertNull(QueueOps.beforeForMoveUp(server, "violet"))
        assertEquals("blue", QueueOps.beforeForMoveDown(server, "violet")!!.before)
        assertNull(QueueOps.beforeForMoveDown(server, "coast")!!.before) // to the end
        assertNull(QueueOps.beforeForMoveDown(server, "blue"))
        assertEquals("violet", QueueOps.beforeForIndex(server, "blue", 0)!!.before)
        assertNull(QueueOps.beforeForIndex(server, "violet", 2)!!.before)
    }

    @Test fun optimisticMoveEndsWithTheTvsNextRevision() {
        val v = QueueView(server, 412).beginMove("coast", "violet")!!
        assertEquals(listOf("coast", "violet", "blue"), v.items.map { it.itemId })
        assertEquals(412L, v.pending!!.baseRevision)
        assertNull(v.beginMove("blue", "violet")) // one move in flight at a time
        // A snapshot at the same revision keeps the overlay.
        assertTrue(v.onServer(server, 412).isPending)
        // The queue event that carries the move: the TV's order wins and the next move may start.
        val done = v.onServer(QueueOps.move(server, "coast", "violet"), 413)
        assertFalse(done.isPending)
        assertNull(done.notice)
        assertEquals(413L, done.revision)
        assertEquals(listOf("coast", "violet", "blue"), done.items.map { it.itemId })
        assertNotNull(done.beginMove("blue", "coast"))
    }

    @Test fun conflictAdoptsTheTvsLatest() {
        val v = QueueView(server, 412).beginMove("coast", "violet")!!
        val latest = listOf(item("blue"), item("violet"), item("coast"), item("new"))
        val c = v.conflicted(latest, 415)
        assertEquals(listOf("blue", "violet", "coast", "new"), c.items.map { it.itemId })
        assertNotNull(c.notice)
        assertFalse(c.isPending)
    }

    @Test fun vanishedItemDropsPendingMove() {
        val v = QueueView(server, 412).beginMove("coast", "violet")!!
        val after = v.onServer(listOf(item("violet"), item("blue")), 413)
        assertFalse(after.isPending)
        assertNotNull(after.notice)
    }

    @Test fun staleEventsIgnored() {
        val v = QueueView(server, 412)
        assertEquals(v, v.onServer(emptyList(), 400))
    }

    @Test fun guestsCannotMoveOthers() {
        val v = QueueView(listOf(item("violet", can = emptyList()), item("coast")), 1)
        assertNull(v.beginMove("violet", null))
        assertNull(v.beginMove("coast", "nope"))
        assertNull(v.beginMove("violet", "violet"))
    }

    @Test fun nothingMovesInFrontOfAHiddenItem() {
        val hidden = QueueItem(private = true)
        val mine = QueueItem("i-1", media = Media("video"), can = listOf("move"))
        val q = QueueView(listOf(hidden, mine), 4)
        assertNull("the TV gave no id to name it by", q.beginMove("i-1", QueueOps.beforeForMoveUp(q.items, "i-1")!!.before))
        assertEquals(listOf("i-1", ""), QueueView(listOf(mine, hidden), 4).let { it.beginMove("i-1", null)!! }.items.map { it.itemId }.reversed())
    }
}
