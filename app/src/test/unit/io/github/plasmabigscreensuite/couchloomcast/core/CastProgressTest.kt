package io.github.plasmabigscreensuite.couchloomcast.core

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the phone says about a cast at every stage, and that nothing but the TV's own word is success. */
class CastProgressTest {
    private val cmd = OutgoingCommand(CommandBody("c-1", "tv-1", "pv", action = "play_now", player = "stremio"), "Living Room TV", "Alpine Light",
        players = mapOf("stremio" to "Stremio TV", "couchside" to "Couchside"))

    private fun at(status: String, detail: Detail? = null) = cmd.copy(phase = OutgoingCommand.Phase.CONFIRMED, result = CommandResult("c-1", status, detail = detail))
    private fun words(c: OutgoingCommand) = Triple(CastProgress.stage(c), CastProgress.headline(c), CastProgress.note(c))
    private fun check(c: OutgoingCommand, stage: CastStage, headline: String, note: String? = null) = assertEquals(Triple(stage, headline, note), words(c))

    @Test fun beforeTheTvsWord() {
        check(cmd, CastStage.SENDING, "Sending to Living Room TV…")
        check(cmd.copy(phase = OutgoingCommand.Phase.UNCERTAIN), CastStage.CHECKING, "Checking with Living Room TV…", "It may already be there, so it isn’t sent again.")
        check(cmd.copy(phase = OutgoingCommand.Phase.NOT_RECEIVED), CastStage.NOT_RECEIVED, "Living Room TV doesn’t have this cast",
            "It probably never arrived. You can send it again: the TV won’t open it twice.")
        check(cmd.copy(phase = OutgoingCommand.Phase.REJECTED, result = CommandResult("c-1", "failed", detail = Detail("forbidden", "You may not cast"))),
            CastStage.FAILED, "Couldn’t open on Living Room TV", "You may not cast")
    }

    @Test fun whileTheTvWorksOnIt() {
        check(at(Status.AWAITING), CastStage.AWAITING, "Waiting for approval on the TV.")
        check(at(Status.AWAITING, Detail("choose_match", "x")), CastStage.AWAITING, "Choose the right title on the TV.")
        check(at(Status.OPENING), CastStage.OPENING, "Opening in Stremio TV…")
        check(at(Status.OPENING, Detail(phase = "resolving")), CastStage.RESOLVING, "Finding it on Living Room TV…")
        check(at(Status.OPENING, Detail(phase = "opening_app")), CastStage.OPENING, "Opening in Stremio TV…")
        check(at(Status.OPENING, Detail(phase = "searching", player = "couchside")), CastStage.SEARCHING, "Searching in Couchside…", "Pick the right result on the TV.")
        check(at(Status.OPENING, Detail("uncertain", "Stremio TV accepted this but has not confirmed that it plays")), CastStage.UNCONFIRMED,
            "Living Room TV hasn’t confirmed this", "Look at the TV before you send it again: it may have opened.")
        check(at(Status.OPENING).copy(unconfirmed = true), CastStage.UNCONFIRMED, "Living Room TV hasn’t confirmed this", "Look at the TV before you send it again: it may have opened.")
        // A status or phase from a newer TV is not success either.
        check(at("buffering", Detail(phase = "warming_up")), CastStage.OPENING, "Opening in Stremio TV…")
    }

    @Test fun whenTheTvHasIt() {
        check(at(Status.READY), CastStage.READY, "Opened in Stremio TV.")
        check(at(Status.READY, Detail(shown = "item")), CastStage.READY, "Opened in Stremio TV.")
        check(at(Status.READY, Detail(shown = "app")), CastStage.READY, "Opened Stremio TV.")
        check(at(Status.READY, Detail(shown = "search", player = "couchside")), CastStage.READY, "Searching in Couchside.", "Pick the right result on the TV.")
        check(at(Status.PLAYING, Detail(shown = "now_playing", player = "couchside")), CastStage.PLAYING, "Playing in Couchside.")
        check(at(Status.PAUSED), CastStage.PAUSED, "Paused in Stremio TV.")
        check(at(Status.QUEUED), CastStage.QUEUED, "Added to the queue on Living Room TV.")
        check(at(Status.QUEUED, Detail("interrupted", "Paused for another cast")), CastStage.QUEUED, "Added to the queue on Living Room TV.", "Paused for another cast")
    }

