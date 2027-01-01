package io.github.plasmabigscreensuite.couchloomcast.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** CONTRACT §10 and the pairing details in CHANGES.md, checked against contract/fixtures. */
class ContractAdditionsTest {
    private val pin = "q3Vt8bW1fixtureZp0Lk7Hn2xYcR5sDmA9eJ4uGvT6o"
    private val tv = "5a1e7c1e-0000-4000-8000-00000000c457"

    private fun value(name: String): JsonElement =
        WireJson.parseToJsonElement(Fixtures.text("responses/$name")).jsonObject["value"]!!

    // ---- pin and bound confirmation code ---------------------------------------------------------

    @Test fun pinIsExactly43() {
        assertEquals(43, pin.length)
        val qr = "https://cast.home.example/pair#v=1&tv=$tv&pin=%s&o=fixture-offer-not-a-secret"
        assertEquals(pin, PairingQrParser.parse(qr.format(pin))!!.pin)
        assertNull(PairingQrParser.parse(qr.format(pin + "A")))
        assertNull(PairingQrParser.parse(qr.format(pin.dropLast(1))))
    }

    @Test fun fixtureQrParses() {
        val offer = WireJson.parseToJsonElement(Fixtures.text("pairing-offer.json")).jsonObject
        val o = offer["pairing"]!!.jsonObject["offer"]!!.jsonObject
        val q = PairingQrParser.parse(o["qr"]!!.jsonPrimitive.content)!!
        assertEquals(o["pin"]!!.jsonPrimitive.content, q.pin)
        assertEquals(tv, q.tvId)
    }

    /**
     * No vector is published in the contract. This one was computed independently from the formula in
     * CHANGES.md with a standard HMAC-SHA256 (Python hmac): key "7KQ4MXD2",
     * msg "couchloom-pair-v1|<pin>|fixture-nonce-0001".
     */
    @Test fun boundCodeMatchesTheFormula() {
        assertEquals("MF7R-2SCR", BoundCode.compute("7KQ4MXD2", pin, "fixture-nonce-0001"))
        assertEquals("MF7R-2SCR", BoundCode.compute("7kq4-mxd2", pin, "fixture-nonce-0001")) // typed form
        assertEquals("HVDW-6E84", BoundCode.compute("7KQ4MXD2", "A".repeat(43), "fixture-nonce-0001"))
        assertNotEquals(BoundCode.compute("7KQ4MXD2", pin, "n1"), BoundCode.compute("7KQ4MXD2", pin, "n2"))
        val c = BoundCode.compute("7KQ4MXD2", pin, "fixture-nonce-0001")
        assertTrue(Regex("^[${PairingCode.ALPHABET}]{4}-[${PairingCode.ALPHABET}]{4}$").matches(c))
    }

    private fun needCode(): PairingState {
        val t = PairTarget(tv, "Living Room TV", "192.0.2.10", 8771, null, fingerprint = pin.take(16))
        return listOf(PairingEvent.Start(t, null), PairingEvent.InfoReceived(tv, "Living Room TV", pin, true), PairingEvent.IdentityConfirmed)
            .fold(PairingState.Idle() as PairingState) { s, e -> PairingMachine.reduce(s, e) }
    }

    @Test fun waitingShowsTheLocallyBoundCode() {
        val mine = BoundCode.compute("7KQ4MXD2", pin, "fixture-nonce-0001")
        val s = PairingMachine.reduce(needCode(), PairingEvent.Started("p", mine, "2026-12-21T20:47:00Z", expectedCode = mine))
        assertEquals(mine, (s as PairingState.Waiting).confirmCode)
    }

    @Test fun aCodeBoundToAnotherPinIsRefused() {
        val mine = BoundCode.compute("7KQ4MXD2", pin, "fixture-nonce-0001")
        val relayed = BoundCode.compute("7KQ4MXD2", "A".repeat(43), "fixture-nonce-0001")
        val s = PairingMachine.reduce(needCode(), PairingEvent.Started("p", relayed, "2026-12-21T20:47:00Z", expectedCode = mine))
        assertTrue(s is PairingState.IdentityMismatch)
    }

