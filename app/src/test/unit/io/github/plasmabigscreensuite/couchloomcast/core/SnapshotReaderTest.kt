package io.github.plasmabigscreensuite.couchloomcast.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** One number or field the app can't read must not hide the TV's whole state. */
class SnapshotReaderTest {
    private val device = Fixtures.response("snapshot-device.json").jsonObject
    private val photos = """{"album":{"id":"al-1","title":"Italian summer","count":9},"items":[],"index":3,"playing":true,
        "options":{"duration":8.0,"transition":"crossfade","loop":true,"fit":"fit","live":false}}"""
    private val skipped = mutableListOf<String>()
    private fun json(text: String) = WireJson.parseToJsonElement(text)
    private fun read(vararg change: Pair<String, JsonElement>) = SnapshotReader.read(JsonObject(device + change)) { skipped += it }

    @Test fun aPhotoDurationMayBeAFractionOrAWholeNumber() {
        fun seconds(n: String) = read("photos" to json(photos.replace("8.0", n))).photos!!.options.duration
        assertEquals(listOf(8.0, 8.0, 2.5), listOf(seconds("8.0"), seconds("8"), seconds("2.5")))
        assertTrue(skipped.isEmpty())
        val s = Fixtures.snapshot("household.json")
        val f = SnapshotReducer.fold(s, EventEnvelope("event", s.revision + 1, "photos", json(photos)))
        assertEquals(8.0, (f as Folded.Updated).snapshot.photos!!.options.duration, 0.0)
    }

    /** Every whole number of every state and answer, written as the same number with a fraction part. */
    @Test fun wholeNumbersMayBeWrittenWithAFraction() {
        fun JsonElement.withFractions(): JsonElement = when (this) {
            is JsonObject -> JsonObject(mapValues { (k, v) -> if (k == "ref") v else v.withFractions() }) // a ref is kept as sent
            is JsonArray -> JsonArray(map { it.withFractions() })
            is JsonPrimitive -> if (!isString && content.toLongOrNull() != null) json("$content.0") else this
        }
        listOf("photos.json", "mirror.json", "household.json").forEach { name ->
            val s = WireJson.encodeToJsonElement(Snapshot.serializer(), Fixtures.snapshot(name))
            assertEquals(name, WireJson.decodeFromJsonElement<Snapshot>(s), WireJson.decodeFromJsonElement<Snapshot>(s.withFractions()))
        }
        fun answer(name: String) = Fixtures.response(name).withFractions()
        assertEquals(1920, WireJson.decodeFromJsonElement<MirrorTvStats>(answer("mirror-stats.json")).video!!.width)
        assertEquals(9437184L, WireJson.decodeFromJsonElement<InfoResponse>(answer("info.json")).androidApk!!.size)
        assertEquals(26L, WireJson.decodeFromJsonElement<StaleRevision>(answer("stale-revision.json")).revision)
        assertEquals(TransferState("t", size = 10, received = 5), WireJson.decodeFromString<TransferState>("""{"transfer_id":"t","size":10.0,"received":5.0}"""))
    }

    @Test fun whatIsNoWholeNumberIsRefused() {
        listOf("\"many\"", "{}", "1e999", "3000000000").forEach { n ->
            assertThrows(n, SerializationException::class.java) { WireJson.decodeFromString<Album>("""{"count":$n}""") }
        }
        assertEquals(0, WireJson.decodeFromString<Album>("""{"count":null}""").count)
    }

    @Test fun anUnreadableFieldIsLeftOutAndTheRestStays() {
        val s = read("photos" to json(photos.replace("8.0", "\"long\"")))
        assertEquals(PhotoOptions(), s.photos!!.options)
        assertEquals("Italian summer", s.photos.album!!.title)
        assertEquals(WireJson.decodeFromJsonElement<Snapshot>(device), s.copy(photos = null))
        assertEquals(listOf("photos"), skipped)
        // A mirror keeps its id: the phone doesn't take it for ended.
        assertEquals("m-1", read("mirror" to json("""{"mirror_id":"m-1","width":"wide"}""")).mirror!!.mirrorId)
    }

    @Test fun aPartThatCannotBeReadAtAllIsLeftOut() {
        val s = read("mirror" to json("""{"width":1}"""), "history" to json("""[{"at":1}]"""), "photos" to json("7"))
        assertNull(s.mirror); assertNull(s.photos)
        assertTrue(s.history.isEmpty())
        assertEquals(listOf("mirror", "photos", "history").toSet(), skipped.toSet())
        assertTrue(s.nowPlaying != null && s.queue.items.isNotEmpty())
    }

    private val items = (device["queue"]!!.jsonObject["items"] as JsonArray)
    private fun entry(id: String, vararg change: Pair<String, JsonElement>) = JsonObject(items.first().jsonObject + ("item_id" to JsonPrimitive(id)) + change)
    private fun queue(vararg entries: JsonElement) = "queue" to JsonObject(device["queue"]!!.jsonObject + ("items" to JsonArray(entries.toList())))

    @Test fun anUnreadableQueueEntryIsSkippedAndTheRestCannotBeEdited() {
        val q = read(queue(entry("a"), entry("b", "media" to json("7")), entry("c"))).queue
        assertEquals(listOf("a", "c"), q.items.map { it.itemId })
        assertEquals("Coast by Rail", q.items.first().media.title)
        assertTrue("the person can't see what an edit would pass", q.items.all { it.can.isEmpty() })
        assertEquals(1, q.contributors)
        assertEquals(listOf("queue"), skipped)
    }

    @Test fun aReadableQueueStaysEditable() {
        assertEquals(listOf("move", "remove"), read(queue(entry("a"))).queue.items.single().can)
        // Every entry was read; only how many people added them wasn't.
        val odd = read("queue" to JsonObject(device["queue"]!!.jsonObject + ("contributors" to json("{}")))).queue
        assertEquals(listOf("move", "remove"), odd.items.single().can)
    }

    @Test fun unreadableRequestsTransfersAndHistoryRowsAreSkipped() {
        val s = read(
            "requests" to json("""[{"request_id":"r-1"},{"request_id":{}},{"request_id":"r-3"}]"""),
            "transfers" to json("""[{"name":"no id"},{"transfer_id":"t-2"}]"""),
            "history" to json("""[{"history_id":"h-1","at":"2026-12-21T20:47:00Z"},7]"""))
        assertEquals(listOf("r-1", "r-3"), s.requests.map { it.requestId })
        assertEquals(listOf("t-2"), s.transfers.map { it.transferId })
        assertEquals(listOf("h-1"), s.history.map { it.historyId })
        assertEquals(setOf("requests", "transfers", "history"), skipped.toSet())
    }

    @Test fun withoutTheEssentialsThereIsNoState() {
        listOf(json("[]"), JsonObject(device - "revision"), JsonObject(device + ("tv" to json("1")))).forEach {
            assertThrows(SerializationException::class.java) { SnapshotReader.read(it) }
        }
    }
}
