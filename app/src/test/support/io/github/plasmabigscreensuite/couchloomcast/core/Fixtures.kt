package io.github.plasmabigscreensuite.couchloomcast.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** The stamped contract fixtures (contract/fixtures, on the test classpath). */
object Fixtures {
    fun text(name: String): String = Fixtures::class.java.classLoader!!.getResource(name)!!.readText()
    fun snapshot(name: String): Snapshot = WireJson.decodeFromString(text(name))

    /** The `value` of a documented response body in `responses/`. */
    fun response(name: String): JsonElement = WireJson.parseToJsonElement(text("responses/$name")).jsonObject["value"]!!

    /** The `value` of a session message in `voice/`, or the steps of a flow in `voice/flows/`. */
    fun voice(name: String): JsonElement = WireJson.parseToJsonElement(text("voice/$name")).jsonObject["value"]!!

    /** `GET /api/v1/info` as receivers up to 0.7 answer it: without `capabilities`. */
    fun olderInfo(): JsonObject = JsonObject(response("info.json").jsonObject - "capabilities")

    const val NO_MATCH = "Nothing on this TV matches that"

    /** `POST /api/v1/resolve` when nothing matches: 200, but no preview to send (`preview_id` is null). */
    fun noMatch(): JsonElement = WireJson.parseToJsonElement(
        """{"preview_id":null,"candidates":[],"ambiguous":false,
            "problem":{"code":"no_match","message":"$NO_MATCH","alternatives":["find_in_stremio"]}}""")

    const val NO_APP = "No installed app on this TV can open this"

    /** `POST /api/v1/resolve` for a match no app on the TV can open: it is listed without players and so without actions. */
    fun noApp(): JsonElement {
        val r = response("resolve-matched.json").jsonObject
        val none = JsonArray(emptyList())
        return JsonObject(r + mapOf(
            "candidates" to JsonArray(r["candidates"]!!.jsonArray.map { JsonObject(it.jsonObject + mapOf("players" to none, "actions" to none)) }),
            "problem" to WireJson.parseToJsonElement("""{"code":"player_missing","message":"$NO_APP","alternatives":["mirror"]}"""),
        ))
    }

    /** [state] as the TV shows it to a phone that may not see what another device plays, has queued first and shows. */
    fun hidden(state: JsonObject): JsonObject {
        val queue = state["queue"]!!.jsonObject
        val items = queue["items"]!!.jsonArray
        val private = WireJson.parseToJsonElement("""{"private":true}""")
        val first = WireJson.parseToJsonElement("""{"private":true,"item_id":null}""")
        return JsonObject(state + mapOf("now_playing" to private, "photos" to private,
            "queue" to JsonObject(queue + ("items" to JsonArray(listOf(first) + items)))))
    }
}
