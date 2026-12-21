package io.github.plasmabigscreensuite.couchloomcast.core

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import io.github.plasmabigscreensuite.couchloomcast.media.RemoteSessionPolicy
import io.github.plasmabigscreensuite.couchloomcast.mirror.MirrorSizing
import io.github.plasmabigscreensuite.couchloomcast.qr.QrDecode
import io.github.plasmabigscreensuite.couchloomcast.ui.parseHostPort
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

object Fixtures {
    fun text(name: String): String = Fixtures::class.java.classLoader!!.getResource(name)!!.readText()
    fun snapshot(name: String): Snapshot = WireJson.decodeFromString(text(name))
}

class FixtureDecodingTest {
    private val names = listOf("household.json", "fresh.json", "guest-request.json", "match.json", "mirror.json", "music.json",
        "pairing-offer.json", "pairing-pending.json", "photos.json", "recovery.json", "household-owner.json", "guest-request-guest-view.json")

    @Test fun everySharedFixtureDecodes() {
        names.forEach { n ->
            val s = Fixtures.snapshot(n)
            assertEquals(n, PROTOCOL_VERSION, s.protocol)
            assertTrue(n, s.tv.name.isNotEmpty())
        }
    }

    @Test fun householdMatchesThePictures() {
        val s = Fixtures.snapshot("household.json")
        assertEquals("Alpine Light", s.nowPlaying!!.media!!.title)
        assertEquals(listOf("Violet Hour", "Coast by Rail", "Into the blue"), s.queue.items.map { it.media.title })
        assertEquals("absolute", s.nowPlaying.volume!!.mode)
        assertEquals("12:14", StartTime.format(Positions.current(s.nowPlaying, Instant.parse("2026-12-21T20:45:00Z")))) // rate 0: frozen
    }

    @Test fun musicPositionInterpolates() {
        val np = Fixtures.snapshot("music.json").nowPlaying!!
        assertEquals(78.0, Positions.current(np, Instant.parse("2026-12-21T20:42:10Z"))!!, 0.001)
        assertEquals(227.0, Positions.current(np, Instant.parse("2026-12-21T23:00:00Z"))!!, 0.001) // clamped to duration
    }
}

class SnapshotReducerTest {
    private val base = Fixtures.snapshot("household.json")
    private fun ev(rev: Long, name: String, data: kotlinx.serialization.json.JsonElement) = EventEnvelope("event", rev, name, data)

    @Test fun queueEventApplies() {
        val q = WireJson.encodeToJsonElement(Queue.serializer(), base.queue.copy(items = base.queue.items.reversed()))
        val f = SnapshotReducer.fold(base, ev(413, "queue", q)) as Folded.Updated
        assertEquals("Into the blue", f.snapshot.queue.items.first().media.title)
        assertEquals(413L, f.snapshot.revision)
    }

    @Test fun gapNeedsSnapshot() = assertEquals(Folded.NeedSnapshot, SnapshotReducer.fold(base, ev(415, "queue", JsonPrimitive(1))))
    @Test fun duplicateIgnored() = assertEquals(Folded.Ignored, SnapshotReducer.fold(base, ev(412, "queue", JsonPrimitive(1))))
    @Test fun badShapeNeedsSnapshot() = assertEquals(Folded.NeedSnapshot, SnapshotReducer.fold(base, ev(413, "queue", JsonPrimitive(1))))
    @Test fun revoked() = assertEquals(Folded.Revoked, SnapshotReducer.fold(base, ev(413, "revoked", buildJsonObject { })))

    @Test fun commandEvent() {
        val f = SnapshotReducer.fold(base, ev(413, "command", buildJsonObject { put("command_id", "c-9"); put("status", "ready") })) as Folded.Command
        assertEquals("ready", f.status)
    }

    @Test fun nowPlayingCleared() {
        val f = SnapshotReducer.fold(base, ev(413, "now_playing", kotlinx.serialization.json.JsonNull)) as Folded.Updated
        assertNull(f.snapshot.nowPlaying)
    }
}

