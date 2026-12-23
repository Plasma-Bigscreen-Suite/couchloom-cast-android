package io.github.plasmabigscreensuite.couchloomcast.app

import io.github.plasmabigscreensuite.couchloomcast.core.CommandResult
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.LinkValidator
import io.github.plasmabigscreensuite.couchloomcast.core.NowPlaying
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.core.Permissions
import io.github.plasmabigscreensuite.couchloomcast.core.QuickShare.Reason
import io.github.plasmabigscreensuite.couchloomcast.core.ResolveResponse
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import io.github.plasmabigscreensuite.couchloomcast.core.You
import io.github.plasmabigscreensuite.couchloomcast.net.StreamMessage
import io.github.plasmabigscreensuite.couchloomcast.store.Settings
import io.github.plasmabigscreensuite.couchloomcast.store.TvStore
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeReceiverApi
import io.github.plasmabigscreensuite.couchloomcast.testing.MemoryPrefs
import io.github.plasmabigscreensuite.couchloomcast.testing.PlainSealer
import io.github.plasmabigscreensuite.couchloomcast.testing.apiError
import io.github.plasmabigscreensuite.couchloomcast.testing.deviceSnapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.decodeFromJsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Quick share in the controller: send at once when nothing needs choosing, otherwise hand over; Undo and Change. */
@OptIn(ExperimentalCoroutinesApi::class)
class QuickShareControllerTest {
    private val pin = "q3Vt8bW1fixtureZp0Lk7Hn2xYcR5sDmA9eJ4uGvT6o"
    private val netflix = "https://www.netflix.com/title/80000001"
    private val youtube = "https://youtu.be/ALPINELIGHT?t=734"

    private fun resolved(name: String): ResolveResponse = WireJson.decodeFromJsonElement(Fixtures.response(name))
    private fun allowedToPlay(interrupt: String = "play_now") = deviceSnapshot().copy(you = You(role = "device", permissions = Permissions(interrupt = interrupt)))

    inner class H(val scope: TestScope, val api: FakeReceiverApi, others: List<String> = emptyList(), paired: Boolean = true) {
        val store = TvStore(MemoryPrefs(), PlainSealer())
        val settings = Settings(MemoryPrefs())
        val tvId = api.snapshot.tv.id
        init {
            // Other TVs come first, so the fixture TV is not the preferred one when there are several.
            others.forEach { store.add(it, "Bedroom TV", "192.0.2.11", 8771, pin, "d-2", "tok-2") }
            if (paired) store.add(tvId, "Living Room TV", "192.0.2.10", 8771, pin, "d-1", "tok-1")
        }
        val c = AppController(scope.backgroundScope, store, settings, io.github.plasmabigscreensuite.couchloomcast.app.AppControllerTest.Reader(), { "Alex’s Pixel" }) { _, _ -> api }
        val ui get() = c.ui.value
        val q get() = ui.quick!!
        fun share(vararg urls: String, shortcut: String? = null) {
            c.quickShare(PendingShare.Links(urls.map { LinkValidator.validate(it)!! }), shortcut); scope.runCurrent()
        }
        val commands get() = api.calls.filter { it.startsWith("command ") }
    }

    private fun TestScope.h(api: FakeReceiverApi = FakeReceiverApi(allowedToPlay()), resolve: String = "resolve-matched.json", others: List<String> = emptyList(), paired: Boolean = true) =
        H(this, api.apply { onResolve = { resolved(resolve) } }, others, paired)

    // ---- sent at once ------------------------------------------------------------------------------

    @Test fun anExactMatchIsSentOnceWithItsDefaultPlayer() = runTest {
        val h = h()
        h.share(netflix)
        assertEquals(QuickShareUi.Phase.SENT, h.q.phase)
        assertEquals(Connection.Online, h.ui.connection)
        assertEquals(1, h.commands.size)
        assertTrue(h.commands.single().endsWith(" play_now"))
        assertEquals("Stremio TV", h.q.playerName)
        assertEquals("Alpine Light", h.q.media!!.title)
        assertEquals("play_now", h.q.action)
        assertEquals("Living Room TV", h.q.tvName)
        assertEquals(h.ui.commands.single().commandId, h.q.commandId)
        assertEquals("stremio", h.ui.commands.single().body.player)
        // The share is done: nothing waits in the app.
        assertNull(h.ui.preview)
        assertNull(h.ui.pendingShare)
        assertTrue(h.api.calls.any { it.startsWith("resolve ") && netflix in it })
    }

