package io.github.plasmabigscreensuite.couchloomcast.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * Reads the TV's whole state. One field this app can't read must not hide the rest: the field is left out,
 * and if its part (`photos`, `now_playing` …) can't be read without it either, that part is left out.
 */
object SnapshotReader {
    /** Without these there is no state to show. */
    private val essential = setOf("type", "protocol", "session_id", "revision", "tv")

    /** [skipped] gets the name of each part with something left out, never what it held. Throws [SerializationException] when an essential field can't be read. */
    fun read(state: JsonElement, skipped: (String) -> Unit = {}): Snapshot = decode(state) ?: readParts(state, skipped)

    private fun readParts(state: JsonElement, skipped: (String) -> Unit): Snapshot {
        val core = JsonObject((state as? JsonObject).orEmpty().filterKeys { it in essential })
        WireJson.decodeFromJsonElement<Snapshot>(core)
        val parts = (state as JsonObject).filterKeys { it !in essential }.mapNotNull { (name, part) ->
            fun fits(p: JsonElement) = decode(JsonObject(core + (name to p))) != null
            if (fits(part)) return@mapNotNull name to part
            skipped(name)
            val fields = (part as? JsonObject).orEmpty()
            fields.keys.map { JsonObject(fields - it) }.firstOrNull(::fits)?.let { name to it }
        }
        return WireJson.decodeFromJsonElement(JsonObject(core + parts))
    }

    private fun decode(state: JsonElement): Snapshot? =
        try { WireJson.decodeFromJsonElement<Snapshot>(state) } catch (_: SerializationException) { null }
}