class QrDecodeTest {
    @Test fun decodesTheTvPairingQrOffline() {
        val text = Fixtures.snapshot("pairing-offer.json").let { Fixtures.text("pairing-offer.json") }
            .let { Regex("\"qr\"\\s*:\\s*\"([^\"]+)\"").find(it)!!.groupValues[1] }
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 400, 400)
        val lum = ByteArray(m.width * m.height) { i -> if (m[i % m.width, i / m.width]) 0 else 255.toByte() }
        val decoded = QrDecode.decode(lum, m.width, m.height)
        assertEquals(text, decoded)
        val qr = PairingQrParser.parse(decoded)!!
        assertEquals("5a1e7c1e-0000-4000-8000-00000000c457", qr.tvId)
    }

    @Test fun noiseIsNotACode() = assertNull(QrDecode.decode(ByteArray(100 * 100) { (it * 37 % 256).toByte() }, 100, 100))
}

class HelpersTest {
    @Test fun chunks() {
        assertEquals(listOf(0L until 4L, 4L until 8L, 8L until 10L), Chunks.plan(10, 4))
        assertTrue(Chunks.plan(0, 4).isEmpty())
        assertEquals(42, Chunks.percent(42, 100))
    }

    @Test fun historyGroupsByDay() {
        val rows = Fixtures.snapshot("household.json").history
        val g = HistoryGroups.group(rows, LocalDate.parse("2026-12-21"), ZoneId.of("UTC"))
        assertEquals(listOf("Today", "Yesterday"), g.map { it.label })
        assertEquals(listOf("Alpine Light", "Italian summer"), g[0].rows.map { it.title })
        assertEquals("8:30 PM", HistoryGroups.time(g[0].rows[0], ZoneId.of("UTC")))
    }

    @Test fun immichSelectionRules() {
        val ids = (1..9).map { "a-$it" }
        val kinds = mapOf("a-6" to "video")
        val one = ImmichSelection.plan(ids, setOf("a-4"), kinds)!!
        assertEquals(listOf("a-4"), one.assetIds)
        assertEquals("Show 1 photo on TV", one.label)
        assertFalse(one.liveAllowed)
        val all = ImmichSelection.plan(ids, ids.toSet(), kinds)!!
        assertTrue(all.liveAllowed)
        assertEquals("Show 9 items on TV", all.label)
        assertEquals("Show 1 video on TV", ImmichSelection.plan(ids, setOf("a-6"), kinds)!!.label)
        assertNull(ImmichSelection.plan(ids, emptySet()))
        assertEquals(listOf("a-2", "a-7"), ImmichSelection.plan(ids, setOf("a-7", "a-2"))!!.assetIds) // album order, not tap order
    }

    @Test fun mirrorSizing() {
        assertEquals(576 to 1280, MirrorSizing.scale(1080, 2400))
        assertEquals(1280 to 576, MirrorSizing.scale(2400, 1080))
        assertEquals(720 to 1280, MirrorSizing.scale(720, 1280))
    }

    @Test fun hostPort() {
        assertEquals("192.168.1.20" to 8771, parseHostPort("192.168.1.20"))
        assertEquals("tv.home.arpa" to 9000, parseHostPort("https://tv.home.arpa:9000/"))
        assertEquals("fe80::1" to 8771, parseHostPort("[fe80::1]"))
        assertNull(parseHostPort("bad host"))
        assertNull(parseHostPort("x:99999"))
    }

    @Test fun remoteSessionPolicy() {
        val np = Fixtures.snapshot("household.json").nowPlaying!!
        assertTrue(RemoteSessionPolicy.allowed(np, mediaControlsOn = true, privateSession = false, online = true))
        assertFalse(RemoteSessionPolicy.allowed(np, mediaControlsOn = false, privateSession = false, online = true))
        assertFalse(RemoteSessionPolicy.allowed(np, true, privateSession = true, online = true))
        assertFalse(RemoteSessionPolicy.allowed(np.copy(private = true), true, false, true))
        assertFalse(RemoteSessionPolicy.allowed(np.copy(status = Status.ENDED), true, false, true))
        assertFalse(RemoteSessionPolicy.allowed(np, true, false, online = false))
        assertFalse(RemoteSessionPolicy.allowed(Fixtures.snapshot("mirror.json").nowPlaying, true, false, true))
    }
}