    @Test fun whenItEnds() {
        check(at(Status.ENDED), CastStage.ENDED, "Finished on Living Room TV.")
        check(at(Status.DECLINED), CastStage.DECLINED, "Declined on Living Room TV.")
        check(at(Status.EXPIRED), CastStage.EXPIRED, "Nobody answered on Living Room TV in time.")
        check(at(Status.CANCELED), CastStage.CANCELED, "Canceled on Living Room TV.")
        check(at(Status.FAILED, Detail("player_unreachable", "Stremio TV is not answering")), CastStage.FAILED, "Couldn’t open on Living Room TV", "Stremio TV is not answering")
        check(at(Status.FAILED), CastStage.FAILED, "Couldn’t open on Living Room TV", "Stremio TV couldn’t open this.")
        check(at(Status.FAILED, Detail("x", " ")).copy(players = emptyMap()), CastStage.FAILED, "Couldn’t open on Living Room TV", "The TV app couldn’t open this.")
    }

    @Test fun musicWithoutItsScreenIsHalfASuccess() {
        val partial = Partial("ui_not_opened", "Music is playing, but Couchside could not open.", retry = "show")
        val c = at(Status.PLAYING, Detail(player = "couchside", partial = partial))
        check(c, CastStage.PARTIAL, "Partly opened on Living Room TV", "Music is playing, but Couchside could not open.")
        assertTrue(CastProgress.canShow(c))
        assertFalse(CastStage.PARTIAL.success)
        val mute = at(Status.PLAYING, Detail(player = "couchside", partial = Partial()))
        check(mute, CastStage.PARTIAL, "Partly opened on Living Room TV", "It is playing, but Couchside could not open.")
        assertFalse("no retry offered by the TV", CastProgress.canShow(mute))
        assertFalse(CastProgress.canShow(at(Status.PLAYING)))
        // It failed after all: that is what counts.
        assertEquals(CastStage.FAILED, CastProgress.stage(at(Status.FAILED, Detail(partial = partial))))
    }

    @Test fun acceptedIsNotSuccess() {
        assertEquals(setOf(CastStage.QUEUED, CastStage.READY, CastStage.PLAYING, CastStage.PAUSED), CastStage.entries.filter { it.success }.toSet())
        assertTrue(CastStage.entries.none { it.success && it.pending })
    }

    // ---- the wire --------------------------------------------------------------------------------------

    private val snap: Snapshot = WireJson.decodeFromJsonElement(Fixtures.response("snapshot-device.json"))
    private fun event(detail: String) = SnapshotReducer.fold(snap, WireJson.decodeFromString(
        """{"type":"event","revision":${snap.revision + 1},"event":"command","data":{"command_id":"c-1","status":"playing","detail":$detail}}""")) as Folded.Command

    @Test fun theDetailCarriesProgress() {
        val d = event("""{"code":"","message":"","player":"couchside","phase":"playing","shown":"now_playing","future":1,
            "partial":{"code":"ui_not_opened","message":"No screen","retry":"show","more":[]}}""").detail!!
        assertEquals(Detail(player = "couchside", phase = "playing", shown = "now_playing", partial = Partial("ui_not_opened", "No screen", "show")), d)
        assertEquals(Detail("a", "b"), event("""{"code":"a","message":"b"}""").detail)
    }

    /** The next receiver's documented answers, for a cast whose player the phone never saw in a preview. */
    @Test fun theNextReceiversAnswersNameTheirApp() {
        fun answer(name: String) = cmd.copy(players = emptyMap(), phase = OutgoingCommand.Phase.CONFIRMED, result = WireJson.decodeFromJsonElement(Fixtures.next(name)))
        check(answer("command-opening.json"), CastStage.OPENING, "Opening in Stremio TV…")
        check(answer("command-shown.json"), CastStage.READY, "Searching in Couchside.", "Pick the right result on the TV.")
        val partial = answer("command-partial.json")
        assertEquals(CastStage.PARTIAL, CastProgress.stage(partial))
        assertEquals("Couchside", partial.playerName)
        assertTrue(CastProgress.canShow(partial))
    }

    @Test fun anUnreadableDetailDoesNotLoseTheStatus() {
        val f = event("""{"partial":"yes"}""")
        assertEquals("playing", f.status)
        assertNull(f.detail)
    }

    @Test fun playersSayWhetherTheyCanBeUsed() {
        fun player(availability: String?) = WireJson.decodeFromJsonElement<PlayerOption>(buildJsonObject { put("id", "stremio"); put("name", "Stremio TV"); put("availability", availability) })
        assertEquals("Stremio TV is installed but cannot be controlled.", player("uncontrollable").problem)
        assertEquals("Stremio TV isn’t answering right now.", player("unreachable").problem)
        assertEquals("Stremio TV isn’t installed on this TV.", player("missing").problem)
        listOf("ready", "launchable", "something_new", null).forEach { assertNull(player(it).problem) }
    }
}