    // ---- response bodies -------------------------------------------------------------------------

    @Test fun resolveDecodes() {
        val r = WireJson.decodeFromJsonElement(ResolveResponse.serializer(), value("resolve.json"))
        val c = r.candidates.single()
        assertEquals(734.0, c.startTime)
        assertEquals(listOf("ask", "queue"), c.actions)
        assertTrue(c.players.single().default)
        assertFalse(r.ambiguous)
    }

    @Test fun immichDecode() {
        val albums = value("immich-albums.json").jsonObject["albums"]!!.jsonArray
            .map { WireJson.decodeFromJsonElement(ImmichAlbumSummary.serializer(), it) }
        assertEquals(listOf("Italian summer", "Red bicycle"), albums.map { it.title })
        assertNull(albums.first().thumb)
        val d = WireJson.decodeFromJsonElement(ImmichAlbumDetail.serializer(), value("immich-album.json"))
        assertEquals(9, d.album.count)
        assertTrue(d.items.all { it.thumb!!.startsWith("/api/v1/art/") })
    }

    @Test fun historyDecodes() {
        val h = WireJson.decodeFromJsonElement(HistoryResponse.serializer(), value("history.json"))
        assertTrue(h.enabled)
        assertEquals("VacuumTube", h.items.single().player)
    }

    @Test fun infoDecodesWithAdditions() {
        val i = WireJson.decodeFromJsonElement(InfoResponse.serializer(), value("info.json"))
        assertEquals(43, i.pin.length)
        assertNull(i.artwork)
        assertEquals("io.github.plasmabigscreensuite.couchloomcast", i.androidApk!!.`package`)
        assertEquals(26, i.androidApk!!.minAndroid)
        assertTrue(i.airplay!!.enabled)
        assertTrue(i.shortcutUrl!!.startsWith("https://www.icloud.com/shortcuts/"))
    }

    @Test fun infoNamesWhatTheTvCanDo() {
        fun mirror(info: JsonElement) = WireJson.decodeFromJsonElement(InfoResponse.serializer(), info).capabilities.mirror
        assertEquals(MirrorCapabilities(audio = true, videoCodecs = listOf("VP8", "H264"), stats = true, soundAhead = true, background = true), mirror(value("info.json")))
        assertNull("receivers up to 0.7 name none", mirror(Fixtures.olderInfo()))
    }

    @Test fun aMirrorSaysWhetherItWaits() {
        fun waits(name: String) = WireJson.decodeFromJsonElement(Snapshot.serializer(), value(name)).mirror?.background
        assertEquals(true, waits("snapshot-device-background.json"))
        assertNull("a TV that cannot wait says nothing", waits("snapshot-device.json"))
    }

    @Test fun aClosedAppThatCanBeStartedIsNoProblem() {
        val r = WireJson.decodeFromJsonElement(ResolveResponse.serializer(), value("resolve-matched.json"))
        val player = r.candidates.first().players.single()
        assertEquals("launchable", player.availability)
        assertNull(player.problem)
    }

    @Test fun mirrorSessionDecodes() {
        assertEquals("playing", Fixtures.snapshot("mirror.json").mirror!!.audio)
        assertEquals(MirrorCreated("m-alex", audio = true), WireJson.decodeFromJsonElement(MirrorCreated.serializer(), value("mirror-started.json")))
        val s = WireJson.decodeFromJsonElement(MirrorTvStats.serializer(), value("mirror-stats.json"))
        assertEquals(MirrorTvVideo("H264", "software", 1920, 1080, 29.8, 29.8, 29.5, 5_840_000.0, 3, 0.0041, 2, 0, 0.112, MirrorTvRenderer(false, 0)), s.video)
        assertEquals(MirrorTvAudio("playing", "OPUS", 0.021), s.audio)
        // Before the phone's offer: what is not measured yet is null, not an error.
        val early = WireJson.decodeFromJsonElement(MirrorTvStats.serializer(), value("mirror-stats-connecting.json"))
        assertEquals("new", early.connection)
        assertNull(early.video!!.width)
        assertEquals(MirrorTvAudio("off", null, null), early.audio)
    }