    @Test fun anAlreadyOpenConnectionIsReused() = runTest {
        val h = h()
        h.c.acquire(); runCurrent()
        h.share(netflix)
        assertEquals(QuickShareUi.Phase.SENT, h.q.phase)
        assertEquals(1, h.api.opens)
    }

    @Test fun askingIsSentAndUndoCancelsIt() = runTest {
        val h = h(FakeReceiverApi(), resolve = "resolve.json")
        h.api.onCommand = { CommandResult(it.commandId, Status.AWAITING, requestId = "r-1") }
        h.share(youtube)
        assertEquals(QuickShareUi.Phase.SENT, h.q.phase)
        assertEquals("ask", h.q.action)
        assertTrue(h.commands.single().endsWith(" ask"))
        assertEquals(734.0, h.ui.commands.single().body.startTime!!, 0.0)
        h.c.quickUndo(); runCurrent()
        assertEquals(QuickShareUi.Phase.UNDONE, h.q.phase)
        assertTrue(h.api.called("commandCancel ${h.q.commandId}"))
        // Undo again does nothing: it already happened.
        h.c.quickUndo(); runCurrent()
        assertEquals(1, h.api.calls.count { it.startsWith("commandCancel") })
    }

    @Test fun aSecondTvAsDefaultIsSelectedAndUsed() = runTest {
        val h = h(others = listOf("tv-bedroom"))
        assertEquals("tv-bedroom", h.ui.activeTvId)
        h.c.setShareTv(h.tvId)
        h.share(netflix)
        assertEquals(h.tvId, h.ui.activeTvId)
        assertEquals(QuickShareUi.Phase.SENT, h.q.phase)
        h.c.setShareTv(null); runCurrent()
        assertNull(h.ui.settings.shareTvId)
    }

    @Test fun aDirectShareTargetPicksItsTv() = runTest {
        val h = h(others = listOf("tv-bedroom"))
        h.share(netflix, shortcut = h.tvId)
        assertEquals(QuickShareUi.Phase.SENT, h.q.phase)
        assertEquals(h.tvId, h.q.tvId)
    }

    // ---- handed over before resolving ---------------------------------------------------------------

    private fun H.reviewed(reason: Reason, opensPreview: Boolean = false) {
        assertEquals(QuickShareUi.Phase.REVIEW, q.phase)
        assertEquals(reason, q.reason)
        assertEquals(opensPreview, q.opensPreview)
        assertTrue("nothing was sent", commands.isEmpty())
    }

    @Test fun choicesBeforeResolvingGoToTheApp() = runTest {
        h(others = listOf("tv-bedroom")).run { share(netflix); reviewed(Reason.CHOOSE_TV); assertTrue(ui.pendingShare is PendingShare.Links) }
        h().run { c.setQuickShareOn(false); share(netflix); reviewed(Reason.OFF); assertFalse(ui.settings.quickShare) }
        h().run { share(netflix, youtube); reviewed(Reason.SEVERAL_LINKS) }
        h(paired = false).run { share(netflix); reviewed(Reason.NO_TV) }
        h().run { store.markRevoked(tvId); runCurrent(); share(netflix); reviewed(Reason.TV_UNUSABLE) }
        assertEquals(netflix, h().run { share(netflix, youtube); q.url })
    }

    // ---- handed over after resolving -----------------------------------------------------------------

    @Test fun aMatchToConfirmOpensThePreviewWithoutSending() = runTest {
        val h = h(resolve = "resolve-unconfirmed.json")
        h.share("https://letterboxd.com/film/alpine-light/")
        h.reviewed(Reason.AMBIGUOUS, opensPreview = true)
        assertEquals("pv-0b9e8d7c6b5a49f8a7e6", h.ui.preview!!.resolve!!.previewId)
    }

    @Test fun aProblemWithChoicesOpensThePreview() = runTest {
        val h = h(resolve = "resolve-choices.json")
        h.share("https://www.disneyplus.com/movies/alpine-light/1a2b3c4d5e6f")
        h.reviewed(Reason.PROBLEM, opensPreview = true)
        // The person picks the page in the browser: candidate 1 with its own default player.
        h.c.chooseCandidate(1)
        assertEquals(1, h.ui.preview!!.candidate)
        assertEquals("browser", h.ui.preview!!.player)
        assertTrue(h.ui.preview!!.choiceMade)
        h.c.chooseCandidate(7)
        assertEquals(1, h.ui.preview!!.candidate)
        h.c.closePreview()
        h.c.chooseCandidate(0)
        assertNull(h.ui.preview)
    }

