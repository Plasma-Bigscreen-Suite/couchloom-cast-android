package io.github.plasmabigscreensuite.couchloomcast.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * Reads the TV's whole state. One field this app can't read must not hide the rest: in a list only its entry
 * is skipped, elsewhere the field is left out, and if its part (`photos`, `now_playing` …) can't be read
 * without it either, that part is left out. A queue with skipped entries is shown but can't be edited
 * ([QueueOps.locked]), and one that can't be read at all is marked [Queue.unread], not empty.
 */
object SnapshotReader {
    /** Without these there is no state to show. */
    private val essential = setOf("type", "protocol", "session_id", "revision", "tv")

    /** [skipped] gets the name of each part with something left out, never what it held. Throws [SerializationException] when an essential field can't be read. */
    fun read(state: JsonElement, skipped: (String) -> Unit = {}): Snapshot = decode<Snapshot>(state) ?: readParts(state, skipped)

    private fun readParts(state: JsonElement, skipped: (String) -> Unit): Snapshot {
        val core = JsonObject((state as? JsonObject).orEmpty().filterKeys { it in essential })
        WireJson.decodeFromJsonElement<Snapshot>(core)
        var queue: Queue? = null
        val parts = (state as JsonObject).filterKeys { it !in essential }.mapNotNull { (name, part) ->
            fun fits(p: JsonElement) = decode<Snapshot>(JsonObject(core + (name to p))) != null
            if (fits(part)) return@mapNotNull name to part
            skipped(name)
            when {
                name == "queue" -> { queue = readQueue(part); null }
                part is JsonArray -> name to JsonArray(part.filter { fits(JsonArray(listOf(it))) })
                else -> withoutOneField(part, ::fits)?.let { name to it }
            }
        }
        val read = WireJson.decodeFromJsonElement<Snapshot>(JsonObject(core + parts))
        return queue?.let { read.copy(queue = it) } ?: read
    }

    private fun readQueue(part: JsonElement): Queue {
        val sent = (part as? JsonObject)?.get("items") as? JsonArray ?: return Queue(unread = true)
        val items = sent.mapNotNull { decode<QueueItem>(it) }
        if (items.isEmpty() && sent.isNotEmpty()) return Queue(unread = true)
        val rest = JsonObject(part - "items")
        val queue = decode<Queue>(rest) ?: withoutOneField(rest) { decode<Queue>(it) != null }?.let { decode<Queue>(it) } ?: Queue()
        return queue.copy(items = if (items.size == sent.size) items else QueueOps.locked(items))
    }

    private fun withoutOneField(part: JsonElement, fits: (JsonObject) -> Boolean): JsonObject? {
        val fields = (part as? JsonObject).orEmpty()
        return fields.keys.map { JsonObject(fields - it) }.firstOrNull(fits)
    }

    private inline fun <reified T> decode(el: JsonElement): T? =
        try { WireJson.decodeFromJsonElement<T>(el) } catch (_: SerializationException) { null }
}
