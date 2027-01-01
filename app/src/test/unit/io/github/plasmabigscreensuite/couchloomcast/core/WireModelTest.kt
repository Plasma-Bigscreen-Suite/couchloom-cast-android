package io.github.plasmabigscreensuite.couchloomcast.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.serializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every wire type decodes from the stamped fixtures and survives a round trip through its serializer. */
class WireModelTest {
    private inline fun <reified T> roundTrip(v: T): T {
        val s: KSerializer<T> = serializer()
        val back = WireJson.decodeFromString(s, WireJson.encodeToString(s, v))
        assertEquals(v, back)
        return back
    }

    /** Built in code, the optional fields take the contract's defaults and encode as the receiver would send them. */
    @Test fun defaultsMatchTheContract() {
        val snap = Snapshot(sessionId = "s", revision = 1, tv = TvInfo("tv", "Living Room TV"))
        assertEquals("snapshot", snap.type)
        assertEquals(PROTOCOL_VERSION, snap.protocol)
        assertTrue(snap.queue.items.isEmpty() && snap.requests.isEmpty() && snap.transfers.isEmpty())
        assertEquals(snap, WireJson.decodeFromString<Snapshot>(WireJson.encodeToString(snap)))
        assertEquals("queue", CastRequest("r-1").defaultAction)
        assertEquals("photo", PhotoItem("a-1").kind)
        val mirror = MirrorState("m-1")
        assertEquals(listOf("webrtc", "connecting"), listOf(mirror.kind, mirror.state))
        assertNull(mirror.width ?: mirror.height ?: mirror.sender)
        val c = Candidate(Media("movie"))
        assertTrue(c.players.isEmpty() && c.actions.isEmpty() && c.notes.isEmpty())
        assertNull(c.startTime ?: c.startTimeSource)
        val apk = AndroidApk("1.0.0", "ab", 10, "https://tv/apk")
        assertNull(apk.signerSha256 ?: apk.minAndroid ?: apk.`package`)
        assertEquals(PlayerRef("vacuumtube", "VacuumTube"), WireJson.decodeFromString<PlayerRef>("""{"id":"vacuumtube","name":"VacuumTube"}"""))
        assertEquals(0, ImmichAlbumSummary("al-1", "Italian summer").count)
        val info = InfoResponse(PROTOCOL_VERSION, "tv", "Living Room TV", pin = "p")
        assertEquals("closed", info.pairing)
        assertNull(info.browserOrigin ?: info.shortcutUrl ?: info.artwork ?: info.androidApk ?: info.airplay ?: info.version)
    }

    @Test fun everySnapshotFixtureRoundTrips() {
        listOf("household.json", "fresh.json", "guest-request.json", "match.json", "mirror.json", "music.json", "pairing-offer.json",
            "pairing-pending.json", "photos.json", "recovery.json", "household-owner.json", "guest-request-guest-view.json",
        ).forEach { roundTrip(Fixtures.snapshot(it)) }
    }

    @Test fun fixturesCarryTheTypesTheScreensUse() {
        val guest = Fixtures.snapshot("guest-request.json")
        val r = guest.requests.single()
        assertEquals("queue", r.defaultAction)
        assertTrue(r.media!!.title.isNotEmpty())
        val photos = Fixtures.snapshot("photos.json").photos!!
        assertEquals(8.0, photos.options.duration, 0.0)
        assertEquals("Italian summer", photos.album!!.title)
        assertNotNullMirror()
        val owner = Fixtures.snapshot("household-owner.json")
        assertEquals("owner", owner.you!!.role)
    }

    private fun assertNotNullMirror() {
        val m = Fixtures.snapshot("mirror.json").mirror!!
        assertEquals("webrtc", m.kind)
        roundTrip(m)
    }

    @Test fun responsesDecodeAsDocumented() {
        val info = roundTrip(WireJson.decodeFromJsonElement<InfoResponse>(Fixtures.response("info.json")))
        assertEquals(PROTOCOL_VERSION, info.protocol)
        assertEquals("closed", info.pairing)
        assertTrue(info.androidApk!!.sha256.isNotEmpty())
        roundTrip(info.androidApk!!)
        info.airplay?.let { roundTrip(it) }
        roundTrip(AirPlayInfo(enabled = true, reachable = true, name = "Living Room TV"))
        val resolve = roundTrip(WireJson.decodeFromJsonElement<ResolveResponse>(Fixtures.response("resolve.json")))
        assertEquals(734.0, resolve.candidates.single().startTime!!, 0.0)
        roundTrip(WireJson.decodeFromJsonElement<HistoryResponse>(Fixtures.response("history.json")))
        roundTrip(WireJson.decodeFromJsonElement<ImmichAlbumDetail>(Fixtures.response("immich-album.json")))
        val albums = Fixtures.response("immich-albums.json").jsonObject["albums"] as JsonArray
        albums.forEach { roundTrip(WireJson.decodeFromJsonElement<ImmichAlbumSummary>(it)) }
        roundTrip(WireJson.decodeFromJsonElement<Snapshot>(Fixtures.response("snapshot-device.json")))
        roundTrip(WireJson.decodeFromJsonElement<EventEnvelope>(Fixtures.response("event-text-input.json")))
        roundTrip(WireJson.decodeFromJsonElement<EventEnvelope>(Fixtures.response("mirror-signal-out.json")))
        val stale = roundTrip(WireJson.decodeFromJsonElement<StaleRevision>(Fixtures.response("stale-revision.json")))
        assertEquals("stale_revision", stale.error.code)
    }

