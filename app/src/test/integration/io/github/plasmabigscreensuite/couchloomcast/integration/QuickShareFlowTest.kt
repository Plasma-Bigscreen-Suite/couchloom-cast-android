package io.github.plasmabigscreensuite.couchloomcast.integration

import io.github.plasmabigscreensuite.couchloomcast.app.AppController
import io.github.plasmabigscreensuite.couchloomcast.app.Connection
import io.github.plasmabigscreensuite.couchloomcast.app.QuickShareUi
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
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
    private val c = AppController(scope, store, Settings(MemoryPrefs()), reader, { "Alex’s Pixel" }) { e, seen -> CastApi(e, seen) }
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
        onMain { c.acquire(); c.quickShare(links as PendingShare.Links, null) }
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
        assertEquals("Stremio TV", q.playerName)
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
        assertEquals("ask", q.action)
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
        onMain { c.clearQuickShare(); c.chooseCandidate(1); c.send("play_now") }
        eventually("the cast") { ui.commands.singleOrNull()?.result?.status == Status.PLAYING }
        assertEquals(1, ui.commands.single().body.candidate)
        assertEquals("browser", ui.commands.single().body.player)
        assertEquals(1, posted)
    }
}