    @Test fun aPhoneThatMayOnlyAskCannotQuickPlay() = runTest {
        val h = h(FakeReceiverApi(allowedToPlay("ask")))
        h.share(netflix)
        h.reviewed(Reason.NO_PERMISSION, opensPreview = true)
    }

    @Test fun resolveErrorsOpenThePreview() = runTest {
        h().run { api.fail["resolve"] = { apiError("invalid_request") }; share(netflix); reviewed(Reason.PROBLEM, opensPreview = true)
            assertEquals("error invalid_request", ui.preview!!.error) }
        h().run { api.fail["resolve"] = { IOException("gone") }; share(netflix); reviewed(Reason.OFFLINE, opensPreview = true) }
    }

    @Test fun aSilentTvIsHandedOverAfterAWhile() = runTest {
        val api = FakeReceiverApi(allowedToPlay()).apply { onEvents = { flow { awaitCancellation() } } }
        val h = h(api)
        h.share(netflix)
        assertEquals(QuickShareUi.Phase.CONNECTING, h.q.phase)
        advanceTimeBy(AppController.QUICK_CONNECT_MS + 1); runCurrent()
        h.reviewed(Reason.OFFLINE, opensPreview = true)
        assertEquals("offline", h.ui.preview!!.error)
        assertFalse(api.called("resolve"))
    }

    @Test fun aTvThatRefusesTheConnectionIsHandedOverAtOnce() = runTest {
        val api = FakeReceiverApi(allowedToPlay()).apply { onEvents = { emptyFlow() } }
        val h = h(api)
        h.share(netflix)
        h.reviewed(Reason.OFFLINE, opensPreview = true)
    }

    // ---- failures after sending ----------------------------------------------------------------------

    @Test fun aRefusedCastSaysWhy() = runTest {
        val h = h()
        h.api.fail["command"] = { apiError("forbidden") }
        h.share(netflix)
        assertEquals(QuickShareUi.Phase.FAILED, h.q.phase)
        assertEquals("error forbidden", h.q.message)
    }

    @Test fun aLostAnswerIsNotGuessed() = runTest {
        val h = h()
        h.api.fail["command"] = { IOException("reset") }
        h.share(netflix)
        assertEquals(QuickShareUi.Phase.FAILED, h.q.phase)
        assertTrue(h.q.message!!.startsWith("Living Room TV stopped answering"))
    }

    // ---- undo ------------------------------------------------------------------------------------------

    private fun TestScope.playing(capabilities: List<String> = listOf("pause", "stop"), status: String = Status.PLAYING): H {
        val api = FakeReceiverApi(allowedToPlay().copy(nowPlaying = NowPlaying(itemId = "i-1", status = Status.PLAYING, capabilities = capabilities)))
        api.onCommand = { CommandResult(it.commandId, status, itemId = "i-1") }
        return h(api).also { it.share(netflix) }
    }

    @Test fun undoStopsWhatIsAlreadyPlaying() = runTest {
        val h = playing()
        h.c.quickUndo(); runCurrent()
        assertEquals(QuickShareUi.Phase.STOPPED, h.q.phase)
        assertTrue(h.api.called("control stop i-1 null"))
        assertFalse(h.api.called("commandCancel"))
    }

    @Test fun undoSaysWhenItCannot() = runTest {
        val h = playing(capabilities = listOf("pause"))
        h.c.quickUndo(); runCurrent()
        assertEquals(QuickShareUi.Phase.CANT_UNDO, h.q.phase)
        assertNull(h.q.message)
        assertFalse(h.api.called("control"))
    }

    @Test fun undoAfterTheEndHasNothingToDo() = runTest {
        val h = playing(status = Status.DECLINED)
        h.c.quickUndo(); runCurrent()
        assertEquals(QuickShareUi.Phase.CANT_UNDO, h.q.phase)
        assertEquals("Nothing to undo.", h.q.message)
    }

    @Test fun aCancelTooLateFallsBackToStop() = runTest {
        val h = playing(status = Status.OPENING)
        h.api.fail["commandCancel"] = { apiError("conflict") }
        h.c.quickUndo(); runCurrent()
        assertEquals(QuickShareUi.Phase.STOPPED, h.q.phase)
        assertTrue(h.api.called("commandCancel"))
    }

    @Test fun undoErrorsAreShown() = runTest {
        playing(status = Status.QUEUED).run { api.fail["commandCancel"] = { IOException("gone") }; c.quickUndo(); runCurrent()
            assertEquals(QuickShareUi.Phase.CANT_UNDO, q.phase); assertEquals("Couldn’t reach Living Room TV.", q.message) }
        playing().run { api.fail["control"] = { apiError("unsupported") }; c.quickUndo(); runCurrent()
            assertEquals(QuickShareUi.Phase.CANT_UNDO, q.phase); assertEquals("The current player doesn’t support that.", q.message) }
    }