    @Test fun requestAndResultBodiesUseSnakeCaseAndSeconds() {
        val body = roundTrip(CommandBody("c-1", "tv", "pv", 1, "play_now", "vacuumtube", 734.0, rememberPlayer = true, private = true))
        val json = WireJson.encodeToJsonElement(CommandBody.serializer(), body).jsonObject
        assertEquals(JsonPrimitive(734.0), json["start_time"])
        assertEquals(JsonPrimitive(true), json["remember_player"])
        roundTrip(CommandResult("c-1", Status.QUEUED, "i-1", "r-1", 7, Detail("conflict", "busy", "vacuumtube")))
        roundTrip(PairStartBody("Pixel", code = "7KQ4-MXD2", offer = null, clientNonce = "n"))
        roundTrip(PairStartResponse("p", "7KQ4-MXD2", "2026-12-21T20:47:00Z"))
        roundTrip(PairPollResponse("approved", "d", "t"))
        roundTrip(ErrorEnvelope(error = ErrorBody("forbidden", "no")))
        roundTrip(TransferCreated("t", 65536))
        roundTrip(MirrorCreated("m", listOf(JsonPrimitive("stun:none"))))
        roundTrip(TransferState("t", "a.mp4", 10, 5, "ready"))
        roundTrip(TextInputState(true, true, "Search"))
        roundTrip(ReceiverInfo("ready", null, Cec(true, "standby", true)))
        roundTrip(Sender("d", "Alex", "Pixel", "device"))
        roundTrip(Permissions("play_now", wake = true, remote = true, privateAlbums = true, history = true))
        roundTrip(You("device", "d", "Alex", Permissions(), privateSession = true))
        roundTrip(CastRequest("r", "c", Sender(), Media("movie"), "pause", "2026-12-21T20:47:00Z", "ask"))
        roundTrip(ProblemInfo("unsupported", "No player", listOf("browser")))
        roundTrip(PlayerOption("browser", "Web browser", verified = false, default = false, note = "page"))
        roundTrip(Photos(Album("a", "A", 2), listOf(PhotoItem("x", "video", 3.0, "/t", "Rome")), 1, true, PhotoOptions(5.0, "fade", false, "fill", true)))
        roundTrip(Queue(listOf(QueueItem("i", media = Media("movie"), can = listOf("move"))), 2, "stopped", 9))
    }

    @Test fun unknownFieldsAndNullsAreTolerated() {
        val np = WireJson.decodeFromString<NowPlaying>("""{"item_id":"i","status":"playing","future":1,"rate":null}""")
        assertEquals(0.0, np.rate, 0.0)
        assertNull(np.media)
        assertFalse(np.private)
    }

    @Test fun statusTerminalSet() {
        assertTrue(Status.FAILED in Status.terminal)
        assertFalse(Status.PLAYING in Status.terminal)
    }

    // ---- what the TV sends as null or leaves out ------------------------------------------------------------

    @Test fun anAnswerWithoutAMatchHasNoPreviewAndSaysWhy() {
        val r = roundTrip(WireJson.decodeFromJsonElement<ResolveResponse>(Fixtures.noMatch()))
        assertNull(r.previewId)
        assertTrue(r.candidates.isEmpty())
        assertEquals("no_match", r.problem!!.code)
        assertEquals(QuickShare.Decision.Blocked(Fixtures.NO_MATCH), QuickShare.decide(r, You()))
    }

    @Test fun aStateWithHiddenItemsIsStillReadable() {
        val shown = Fixtures.response("snapshot-device.json").jsonObject
        val s = roundTrip(WireJson.decodeFromJsonElement<Snapshot>(Fixtures.hidden(shown)))
        val np = s.nowPlaying!!
        assertTrue(np.private)
        assertNull(np.media)
        assertTrue("nothing to control", np.capabilities.isEmpty())
        val first = s.queue.items.first()
        assertTrue(first.private && first.can.isEmpty())
        assertEquals("Private", first.media.title)
        val rest = WireJson.decodeFromJsonElement<Snapshot>(shown).queue.items
        assertTrue(rest.isNotEmpty())
        assertEquals("the others are complete", rest, s.queue.items.drop(1))
    }

