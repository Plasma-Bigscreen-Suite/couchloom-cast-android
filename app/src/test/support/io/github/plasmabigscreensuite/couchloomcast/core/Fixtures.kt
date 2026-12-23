package io.github.plasmabigscreensuite.couchloomcast.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject

/** The stamped contract fixtures (contract/fixtures, on the test classpath). */
object Fixtures {
    fun text(name: String): String = Fixtures::class.java.classLoader!!.getResource(name)!!.readText()
    fun snapshot(name: String): Snapshot = WireJson.decodeFromString(text(name))

    /** The `value` of a documented response body in `responses/`. */
    fun response(name: String): JsonElement = WireJson.parseToJsonElement(text("responses/$name")).jsonObject["value"]!!

    /** The same for a body only the next receiver sends (app/src/test/fixtures/next, until contract/ has it). */
    fun next(name: String): JsonElement = WireJson.parseToJsonElement(text("next/responses/$name")).jsonObject["value"]!!
}
