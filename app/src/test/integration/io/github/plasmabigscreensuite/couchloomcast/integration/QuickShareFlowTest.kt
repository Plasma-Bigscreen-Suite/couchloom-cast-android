package io.github.plasmabigscreensuite.couchloomcast.integration

import io.github.plasmabigscreensuite.couchloomcast.app.AppController
import io.github.plasmabigscreensuite.couchloomcast.app.Connection
import io.github.plasmabigscreensuite.couchloomcast.app.QuickShareUi
import io.github.plasmabigscreensuite.couchloomcast.core.CastStage
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.OutgoingCommand
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.core.QuickShare
import io.github.plasmabigscreensuite.couchloomcast.core.ShareInput
import io.github.plasmabigscreensuite.couchloomcast.core.ShareIntake
import io.github.plasmabigscreensuite.couchloomcast.core.ShareOutcome
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.net.CastApi
import io.github.plasmabigscreensuite.couchloomcast.store.Settings
import io.github.plasmabigscreensuite.couchloomcast.store.TvStore
import io.github.plasmabigscreensuite.couchloomcast.testing.MemoryPrefs
import io.github.plasmabigscreensuite.couchloomcast.testing.PlainSealer
import io.github.plasmabigscreensuite.couchloomcast.transfer.SourceMeta
import io.github.plasmabigscreensuite.couchloomcast.transfer.SourceReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Quick share end to end: shared text goes through intake, the real network stack and the receiver on
 * loopback. A link with nothing to choose is sent exactly once and confirmed; one that needs a choice
 * is never sent and the preview takes over.
 */