    @Test fun eventsWithHiddenItemsNeedNoNewSnapshot() {
        val s = Fixtures.snapshot("household.json")
        fun fold(event: String, data: String) = (SnapshotReducer.fold(s,
            EventEnvelope("event", s.revision + 1, event, WireJson.parseToJsonElement(data))) as Folded.Updated).snapshot
        assertTrue(fold("now_playing", """{"private":true}""").nowPlaying!!.private)
        assertTrue(fold("queue", """{"items":[{"private":true,"item_id":null}],"contributors":1}""").queue.items.single().private)
        val chosen = fold("photos", """{"album":{"id":null,"title":null,"count":3},"items":[],"index":0}""").photos!!.album!!
        assertEquals(Album(null, null, 3), chosen)
    }

    @Test fun aHistoryRowWithoutATitleKeepsTheRestOfTheHistory() {
        val r = WireJson.decodeFromString<HistoryResponse>(
            """{"enabled":true,"items":[{"history_id":"h-1","at":"2026-12-21T20:47:00Z","title":null},{"history_id":"h-2","at":"2026-12-21T20:48:00Z","title":"Alpine Light"}]}""")
        assertEquals(listOf("Cast", "Alpine Light"), r.items.map { it.title })
    }
}

class SnapshotReducerEventsTest {
    private val base = Fixtures.snapshot("household.json")
    private val next = base.revision + 1
    private fun fold(event: String?, data: kotlinx.serialization.json.JsonElement?, rev: Long? = next) =
        SnapshotReducer.fold(base, EventEnvelope("event", rev, event, data))
    private fun updated(event: String, data: kotlinx.serialization.json.JsonElement) = (fold(event, data) as Folded.Updated).snapshot

    @Test fun missingRevisionNeedsSnapshot() = assertEquals(Folded.NeedSnapshot, fold("queue", JsonNull, rev = null))
    @Test fun unknownEventNeedsSnapshot() = assertEquals(Folded.NeedSnapshot, fold("later_feature", buildJsonObject { }))

    @Test fun nowPlayingReplaced() {
        val np = WireJson.encodeToJsonElement(NowPlaying.serializer(), base.nowPlaying!!.copy(status = Status.PAUSED))
        assertEquals(Status.PAUSED, updated("now_playing", np).nowPlaying!!.status)
    }

    @Test fun photosAndMirrorSetAndCleared() {
        val photos = Fixtures.snapshot("photos.json").photos!!
        assertEquals(photos, updated("photos", WireJson.encodeToJsonElement(Photos.serializer(), photos)).photos)
        assertNull(updated("photos", JsonNull).photos)
        val m = Fixtures.snapshot("mirror.json").mirror!!
        assertEquals(m, updated("mirror", WireJson.encodeToJsonElement(MirrorState.serializer(), m)).mirror)
        assertNull(updated("mirror", JsonNull).mirror)
    }

    @Test fun receiverAndTextInput() {
        assertEquals("standby", updated("receiver", buildJsonObject { put("state", "ready"); put("cec", buildJsonObject { put("tv_power", "standby") }) }).receiver!!.cec!!.tvPower)
        val ev = WireJson.decodeFromJsonElement<EventEnvelope>(Fixtures.response("event-text-input.json"))
        assertTrue(updated("text_input", ev.data!!).textInput!!.authorized)
    }

    @Test fun permissionsBothShapes() {
        assertTrue(updated("permissions", buildJsonObject { put("permissions", buildJsonObject { put("remote", true) }) }).you!!.permissions.remote)
        assertTrue(updated("permissions", buildJsonObject { put("wake", true) }).you!!.permissions.wake)
        val noYou = SnapshotReducer.fold(base.copy(you = null), EventEnvelope("event", next, "permissions", buildJsonObject { put("history", true) }))
        assertTrue((noYou as Folded.Updated).snapshot.you!!.permissions.history)
    }

    private fun req(id: String, status: String? = null) = buildJsonObject {
        put("request_id", id); put("default_action", "queue"); status?.let { put("status", it) }
    }

    @Test fun requestsAsListObjectAndSingle() {
        assertEquals(listOf("r1", "r2"), updated("request", JsonArray(listOf(req("r1"), req("r2")))).requests.map { it.requestId })
        assertEquals(listOf("r3"), updated("request", buildJsonObject { put("requests", JsonArray(listOf(req("r3")))) }).requests.map { it.requestId })
        val withOne = updated("request", req("r4"))
        assertEquals(listOf("r4"), withOne.requests.map { it.requestId })
        val after = SnapshotReducer.fold(withOne, EventEnvelope("event", withOne.revision + 1, "request", req("r4", Status.QUEUED)))
        assertTrue((after as Folded.Updated).snapshot.requests.isEmpty())
        val pending = SnapshotReducer.fold(withOne, EventEnvelope("event", withOne.revision + 1, "request", buildJsonObject {
            put("request_id", "r4"); put("status", JsonNull) }))
        assertEquals(1, (pending as Folded.Updated).snapshot.requests.size)
    }

