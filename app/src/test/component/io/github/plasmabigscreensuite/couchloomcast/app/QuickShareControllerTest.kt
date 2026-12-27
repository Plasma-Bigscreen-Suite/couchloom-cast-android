package io.github.plasmabigscreensuite.couchloomcast.app

import io.github.plasmabigscreensuite.couchloomcast.net.UnreadableAnswerException
import io.github.plasmabigscreensuite.couchloomcast.core.CastProgress
import io.github.plasmabigscreensuite.couchloomcast.core.CastStage
import io.github.plasmabigscreensuite.couchloomcast.core.CommandResult
import io.github.plasmabigscreensuite.couchloomcast.core.Detail
import io.github.plasmabigscreensuite.couchloomcast.core.Fixtures
import io.github.plasmabigscreensuite.couchloomcast.core.LinkValidator
import io.github.plasmabigscreensuite.couchloomcast.core.MediaApp
import io.github.plasmabigscreensuite.couchloomcast.core.NowPlaying
import io.github.plasmabigscreensuite.couchloomcast.core.OutgoingCommand
import io.github.plasmabigscreensuite.couchloomcast.core.Partial
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.core.Permissions
import io.github.plasmabigscreensuite.couchloomcast.core.QuickShare.Reason
import io.github.plasmabigscreensuite.couchloomcast.core.ResolveResponse
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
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
import kotlinx.coroutines.CompletableDeferred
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
        assertEquals("Stremio TV", h.ui.commands.single().playerName)
        assertEquals(CastStage.PLAYING, h.ui.quickStage)
        assertEquals("Alpine Light", h.q.media!!.title)
        assertEquals("Living Room TV", h.q.tvName)
        assertEquals(h.ui.commands.single().commandId, h.q.commandId)
        assertEquals("stremio", h.ui.commands.single().body.player)
        // The share is done: nothing waits in the app.
        assertNull(h.ui.preview)
        assertNull(h.ui.pendingShare)
        assertTrue(h.api.calls.any { it.startsWith("resolve ") && netflix in it })
    }

    @Test fun aSearchIsSentAtOnceAndTheOtherMatchesWaitBehindChange() = runTest {
        val h = h()
        h.api.onResolve = { WireJson.decodeFromJsonElement(Fixtures.response("resolve-music-search.json")) }
        h.api.onCommand = { CommandResult(it.commandId, Status.OPENING) }
        h.share("https://open.spotify.com/track/4PTG3Z6ehGkBFwjybzWkR8")
        assertEquals(QuickShareUi.Phase.SENT, h.q.phase)
        val cmd = h.ui.commands.single()
        assertEquals(0, cmd.body.candidate)
        assertEquals("couchside", cmd.body.player)
        assertEquals("June Vale Violet Hour", cmd.title)
        assertTrue(h.q.media!!.isSearch)
        h.c.quickChange(); runCurrent()
        assertTrue(h.q.opensPreview)
        assertEquals(2, h.ui.preview!!.resolve!!.candidates.size)
        h.c.chooseCandidate(1); h.c.send("play_now"); runCurrent()
        assertEquals("Violet Hour", h.ui.commands.last().title)
        assertEquals(1, h.ui.commands.last().body.candidate)
        assertNotEquals("another intent", cmd.commandId, h.ui.commands.last().commandId)
    }

    @Test fun anAlreadyOpenConnectionIsReused() = runTest {
        val h = h()
        h.c.acquire("app"); runCurrent()
        h.share(netflix)
        assertEquals(QuickShareUi.Phase.SENT, h.q.phase)
        assertEquals(1, h.api.opens)
    }

    @Test fun askingIsSentAndUndoCancelsIt() = runTest {
        val h = h(FakeReceiverApi(), resolve = "resolve.json")
        h.api.onCommand = { CommandResult(it.commandId, Status.AWAITING, requestId = "r-1") }
        h.share(youtube)
        assertEquals(QuickShareUi.Phase.SENT, h.q.phase)
        assertEquals(CastStage.AWAITING, h.ui.quickStage)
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

    @Test fun aProblemIsSaidOnTheSheet() = runTest {
        h().run { api.fail["resolve"] = { apiError("invalid_request") }; share(netflix); blocked("error invalid_request") }
        h().run { api.onResolve = { resolved("resolve-matched.json").copy(candidates = emptyList()) }; share(netflix); blocked("This TV can’t open that link.") }
    }

    @Test fun aLinkTheTvCantMatchIsSaidInTheTvsWords() = runTest {
        val h = h()
        h.api.onResolve = { WireJson.decodeFromJsonElement(Fixtures.noMatch()) }
        h.share("https://www.imdb.com/title/tt0560816/")
        h.blocked(Fixtures.NO_MATCH)
        // The same answer in the app's own preview: no candidate, so there is nothing to send either.
        h.c.previewLink(h.tvId, "https://www.imdb.com/title/tt0560816/"); runCurrent()
        assertNull(h.ui.preview!!.error)
        assertEquals(Fixtures.NO_MATCH, h.ui.preview!!.resolve!!.problem!!.message)
        h.c.send("play_now"); runCurrent()
        assertTrue("nothing was sent", h.commands.isEmpty())
    }

    @Test fun aCandidateWithoutAPreviewIsNeverSent() = runTest {
        val h = h()
        h.api.onResolve = { resolved("resolve-matched.json").copy(previewId = null) }
        h.share(netflix)
        h.blocked("This TV can’t open that link.")
        h.c.send("play_now"); runCurrent()
        assertTrue("nothing was sent", h.commands.isEmpty())
        assertFalse(h.ui.preview!!.sending)
    }

    @Test fun anUnreadableAnswerIsNotCalledSilence() = runTest {
        val h = h()
        h.api.fail["resolve"] = { UnreadableAnswerException(IllegalArgumentException()) }
        h.share(netflix)
        h.blocked("The TV’s answer couldn’t be read")
    }

    private fun H.blocked(why: String) {
        assertEquals(QuickShareUi.Phase.BLOCKED, q.phase)
        assertEquals(why, q.message)
        assertTrue("nothing was sent", commands.isEmpty())
    }

    private fun H.offline() {
        assertEquals(QuickShareUi.Phase.OFFLINE, q.phase)
        assertTrue("nothing was sent", commands.isEmpty())
    }

    @Test fun aTvThatStopsAnsweringCanBeTriedAgain() = runTest {
        val h = h()
        h.api.fail["resolve"] = { IOException("gone") }
        h.share(netflix)
        h.offline()
        h.api.fail.clear()
        h.c.quickRetry(); runCurrent()
        assertEquals(CastStage.PLAYING, h.ui.quickStage)
        assertEquals(1, h.commands.size)
    }

    @Test fun aSilentTvIsReportedAfterAWhile() = runTest {
        val api = FakeReceiverApi(allowedToPlay()).apply { onEvents = { flow { awaitCancellation() } } }
        val h = h(api)
        h.share(netflix)
        assertEquals(QuickShareUi.Phase.CONNECTING, h.q.phase)
        advanceTimeBy(AppController.QUICK_CONNECT_MS + 1); runCurrent()
        h.offline()
        assertFalse(api.called("resolve"))
    }

    /** Seen on a phone: Android cut the network 5 s after the app left, and the try from then failed 10 ms after the share began. */
    @Test fun aShareIsNotJudgedByATryFromBeforeIt() = runTest {
        val api = FakeReceiverApi(allowedToPlay())
        val works = api.onEvents
        val h = h(api)
        h.c.acquire("app"); runCurrent()
        val back = CompletableDeferred<Unit>()
        api.onEvents = { flow { back.await(); throw IOException("timeout") } }
        api.drop(); advanceTimeBy(1_001); runCurrent()
        assertEquals(Connection.Connecting, h.ui.connection)
        h.c.release("app"); advanceTimeBy(9_000)
        api.onEvents = works
        h.c.quickShare(PendingShare.Links(listOf(LinkValidator.validate(netflix)!!)), null)
        h.c.acquire("sheet")
        back.complete(Unit); runCurrent()
        assertEquals(QuickShareUi.Phase.SENT, h.q.phase)
        assertEquals(1, h.commands.size)
        assertEquals("one new try, not one for the share and one for its sheet", 3, api.opens)
    }

    /** The connection was already dead, and the phone hears of it just as the share begins. */
    @Test fun aConnectionFoundDeadAsTheShareBeginsIsReplaced() = runTest {
        val h = h()
        h.c.acquire("app"); runCurrent()
        h.api.drop()
        h.share(netflix)
        assertEquals(QuickShareUi.Phase.SENT, h.q.phase)
        assertEquals(2, h.api.opens)
        assertEquals(1, h.commands.size)
        // And if the TV really is gone, that one new try says so.
        val gone = h()
        gone.c.acquire("app"); runCurrent()
        gone.api.onEvents = { emptyFlow() }; gone.api.drop()
        gone.share(netflix)
        gone.offline()
        assertEquals(2, gone.api.opens)
    }

    @Test fun aTvThatRefusesTheConnectionIsReportedAtOnce() = runTest {
        val api = FakeReceiverApi(allowedToPlay())
        val works = api.onEvents
        api.onEvents = { emptyFlow() }
        val h = h(api)
        h.share(netflix)
        h.offline()
        // The TV is back: trying again connects now, not when the next automatic try is due.
        api.onEvents = works
        h.c.quickRetry(); runCurrent()
        assertEquals(QuickShareUi.Phase.SENT, h.q.phase)
    }

    @Test fun aTvThatRemovedThisPhoneNeedsTheApp() = runTest {
        val api = FakeReceiverApi(allowedToPlay()).apply { onEvents = { kotlinx.coroutines.flow.flowOf(StreamMessage.Closed(401, "revoked", null)) } }
        h(api).run { share(netflix); reviewed(Reason.TV_UNUSABLE, opensPreview = true) }
    }

    @Test fun anUnavailableDefaultTvIsNeverReplaced() = runTest {
        // Two TVs, the default doesn't answer: no cast, and the other one isn't even contacted.
        val api = FakeReceiverApi(allowedToPlay()).apply { onEvents = { emptyFlow() } }
        val h = h(api, others = listOf("tv-bedroom"))
        h.c.setShareTv(h.tvId)
        h.share(netflix)
        h.offline()
        assertEquals(h.tvId, h.ui.activeTvId)
        // The default is no longer paired: the person chooses.
        h.c.forget(h.tvId); runCurrent()
        h.c.setShareTv(h.tvId)
        h.share(netflix)
        h.reviewed(Reason.CHOOSE_TV)
    }

    @Test fun aSharingTargetForAnUnusableTvStartsTheAppThere() = runTest {
        val h = h(others = listOf("tv-bedroom"))
        h.store.markRevoked(h.tvId); runCurrent()
        h.share(netflix, shortcut = h.tvId)
        h.reviewed(Reason.TV_UNUSABLE)
        assertEquals(h.tvId, h.ui.activeTvId)
    }

    // ---- the same share twice --------------------------------------------------------------------------

    @Test fun theSameShareOnItsWayIsNotSentTwice() = runTest {
        val h = h()
        h.api.onCommand = { CommandResult(it.commandId, Status.OPENING) }
        repeat(2) { h.c.quickShare(PendingShare.Links(listOf(LinkValidator.validate(netflix)!!)), null) }
        runCurrent()
        h.share(netflix)
        assertEquals(1, h.commands.size)
        // Once the TV has it, sharing it again is a wish of its own.
        h.api.emit(h.event(Status.READY)); runCurrent()
        h.share(netflix)
        assertEquals(2, h.commands.size)
        assertEquals("each with its own id", 2, h.commands.toSet().size)
    }

    // ---- the TV's word, after the answer -----------------------------------------------------------------

    private var revision = 0L
    private fun H.event(status: String, detail: Detail? = null, id: String = q.commandId!!): StreamMessage {
        revision = maxOf(revision, ui.snapshot!!.revision) + 1
        return StreamMessage.Event(io.github.plasmabigscreensuite.couchloomcast.core.EventEnvelope("event", revision, "command", kotlinx.serialization.json.buildJsonObject {
            put("command_id", kotlinx.serialization.json.JsonPrimitive(id)); put("status", kotlinx.serialization.json.JsonPrimitive(status))
            detail?.let { put("detail", WireJson.encodeToJsonElement(Detail.serializer(), it)) }
        }))
    }

    private fun TestScope.opening(): H = h().also { h ->
        h.api.onCommand = { CommandResult(it.commandId, Status.OPENING) }
        h.api.onCommandStatus = { CommandResult(it, Status.OPENING) }
        h.share(netflix)
        assertEquals(CastStage.OPENING, h.ui.quickStage)
    }

    @Test fun acceptedThenFailed() = runTest {
        val h = opening()
        h.api.emit(h.event(Status.FAILED, Detail("player_missing", "Stremio TV is not installed"))); runCurrent()
        assertEquals(CastStage.FAILED, h.ui.quickStage)
        assertEquals("Stremio TV is not installed", h.ui.commands.single().result!!.detail!!.message)
        assertEquals(1, h.commands.size)
    }

    @Test fun everyStepIsFollowed() = runTest {
        val h = opening()
        for ((status, detail, stage) in listOf(
            Triple(Status.AWAITING, null, CastStage.AWAITING),
            Triple(Status.OPENING, Detail(phase = "resolving"), CastStage.RESOLVING),
            Triple(Status.OPENING, Detail(phase = "opening_app"), CastStage.OPENING),
            Triple(Status.OPENING, Detail(phase = "searching"), CastStage.SEARCHING),
            Triple(Status.READY, Detail(shown = "item"), CastStage.READY),
            Triple(Status.PLAYING, null, CastStage.PLAYING),
        )) {
            h.api.emit(h.event(status, detail)); runCurrent()
            assertEquals(stage, h.ui.quickStage)
        }
    }

    @Test fun anEventThatOvertakesTheAnswerCounts() = runTest {
        val h = h()
        h.api.onCommand = { b ->
            h.api.emit(h.event(Status.FAILED, Detail("x", "Not installed"), b.commandId)); runCurrent()
            CommandResult(b.commandId, Status.OPENING, revision = revision - 1)
        }
        h.share(netflix)
        assertEquals(CastStage.FAILED, h.ui.quickStage)
    }

    @Test fun aMissedEventIsAskedFor() = runTest {
        val h = opening()
        h.api.onCommandStatus = { CommandResult(it, Status.READY) }
        advanceTimeBy(AppController.CONFIRM_POLL_MS + 1); runCurrent()
        assertEquals(CastStage.READY, h.ui.quickStage)
        assertEquals(1, h.commands.size)
        // Nothing more is asked once it is settled.
        val asked = h.api.calls.count { it.startsWith("commandStatus") }
        advanceTimeBy(AppController.CONFIRM_LIMIT_MS); runCurrent()
        assertEquals(asked, h.api.calls.count { it.startsWith("commandStatus") })
    }

    @Test fun withoutAnyNewsItIsUnconfirmedNotFailedAndNotResent() = runTest {
        val h = opening()
        advanceTimeBy(AppController.CONFIRM_LIMIT_MS + 1); runCurrent()
        assertEquals(CastStage.UNCONFIRMED, h.ui.quickStage)
        h.c.quickRetry(); runCurrent()
        assertEquals("never sent again", 1, h.commands.size)
        // Late news still counts.
        h.api.emit(h.event(Status.PLAYING)); runCurrent()
        assertEquals(CastStage.PLAYING, h.ui.quickStage)
    }

    @Test fun theTvsOwnDoubtIsShownAndSettledLater() = runTest {
        val h = opening()
        h.api.emit(h.event(Status.OPENING, Detail("uncertain", "Stremio TV accepted this but has not confirmed that it plays"))); runCurrent()
        assertEquals(CastStage.UNCONFIRMED, h.ui.quickStage)
        h.c.quickRetry(); runCurrent()
        assertEquals("never sent again", 1, h.commands.size)
        // It is asked about again after a reconnect.
        h.api.onCommandStatus = { CommandResult(it, Status.READY) }
        h.api.drop(); runCurrent()
        h.c.retryConnection(); runCurrent()
        assertEquals(CastStage.READY, h.ui.quickStage)
    }

    @Test fun approvalMayTakeLonger() = runTest {
        val h = h()
        h.api.onCommand = { CommandResult(it.commandId, Status.AWAITING) }
        h.api.onCommandStatus = { CommandResult(it, Status.AWAITING) }
        h.share(netflix)
        advanceTimeBy(2 * AppController.CONFIRM_LIMIT_MS); runCurrent()
        assertEquals(CastStage.AWAITING, h.ui.quickStage)
        advanceTimeBy(AppController.APPROVAL_LIMIT_MS); runCurrent()
        assertEquals(CastStage.UNCONFIRMED, h.ui.quickStage)
    }

    @Test fun whatHappenedDuringADropIsAskedAfterReconnecting() = runTest {
        val h = opening()
        h.api.onCommandStatus = { CommandResult(it, Status.PLAYING, revision = 1) }
        h.api.drop(); runCurrent()
        h.c.retryConnection(); runCurrent()
        assertEquals("the TV counts anew after a restart", CastStage.PLAYING, h.ui.quickStage)
        assertEquals(1, h.commands.size)
    }

    // ---- failures while sending ----------------------------------------------------------------------

    @Test fun aRefusedCastSaysWhy() = runTest {
        val h = h()
        h.api.fail["command"] = { apiError("forbidden") }
        h.share(netflix)
        assertEquals(QuickShareUi.Phase.SENT, h.q.phase)
        assertEquals(CastStage.FAILED, h.ui.quickStage)
        assertEquals("error forbidden", h.ui.commands.single().result!!.detail!!.message)
    }

    @Test fun aTvWithoutAUsableAppIsNotAskedInVainAndChangeStillQueues() = runTest {
        val h = h()
        val away: ResolveResponse = WireJson.decodeFromJsonElement(Fixtures.response("resolve-uncontrollable.json"))
        h.api.onResolve = { away }
        h.share(netflix)
        assertEquals(QuickShareUi.Phase.BLOCKED, h.q.phase)
        assertEquals("Stremio TV is installed but cannot be controlled; its control hook is missing", h.q.message)
        assertEquals(0, h.commands.size)
        h.api.onResolve = { away.copy(candidates = away.candidates.map { c -> c.copy(players = c.players.map { it.copy(availability = "unreachable") }) }) }
        h.api.onCommand = { CommandResult(it.commandId, Status.QUEUED) }
        h.c.quickChange(); runCurrent()
        h.c.chooseCandidate(0); h.c.send("queue"); runCurrent()
        assertNull("the TV picks the app that is away", h.ui.commands.single().body.player)
        assertEquals(CastStage.QUEUED, CastProgress.stage(h.ui.commands.single()))
    }

    @Test fun aLostAnswerIsLookedUpNotSentAgain() = runTest {
        val h = h()
        h.api.fail["command"] = { IOException("timeout") }
        h.share(netflix)
        assertEquals(CastStage.CHECKING, h.ui.quickStage)
        h.c.quickRetry(); runCurrent()
        assertEquals("unknown: no second try", 1, h.commands.size)
        h.api.onCommandStatus = { CommandResult(it, Status.READY) }
        advanceTimeBy(AppController.CONFIRM_POLL_MS + 1); runCurrent()
        assertEquals(CastStage.READY, h.ui.quickStage)
        assertEquals(1, h.commands.size)
        assertNull("the sheet says it itself", h.ui.notice)
    }

    @Test fun anEventBeforeTheLossSettlesIt() = runTest {
        val h = h()
        h.api.fail["command"] = {
            h.api.emit(h.event(Status.PLAYING, id = h.q.commandId!!)); runCurrent()
            IOException("reset")
        }
        h.share(netflix)
        assertEquals(CastStage.PLAYING, h.ui.quickStage)
    }

    @Test fun aCastTheTvNeverGotIsSentAgainWithTheSameId() = runTest {
        val h = h()
        h.api.fail["command"] = { IOException("reset") }
        h.api.fail["commandStatus"] = { apiError("not_found", 404) }
        h.share(netflix)
        advanceTimeBy(AppController.CONFIRM_POLL_MS + 1); runCurrent()
        assertEquals(CastStage.NOT_RECEIVED, h.ui.quickStage)
        h.api.fail.clear()
        h.c.quickRetry(); runCurrent()
        assertEquals(CastStage.PLAYING, h.ui.quickStage)
        assertEquals(2, h.commands.size)
        assertEquals("one id, so the TV can't open it twice", 1, h.commands.toSet().size)
        assertEquals(1, h.ui.commands.size)
    }

    /** A lost cast the TV says it doesn't know, sent again and refused with [code]. */
    private fun TestScope.refusedAgain(code: String): H = h().also { h ->
        h.api.fail["command"] = { IOException("reset") }
        h.api.fail["commandStatus"] = { apiError("not_found", 404) }
        h.share(netflix)
        advanceTimeBy(AppController.CONFIRM_POLL_MS + 1); runCurrent()
        assertEquals(CastStage.NOT_RECEIVED, h.ui.quickStage)
        h.api.fail["command"] = { apiError(code, 409) }
    }

    @Test fun aSecondTryTheTvAlreadyHasIsNotAFailure() = runTest {
        val h = refusedAgain("conflict")
        h.api.fail.remove("commandStatus")
        h.api.onCommandStatus = { CommandResult(it, Status.OPENING) }
        h.c.quickRetry(); runCurrent()
        assertEquals("the TV says how far it is", CastStage.OPENING, h.ui.quickStage)
        h.api.onCommandStatus = { CommandResult(it, Status.PLAYING) }
        advanceTimeBy(AppController.CONFIRM_POLL_MS + 1); runCurrent()
        assertEquals("and is followed", CastStage.PLAYING, h.ui.quickStage)
        assertEquals(2, h.commands.size)
    }

    private fun TestScope.staysInDoubt(code: String) {
        val h = refusedAgain(code)
        h.c.quickRetry(); runCurrent()
        assertEquals(CastStage.UNCONFIRMED, h.ui.quickStage)
        h.c.quickRetry(); advanceTimeBy(AppController.CONFIRM_LIMIT_MS); runCurrent()
        assertEquals("no third try", 2, h.commands.size)
        // Late news still counts.
        h.api.emit(h.event(Status.READY)); runCurrent()
        assertEquals(CastStage.READY, h.ui.quickStage)
    }

    @Test fun anIdTheTvUsedButWontDescribeStaysInDoubt() = runTest { staysInDoubt("conflict") }

    @Test fun aSecondTryWithAnExpiredPreviewStaysInDoubt() = runTest { staysInDoubt("expired") }

    @Test fun retryNeedsAShareAndAConnection() = runTest {
        val h = h()
        h.c.quickRetry(); h.c.quickOpenLink()
        assertNull(h.ui.quick)
        h.api.fail["command"] = { IOException("reset") }
        h.api.fail["commandStatus"] = { apiError("not_found", 404) }
        h.share(netflix)
        advanceTimeBy(AppController.CONFIRM_POLL_MS + 1); runCurrent()
        h.c.forget(h.tvId); runCurrent()
        h.c.quickRetry(); runCurrent()
        assertEquals(1, h.commands.size)
    }

    // ---- half a success ------------------------------------------------------------------------------

    private val partial = Detail(player = "couchside", partial = Partial("ui_not_opened", "Music is playing, but Couchside could not open.", "show"))

    private fun TestScope.halfway(): H = opening().also { it.api.emit(it.event(Status.PLAYING, partial)); runCurrent(); assertEquals(CastStage.PARTIAL, it.ui.quickStage) }

    @Test fun showOpensTheScreenWithoutPlayingAgain() = runTest {
        val h = halfway()
        h.api.onCommandShow = { CommandResult(it, Status.PLAYING, detail = Detail(player = "couchside", shown = "now_playing"), revision = 9_000) }
        h.c.showOnTv(h.q.commandId!!)
        assertEquals("Asking Living Room TV again…", h.q.message)
        runCurrent()
        assertEquals(CastStage.PLAYING, h.ui.quickStage)
        assertNull(h.q.message)
        assertEquals(1, h.commands.size)
        assertEquals(1, h.api.calls.count { it == "commandShow ${h.q.commandId}" })
        // There is nothing left to show.
        h.c.showOnTv(h.q.commandId!!); runCurrent()
        assertEquals(1, h.api.calls.count { it.startsWith("commandShow") })
    }

    @Test fun showThatFailsSaysSo() = runTest {
        val h = halfway()
        fun show(): String? { h.c.showOnTv(h.q.commandId!!); runCurrent(); return h.q.message }
        h.api.onCommandShow = { CommandResult(it, Status.PLAYING, detail = partial, revision = 9_000) }
        assertEquals("the TV app still could not open. What plays goes on.", show())
        h.api.fail["commandShow"] = { IOException("gone") }
        assertEquals("Couldn’t reach Living Room TV.", show())
        h.api.fail["commandShow"] = { apiError("conflict", 409) }
        assertEquals("error conflict", show())
        // Without the sheet the app says it.
        val id = h.q.commandId!!
        h.c.clearQuickShare()
        h.c.showOnTv(id); runCurrent()
        assertEquals("error conflict", h.ui.notice)
        h.c.forget(h.tvId); runCurrent()
        h.c.showOnTv(id); runCurrent()
        assertEquals("Couldn’t reach Living Room TV.", h.ui.notice)
    }

    // ---- the link or the files -------------------------------------------------------------------------

    private val photo = PendingShare.Files(listOf(SharedItem("content://media/1", "image/jpeg", "a.jpg", 1)))

    @Test fun theChoiceSendsNothingByItself() = runTest {
        val h = h(others = listOf("tv-bedroom"))
        h.c.quickShareChoice(PendingShare.Links(listOf(LinkValidator.validate(netflix)!!)), photo, h.tvId); runCurrent()
        assertEquals(QuickShareUi.Phase.CHOOSE, h.q.phase)
        assertTrue(h.commands.isEmpty())
        h.c.quickOpenLink(); runCurrent()
        assertEquals(CastStage.PLAYING, h.ui.quickStage)
        assertEquals("to the TV of the sharing target", h.tvId, h.q.tvId)
    }

    @Test fun filesGoToTheAppsOwnFlow() = runTest {
        val h = h(others = listOf("tv-bedroom"))
        h.c.quickSharePicture(MediaApp.IMDB, photo, h.tvId)
        assertEquals(QuickShareUi.Phase.PICTURE_ONLY, h.q.phase)
        h.c.quickOpenLink(); h.c.quickRetry()
        assertEquals("there is no link to open", QuickShareUi.Phase.PICTURE_ONLY, h.q.phase)
        h.c.shareFiles(photo, h.tvId); runCurrent()
        assertNull(h.ui.quick)
        assertEquals(photo, h.ui.pendingShare)
        assertEquals(h.tvId, h.ui.activeTvId)
        h.c.shareFiles(photo, "tv-gone"); h.c.shareFiles(photo, null)
        assertEquals(h.tvId, h.ui.activeTvId)
        assertTrue(h.commands.isEmpty())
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
