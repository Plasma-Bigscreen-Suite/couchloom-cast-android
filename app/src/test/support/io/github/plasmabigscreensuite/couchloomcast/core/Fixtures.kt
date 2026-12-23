package io.github.plasmabigscreensuite.couchloomcast.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** The stamped contract fixtures (contract/fixtures, on the test classpath). */
object Fixtures {
    fun text(name: String): String = Fixtures::class.java.classLoader!!.getResource(name)!!.readText()
    fun snapshot(name: String): Snapshot = WireJson.decodeFromString(text(name))

    /** The `value` of a documented response body in `responses/`. */
    fun response(name: String): JsonElement = WireJson.parseToJsonElement(text("responses/$name")).jsonObject["value"]!!

    /** `GET /api/v1/info` as receivers up to 0.7 answer it: without `capabilities`. */
    fun olderInfo(): JsonObject = JsonObject(response("info.json").jsonObject - "capabilities")
}
