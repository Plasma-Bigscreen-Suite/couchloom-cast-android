package io.github.plasmabigscreensuite.couchloomcast.app

import io.github.plasmabigscreensuite.couchloomcast.core.TvCapabilities
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorTvStats
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorProfile
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorCreated
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorCapabilities
import io.github.plasmabigscreensuite.couchloomcast.core.EncoderAbility
import io.github.plasmabigscreensuite.couchloomcast.core.CommandResult
import io.github.plasmabigscreensuite.couchloomcast.core.Detail
import io.github.plasmabigscreensuite.couchloomcast.core.EventEnvelope
import io.github.plasmabigscreensuite.couchloomcast.core.LinkValidator
import io.github.plasmabigscreensuite.couchloomcast.core.Media
import io.github.plasmabigscreensuite.couchloomcast.core.OutgoingCommand
import io.github.plasmabigscreensuite.couchloomcast.core.PROTOCOL_VERSION
import io.github.plasmabigscreensuite.couchloomcast.core.PendingShare
import io.github.plasmabigscreensuite.couchloomcast.core.Queue
import io.github.plasmabigscreensuite.couchloomcast.core.QueueItem
import io.github.plasmabigscreensuite.couchloomcast.core.Snapshot
import io.github.plasmabigscreensuite.couchloomcast.core.SnapshotReader
import io.github.plasmabigscreensuite.couchloomcast.core.StaleRevision
import io.github.plasmabigscreensuite.couchloomcast.core.ErrorBody
import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.core.TextInputState
import io.github.plasmabigscreensuite.couchloomcast.core.TransferState
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import io.github.plasmabigscreensuite.couchloomcast.net.Endpoint
import io.github.plasmabigscreensuite.couchloomcast.net.PinMismatchException
import io.github.plasmabigscreensuite.couchloomcast.net.StreamMessage
import io.github.plasmabigscreensuite.couchloomcast.store.Settings
import io.github.plasmabigscreensuite.couchloomcast.store.TvStore
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeReceiverApi
import io.github.plasmabigscreensuite.couchloomcast.testing.MemoryPrefs
import io.github.plasmabigscreensuite.couchloomcast.testing.PlainSealer
import io.github.plasmabigscreensuite.couchloomcast.testing.apiError
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.transfer.SourceMeta
import io.github.plasmabigscreensuite.couchloomcast.transfer.SourceReader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import javax.net.ssl.SSLException