    @Test fun transfersReplaceById() {
        val a = updated("transfer", buildJsonObject { put("transfer_id", "t"); put("state", "receiving") })
        val b = SnapshotReducer.fold(a, EventEnvelope("event", a.revision + 1, "transfer", buildJsonObject { put("transfer_id", "t"); put("state", "ready") }))
        assertEquals(listOf("ready"), (b as Folded.Updated).snapshot.transfers.map { it.state })
    }

    @Test fun historyArrayOrKept() {
        val rows = JsonArray(listOf(buildJsonObject { put("history_id", "h"); put("at", "2026-12-21T19:00:00Z"); put("title", "T") }))
        assertEquals(listOf("T"), updated("history", rows).history.map { it.title })
        assertEquals(base.history, updated("history", buildJsonObject { }).history)
    }

    @Test fun commandWithDetail() {
        val f = fold("command", buildJsonObject {
            put("command_id", "c"); put("status", "failed"); put("detail", buildJsonObject { put("code", "unsupported"); put("message", "No") })
        }) as Folded.Command
        assertEquals("unsupported", f.detail!!.code)
        val noDetail = fold("command", buildJsonObject { put("command_id", "c"); put("status", "ready"); put("detail", JsonNull) }) as Folded.Command
        assertNull(noDetail.detail)
        assertEquals(Folded.NeedSnapshot, fold("command", JsonPrimitive(1)))
    }

    @Test fun dataMissingCountsAsNull() = assertNull(updated("now_playing", JsonNull).nowPlaying).also {
        assertNull((SnapshotReducer.fold(base, EventEnvelope("event", next, "now_playing", null)) as Folded.Updated).snapshot.nowPlaying)
    }
}

class MirrorSignalsTest {
    @Test fun outgoingShapes() {
        assertEquals("offer", (MirrorSignals.offer("v=0")["sdp"] as JsonObject)["type"].let { (it as JsonPrimitive).content })
        val c = MirrorSignals.candidate("candidate:1 1 udp 1 192.168.1.5 5000 typ host", "0", 0)["candidate"] as JsonObject
        assertEquals("0", (c["sdpMid"] as JsonPrimitive).content)
        val bare = MirrorSignals.candidate("x", null, null)["candidate"] as JsonObject
        assertFalse("sdpMid" in bare)
        assertEquals(JsonNull, MirrorSignals.endOfCandidates()["candidate"])
        assertTrue(MirrorSignals.isLocalHost("candidate:1 1 udp 1 192.168.1.5 5000 typ host"))
        assertFalse(MirrorSignals.isLocalHost("candidate:1 1 udp 1 203.0.113.5 5000 typ srflx"))
    }

    @Test fun incoming() {
        val answer = WireJson.decodeFromJsonElement<JsonObject>(Fixtures.response("mirror-signal-out.json"))
        assertTrue(MirrorSignals.parse(answer) is MirrorSignals.Incoming.Answer)
        assertNull(MirrorSignals.parse(buildJsonObject { put("sdp", buildJsonObject { put("type", "offer"); put("sdp", "x") }) }))
        assertNull(MirrorSignals.parse(buildJsonObject { put("sdp", buildJsonObject { put("type", "answer"); put("sdp", "") }) }))
        assertNull(MirrorSignals.parse(buildJsonObject { put("sdp", buildJsonObject { put("type", buildJsonObject { }) }) }))
        assertNull(MirrorSignals.parse(buildJsonObject { put("other", 1) }))
        assertEquals(MirrorSignals.Incoming.EndOfCandidates, MirrorSignals.parse(buildJsonObject { put("candidate", JsonNull) }))
        assertNull(MirrorSignals.parse(buildJsonObject { put("candidate", "flat") }))
        assertNull(MirrorSignals.parse(buildJsonObject { put("candidate", buildJsonObject { put("sdpMid", "0") }) }))
        val full = MirrorSignals.parse(buildJsonObject { put("candidate", buildJsonObject {
            put("candidate", "c"); put("sdpMid", "0"); put("sdpMLineIndex", 1) }) }) as MirrorSignals.Incoming.Candidate
        assertEquals(1, full.sdpMLineIndex)
        val loose = MirrorSignals.parse(buildJsonObject { put("candidate", buildJsonObject {
            put("candidate", "c"); put("sdpMid", buildJsonObject { }); put("sdpMLineIndex", "x") }) }) as MirrorSignals.Incoming.Candidate
        assertNull(loose.sdpMid)
        assertEquals(0, loose.sdpMLineIndex)
    }
}