class QuickShareFlowTest {
    private val tv = FakeReceiver()
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)
    private val store = TvStore(MemoryPrefs(), PlainSealer())
    private val reader = object : SourceReader {
        override fun describe(item: SharedItem) = SourceMeta("clip.mp4", 0, "video/mp4")
        override fun open(item: SharedItem) = ByteArrayInputStream(ByteArray(0))
    }
    private val notes = CopyOnWriteArrayList<String>()
    private val c = AppController(scope, store, Settings(MemoryPrefs()), reader, { "Alex’s Pixel" }) { e, seen -> CastApi(e, seen) { notes += it } }
    private val ui get() = c.ui.value
    private val q get() = ui.quick!!

    @Before fun paired() {
        tv.trust("fixture-token-d-1")
        store.add(tv.tvId, "Living Room TV", tv.host, tv.port, tv.pin, "d-1", "fixture-token-d-1")
        eventually("the TV to be listed") { ui.tvs.isNotEmpty() }
    }

    @After fun end() { scope.cancel(); main.close(); tv.close() }

    private fun <T> onMain(block: () -> T): T = runBlocking(main) { block() }

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!check()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting for $what: ${ui.connection} ${ui.quick} ${tv.log}")
            Thread.sleep(20)
        }
    }

    /** What the share sheet does with an app's share: intake, then quick share. */
    private fun share(text: String) {
        val links = (ShareIntake.evaluate(ShareInput(ShareIntake.ACTION_SEND, "text/plain", text, null, emptyList())) as ShareOutcome.Accepted).share
        onMain { c.acquire("app"); c.quickShare(links as PendingShare.Links, null) }
    }

    private val posted get() = tv.log.count { it == "POST /api/v1/commands" }

    @Test fun aNetflixLinkOpensItsStremioMatchInOneStep() {
        tv.resolveFixture = "resolve-matched.json"
        tv.allowInterrupt("play_now")
        share("Check out \"Alpine Light\" on Netflix https://www.netflix.com/title/80000001?s=a&trkid=13747225&trg=cp&vlang=en")
        eventually("the confirmation") { ui.quick?.phase == QuickShareUi.Phase.SENT }
        assertEquals(Connection.Online, ui.connection)
        assertEquals("sent exactly once", 1, posted)
        assertEquals(listOf(q.commandId), tv.commandIds)
        assertEquals("Stremio TV", ui.commands.single().playerName)
        assertEquals("play_now", ui.commands.single().body.action)
        assertEquals("stremio", ui.commands.single().body.player)
        // The TV's command event and the answer agree: it plays.
        eventually("the TV's status") { ui.commands.single().result?.status == Status.PLAYING }
        // Undo can't take back what has started, and this player can't be stopped from here: it says so.
        onMain { c.quickUndo() }
        eventually("the undo answer") { ui.quick?.phase == QuickShareUi.Phase.CANT_UNDO }
        assertEquals(1, posted)
    }

    @Test fun undoWhileTheTvIsOpeningItMeetsAConflictAndSaysSo() {
        tv.resolveFixture = "resolve-matched.json"
        tv.allowInterrupt("play_now")
        tv.startStatus = "opening"
        share("https://www.imdb.com/title/tt0111161/?ref_=ext_shr_lnk")
        eventually("the confirmation") { ui.quick?.phase == QuickShareUi.Phase.SENT }
        eventually("the TV's status") { ui.commands.single().result?.status == Status.OPENING }
        // Opening can't be canceled any more: the TV answers 409 and nothing it plays is this share to stop.
        onMain { c.quickUndo() }
        eventually("the undo answer") { ui.quick?.phase == QuickShareUi.Phase.CANT_UNDO }
        assertTrue(tv.log.toString(), tv.log.contains("POST /api/v1/commands/${q.commandId}/cancel"))
        assertEquals("the cast is left as it was", Status.OPENING, ui.commands.single().result?.status)
        assertEquals(1, posted)
    }

    @Test fun anAskIsSentOnceAndUndoTakesItBack() {
        share("https://youtu.be/ALPINELIGHT?si=Qw3rTy&t=734")
        eventually("the confirmation") { ui.quick?.phase == QuickShareUi.Phase.SENT }
        eventually("the TV asking") { ui.commands.single().result?.status == Status.AWAITING }
        assertTrue(tv.log.toString(), tv.log.contains("POST /api/v1/resolve"))
        onMain { c.quickUndo() }
        eventually("the cancel") { ui.quick?.phase == QuickShareUi.Phase.UNDONE }
        assertTrue(tv.log.contains("POST /api/v1/commands/${q.commandId}/cancel"))
        eventually("the TV's canceled event") { ui.commands.single().result?.status == Status.CANCELED }
        assertEquals(1, posted)
    }

    @Test fun aMatchToConfirmIsNeverSent() {
        tv.resolveFixture = "resolve-unconfirmed.json"
        tv.allowInterrupt("play_now")
        share("https://letterboxd.com/film/alpine-light/")
        eventually("the hand-over") { ui.quick?.phase == QuickShareUi.Phase.REVIEW }
        assertEquals(QuickShare.Reason.AMBIGUOUS, q.reason)
        assertTrue(q.opensPreview)
        assertEquals("Matched by title only; check it is the right one", ui.preview!!.resolve!!.candidates.single().notes.single())
        assertEquals(0, posted)
    }

    @Test fun aProblemWithChoicesWaitsForThePerson() {
        tv.resolveFixture = "resolve-choices.json"
        tv.allowInterrupt("play_now")
        share("https://www.disneyplus.com/movies/alpine-light/1a2b3c4d5e6f")
        eventually("the hand-over") { ui.quick?.phase == QuickShareUi.Phase.REVIEW }
        assertEquals(QuickShare.Reason.PROBLEM, q.reason)
        // The person picks the page in the browser on the preview, then sends it.
        onMain { c.handOverQuickShare(); c.chooseCandidate(1); c.send("play_now") }
        eventually("the cast") { ui.commands.singleOrNull()?.result?.status == Status.PLAYING }
        assertEquals(1, ui.commands.single().body.candidate)
        assertEquals("browser", ui.commands.single().body.player)
        assertEquals(1, posted)
    }

    /** The connection kept from the last request is dead, which the phone finds out only by using it. */
    @Test fun aShareOverAConnectionThatDiedUnnoticedStillOpens() {
        tv.hangsUpAfter = "/api/v1/history"
        onMain { c.acquire("app"); c.selectTv(tv.tvId) }
        eventually("the history") { ui.connection == Connection.Online && ui.history.loaded }
        share("https://youtu.be/ALPINELIGHT?si=Qw3rTy&t=734")
        eventually("the confirmation") { ui.quick?.phase == QuickShareUi.Phase.SENT || ui.quick?.phase == QuickShareUi.Phase.OFFLINE }
        assertEquals("$notes", QuickShareUi.Phase.SENT, q.phase)
        assertTrue("$notes", notes.single().let { it.startsWith("POST resolve: ") && it.endsWith("on a kept connection; trying once more") })
        assertEquals("the lost request never reached the TV", 1, tv.log.count { it == "POST /api/v1/resolve" })
        assertEquals(1, posted)
    }

    /** The TV took the cast and its answer was lost: asked again with the same id, it says what it did and casts nothing twice. */
    @Test fun anAnswerLostOnceIsAskedForAgainWithTheSameCommand() {
        tv.commandAnswersCut.set(1)
        share("https://youtu.be/ALPINELIGHT?si=Qw3rTy&t=734")
        eventually("the confirmation") { ui.quick?.phase == QuickShareUi.Phase.SENT }
        assertEquals(OutgoingCommand.Phase.CONFIRMED, ui.commands.single().phase)
        assertEquals(2, posted)
        assertEquals("the TV has it once", listOf(q.commandId), tv.commandIds)
    }

    // ---- what the TV reports after it took the cast ---------------------------------------------------------

    private val imdb = "https://www.imdb.com/title/tt0111161/?ref_=ext_shr_lnk"
    private fun stage(s: CastStage) = eventually("$s, was ${ui.quickStage}") { ui.quickStage == s }

    /** An IMDb share with its logo, as the app sends it, to a TV that opens apps on its own time. */
    private fun shareToSlowTv() {
        tv.resolveFixture = "resolve-matched.json"
        tv.allowInterrupt("play_now")
        tv.startStatus = "opening"
        val logo = SharedItem("content://com.imdb.mobile/logo.png", "image/png", "imdb_logo.png", 12_000)
        val out = ShareIntake.evaluate(ShareInput(ShareIntake.ACTION_SEND, "image/png", imdb, null, listOf(logo))) as ShareOutcome.Accepted
        onMain { c.acquire("app"); c.quickShare(out.share as PendingShare.Links, null) }
    }

    @Test fun anImdbShareWithItsLogoIsFollowedUntilItIsOpen() {
        shareToSlowTv()
        stage(CastStage.OPENING)
        val id = q.commandId!!
        tv.report(id, "opening", buildJsonObject { put("phase", "resolving") }); stage(CastStage.RESOLVING)
        tv.report(id, "opening", buildJsonObject { put("phase", "opening_app"); put("player", "stremio") }); stage(CastStage.OPENING)
        tv.report(id, "ready", buildJsonObject { put("shown", "item"); put("player", "stremio") }); stage(CastStage.READY)
        assertEquals(1, posted)
        assertTrue("the picture was never uploaded", tv.log.none { "transfer" in it })
    }

    @Test fun anAcceptedCastThatFailsLaterIsReported() {
        shareToSlowTv()
        stage(CastStage.OPENING)
        tv.report(q.commandId!!, "failed", buildJsonObject { put("code", "player_unreachable"); put("message", "Stremio TV is not answering") })
        stage(CastStage.FAILED)
        assertEquals("Stremio TV is not answering", ui.commands.single().result!!.detail!!.message)
        assertEquals(1, posted)
    }

    @Test fun aResultWithoutAnEventIsAskedFor() {
        // A real 5 s wait: the TV says nothing, so the phone asks.
        shareToSlowTv()
        stage(CastStage.OPENING)
        tv.silent = true
        tv.report(q.commandId!!, "ready")
        stage(CastStage.READY)
        assertTrue(tv.log.toString(), "GET /api/v1/commands/${q.commandId}" in tv.log)
        assertEquals(1, posted)
    }

    @Test fun anAnswerLostTwiceIsFoundOnTheTvAndNotSentAgain() {
        tv.linkDown = true
        shareToSlowTv()
        eventually("the lost answer") { ui.quickStage != null && ui.quickStage != CastStage.SENDING }
        assertTrue("${ui.quickStage}", ui.quickStage != null && !ui.quickStage!!.success)
        tv.linkDown = false
        val id = q.commandId!!
        tv.report(id, "playing")
        stage(CastStage.PLAYING)
        assertEquals("the TV has it once", listOf(id), tv.commandIds)
        assertEquals("the first try and its one repeat, nothing after the link is back", 2, posted)
    }

    @Test fun aCastTheTvNeverGotGoesOutAgainUnderItsId() {
        tv.dropCommands = true
        shareToSlowTv()
        stage(CastStage.NOT_RECEIVED)
        assertTrue(tv.commandIds.isEmpty())
        val id = q.commandId!!
        tv.dropCommands = false
        onMain { c.quickRetry() }
        stage(CastStage.OPENING)
        assertEquals(listOf(id), tv.commandIds)
    }

    @Test fun musicThatPlaysWithoutItsScreenIsShownNotReplayed() {
        shareToSlowTv()
        stage(CastStage.OPENING)
        val id = q.commandId!!
        tv.report(id, "playing", buildJsonObject {
            put("player", "couchside")
            putJsonObject("partial") { put("code", "ui_not_opened"); put("message", "Music is playing, but Couchside could not open."); put("retry", "show") }
        })
        stage(CastStage.PARTIAL)
        tv.showAnswer = "playing" to buildJsonObject { put("player", "couchside"); put("shown", "now_playing") }
        onMain { c.showOnTv(id) }
        stage(CastStage.PLAYING)
        assertTrue("POST /api/v1/commands/$id/show" in tv.log)
        assertEquals(1, posted)
    }

    @Test fun aPlayerTheTvCantControlIsSaidBeforeSending() {
        tv.allowInterrupt("play_now")
        val r = Fixtures.response("resolve-matched.json").jsonObject
        val candidate = r["candidates"]!!.jsonArray.single().jsonObject
        val player = JsonObject(candidate["players"]!!.jsonArray.first().jsonObject + mapOf("availability" to JsonPrimitive("uncontrollable"), "default" to JsonPrimitive(false)))
        // With a media type and a field this app doesn't know, as a newer TV may send.
        tv.resolveBody = JsonObject(r + mapOf("later" to JsonPrimitive(1), "candidates" to buildJsonArray {
            add(JsonObject(candidate + mapOf("players" to buildJsonArray { add(player) }, "media" to JsonObject(candidate["media"]!!.jsonObject + ("type" to JsonPrimitive("hologram"))))))
        }))
        share(imdb)
        eventually("the reason") { ui.quick?.phase == QuickShareUi.Phase.BLOCKED }
        assertEquals("Stremio TV is installed but cannot be controlled.", q.message)
        assertEquals(0, posted)
    }

    // ---- nothing to send ----------------------------------------------------------------------------------

    @Test fun aLinkTheTvCantMatchIsAnsweredNotOffline() {
        tv.resolveBody = Fixtures.noMatch()
        tv.allowInterrupt("play_now")
        share("https://www.imdb.com/title/tt0560816/")
        eventually("the TV's answer") { ui.quick?.phase == QuickShareUi.Phase.BLOCKED }
        assertEquals(Fixtures.NO_MATCH, q.message)
        onMain { c.previewLink(tv.tvId, "https://www.imdb.com/title/tt0560816/") }
        eventually("the preview") { ui.preview?.loading == false }
        assertEquals(null, ui.preview!!.error)
        assertEquals(Fixtures.NO_MATCH, ui.preview!!.resolve!!.problem!!.message)
        onMain { c.send("play_now") }
        assertEquals("nothing was sent", 0, posted)
        assertTrue(ui.commands.isEmpty())
    }

    @Test fun aTvThatHidesWhatAnotherDevicePlaysStillTakesAShare() {
        tv.hideFromPhone()
        tv.resolveFixture = "resolve-matched.json"
        tv.allowInterrupt("play_now")
        share("https://www.netflix.com/title/80000001")
        eventually("the confirmation") { ui.quick?.phase == QuickShareUi.Phase.SENT }
        assertTrue(ui.snapshot!!.nowPlaying!!.private)
        assertEquals("Private", ui.queue!!.items.first().media.title)
        assertEquals(1, posted)
    }
}