/** The controller with a scripted receiver: connection, preview and send, queue, control, history, photos. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppControllerTest {
    private val pin = "q3Vt8bW1fixtureZp0Lk7Hn2xYcR5sDmA9eJ4uGvT6o"

    class Reader(private val bytes: ByteArray = ByteArray(10), private val size: Long = bytes.size.toLong()) : SourceReader {
        override fun describe(item: SharedItem) = SourceMeta("clip.mp4", size, "video/mp4")
        override fun open(item: SharedItem): InputStream = ByteArrayInputStream(bytes)
    }

    inner class H(val scope: TestScope, val api: FakeReceiverApi = FakeReceiverApi(), paired: Boolean = true, reader: SourceReader = Reader()) {
        val store = TvStore(MemoryPrefs(), PlainSealer())
        val settings = Settings(MemoryPrefs())
        val endpoints = mutableListOf<Endpoint>()
        var seen: ((String) -> Unit)? = null
        val tvId = api.snapshot.tv.id
        init { if (paired) store.add(tvId, "Living Room TV", "192.0.2.10", 8771, pin, "d-1", "tok-1") }
        val c = AppController(scope.backgroundScope, store, settings, reader, { "Alex’s Pixel" }) { e, s -> endpoints += e; seen = s; api }
        val ui get() = c.ui.value
        fun online() { c.acquire("app"); scope.runCurrent() }
    }

    private fun TestScope.h(api: FakeReceiverApi = FakeReceiverApi(), paired: Boolean = true, reader: SourceReader = Reader()) = H(this, api, paired, reader)

    // ---- connection ------------------------------------------------------------------------------

    @Test fun connectsWithTheSealedTokenAndLoadsHistory() = runTest {
        val h = h()
        h.online()
        assertEquals(Connection.Online, h.ui.connection)
        assertEquals(Endpoint("192.0.2.10", 8771, pin, "tok-1"), h.endpoints.single())
        assertEquals(h.api.snapshot.revision, h.ui.queue!!.revision)
        assertTrue(h.ui.history.loaded)
        assertEquals("Alpine Light", h.ui.history.items.single().title)
        h.c.acquire("another") // a second holder shares the socket
        runCurrent()
        assertEquals(1, h.api.opens)
    }

    @Test fun nothingToConnectTo() = runTest {
        val h = h(paired = false)
        h.online()
        assertEquals(Connection.None, h.ui.connection)
        assertTrue(h.endpoints.isEmpty())
    }

    @Test fun refusesTvsWithoutTrust() = runTest {
        val h = h()
        h.store.markIdentityChanged(h.tvId); runCurrent()
        h.online()
        assertEquals(Connection.IdentityChanged, h.ui.connection)
        val r = h()
        r.store.markRevoked(r.tvId); runCurrent()
        r.online()
        assertEquals(Connection.Revoked, r.ui.connection)
        val s = h()
        s.store.update(s.tvId) { it.copy(sealedToken = "unreadable") }; runCurrent()
        s.online()
        assertEquals(Connection.Revoked, s.ui.connection)
    }

    @Test fun releaseDisconnectsAfterAGracePeriod() = runTest {
        val h = h()
        h.online()
        h.c.release("app")
        advanceTimeBy(14_000)
        assertEquals(Connection.Online, h.ui.connection)
        h.c.acquire("another"); h.c.release("another") // a new holder inside the grace period restarts it
        advanceTimeBy(15_001)
        assertEquals(Connection.None, h.ui.connection)
    }

    @Test fun nobodyLetsGoOfAnothersHoldOrOfItsOwnTwice() = runTest {
        val h = h()
        h.online()
        h.c.release("stranger"); advanceTimeBy(16_000)
        assertEquals("the app still holds it", Connection.Online, h.ui.connection)
        h.c.acquire("mirror"); h.c.acquire("mirror")
        h.c.release("app"); h.c.release("app"); advanceTimeBy(16_000)
        assertEquals("the mirror still holds it", Connection.Online, h.ui.connection)
        h.c.release("mirror"); advanceTimeBy(14_000)
        h.c.release("mirror"); advanceTimeBy(1_001) // too late to put it off
        assertEquals(Connection.None, h.ui.connection)
    }

    /** Android cuts the network of an app in the background: a try to connect hangs, and fails once the app is back. */
    private fun FakeReceiverApi.cutOff(): CompletableDeferred<Unit> {
        val back = CompletableDeferred<Unit>()
        onEvents = { flow { back.await(); throw IOException("timeout") } }
        return back
    }

    @Test fun nobodyThereMeansNoReconnecting() = runTest {
        val h = h()
        h.online()
        h.api.onEvents = { flow { throw IOException("timeout") } }
        h.c.release("app"); advanceTimeBy(5_000)
        h.api.drop(); advanceTimeBy(9_000)
        assertEquals("no try that nobody waits for", 1, h.api.opens)
        assertTrue(h.ui.connection is Connection.Offline)
        advanceTimeBy(60_000)
        assertEquals(Connection.None, h.ui.connection)
        assertEquals(1, h.api.opens)
    }

    @Test fun aHolderInTheBackgroundKeepsReconnecting() = runTest {
        val h = h()
        h.online()
        h.c.acquire("mirror"); h.c.release("app"); advanceTimeBy(20_000)
        h.api.drop(); advanceTimeBy(1_001); runCurrent()
        assertEquals(Connection.Online, h.ui.connection)
        assertEquals(2, h.api.opens)
    }

    @Test fun comingBackReplacesATryFromBefore() = runTest {
        val api = FakeReceiverApi()
        val works = api.onEvents
        val back = api.cutOff()
        val h = h(api)
        h.online()
        h.c.release("app"); advanceTimeBy(10_000)
        assertEquals(Connection.Connecting, h.ui.connection)
        api.onEvents = works
        h.c.acquire("app"); back.complete(Unit); runCurrent()
        assertEquals("not judged by the old try", Connection.Online, h.ui.connection)
        assertEquals(2, api.opens)
        // A second screen leaves the try that is under way alone.
        val slow = h(FakeReceiverApi().apply { cutOff() })
        slow.online(); slow.c.acquire("another"); runCurrent()
        assertEquals(1, slow.api.opens)
    }

    @Test fun comingBackBetweenTwoTriesConnectsNow() = runTest {
        val h = h()
        h.online()
        h.c.release("app"); h.api.drop(); runCurrent()
        assertTrue(h.ui.connection is Connection.Offline)
        h.c.acquire("app"); runCurrent()
        assertEquals(Connection.Online, h.ui.connection)
    }

    @Test fun droppedSocketGoesOfflineAndReconnectsWithBackoff() = runTest {
        val h = h()
        h.online()
        h.api.onEvents = { kotlinx.coroutines.flow.flow { throw IOException("reset") } }
        h.api.drop(); runCurrent()
        assertEquals(Connection.Offline("The TV didn’t answer."), h.ui.connection)
        advanceTimeBy(1_001); runCurrent()
        assertEquals(Connection.Offline("reset"), h.ui.connection)
        val opens = h.api.opens
        advanceTimeBy(1_500); runCurrent()
        assertEquals("backoff doubled", opens, h.api.opens)
        advanceTimeBy(600); runCurrent()
        assertEquals(opens + 1, h.api.opens)
        h.api.onEvents = { kotlinx.coroutines.flow.flow { throw IOException() } }
        advanceTimeBy(4_001); runCurrent()
        assertEquals(Connection.Offline("The TV didn’t answer."), h.ui.connection)
    }

    /** A connection that opens but whose first state the app couldn't read: the stream leaves it out. */
    private fun FakeReceiverApi.withoutFirstState(vararg then: StreamMessage) {
        onEvents = { flow { emit(StreamMessage.Opened(socket)); then.forEach { emit(it) }; kotlinx.coroutines.awaitCancellation() } }
    }

    @Test fun theNextEventFetchesAStateThatCouldNotBeRead() = runTest {
        val h = h()
        h.api.withoutFirstState(StreamMessage.Event(EventEnvelope("event", 99, "photos")))
        h.online()
        assertEquals(Connection.Online, h.ui.connection)
        assertEquals(h.api.snapshot, h.ui.snapshot)
        advanceTimeBy(60_000)
        assertEquals("the connection is kept", 1, h.api.opens)
    }

    @Test fun aConnectionWithoutAStateIsTriedAgain() = runTest {
        val h = h()
        val works = h.api.onEvents
        h.api.withoutFirstState()
        h.online(); advanceTimeBy(9_999)
        assertEquals(Connection.Connecting, h.ui.connection)
        advanceTimeBy(2)
        assertEquals(Connection.Offline("The TV’s state couldn’t be read."), h.ui.connection)
        h.api.onEvents = works
        advanceTimeBy(5_001); runCurrent()
        assertEquals(Connection.Online, h.ui.connection)
        advanceTimeBy(60_000)
        assertEquals("and kept", 2, h.api.opens)
    }

    @Test fun beingRemovedCountsWithoutAState() = runTest {
        val h = h()
        h.api.withoutFirstState(StreamMessage.Event(EventEnvelope("event", 99, "revoked")))
        h.online()
        assertEquals(Connection.Revoked, h.ui.connection)
    }

    @Test fun closedSocketExplainsWhy() = runTest {
        val h = h()
        h.online()
        h.api.emit(StreamMessage.Closed(403, "forbidden", null)); h.api.drop(); runCurrent()
        assertEquals(Connection.Offline("unauthorized"), h.ui.connection)
        h.c.retryConnection(); runCurrent()
        h.api.emit(StreamMessage.Closed(1006, "", IOException("x"))); h.api.drop(); runCurrent()
        assertEquals(Connection.Offline("The TV didn’t answer."), h.ui.connection)
    }

    @Test fun pinMismatchOnTheSocketMarksTheIdentity() = runTest {
        val h = h()
        h.online()
        h.api.emit(StreamMessage.Closed(-1, "", IOException("handshake", PinMismatchException("other"))))
        runCurrent()
        assertEquals(Connection.IdentityChanged, h.ui.connection)
        assertTrue(h.store.tvs.value.single().identityChanged)
        advanceTimeBy(60_000)
        assertEquals("no reconnect after an identity change", 1, h.api.opens)
    }

    @Test fun unauthorizedSocketMeansRemoved() = runTest {
        val h = h()
        h.online()
        h.api.emit(StreamMessage.Closed(401, "", null)); runCurrent()
        assertEquals(Connection.Revoked, h.ui.connection)
        assertTrue(h.store.tvs.value.single().revoked)
        assertNull(h.ui.snapshot)
    }

    @Test fun anotherReceiverAtTheAddressIsRefused() = runTest {
        val api = FakeReceiverApi()
        val h = h(api)
        api.snapshot = api.snapshot.copy(tv = api.snapshot.tv.copy(id = "someone-else"))
        h.online()
        assertEquals(Connection.IdentityChanged, h.ui.connection)
        assertTrue(h.store.tvs.value.single().identityChanged)
    }

    @Test fun newerProtocolAsksForAnUpdate() = runTest {
        val api = FakeReceiverApi()
        api.snapshot = api.snapshot.copy(protocol = PROTOCOL_VERSION + 1)
        val h = h(api)
        h.online()
        assertTrue((h.ui.connection as Connection.Offline).reason.contains("newer"))
    }

    @Test fun renamedTvIsStored() = runTest {
        val api = FakeReceiverApi()
        api.snapshot = api.snapshot.copy(tv = api.snapshot.tv.copy(name = "Den TV"))
        val h = h(api)
        h.online()
        assertEquals("Den TV", h.store.tvs.value.single().name)
    }

    @Test fun selectTvSwitchesAndIgnoresTheCurrentOne() = runTest {
        val h = h()
        h.online()
        h.c.selectTv(h.tvId); runCurrent()
        assertEquals(1, h.api.opens)
        h.store.add("tv-2", "Bedroom TV", "192.0.2.11", 8771, pin, "d-2", "tok-2"); runCurrent()
        h.c.selectTv("tv-2"); runCurrent()
        assertEquals("tv-2", h.ui.activeTvId)
        assertEquals(Connection.IdentityChanged, h.ui.connection) // the fake answers with the first TV's snapshot
    }

    // ---- events --------------------------------------------------------------------------------------

    private fun ev(s: Snapshot, name: String, data: kotlinx.serialization.json.JsonElement?, rev: Long = s.revision + 1) =
        StreamMessage.Event(EventEnvelope("event", rev, name, data))

    @Test fun eventsFoldIntoTheSnapshot() = runTest {
        val h = h()
        h.online()
        val s = h.ui.snapshot!!
        h.api.emit(ev(s, "text_input", buildJsonObject { put("focused", false) })); runCurrent()
        assertFalse(h.ui.snapshot!!.textInput!!.focused)
        h.api.emit(ev(s, "queue", buildJsonObject { }, rev = s.revision + 5)); runCurrent()
        assertTrue("a gap fetches a fresh snapshot", h.api.called("state"))
        h.api.emit(ev(s, "revoked", buildJsonObject { }, rev = h.ui.snapshot!!.revision + 1)); runCurrent()
        assertEquals(Connection.Revoked, h.ui.connection)
    }

    @Test fun duplicateEventsAndEventsBeforeTheSnapshotAreIgnored() = runTest {
        val h = h()
        h.api.onEvents = { kotlinx.coroutines.flow.flowOf(ev(h.api.snapshot, "queue", buildJsonObject { })) }
        h.online()
        assertNull(h.ui.snapshot)
        val g = h()
        g.online()
        val before = g.ui.snapshot
        g.api.emit(ev(before!!, "queue", buildJsonObject { }, rev = before.revision)); runCurrent()
        assertEquals(before, g.ui.snapshot)
    }

    @Test fun commandEventsUpdateTheJournal() = runTest {
        val h = h()
        h.online()
        previewAndWait(h)
        h.c.send("ask"); runCurrent()
        val id = h.ui.commands.single().commandId
        h.api.emit(ev(h.ui.snapshot!!, "command", buildJsonObject { put("command_id", id); put("status", Status.PLAYING) })); runCurrent()
        assertEquals(Status.PLAYING, h.ui.commands.single().result!!.status)
    }

    @Test fun mirrorSignalsAreForwarded() = runTest {
        val h = h()
        h.online()
        val got = mutableListOf<JsonObject>()
        backgroundScope.launchCollect(h.c, got)
        runCurrent()
        val sig = buildJsonObject { put("type", "mirror_signal"); put("mirror_id", "m-1") }
        h.api.emit(StreamMessage.MirrorSignal(sig)); runCurrent()
        assertEquals(listOf(sig), got)
        assertTrue(h.c.sendMirrorSignal("m-1", buildJsonObject { put("candidate", "c") }))
        val sent = WireJson.parseToJsonElement(h.api.socket.sent.single()).jsonObject
        assertEquals("m-1", sent["mirror_id"]!!.jsonPrimitive.content)
        assertEquals("c", sent["candidate"]!!.jsonPrimitive.content)
        h.c.release("app"); advanceTimeBy(16_000)
        assertFalse("no socket, nothing sent", h.c.sendMirrorSignal("m-1", buildJsonObject { }))
    }

    private fun kotlinx.coroutines.CoroutineScope.launchCollect(c: AppController, into: MutableList<JsonObject>) =
        launch { c.mirrorSignals.collect { into += it } }

    // ---- preview and send ---------------------------------------------------------------------------

    private val link = "https://youtu.be/ALPINELIGHT?t=734"

    private fun TestScope.previewAndWait(h: H) { h.c.previewLink(h.tvId, link); runCurrent() }

    @Test fun previewResolvesWithTheDefaultPlayer() = runTest {
        val h = h()
        h.online()
        previewAndWait(h)
        val p = h.ui.preview!!
        assertFalse(p.loading)
        assertEquals("vacuumtube", p.player)
        assertEquals("Alpine Light", p.resolve!!.candidates.single().media.title)
        h.c.setPreviewPlayer("browser", remember = true)
        h.c.setStartTimeOn(false)
        assertEquals("browser", h.ui.preview!!.player)
        assertTrue(h.ui.preview!!.rememberPlayer)
        h.c.closePreview()
        assertNull(h.ui.preview)
        h.c.setStartTimeOn(true)
        assertNull(h.ui.preview)
    }

    @Test fun previewRefusesNonLinksAndUnknownTvs() = runTest {
        val h = h()
        h.c.previewLink(h.tvId, "not a link")
        assertEquals("That doesn’t look like a web link.", h.ui.notice)
        h.c.previewLink("unknown", link)
        assertNull(h.ui.preview)
    }

    @Test fun previewOnAnotherTvSelectsIt() = runTest {
        val h = h()
        h.store.add("tv-2", "Bedroom TV", "192.0.2.11", 8771, pin, "d-2", "tok-2"); runCurrent()
        h.c.previewLink("tv-2", link); runCurrent()
        assertEquals("tv-2", h.ui.activeTvId)
        assertEquals("Bedroom TV", h.ui.preview!!.tvName)
    }

    @Test fun previewWithoutAConnectionIsOffline() = runTest {
        val h = h()
        h.c.previewLink(h.tvId, link) // active TV, never acquired: selectTv is not needed, no api yet
        assertEquals("offline", h.ui.preview!!.error)
    }

    @Test fun previewErrorsAreShown() = runTest {
        val h = h()
        h.online()
        h.api.fail["resolve"] = { apiError("unsupported") }
        previewAndWait(h)
        assertEquals("error unsupported", h.ui.preview!!.error)
        h.api.fail["resolve"] = { IOException() }
        previewAndWait(h)
        assertEquals("offline", h.ui.preview!!.error)
        h.api.fail.clear()
        h.c.previewLink(h.tvId, link); h.c.closePreview(); runCurrent()
        assertNull("a closed preview stays closed", h.ui.preview)
        h.api.onResolve = { io.github.plasmabigscreensuite.couchloomcast.core.ResolveResponse("pv") }
        previewAndWait(h)
        assertNull(h.ui.preview!!.player)
    }

    @Test fun pendingLinksPreviewTheChosenOne() = runTest {
        val h = h()
        h.online()
        h.c.chooseLink(1) // nothing pending: no change
        assertNull(h.ui.pendingShare)
        h.c.previewPendingLink(h.tvId)
        assertNull(h.ui.preview)
        val links = PendingShare.Links(listOf(LinkValidator.validate("https://example.com/a")!!, LinkValidator.validate(link)!!))
        h.c.setPendingShare(links)
        h.c.chooseLink(1)
        h.c.previewPendingLink(h.tvId); runCurrent()
        assertEquals(link, h.ui.preview!!.link!!.url)
    }

    @Test fun sendConfirmedClearsThePreviewAndTheShare() = runTest {
        val h = h()
        h.online()
        h.c.setPendingShare(PendingShare.Links(listOf(LinkValidator.validate(link)!!)))
        previewAndWait(h)
        h.c.setStartTimeOn(false)
        h.settings.set("private_session", true); runCurrent()
        var done: OutgoingCommand? = null
        h.c.send("ask") { done = it }
        assertTrue(h.ui.preview!!.sending)
        runCurrent()
        assertEquals(OutgoingCommand.Phase.CONFIRMED, done!!.phase)
        assertNull(done!!.body.startTime)
        assertTrue(done!!.body.private)
        assertNull(h.ui.preview)
        assertNull(h.ui.pendingShare)
    }

    @Test fun sendRejectedOrLostKeepsThePreview() = runTest {
        val h = h()
        h.online()
        previewAndWait(h)
        h.api.fail["command"] = { apiError("forbidden", 403) }
        var out: OutgoingCommand? = null
        h.c.send("ask") { out = it }; runCurrent()
        assertEquals(OutgoingCommand.Phase.REJECTED, out!!.phase)
        assertEquals("forbidden", out!!.result!!.detail!!.code)
        assertFalse(h.ui.preview!!.sending)
        h.api.fail["command"] = { IOException() }
        h.c.send("ask") { out = it }; runCurrent()
        assertEquals(OutgoingCommand.Phase.UNCERTAIN, out!!.phase)
        assertEquals("one journal entry per intent", 1, h.ui.commands.size)
        assertEquals(734.0, out!!.body.startTime!!, 0.0)
    }

    @Test fun sendNeedsTheShownTvOnline() = runTest {
        val h = h()
        h.c.send("ask") // no preview
        h.online()
        previewAndWait(h)
        h.api.emit(StreamMessage.Closed(1001, "", null)); h.api.drop(); runCurrent()
        h.c.send("ask")
        assertEquals("Reconnect to Living Room TV first.", h.ui.notice)
        assertFalse(h.api.called("command"))
    }

    @Test fun sendIgnoresAPreviewWithoutResultOrCandidate() = runTest {
        val h = h()
        h.online()
        h.api.fail["resolve"] = { IOException() }
        previewAndWait(h)
        h.c.send("ask")
        h.api.fail.clear()
        h.api.onResolve = { io.github.plasmabigscreensuite.couchloomcast.core.ResolveResponse("pv") }
        previewAndWait(h)
        h.c.send("ask")
        assertFalse(h.api.called("command"))
    }

    @Test fun lostCommandIsReconciledOnReconnect() = runTest {
        val h = h()
        h.online()
        previewAndWait(h)
        h.api.onCommand = { throw IOException() }
        h.c.send("ask"); runCurrent()
        val id = h.ui.commands.single().commandId
        // Found: adopted, never resent.
        h.api.onCommandStatus = { CommandResult(it, Status.QUEUED) }
        h.api.drop(); advanceTimeBy(1_100); runCurrent()
        assertEquals(OutgoingCommand.Phase.CONFIRMED, h.ui.commands.single().phase)
        assertEquals("Your cast reached Living Room TV.", h.ui.notice)
        assertEquals(1, h.api.calls.count { it.startsWith("command ") })
        assertTrue(h.api.called("commandStatus $id"))
    }

    @Test fun reconcileOutcomes() = runTest {
        val h = h()
        h.online()
        previewAndWait(h)
        h.api.onCommand = { throw IOException() }
        h.c.send("ask"); runCurrent()
        val id = h.ui.commands.single().commandId
        h.api.fail["commandStatus"] = { apiError("internal", 500) }
        h.api.drop(); advanceTimeBy(1_100); runCurrent()
        assertEquals(OutgoingCommand.Phase.UNCERTAIN, h.ui.commands.single().phase)
        h.api.fail["commandStatus"] = { IOException() }
        h.api.drop(); advanceTimeBy(1_100); runCurrent()
        assertEquals(OutgoingCommand.Phase.UNCERTAIN, h.ui.commands.single().phase)
        h.api.fail["commandStatus"] = { apiError("not_found", 404) }
        h.api.drop(); advanceTimeBy(1_100); runCurrent()
        assertEquals(OutgoingCommand.Phase.NOT_RECEIVED, h.ui.commands.single().phase)
        assertEquals(id, h.ui.uncertain!!.commandId)
        // The person reviews and sends again: same id, same TV.
        h.c.resendAfterReview("unknown")
        h.c.resendAfterReview(id)
        assertEquals(id, h.ui.preview!!.commandId)
        h.api.onCommand = { CommandResult(it.commandId, Status.PLAYING) }
        h.c.send("ask"); runCurrent()
        assertEquals(id, h.api.calls.last { it.startsWith("command ") }.split(" ")[1])
    }

    @Test fun resendIsRefusedUnlessNotReceived() = runTest {
        val h = h()
        h.online()
        previewAndWait(h)
        h.c.send("ask"); runCurrent()
        previewAndWait(h)
        val before = h.ui.preview!!.commandId
        h.c.resendAfterReview(h.ui.commands.single().commandId)
        assertEquals(before, h.ui.preview!!.commandId)
    }

    @Test fun awaitingRequestCanBeQueuedOrCanceled() = runTest {
        val h = h()
        h.online()
        h.c.cancelRequest("c-1"); h.c.requestToQueue("c-2"); runCurrent()
        assertTrue(h.api.called("commandCancel c-1"))
        assertTrue(h.api.called("commandToQueue c-2"))
    }

    // ---- queue --------------------------------------------------------------------------------------

    private fun item(id: String) = QueueItem(id, media = Media("movie", title = id), can = listOf("move", "remove"))
    private fun queued(api: FakeReceiverApi, vararg ids: String) {
        api.snapshot = api.snapshot.copy(queue = Queue(ids.map(::item), revision = api.snapshot.revision))
    }

    @Test fun moveIsOptimisticUntilTheTvAnswers() = runTest {
        val api = FakeReceiverApi(); queued(api, "a", "b", "c")
        val h = h(api)
        h.online()
        h.c.moveDown("a"); runCurrent()
        assertEquals(listOf("b", "a", "c"), h.ui.queue!!.items.map { it.itemId })
        assertTrue(api.called("queueMove a c ${api.snapshot.revision}"))
        // The TV's queue event with the move applied ends the overlay; the next move goes out.
        val s = h.ui.snapshot!!
        api.emit(ev(s, "queue", WireJson.encodeToJsonElement(Queue.serializer(), Queue(listOf(item("b"), item("a"), item("c")))))); runCurrent()
        assertFalse(h.ui.queue!!.isPending)
        h.c.moveUp("c"); runCurrent()
        assertTrue(api.called("queueMove c a ${s.revision + 1}"))
    }

    @Test fun moveEdgesDoNothing() = runTest {
        val api = FakeReceiverApi(); queued(api, "a", "b")
        val h = h(api)
        h.c.moveUp("a"); h.c.moveQueueItem("a", null) // no queue yet
        h.online()
        h.c.moveUp("a"); h.c.moveDown("b"); h.c.moveQueueItem("x", null); runCurrent()
        assertFalse(api.called("queueMove"))
        h.c.release("app"); advanceTimeBy(16_000)
        h.c.moveQueueItem("a", null) // offline: the overlay shows, nothing is sent
        assertTrue(h.ui.queue!!.isPending)
        assertFalse(api.called("queueMove"))
    }

    @Test fun staleRevisionAdoptsTheTvsQueue() = runTest {
        val api = FakeReceiverApi(); queued(api, "a", "b", "c")
        val h = h(api)
        h.online()
        val latest = Queue(listOf(item("c"), item("b")), revision = 40)
        val body = WireJson.encodeToJsonElement(StaleRevision.serializer(), StaleRevision(ErrorBody("stale_revision"), latest, 40)).jsonObject
        api.fail["queueMove"] = { apiError("stale_revision", 409, body) }
        h.c.moveDown("a"); runCurrent()
        assertEquals(listOf("c", "b"), h.ui.queue!!.items.map { it.itemId })
        assertEquals(40L, h.ui.queue!!.revision)
        assertNotNull(h.ui.queue!!.notice)
    }

    @Test fun staleRevisionWithoutABodyAsksForTheState() = runTest {
        val api = FakeReceiverApi(); queued(api, "a", "b", "c")
        val h = h(api)
        h.online()
        api.fail["queueMove"] = { apiError("stale_revision", 409) }
        api.snapshot = api.snapshot.copy(queue = Queue(listOf(item("c")), revision = 50))
        h.c.moveDown("a"); runCurrent()
        assertEquals(listOf("c"), h.ui.queue!!.items.map { it.itemId })
        // And when even the state can't be read, the known order stays with the notice.
        api.fail["state"] = { IOException() }
        val h2 = h(FakeReceiverApi().also { queued(it, "a", "b") }); h2.online()
        h2.api.fail["queueMove"] = { apiError("stale_revision", 409) }
        h2.api.fail["state"] = { IOException() }
        h2.c.moveDown("a"); runCurrent()
        assertEquals(listOf("a", "b"), h2.ui.queue!!.items.map { it.itemId })
        assertFalse(h2.ui.queue!!.isPending)
    }

    /** The TV's state as the app reads it, when its queue is [queue]. */
    private fun FakeReceiverApi.sendsQueue(queue: String, revision: Long) {
        val sent = WireJson.encodeToJsonElement(Snapshot.serializer(), snapshot).jsonObject
        snapshot = SnapshotReader.read(JsonObject(sent + ("queue" to WireJson.parseToJsonElement(queue)) + ("revision" to JsonPrimitive(revision))))
    }

    @Test fun anUnreadableQueueKeepsTheLastKnownOneWithoutEdits() = runTest {
        val api = FakeReceiverApi(); queued(api, "a", "b")
        val h = h(api)
        h.online()
        val people = h.ui.snapshot!!.queue.contributors
        val s = h.ui.snapshot!!
        api.sendsQueue("7", s.revision + 1)
        h.api.emit(ev(s, "queue", JsonPrimitive(7))); runCurrent()
        assertEquals(listOf("a", "b"), h.ui.queue!!.items.map { it.itemId })
        assertTrue(h.ui.queue!!.items.all { it.can.isEmpty() })
        assertEquals(people, h.ui.snapshot!!.queue.contributors)
        h.c.moveDown("a"); h.c.moveQueueItem("b", "a"); runCurrent()
        assertFalse("no move against a queue that could not be read", h.api.called("queueMove"))
        // Other news doesn't bring the edits back; a queue that can be read does.
        h.api.emit(ev(h.ui.snapshot!!, "text_input", buildJsonObject { put("focused", false) })); runCurrent()
        assertTrue(h.ui.queue!!.items.all { it.can.isEmpty() })
        h.api.emit(ev(h.ui.snapshot!!, "queue", WireJson.encodeToJsonElement(Queue.serializer(), Queue(listOf(item("b"), item("a")))))); runCurrent()
        assertEquals(listOf("b", "a"), h.ui.queue!!.items.map { it.itemId })
        h.c.moveDown("b"); runCurrent()
        assertTrue(h.api.called("queueMove"))
    }

    @Test fun aMoveUnderWayEndsWithAQueueThatCannotBeRead() = runTest {
        val api = FakeReceiverApi(); queued(api, "a", "b")
        val h = h(api)
        h.online()
        h.c.moveDown("a"); runCurrent()
        assertTrue(h.ui.queue!!.isPending)
        val s = h.ui.snapshot!!
        api.sendsQueue("""{"items":[7]}""", s.revision + 1)
        h.api.emit(ev(s, "queue", JsonPrimitive(7))); runCurrent()
        assertFalse(h.ui.queue!!.isPending)
        assertEquals(listOf("a", "b"), h.ui.queue!!.items.map { it.itemId })
    }

    @Test fun aRefusedMoveKeepsTheKnownQueueWhenTheNewOneCannotBeRead() = runTest {
        val api = FakeReceiverApi(); queued(api, "a", "b")
        val h = h(api)
        h.online()
        api.sendsQueue("7", 50)
        api.fail["queueMove"] = { apiError("stale_revision", 409) }
        h.c.moveDown("a"); runCurrent()
        assertEquals(listOf("a", "b"), h.ui.queue!!.items.map { it.itemId })
        assertTrue(h.ui.queue!!.items.all { it.can.isEmpty() })
        assertEquals(50L, h.ui.queue!!.revision)
    }

    @Test fun withoutAKnownQueueThereIsNothingToKeep() = runTest {
        val h = h()
        h.api.sendsQueue("7", 50)
        h.online()
        assertEquals(Connection.Online, h.ui.connection)
        assertTrue(h.ui.queue!!.items.isEmpty())
    }

    @Test fun otherMoveErrorsExplainAndRestore() = runTest {
        val api = FakeReceiverApi(); queued(api, "a", "b")
        val h = h(api)
        h.online()
        api.fail["queueMove"] = { apiError("forbidden", 403) }
        h.c.moveDown("a"); runCurrent()
        assertEquals("error forbidden", h.ui.queue!!.notice)
        assertEquals(listOf("a", "b"), h.ui.queue!!.items.map { it.itemId })
        api.fail["queueMove"] = { IOException() }
        h.c.moveDown("a"); runCurrent()
        assertEquals("Couldn’t reach the TV. Nothing changed.", h.ui.queue!!.notice)
    }

    @Test fun removeAndRetry() = runTest {
        val h = h()
        h.online()
        h.c.removeQueueItem("i"); h.c.retryQueueItem("j"); runCurrent()
        assertTrue(h.api.called("queueRemove i"))
        assertTrue(h.api.called("queueRetry j"))
    }

    // ---- control and remote ---------------------------------------------------------------------------

    @Test fun controlFollowsCapabilitiesAndVolumeMode() = runTest {
        val h = h()
        h.c.control("play") // nothing playing yet
        h.online()
        val np = h.ui.snapshot!!.nowPlaying!!
        listOf("play" to null, "seek_by" to 10.0, "volume_set" to 0.4, "volume_up" to null, "mute" to null, "next" to null).forEach { (a, v) -> h.c.control(a, v) }
        runCurrent()
        assertTrue(h.api.called("control play ${np.itemId} null"))
        assertTrue(h.api.called("control seek_by ${np.itemId} 10.0"))
        assertTrue(h.api.called("control volume_set ${np.itemId} 0.4"))
        assertTrue(h.api.called("control volume_up"))
        assertTrue(h.api.called("control mute"))
        assertFalse("next isn't offered", h.api.called("control next"))
        val step = np.copy(volume = np.volume!!.copy(mode = "step"), capabilities = emptyList())
        h.api.emit(ev(h.ui.snapshot!!, "now_playing", WireJson.encodeToJsonElement(io.github.plasmabigscreensuite.couchloomcast.core.NowPlaying.serializer(), step))); runCurrent()
        h.api.calls.clear()
        listOf("volume_set", "volume_down", "unmute", "seek_by").forEach { h.c.control(it) }
        runCurrent()
        assertEquals(listOf("control volume_down ${np.itemId} null", "control unmute ${np.itemId} null"), h.api.calls.toList())
        val none = step.copy(volume = null)
        h.api.emit(ev(h.ui.snapshot!!, "now_playing", WireJson.encodeToJsonElement(io.github.plasmabigscreensuite.couchloomcast.core.NowPlaying.serializer(), none))); runCurrent()
        h.api.calls.clear()
        listOf("volume_set", "volume_up", "mute").forEach { h.c.control(it) }
        runCurrent()
        assertTrue(h.api.calls.isEmpty())
    }

    @Test fun remoteKeysAreAllowListed() = runTest {
        val h = h()
        h.online()
        h.c.remoteKey("up"); h.c.remoteKey("power_off"); runCurrent()
        assertTrue(h.api.called("remoteKey up"))
        assertFalse(h.api.called("remoteKey power_off"))
    }

    @Test fun textGoesOnlyToAnAuthorizedFocusedField() = runTest {
        val h = h()
        h.c.remoteText("x")
        h.online()
        h.c.remoteText("y".repeat(600)); runCurrent()
        assertTrue(h.api.called("remoteText " + "y".repeat(512)))
        listOf(TextInputState(focused = false, authorized = true), TextInputState(focused = true, authorized = false)).forEach { t ->
            h.api.emit(ev(h.ui.snapshot!!, "text_input", WireJson.encodeToJsonElement(TextInputState.serializer(), t))); runCurrent()
            h.c.remoteText("z"); runCurrent()
        }
        assertFalse(h.api.called("remoteText z"))
    }

    @Test fun powerPhotosAndPrivacy() = runTest {
        val h = h()
        h.online()
        h.c.power(false); h.c.photos("goto", 3); h.c.setPrivateSession(true); h.c.setSetting("media_controls", false); runCurrent()
        assertTrue(h.api.called("power false"))
        assertTrue(h.api.called("photos goto 3"))
        assertTrue(h.api.called("setPrivate true"))
        assertTrue(h.ui.settings.privateSession)
        assertFalse(h.ui.settings.mediaControls)
    }

    @Test fun apiErrorsBecomeNotices() = runTest {
        val h = h()
        h.c.power(true)
        assertEquals("Not connected.", h.ui.notice)
        h.online()
        mapOf("forbidden" to "This phone doesn’t have permission for that on this TV.",
            "unsupported" to "The current player doesn’t support that.",
            "rate_limited" to "Slow down a moment, then try again.",
            "conflict" to "error conflict").forEach { (code, text) ->
            h.api.fail["power"] = { apiError(code) }
            h.c.power(true); runCurrent()
            assertEquals(text, h.ui.notice)
        }
        h.api.fail["power"] = { IOException() }
        h.c.power(true); runCurrent()
        assertEquals("Couldn’t reach the TV.", h.ui.notice)
        h.c.notice(null)
        h.api.fail["power"] = { apiError("unauthorized", 401) }
        h.c.power(true); runCurrent()
        assertEquals(Connection.Revoked, h.ui.connection)
    }

    @Test fun primaryActionFollowsThePermission() = runTest {
        val h = h()
        assertEquals("ask", h.c.primaryFor(listOf("ask", "play_now"))!!.action)
        h.online()
        h.api.emit(ev(h.ui.snapshot!!, "permissions", buildJsonObject { put("interrupt", "play_now") })); runCurrent()
        assertEquals("play_now", h.c.primaryFor(listOf("ask", "play_now"))!!.action)
    }

    // ---- history -------------------------------------------------------------------------------------

    @Test fun historyReplayDeleteAndClear() = runTest {
        val h = h()
        h.c.replay("h-1") // no TV active? there is one: preview opens offline
        assertEquals("offline", h.ui.preview!!.error)
        h.online()
        h.c.replay("h-1"); runCurrent()
        assertTrue(h.api.calls.any { it.startsWith("resolve") && it.contains("\"history_id\":\"h-1\"") })
        assertEquals("From history", h.ui.preview!!.inputLabel)
        h.c.deleteHistory("h-1"); h.c.clearHistory(); runCurrent()
        assertTrue(h.api.called("historyDelete h-1"))
        assertTrue(h.api.called("historyClear"))
    }

    @Test fun historyNeedsThePermission() = runTest {
        val api = FakeReceiverApi()
        api.snapshot = api.snapshot.copy(you = api.snapshot.you!!.copy(permissions = api.snapshot.you!!.permissions.copy(history = false)))
        val h = h(api)
        h.online()
        assertFalse(h.ui.history.enabled)
        assertFalse(api.called("history"))
    }

    @Test fun historyErrors() = runTest {
        val h = h()
        h.c.loadHistory() // offline: nothing
        h.api.fail["history"] = { apiError("forbidden", 403) }
        h.online()
        assertFalse(h.ui.history.enabled)
        assertTrue(h.ui.history.loaded)
        val g = h()
        g.api.fail["history"] = { apiError("internal", 500) }
        g.online()
        assertFalse(g.ui.history.loaded)
        assertTrue(g.ui.history.enabled)
        g.api.fail["history"] = { IOException() }
        g.c.loadHistory(); runCurrent()
        assertFalse(g.ui.history.loaded)
        assertEquals(2, g.api.calls.count { it == "history" })
    }

    @Test fun noTvMeansNoReplay() = runTest {
        val h = h(paired = false)
        h.c.replay("h-1")
        h.c.previewSelection(); h.c.previewWholeAlbum()
        assertNull(h.ui.preview)
    }

    // ---- TVs -------------------------------------------------------------------------------------------

    @Test fun preferredAndForget() = runTest {
        val h = h()
        h.store.add("tv-2", "Bedroom TV", "192.0.2.11", 8771, pin, "d-2", "tok-2"); runCurrent()
        h.c.setPreferred("tv-2"); runCurrent()
        assertTrue(h.ui.tvs.first { it.tvId == "tv-2" }.preferred)
        h.online()
        h.c.forget("tv-2"); runCurrent()
        assertEquals(h.tvId, h.ui.activeTvId)
        assertEquals(Connection.Online, h.ui.connection)
        h.c.forget(h.tvId); runCurrent()
        assertNull(h.ui.activeTvId)
        assertEquals(Connection.None, h.ui.connection)
        assertTrue(h.ui.tvs.isEmpty())
    }

    // ---- photos ------------------------------------------------------------------------------------------

    @Test fun albumsAndSelection() = runTest {
        val h = h()
        h.c.loadAlbums(); h.c.openAlbum("x") // offline: nothing
        assertFalse(h.ui.immich.loading)
        h.online()
        h.c.loadAlbums(); runCurrent()
        assertEquals(listOf("Italian summer", "Red bicycle"), h.ui.immich.albums.map { it.title })
        h.c.openAlbum("al-italian-summer"); runCurrent()
        val im = h.ui.immich
        assertEquals("Italian summer", im.albumTitle)
        val ids = im.items.map { it.assetId }
        h.c.toggleAsset(ids[1])
        h.c.setLive(true)
        assertFalse("live only for the whole album", h.ui.immich.live)
        h.c.previewSelection(); runCurrent()
        val input = WireJson.parseToJsonElement(h.api.calls.last { it.startsWith("resolve") }.removePrefix("resolve ")).jsonObject
        assertEquals(listOf(ids[1]), input["asset_ids"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertFalse("album_id" in input)
        h.c.selectAll(true); h.c.setLive(true)
        assertTrue(h.ui.immich.live)
        h.c.toggleAsset(ids[0])
        assertFalse("deselecting one ends live", h.ui.immich.live)
        h.c.toggleAsset(ids[0]); h.c.setLive(true)
        h.c.previewSelection(); runCurrent()
        val whole = WireJson.parseToJsonElement(h.api.calls.last { it.startsWith("resolve") }.removePrefix("resolve ")).jsonObject
        assertEquals("al-italian-summer", whole["album_id"]!!.jsonPrimitive.content)
        assertEquals("true", whole["live"]!!.jsonPrimitive.content)
        h.c.selectAll(false)
        assertFalse(h.ui.immich.live)
        h.c.previewSelection() // nothing chosen
        h.c.previewWholeAlbum(99); runCurrent()
        val all = WireJson.parseToJsonElement(h.api.calls.last { it.startsWith("resolve") }.removePrefix("resolve ")).jsonObject
        assertEquals(ids.size - 1, all["start_index"]!!.jsonPrimitive.content.toInt())
    }

    @Test fun albumErrors() = runTest {
        val h = h()
        h.online()
        h.api.fail["immichAlbums"] = { apiError("forbidden", 403) }
        h.c.loadAlbums(); runCurrent()
        assertEquals("forbidden", h.ui.immich.error)
        h.api.fail["immichAlbums"] = { IOException() }
        h.c.loadAlbums(); runCurrent()
        assertEquals("offline", h.ui.immich.error)
        h.api.fail["immichAlbum"] = { apiError("not_found", 404) }
        h.c.openAlbum("x"); runCurrent()
        assertEquals("not_found", h.ui.immich.error)
        h.api.fail["immichAlbum"] = { IOException() }
        h.c.openAlbum("x"); runCurrent()
        assertEquals("offline", h.ui.immich.error)
        h.c.setLive(true)
        assertFalse(h.ui.immich.live)
    }

    @Test fun wholeAlbumWithoutItemsOrId() = runTest {
        val h = h()
        h.online()
        h.c.previewWholeAlbum(); runCurrent()
        val input = WireJson.parseToJsonElement(h.api.calls.last { it.startsWith("resolve") }.removePrefix("resolve ")).jsonObject
        assertEquals(0, input["start_index"]!!.jsonPrimitive.content.toInt())
        assertFalse("album_id" in input)
    }

    // ---- transfer -----------------------------------------------------------------------------------------

    private val file = SharedItem("content://media/1", "video/mp4", null, null)

    private fun TestScope.settle(h: H, until: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!until() && System.currentTimeMillis() < end) { advanceTimeBy(100); runCurrent(); Thread.sleep(2) }
        assertTrue("condition not reached: ${h.ui.transfer}", until())
    }

    private fun transferEvent(h: H, state: String) {
        h.api.emit(ev(h.ui.snapshot!!, "transfer", WireJson.encodeToJsonElement(TransferState.serializer(), TransferState("t-1", state = state))))
    }

    @Test fun appUpdatesWaitForMirroringTransfersAndUse() = runTest {
        val h = h()
        assertNull("nothing going on", h.c.updateBlocker(manual = false))
        h.online()
        assertEquals("the app isn’t in use", h.c.updateBlocker(manual = false))
        assertNull("the person asked for it", h.c.updateBlocker(manual = true))
        h.c.mirrorPhase(MirrorUi.Phase.LIVE)
        assertEquals("screen mirroring stops", h.c.updateBlocker(manual = true))
        h.c.mirrorPhase(MirrorUi.Phase.STOPPED)
        h.c.startTransfer(file)
        settle(h) { h.ui.transfer?.phase == TransferUi.Phase.VALIDATING }
        assertEquals("the file transfer finishes", h.c.updateBlocker(manual = true))
        h.c.clearTransfer()
        assertNull(h.c.updateBlocker(manual = true))
    }

    @Test fun transferThenPreviewWhenTheTvIsReady() = runTest {
        val h = h()
        h.c.startTransfer(file) // no TV online
        assertEquals("Reconnect to Living Room TV first.", h.ui.notice)
        h.online()
        h.c.startTransfer(file)
        assertEquals("clip.mp4", h.ui.transfer!!.name)
        settle(h) { h.ui.transfer?.phase == TransferUi.Phase.VALIDATING }
        transferEvent(h, "ready")
        settle(h) { h.ui.preview != null }
        assertEquals(TransferUi.Phase.READY, h.ui.transfer!!.phase)
        assertTrue(h.api.calls.any { it.startsWith("resolve") && it.contains("\"transfer_id\":\"t-1\"") })
        h.c.clearTransfer()
        assertNull(h.ui.transfer)
        h.c.retryTransfer() // nothing to retry
        assertNull(h.ui.transfer)
    }

    @Test fun transferRejectedByTheTvOrTooSlow() = runTest {
        val h = h()
        h.online()
        h.c.startTransfer(file)
        settle(h) { h.ui.transfer?.phase == TransferUi.Phase.VALIDATING }
        transferEvent(h, "failed")
        settle(h) { h.ui.transfer?.phase == TransferUi.Phase.FAILED }
        assertEquals("The TV couldn’t play this file.", h.ui.transfer!!.message)
        h.api.onTransferCreate = { io.github.plasmabigscreensuite.couchloomcast.core.TransferCreated("t-2", 65536) }
        h.c.retryTransfer()
        settle(h) { h.ui.transfer?.phase == TransferUi.Phase.VALIDATING }
        advanceTimeBy(61_000); runCurrent()
        assertEquals("The TV is still checking the file. Try again.", h.ui.transfer!!.message)
    }

    @Test fun transferFailsOrIsCanceled() = runTest {
        val h = h(reader = Reader(size = 0))
        h.online()
        h.c.startTransfer(file)
        settle(h) { h.ui.transfer?.phase == TransferUi.Phase.FAILED }
        val g = h(reader = Reader(ByteArray(10)))
        g.online()
        g.api.onTransferCreate = { Thread.sleep(200); io.github.plasmabigscreensuite.couchloomcast.core.TransferCreated("t-9", 65536) }
        g.c.startTransfer(file)
        g.c.cancelTransfer()
        assertEquals(TransferUi.Phase.CANCELED, g.ui.transfer!!.phase)
        assertFalse("no id yet, nothing to delete", g.api.called("transferDelete"))
        g.api.onTransferCreate = { io.github.plasmabigscreensuite.couchloomcast.core.TransferCreated("t-1", 65536) }
        g.c.startTransfer(file)
        settle(g) { g.ui.transfer?.phase == TransferUi.Phase.VALIDATING }
        g.c.cancelTransfer(); runCurrent()
        assertTrue(g.api.called("transferDelete t-1"))
    }

    @Test fun readyTransferForAForgottenTvOpensNoPreview() = runTest {
        val h = h()
        h.online()
        h.c.startTransfer(file)
        settle(h) { h.ui.transfer?.phase == TransferUi.Phase.VALIDATING }
        transferEvent(h, "ready"); runCurrent()
        h.c.forget(h.tvId)
        settle(h) { h.ui.transfer?.phase == TransferUi.Phase.READY }
        assertNull(h.ui.activeTvId)
        assertNull(h.ui.preview)
        assertFalse(h.api.called("resolve"))
    }

    // ---- pairing edges ---------------------------------------------------------------------------------------

    private val qrTarget = io.github.plasmabigscreensuite.couchloomcast.core.PairTarget(
        "ad0436b5-4feb-4f07-99d4-3e69eefdeba9", "Living Room TV", "192.0.2.10", 8771, pin, offer = "offer-7KQ4MXD2")

    @Test fun infoClaimingAnotherKeyThanTlsIsAMismatch() = runTest {
        val h = h(paired = false)
        h.api.onInfo = { h.seen!!("B".repeat(43)); WireJson.decodeFromJsonElement(io.github.plasmabigscreensuite.couchloomcast.core.InfoResponse.serializer(), io.github.plasmabigscreensuite.couchloomcast.core.Fixtures.response("info.json")) }
        h.c.startPairing(qrTarget); runCurrent()
        val s = h.ui.pairing as io.github.plasmabigscreensuite.couchloomcast.core.PairingState.IdentityMismatch
        assertEquals("B".repeat(43), s.seenPin)
        assertFalse(h.api.called("pairStart"))
    }

    @Test fun tlsFailuresEndPairing() = runTest {
        val h = h(paired = false)
        h.api.fail["info"] = { SSLException("handshake", PinMismatchException("other")) }
        h.c.startPairing(qrTarget); runCurrent()
        assertTrue(h.ui.pairing is io.github.plasmabigscreensuite.couchloomcast.core.PairingState.IdentityMismatch)
        h.api.fail["info"] = { SSLException("bad record") }
        h.c.startPairing(qrTarget); runCurrent()
        val ended = h.ui.pairing as io.github.plasmabigscreensuite.couchloomcast.core.PairingState.Ended
        assertEquals(io.github.plasmabigscreensuite.couchloomcast.core.PairingState.EndReason.FAILED, ended.reason)
        h.api.fail["info"] = { SSLException(null as String?) }
        h.c.startPairing(qrTarget); runCurrent()
        assertTrue(h.ui.pairing is io.github.plasmabigscreensuite.couchloomcast.core.PairingState.Ended)
    }

    @Test fun aRefusedStartEndsPairing() = runTest {
        val h = h(paired = false)
        h.api.onInfo = { h.seen!!(pin); WireJson.decodeFromJsonElement(io.github.plasmabigscreensuite.couchloomcast.core.InfoResponse.serializer(), io.github.plasmabigscreensuite.couchloomcast.core.Fixtures.response("info.json")).copy(tvId = qrTarget.tvId!!) }
        h.api.fail["pairStart"] = { apiError("rate_limited", 429) }
        h.c.startPairing(qrTarget); runCurrent()
        assertTrue(h.ui.pairing.toString(), h.ui.pairing is io.github.plasmabigscreensuite.couchloomcast.core.PairingState.Ended)
        assertFalse(h.api.called("pairPoll"))
    }

    @Test fun aCodeThatCannotBeSentEndsPairing() = runTest {
        val h = h(paired = false)
        h.api.onInfo = { h.seen!!(pin); WireJson.decodeFromJsonElement(io.github.plasmabigscreensuite.couchloomcast.core.InfoResponse.serializer(), io.github.plasmabigscreensuite.couchloomcast.core.Fixtures.response("info.json")).copy(tvId = qrTarget.tvId!!, pairing = "available") }
        h.c.startPairing(qrTarget.copy(expectedPin = null, offer = null)); runCurrent()
        assertTrue(h.ui.pairing.toString(), h.ui.pairing is io.github.plasmabigscreensuite.couchloomcast.core.PairingState.Verify)
        h.c.confirmIdentity()
        assertTrue(h.ui.pairing.toString(), h.ui.pairing is io.github.plasmabigscreensuite.couchloomcast.core.PairingState.NeedCode)
        h.api.fail["pairStart"] = { IOException("gone") }
        h.c.submitCode("7KQ4-MXD2"); runCurrent()
        val ended = h.ui.pairing as io.github.plasmabigscreensuite.couchloomcast.core.PairingState.Ended
        assertEquals(io.github.plasmabigscreensuite.couchloomcast.core.PairingState.EndReason.FAILED, ended.reason)
        assertTrue(h.api.calls.toString(), h.api.called("pairStart 7KQ4-MXD2 null"))
    }

    @Test fun anUnansweredPollIsRetried() = runTest {
        val h = h(paired = false)
        h.api.onInfo = { h.seen!!(pin); WireJson.decodeFromJsonElement(io.github.plasmabigscreensuite.couchloomcast.core.InfoResponse.serializer(), io.github.plasmabigscreensuite.couchloomcast.core.Fixtures.response("info.json")).copy(tvId = qrTarget.tvId!!) }
        h.api.onPairStart = { io.github.plasmabigscreensuite.couchloomcast.core.PairStartResponse("p-1", "7KQ4-MXD2", "2099-01-01T00:00:00Z") }
        h.api.fail["pairPoll"] = { IOException("no answer") }
        h.c.startPairing(qrTarget); runCurrent()
        assertTrue(h.ui.pairing is io.github.plasmabigscreensuite.couchloomcast.core.PairingState.Waiting)
        assertEquals(1, h.api.calls.count { it == "pairPoll p-1" })
        advanceTimeBy(2_001); runCurrent()
        assertEquals(2, h.api.calls.count { it == "pairPoll p-1" })
        h.api.fail.remove("pairPoll")
        advanceTimeBy(2_001); runCurrent()
        assertEquals(qrTarget.tvId, h.store.tvs.value.single().tvId)
        assertEquals("tok-1", h.store.token(h.store.tvs.value.single()))
        // The approved TV is connected straight away.
        assertEquals(Connection.Online, h.ui.connection)
    }

    // ---- mirror ----------------------------------------------------------------------------------------------

    @Test fun theTvSaysWhetherItPlaysPhoneAudio() = runTest {
        val h = h()
        h.c.checkTvAudio()
        assertNull("no TV to ask", h.ui.tvPlaysAudio)
        h.online()
        h.api.fail["info"] = { IOException() }
        h.c.checkTvAudio()
        assertNull("no answer", h.ui.tvPlaysAudio)
        h.api.fail.clear()
        h.c.checkTvAudio()
        assertEquals("an older receiver names no capabilities", false, h.ui.tvPlaysAudio)
        val info = h.api.onInfo()
        h.api.onInfo = { info.copy(capabilities = TvCapabilities(MirrorCapabilities(audio = true))) }
        h.c.checkTvAudio()
        assertEquals(true, h.ui.tvPlaysAudio)
        assertNull("one TV's answer is not another's", h.ui.copy(activeTvId = "tv-other").tvPlaysAudio)
    }

    @Test fun mirrorSession() = runTest {
        val h = h()
        assertNull(h.c.mirrorCreate(noHardware))
        h.online()
        assertEquals("m-1", h.c.mirrorCreate(noHardware)!!.id)
        h.api.fail["mirrorStart"] = { IOException() }
        assertNull(h.c.mirrorCreate(noHardware))
        h.c.mirrorPhase(MirrorUi.Phase.LIVE, mirrorId = "m-1")
        h.c.mirrorPhase(MirrorUi.Phase.STOPPED, "done")
        assertEquals(MirrorUi(MirrorUi.Phase.STOPPED, "done", "m-1"), h.ui.mirror)
        h.c.mirrorStopRemote("m-1"); runCurrent()
        assertTrue(h.api.called("mirrorStop m-1"))
    }

    /** The TV's event can confirm a cast before its answer is here; the next link may be open by then. */
    @Test fun theAnswerToACastLeavesTheNextPreviewOpen() = runTest {
        val h = h()
        h.online()
        h.c.previewLink(h.ui.activeTvId!!, "https://youtu.be/first"); runCurrent()
        h.api.onCommand = {
            h.c.previewLink(h.ui.activeTvId!!, "https://youtu.be/second")
            CommandResult(it.commandId, "queued")
        }
        h.c.send("queue"); runCurrent()
        assertEquals(OutgoingCommand.Phase.CONFIRMED, h.ui.commands.single().phase)
        assertEquals("https://youtu.be/second", h.ui.preview?.link?.url)
        assertFalse(h.ui.preview!!.commandId == h.ui.commands.single().commandId)
        assertFalse("ready to send too", h.ui.preview!!.sending)
        // Its own answer still closes it.
        h.api.onCommand = { CommandResult(it.commandId, "queued") }
        h.c.send("queue"); runCurrent()
        assertNull(h.ui.preview)
    }

    private val noHardware = object : EncoderAbility {
        override fun hardware(codec: String) = false
        override fun keepsUp(codec: String, width: Int, height: Int, fps: Int) = false
    }

    @Test fun onlyATvThatKnowsMirrorOptionsIsToldThem() = runTest {
        val h = h()
        h.online()
        h.c.setMirrorProfile(MirrorProfile.BALANCED); runCurrent()
        // An older receiver, and one whose answer didn't come: the command id alone.
        assertEquals(MirrorProfile.BALANCED, h.c.mirrorCreate(noHardware, audio = true)!!.plan.profile)
        h.api.fail["info"] = { IOException() }
        assertFalse(h.c.mirrorCreate(noHardware, audio = true)!!.plan.audio)
        assertEquals(listOf("mirrorStart", "mirrorStart"), h.api.calls.filter { it.startsWith("mirrorStart") })
        h.api.fail.clear()
        val info = h.api.onInfo()
        fun tv(audio: Boolean) { h.api.onInfo = { info.copy(capabilities = TvCapabilities(MirrorCapabilities(audio = audio))) } }
        // Sound needs the phone's wish, the TV's ability and the TV's word for this session.
        tv(audio = false)
        assertFalse(h.c.mirrorCreate(noHardware, audio = true)!!.plan.audio)
        assertEquals("the same answer tells the switch", false, h.ui.tvPlaysAudio)
        tv(audio = true)
        assertFalse("the TV says no this time", h.c.mirrorCreate(noHardware, audio = true)!!.plan.audio)
        h.api.onMirrorStart = { MirrorCreated("m-2", audio = true) }
        assertTrue(h.c.mirrorCreate(noHardware, audio = true)!!.plan.audio)
        assertFalse(h.c.mirrorCreate(noHardware)!!.plan.audio)
        assertEquals(listOf("mirrorStart balanced false", "mirrorStart balanced true", "mirrorStart balanced true", "mirrorStart balanced false"),
            h.api.calls.filter { it.startsWith("mirrorStart ") })
    }

    @Test fun onlyATvThatTakesItIsToldHowFarTheSoundRunsAhead() = runTest {
        val h = h()
        h.online()
        h.c.setMirrorProfile(MirrorProfile.BALANCED); runCurrent()
        val info = h.api.onInfo()
        var measured = 0
        suspend fun start(tv: MirrorCapabilities?, audio: Boolean = true, ahead: Double? = 0.054): String {
            h.api.onInfo = { info.copy(capabilities = TvCapabilities(tv)) }
            h.c.mirrorCreate(noHardware, audio, soundAhead = { measured++; ahead })
            return h.api.calls.last { it.startsWith("mirrorStart") }
        }
        val takesIt = MirrorCapabilities(audio = true, soundAhead = true)
        assertEquals("mirrorStart", start(null))
        assertEquals("mirrorStart balanced true", start(MirrorCapabilities(audio = true)))
        assertEquals("without sound", "mirrorStart balanced false", start(takesIt, audio = false))
        assertEquals("a TV that plays none", "mirrorStart balanced false", start(takesIt.copy(audio = false)))
        assertEquals("nothing is measured for nothing", 0, measured)
        assertEquals("mirrorStart balanced true 0.054", start(takesIt))
        assertEquals("a phone that does not know", "mirrorStart balanced true", start(takesIt, ahead = null))
    }

    @Test fun theTvsMirrorNumbersAreNeverStale() = runTest {
        val h = h()
        h.c.mirrorTvStats(); runCurrent()  // no TV
        h.online()
        h.c.mirrorTvStats(); runCurrent()  // no mirror
        assertFalse(h.api.called("mirrorStats"))
        h.c.mirrorPhase(MirrorUi.Phase.LIVE, mirrorId = "m-1", quality = "Balanced")
        h.c.showMirrorDetails(true)
        h.api.onMirrorStats = { MirrorTvStats(connection = "connected") }
        h.c.mirrorTvStats(); runCurrent()
        assertEquals("connected", h.ui.mirror.tvStats!!.connection)
        // An older receiver has no such route; a lost answer leaves nothing either.
        h.api.onMirrorStats = { throw apiError("not_found", 404) }
        h.c.mirrorTvStats(); runCurrent()
        assertNull(h.ui.mirror.tvStats)
        // Closed while the answer was on its way.
        h.api.onMirrorStats = { h.c.showMirrorDetails(false); MirrorTvStats(connection = "connected") }
        h.c.mirrorTvStats(); runCurrent()
        assertNull(h.ui.mirror.tvStats)
        assertEquals("Balanced", h.ui.mirror.quality)
    }
}