    @Test fun undoWithoutAConnection() = runTest {
        val h = playing()
        h.c.forget(h.tvId)
        h.c.quickUndo(); runCurrent()
        assertEquals(QuickShareUi.Phase.CANT_UNDO, h.q.phase)
        assertEquals("Couldn’t reach Living Room TV.", h.q.message)
    }

    @Test fun anotherItemPlayingIsNotStopped() = runTest {
        val api = FakeReceiverApi(allowedToPlay().copy(nowPlaying = NowPlaying(itemId = "i-other", status = Status.PLAYING, capabilities = listOf("stop"))))
        val h = h(api)
        h.share(netflix)
        h.c.quickUndo(); runCurrent()
        assertEquals(QuickShareUi.Phase.CANT_UNDO, h.q.phase)
        assertFalse(api.called("control"))
    }

    @Test fun whatTheTvSaysIsPlayingForThisCommandIsStopped() = runTest {
        val api = FakeReceiverApi(allowedToPlay())
        api.onCommand = { b ->
            api.emit(StreamMessage.SnapshotMsg(api.snapshot.copy(nowPlaying = NowPlaying(itemId = "i-x", commandId = b.commandId, status = Status.PLAYING, capabilities = listOf("stop")))))
            CommandResult(b.commandId, Status.PLAYING)
        }
        val h = h(api)
        h.share(netflix)
        h.c.quickUndo(); runCurrent()
        assertEquals(QuickShareUi.Phase.STOPPED, h.q.phase)
        assertTrue(api.called("control stop i-x null"))
    }

    @Test fun undoNeedsASentCast() = runTest {
        val h = h()
        h.c.quickUndo()
        assertNull(h.ui.quick)
        h.c.quickShareRefused("Nothing was shared.")
        h.c.quickUndo()
        assertEquals(QuickShareUi(QuickShareUi.Phase.REFUSED, message = "Nothing was shared."), h.q)
    }

    // ---- change and close ------------------------------------------------------------------------------

    @Test fun changeTakesBackWhatItCanAndOpensThePreview() = runTest {
        val h = h(FakeReceiverApi(), resolve = "resolve.json")
        h.api.onCommand = { CommandResult(it.commandId, Status.AWAITING) }
        h.share(youtube)
        val first = h.q.commandId!!
        h.c.quickChange(); runCurrent()
        assertTrue(h.api.called("commandCancel $first"))
        assertEquals(QuickShareUi.Phase.REVIEW, h.q.phase)
        assertTrue(h.q.opensPreview)
        assertNotEquals(first, h.ui.preview!!.commandId)
        assertEquals(youtube, h.ui.preview!!.link!!.url)
    }

    @Test fun changeLeavesWhatIsPlaying() = runTest {
        val h = playing()
        h.c.quickChange(); runCurrent()
        assertFalse(h.api.called("commandCancel"))
        assertEquals(QuickShareUi.Phase.REVIEW, h.q.phase)
    }

    @Test fun changeNeedsATv() = runTest {
        val h = h()
        h.c.quickChange()
        assertNull(h.ui.quick)
        h.c.quickShareRefused("Nothing was shared.")
        h.c.quickChange()
        assertEquals(QuickShareUi.Phase.REFUSED, h.q.phase)
        // A failure before anything was sent still offers the preview.
        h.api.fail["command"] = { apiError("forbidden") }
        h.share(netflix)
        h.c.quickChange(); runCurrent()
        assertEquals(QuickShareUi.Phase.REVIEW, h.q.phase)
        assertFalse(h.api.called("commandCancel"))
    }

    @Test fun closingWhileCheckingDropsTheShare() = runTest {
        val api = FakeReceiverApi(allowedToPlay()).apply { onEvents = { flow { awaitCancellation() } } }
        val h = h(api)
        h.share(netflix)
        h.c.clearQuickShare()
        assertNull(h.ui.quick)
        assertNull(h.ui.preview)
        advanceTimeBy(AppController.QUICK_CONNECT_MS + 1); runCurrent()
        assertNull(h.ui.quick)
        assertNull(h.ui.preview)
    }

    @Test fun closingAfterSendingKeepsTheCast() = runTest {
        val h = h()
        h.share(netflix)
        h.c.clearQuickShare()
        assertNull(h.ui.quick)
        assertEquals(1, h.ui.commands.size)
    }
}