    @Test fun anEventThisAppDoesNotKnowAsksForTheWholeState() {
        val ev = WireJson.decodeFromJsonElement(EventEnvelope.serializer(), value("event-browser.json"))
        val s = WireJson.decodeFromJsonElement(Snapshot.serializer(), value("snapshot-device.json")).copy(revision = ev.revision!! - 1)
        assertEquals(Folded.NeedSnapshot, SnapshotReducer.fold(s, ev))
    }

    @Test fun staleRevisionDecodes() {
        val s = WireJson.decodeFromJsonElement(StaleRevision.serializer(), value("stale-revision.json"))
        assertEquals("stale_revision", s.error.code)
        assertEquals(26L, s.revision)
        val view = QueueView(emptyList(), 25).conflicted(s.queue.items, s.revision)
        assertEquals(26L, view.revision)
        assertEquals("The queue changed on the TV. Showing the latest order.", view.notice)
    }

    // ---- snapshot and events ---------------------------------------------------------------------

    @Test fun deviceSnapshotHasTextInputAndNoHistory() {
        val s = WireJson.decodeFromJsonElement(Snapshot.serializer(), value("snapshot-device.json"))
        assertEquals("device", s.you!!.role)
        assertTrue(s.history.isEmpty())
        assertEquals(TextInputState(focused = true, authorized = true, label = null), s.textInput)
    }

    @Test fun textInputEventFolds() {
        val s = WireJson.decodeFromJsonElement(Snapshot.serializer(), value("snapshot-device.json"))
            .copy(revision = 28, textInput = TextInputState())
        val ev = WireJson.decodeFromJsonElement(EventEnvelope.serializer(), value("event-text-input.json"))
        val f = SnapshotReducer.fold(s, ev) as Folded.Updated
        assertTrue(f.snapshot.textInput!!.focused && f.snapshot.textInput!!.authorized)
    }

    // ---- mirroring signals -----------------------------------------------------------------------

    @Test fun mirrorSignalShapes() {
        val answer = MirrorSignals.parse(value("mirror-signal-out.json").jsonObject) as MirrorSignals.Incoming.Answer
        assertTrue(answer.sdp.startsWith("v=0"))
        val offer = MirrorSignals.offer("v=0")
        assertEquals("offer", offer["sdp"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("null", MirrorSignals.endOfCandidates()["candidate"].toString())
        assertEquals(MirrorSignals.Incoming.EndOfCandidates, MirrorSignals.parse(MirrorSignals.endOfCandidates()))
        val c = MirrorSignals.parse(MirrorSignals.candidate("candidate:1 1 udp 2122260223 192.168.1.30 50000 typ host", "0", 0))
        assertEquals("0", (c as MirrorSignals.Incoming.Candidate).sdpMid)
        assertTrue(MirrorSignals.isLocalHost("candidate:1 1 udp 2122260223 192.168.1.30 50000 typ host generation 0"))
        assertFalse(MirrorSignals.isLocalHost("candidate:2 1 udp 1686052607 203.0.113.9 50000 typ srflx raddr 0.0.0.0 rport 0"))
        // The phone never accepts an offer from the TV.
        assertNull(MirrorSignals.parse(JsonObject(mapOf("sdp" to offer["sdp"]!!))))
        // Why the TV ended a mirror that never showed a picture.
        val problem = MirrorSignals.parse(value("mirror-signal-problem.json").jsonObject) as MirrorSignals.Incoming.Problem
        assertEquals("timeout", problem.code)
        assertEquals("The phone and the TV could not reach each other on this network", problem.message)
        fun reason(vararg fields: Pair<String, String>) =
            MirrorSignals.parse(JsonObject(mapOf("problem" to JsonObject(fields.associate { (k, v) -> k to JsonPrimitive(v) }))))
        assertEquals(MirrorSignals.Incoming.Problem("internal", "Gone"), reason("message" to "Gone"))
        assertNull(reason("code" to "timeout", "message" to " "))
        assertNull(reason("code" to "timeout"))
    }
}
