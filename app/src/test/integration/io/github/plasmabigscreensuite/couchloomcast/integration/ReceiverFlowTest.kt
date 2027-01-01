package io.github.plasmabigscreensuite.couchloomcast.integration

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorPresence
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorProfile
import io.github.plasmabigscreensuite.couchloomcast.core.EncoderAbility
import io.github.plasmabigscreensuite.couchloomcast.app.MirrorUi
import io.github.plasmabigscreensuite.couchloomcast.app.AppController
import io.github.plasmabigscreensuite.couchloomcast.app.Connection
import io.github.plasmabigscreensuite.couchloomcast.app.TransferUi
import io.github.plasmabigscreensuite.couchloomcast.core.OutgoingCommand
import io.github.plasmabigscreensuite.couchloomcast.core.PairTarget
import io.github.plasmabigscreensuite.couchloomcast.core.PairingState
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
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
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.yield
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * The phone's whole network stack and controller against a receiver on loopback: real TLS with key
 * pinning, real HTTP and the real events socket. One phone pairs, casts, loses its connection, catches up,
 * meets a queue changed elsewhere, sends a file, signals a mirror session, and is finally removed.
 */
class ReceiverFlowTest {
    private val tv = FakeReceiver()
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)
    private val store = TvStore(MemoryPrefs(), PlainSealer())
    private val file = ByteArray(150_000) { (it % 251).toByte() }
    private val reader = object : SourceReader {
        override fun describe(item: SharedItem) = SourceMeta("clip.mp4", file.size.toLong(), "video/mp4")
        override fun open(item: SharedItem) = ByteArrayInputStream(file)
    }
    private val notes = CopyOnWriteArrayList<String>()
    private val c = AppController(scope, store, Settings(MemoryPrefs()), reader, { "Alex’s Pixel" }) { e, seen -> CastApi(e, seen) { notes += it } }

    @After fun end() { scope.cancel(); main.close(); tv.close() }

    /** Runs on the controller's thread, as the Activity does on the main thread. */
    private fun <T> onMain(block: () -> T): T = runBlocking(main) { block() }

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!check()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting for $what: ${ui.connection} ${ui.commands} ${ui.queue} ${ui.transfer} ${tv.log}")
            Thread.sleep(20)
        }
    }

    private val ui get() = c.ui.value

    private fun pair() {
        // The TV's QR: address, id, pin and a one-time offer.
        onMain { c.startPairing(PairTarget(tv.tvId, "Living Room TV", tv.host, tv.port, tv.pin, offer = "offer-7KQ4MXD2")) }
        eventually("the TV to show the confirm code") { ui.pairing is PairingState.Waiting }
        assertEquals("7KQ4-MXD2", (ui.pairing as PairingState.Waiting).confirmCode)
        tv.approve()
        eventually("pairing to finish and the socket to open") { ui.connection == Connection.Online }
        onMain { c.acquire("app") }
    }

    @Test fun aQueueEntryTheAppCannotReadHidesOnlyItselfAndStopsReordering() {
        pair()
        val one = tv.queueItems.first().jsonObject
        fun entry(id: String) = JsonObject(one + ("item_id" to JsonPrimitive(id)))
        tv.showQueue(JsonArray(listOf(entry("a"), JsonObject(entry("b") + ("media" to JsonPrimitive(7))), entry("c"))))
        eventually("the readable entries") { ui.queue?.items?.map { it.itemId } == listOf("a", "c") }
        onMain { c.moveDown("a") }
        // All of it readable again: reordering is back, against the revision it came with.
        tv.showQueue(JsonArray(listOf(entry("a"), entry("b"), entry("c"))))
        eventually("the whole queue") { ui.queue?.items?.size == 3 }
        assertTrue("no move was sent before", "POST /api/v1/queue/move" !in tv.log)
        onMain { c.moveDown("a") }
        eventually("the TV's new order") { ui.queue?.isPending == false && ui.queue?.items?.map { it.itemId } == listOf("b", "a", "c") }
    }

    private fun photos(duration: String) = Json.parseToJsonElement(
        """{"album":{"id":"al-1","title":"Italian summer","count":9},"items":[],"index":3,"playing":true,"options":{"duration":$duration,"transition":"crossfade","loop":true,"fit":"fit","live":false}}""")

    @Test fun photosShownForEightPointZeroSecondsKeepTheStateReadable() {
        pair()
        tv.showPhotos(photos("8.0"))
        eventually("the photos") { ui.snapshot?.photos?.options?.duration == 8.0 }
        // An app started while they play.
        onMain { c.retryConnection() }
        eventually("the state") { ui.connection == Connection.Online }
        assertEquals(3, ui.snapshot!!.photos!!.index)
        assertTrue(ui.snapshot!!.nowPlaying != null)
        // Something this app can't read hides itself, not the rest, and not for longer than it lasts.
        tv.showPhotos(photos("\"long\""))
        onMain { c.retryConnection() }
        eventually("the state without the options") { ui.connection == Connection.Online && "state: part of photos can’t be read" in notes }
        assertEquals("Italian summer", ui.snapshot!!.photos!!.album!!.title)
        tv.showPhotos(JsonNull)
        eventually("the photos to go") { ui.snapshot?.photos == null }
    }

    @Test fun pairCastReconnectConflictTransferMirrorAndRevoke() {
        pair()
        val paired = store.tvs.value.single()
        assertEquals(tv.tvId, paired.tvId)
        assertEquals("fixture-token-d-1", store.token(paired))
        assertEquals(tv.revision, ui.snapshot!!.revision)

        // Preview, then queue it: the response and the TV's events agree.
        onMain { c.previewLink(tv.tvId, "https://youtu.be/ALPINELIGHT?t=734") }
        eventually("the preview") { ui.preview?.resolve != null }
        onMain { c.send("queue") }
        eventually("the cast to be confirmed") { ui.commands.singleOrNull()?.phase == OutgoingCommand.Phase.CONFIRMED }
        eventually("the queue event") { ui.queue!!.items.size == 2 }
        assertEquals("Alpine Light", ui.queue!!.items.last().media.title)
        // The queue and command events arrive in order; the phone ends at the TV's revision.
        eventually("the phone to reach the TV's revision") { ui.snapshot!!.revision == tv.revision }

        // The link fails while the next cast is sent: the TV queues it but the phone hears nothing. After reconnecting it asks and adopts it.
        tv.linkDown = true
        onMain { c.previewLink(tv.tvId, "https://youtu.be/ALPINELIGHT?t=734") }
        eventually("the second preview") { ui.preview?.resolve != null }
        onMain { c.send("queue") }
        eventually("the cast to be uncertain") { ui.commands.any { it.phase == OutgoingCommand.Phase.UNCERTAIN } }
        val lost = ui.commands.first { it.phase == OutgoingCommand.Phase.UNCERTAIN }.commandId
        tv.linkDown = false
        tv.dropSockets()
        eventually("reconnect and reconcile") { ui.connection == Connection.Online && ui.commands.first { it.commandId == lost }.phase == OutgoingCommand.Phase.CONFIRMED }
        assertTrue(tv.log.toString(), "GET /api/v1/commands/$lost" in tv.log)
        assertEquals("one queue entry per intent, however many tries", 3, ui.queue!!.items.size)

        // Someone reorders the queue on the TV; the phone's move is refused and it takes the TV's order.
        val tvOrder = ui.queue!!.items.map { it.itemId }.reversed()
        tv.reverseQueueQuietly()
        onMain { c.moveDown(ui.queue!!.items.first().itemId) }
        eventually("the conflict") { ui.queue!!.notice != null }
        assertEquals(tvOrder, ui.queue!!.items.map { it.itemId })
        assertEquals(tv.revision, ui.queue!!.revision)
        // With the TV's revision the next move goes through, and the queue event confirms it.
        onMain { c.moveDown(tvOrder.first()) }
        eventually("the move") { ui.queue!!.items.map { it.itemId } == listOf(tvOrder[1], tvOrder[0], tvOrder[2]) && !ui.queue!!.isPending }

        // A file goes over in chunks; when the TV says it's ready the preview opens for it.
        onMain { c.closePreview(); c.startTransfer(SharedItem("content://media/1", "video/mp4", null, null)) }
        eventually("the transfer to be checked and previewed") { ui.transfer?.phase == TransferUi.Phase.READY && ui.preview?.resolve != null }
        assertArrayEquals(file, tv.received)
        assertEquals(3, tv.log.count { it == "PUT /api/v1/transfers/t-1" })

        // Mirror signalling rides the same authenticated socket.
        val mirrorId = runBlocking(main) { c.mirrorCreate(hardwareH264) }!!.id
        val answer = runBlocking {
            withTimeout(10_000) {
                val waiting = async { c.mirrorSignals.first() }
                yield()
                while (!waiting.isCompleted) {
                    onMain { c.sendMirrorSignal(mirrorId, buildJsonObject { put("sdp", buildJsonObject { put("type", "offer"); put("sdp", "v=0") }) }) }
                    delay(200)
                }
                waiting.await()
            }
        }
        assertEquals(mirrorId, answer["mirror_id"]!!.jsonPrimitive.content)
        assertEquals("answer", answer["sdp"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("offer", tv.fromPhone.first()["sdp"]!!.jsonObject["type"]!!.jsonPrimitive.content)

        // The owner removes this phone: the socket says so and the phone stops.
        eventually("the phone to be caught up") { ui.snapshot!!.revision == tv.revision }
        tv.revoke()
        eventually("revocation") { ui.connection == Connection.Revoked }
        assertTrue(store.tvs.value.single().revoked)
        onMain { c.retryConnection() }
        assertEquals(Connection.Revoked, ui.connection)
    }

    private val hardwareH264 = object : EncoderAbility {
        override fun hardware(codec: String) = codec == "H264"
        override fun keepsUp(codec: String, width: Int, height: Int, fps: Int) = codec == "H264"
    }

    private fun trusted() {
        tv.trust("fixture-token-d-1")
        store.add(tv.tvId, "Living Room TV", tv.host, tv.port, tv.pin, "d-1", "fixture-token-d-1")
        eventually("the TV to be listed") { ui.tvs.isNotEmpty() }
        onMain { c.selectTv(tv.tvId) }
        eventually("the connection") { ui.connection == Connection.Online }
        onMain { c.setMirrorProfile(MirrorProfile.HIGH) }
        eventually("the setting") { ui.settings.mirrorProfile == "high" }
    }

    private fun mirror() = runBlocking(main) { c.mirrorCreate(hardwareH264, audio = true) }

    private fun playsSound() { tv.mirrorCapabilities = buildJsonObject { put("audio", true) } }

    /** The connection the phone kept from its last request is dead, which it finds out only by using it. */
    @Test fun aMirrorStartsOverAConnectionThatDiedUnnoticed() {
        playsSound()
        trusted()
        // Everything asked at the start is answered: one connection is left, and it is idle.
        eventually("the history") { ui.history.loaded }
        tv.hangsUpAfter = "/api/v1/info"
        val session = mirror()
        assertEquals("$notes", "m-1", session?.id)
        assertTrue(session!!.plan.audio)
        assertEquals("the lost request never reached the TV", 1, tv.mirrorRequests.size)
        assertTrue("$notes", notes.single().startsWith("POST mirror: ") && notes.single().endsWith("on a kept connection; trying once more"))
    }

    @Test fun aMirrorRequestLostOnTheWayIsSentOnceMore() {
        playsSound()
        trusted()
        tv.mirrorsCut.set(1)
        assertEquals("m-1", mirror()?.id)
        assertEquals(listOf("m-1"), tv.mirrorIds)
        // Lost twice: the person hears it, there is no third try.
        val before = tv.log.count { it == "POST /api/v1/mirror" }
        tv.mirrorsCut.set(5)
        notes.clear()
        assertEquals(null, mirror())
        assertEquals(2, tv.log.count { it == "POST /api/v1/mirror" } - before)
        assertEquals(notes.toString(), 2, notes.size)
        assertTrue("no address in ${notes}", notes.none { tv.host in it || "${tv.port}" in it })
        assertEquals(listOf("m-1"), tv.mirrorIds)
    }

    /** The TV did start the mirror: asking again with the same command gets that one, never a second. */
    @Test fun aLostAnswerNeverMakesASecondMirror() {
        playsSound()
        trusted()
        tv.mirrorAnswersCut.set(1)
        val session = mirror()
        assertEquals(2, tv.mirrorRequests.size)
        assertEquals(1, tv.mirrorRequests.map { it["command_id"] }.distinct().size)
        assertEquals(listOf(session?.id), tv.mirrorIds)
    }

    @Test fun mirrorsToTheReleasedReceiverWithNothingItWouldRefuse() {
        trusted()
        val session = runBlocking(main) { c.mirrorCreate(hardwareH264, audio = true) }
        assertEquals("only the command id: ${tv.mirrorRequests}", setOf("command_id"), tv.mirrorRequests.single().keys)
        assertEquals("m-1", session!!.id)
        assertEquals(30, session.plan.fps)
        assertEquals(false, session.plan.audio)
        // It has no stats either: that is no error, the TV's numbers are just missing.
        onMain { c.mirrorPhase(MirrorUi.Phase.LIVE, mirrorId = session.id); c.showMirrorDetails(true); c.mirrorTvStats() }
        eventually("the stats request") { "GET /api/v1/mirror/m-1/stats" in tv.log }
        assertEquals(null, ui.mirror.tvStats)
        assertEquals(MirrorUi.Phase.LIVE, ui.mirror.phase)
    }

    @Test fun mirrorsToANewReceiverWithTheProfileAndReadsItsStats() {
        tv.mirrorCapabilities = buildJsonObject {
            put("audio", true); put("video_codecs", JsonArray(listOf(JsonPrimitive("H264"), JsonPrimitive("VP8")))); put("stats", true)
        }
        trusted()
        val session = runBlocking(main) { c.mirrorCreate(hardwareH264, audio = true) }!!
        val body = tv.mirrorRequests.single()
        assertEquals("high", body["profile"]!!.jsonPrimitive.content)
        assertEquals("true", body["audio"]!!.jsonPrimitive.content)
        assertEquals(60, session.plan.fps)
        assertTrue(session.plan.audio)
        onMain { c.mirrorPhase(MirrorUi.Phase.LIVE, mirrorId = session.id); c.showMirrorDetails(true); c.mirrorTvStats() }
        eventually("the TV's numbers") { ui.mirror.tvStats?.video?.presentedFps == 29.8 }
        assertEquals(null, ui.mirror.tvStats!!.video!!.jitter)
    }

    @Test fun aMirrorIsFollowedInTheTvsState() {
        trusted()
        onMain { c.acquire("mirror") }  // as the mirror's service does
        val id = runBlocking(main) { c.mirrorCreate(hardwareH264) }!!.id
        val gone = CoroutineScope(main).async { c.mirrorGone(id).first() }
        tv.showMirror(id)
        eventually("the TV's mirror") { ui.snapshot!!.mirror?.mirrorId == id }
        // The control connection breaks; the TV keeps the mirror and the phone takes it over.
        tv.dropSockets()
        eventually("the break") { ui.connection is Connection.Offline }
        eventually("the way back") { ui.connection == Connection.Online }
        assertEquals("still mirrored", false, gone.isCompleted)
        tv.showMirror(null)
        assertEquals(MirrorPresence.Gone.WHILE_CONNECTED, runBlocking { withTimeout(15_000) { gone.await() } })
    }

    @Test fun aMirrorThatEndedWhileThePhoneWasAwayIsNoticedOnReturn() {
        trusted()
        onMain { c.acquire("mirror") }  // as the mirror's service does
        val id = runBlocking(main) { c.mirrorCreate(hardwareH264) }!!.id
        val gone = CoroutineScope(main).async { c.mirrorGone(id).first() }
        tv.showMirror(id)
        eventually("the TV's mirror") { ui.snapshot!!.mirror?.mirrorId == id }
        tv.linkDown = true
        tv.showMirror(null)
        tv.linkDown = false
        tv.dropSockets()
        assertEquals(MirrorPresence.Gone.WHILE_AWAY, runBlocking { withTimeout(15_000) { gone.await() } })
    }

    @Test fun aSignedOutRequestIsRefusedAndMeansRemoved() {
        // A token the TV doesn't know (it was revoked while the phone was away).
        store.add(tv.tvId, "Living Room TV", tv.host, tv.port, tv.pin, "d-9", "stale-token")
        eventually("the TV to be listed") { ui.tvs.isNotEmpty() }
        onMain { c.selectTv(tv.tvId) }
        eventually("removal") { ui.connection == Connection.Revoked }
        assertTrue(tv.log.toString(), "GET /api/v1/events" in tv.log)
        assertTrue(store.tvs.value.single().revoked)
    }

    @Test fun anotherKeyAtTheAddressIsNeverTrusted() {
        store.add(tv.tvId, "Living Room TV", tv.host, tv.port, "A".repeat(43), "d-1", "fixture-token-d-1")
        eventually("the TV to be listed") { ui.tvs.isNotEmpty() }
        onMain { c.selectTv(tv.tvId) }
        eventually("the identity change") { ui.connection == Connection.IdentityChanged }
        assertTrue(store.tvs.value.single().identityChanged)
        assertTrue("nothing was sent to the impostor", tv.log.isEmpty())
    }
}
